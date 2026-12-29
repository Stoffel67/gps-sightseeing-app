package de.gpssightseeing.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class OverpassRepository {

    companion object {
        private const val USER_AGENT = "GpsSightseeingApp/1.0 (Android; OSM POI Finder)"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 25_000
        private const val OSRM_TIMEOUT_MS = 6_000
        private const val MAX_OSRM_DESTINATIONS = 45

        val OVERPASS_MIRRORS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter"
        )
    }

    data class LoadResult(
        val items: List<PoiItem>,
        val usedWikipediaFallback: Boolean,
        val walkingTimesExact: Boolean,
        val warningMessage: String? = null
    )

    fun buildOverpassQuery(lat: Double, lon: Double, radiusMeters: Int): String {
        val latStr = String.format(Locale.US, "%.6f", lat)
        val lonStr = String.format(Locale.US, "%.6f", lon)
        val r = radiusMeters.coerceIn(100, 2000)

        return """
            [out:json][timeout:25];
            (
              nwr(around:$r,$latStr,$lonStr)["tourism"~"^(attraction|museum|gallery|viewpoint|artwork|monument)$"];
              nwr(around:$r,$latStr,$lonStr)["amenity"~"^(cafe|restaurant)$"];
              nwr(around:$r,$latStr,$lonStr)["amenity"="fountain"]["name"];
              nwr(around:$r,$latStr,$lonStr)["historic"];
              nwr(around:$r,$latStr,$lonStr)["heritage"];
              nwr(around:$r,$latStr,$lonStr)["amenity"="place_of_worship"]["wikipedia"];
              nwr(around:$r,$latStr,$lonStr)["amenity"="place_of_worship"]["wikidata"];
              nwr(around:$r,$latStr,$lonStr)["man_made"="bridge"]["historic"];
              nwr(around:$r,$latStr,$lonStr)["man_made"="bridge"]["heritage"];
              nwr(around:$r,$latStr,$lonStr)["man_made"="bridge"]["wikipedia"];
              nwr(around:$r,$latStr,$lonStr)["man_made"="bridge"]["start_date"];
              nwr(around:$r,$latStr,$lonStr)["bridge"]["historic"];
              nwr(around:$r,$latStr,$lonStr)["bridge"]["heritage"];
              nwr(around:$r,$latStr,$lonStr)["bridge"]["wikipedia"];
              nwr(around:$r,$latStr,$lonStr)["bridge"]["start_date"];
            );
            out center tags;
        """.trimIndent()
    }

    fun loadNearbyPois(lat: Double, lon: Double, radiusMeters: Int): LoadResult {
        val query = buildOverpassQuery(lat, lon, radiusMeters)
        val executor = Executors.newFixedThreadPool(2)
        var warning: String? = null
        var osmItems: List<PoiItem> = emptyList()
        var wikiItems: List<PoiItem> = emptyList()
        var usedWikiFallback = false

        try {
            val wikiFuture = executor.submit<List<PoiItem>> {
                try {
                    val json = fetchWikipediaGeosearch(lat, lon, radiusMeters)
                    parseWikipediaJson(json, lat, lon)
                } catch (_: Exception) {
                    emptyList()
                }
            }

            try {
                val overpassJson = fetchOverpassWithMirrorRace(query)
                osmItems = parseOverpassJson(overpassJson, lat, lon)
            } catch (e: Exception) {
                warning = "OpenStreetMap war kurzzeitig nicht erreichbar."
                usedWikiFallback = true
            }

            wikiItems = try {
                wikiFuture.get(12, TimeUnit.SECONDS)
            } catch (_: Exception) {
                emptyList()
            }
        } finally {
            executor.shutdownNow()
        }

        if (osmItems.isEmpty() && wikiItems.isEmpty()) {
            throw IllegalStateException(
                warning ?: "Keine Daten gefunden. Bitte prüfe deine Internetverbindung."
            )
        }

        // Enrich OSM items with matching Wikipedia links and add unique Wikipedia items
        val combined = mutableListOf<PoiItem>()
        val wikiUsed = BooleanArray(wikiItems.size)

        for (osm in osmItems) {
            val osmNorm = GeoUtils.normalizeName(osm.name)
            var matchedWiki: PoiItem? = null
            for (i in wikiItems.indices) {
                if (wikiUsed[i]) continue
                val w = wikiItems[i]
                val dist = GeoUtils.haversineMeters(osm.lat, osm.lon, w.lat, w.lon)
                if (dist > 60.0) continue
                val wikiNorm = GeoUtils.normalizeName(w.name)
                if (osmNorm == wikiNorm || (osmNorm.length >= 6 && (osmNorm.contains(wikiNorm) || wikiNorm.contains(osmNorm)))) {
                    matchedWiki = w
                    wikiUsed[i] = true
                    break
                }
            }
            combined.add(
                if (matchedWiki != null && osm.wikipediaUrl.isNullOrBlank()) {
                    osm.copy(wikipediaUrl = matchedWiki.wikipediaUrl)
                } else {
                    osm
                }
            )
        }

        for (i in wikiItems.indices) {
            if (!wikiUsed[i]) {
                combined.add(wikiItems[i])
            }
        }

        var finalList = PoiClassifier.deduplicateAndSort(combined, radiusMeters)
        val exactWalking = try {
            finalList = enrichWithOsrmWalkingTimes(lat, lon, finalList)
            finalList.any { it.walkingDistanceMeters != null }
        } catch (_: Exception) {
            false
        }

        if (exactWalking) {
            finalList = finalList.sortedWith(
                compareBy<PoiItem> { it.effectiveDistanceMeters }
                    .thenBy { it.category.sortPriority }
            )
        }

        return LoadResult(
            items = finalList,
            usedWikipediaFallback = usedWikiFallback && osmItems.isEmpty(),
            walkingTimesExact = exactWalking,
            warningMessage = if (osmItems.isEmpty()) {
                "OpenStreetMap nicht erreichbar – zeige Wikipedia-Treffer als Fallback."
            } else {
                null
            }
        )
    }

    private fun fetchOverpassWithMirrorRace(query: String): String {
        return try {
            raceMirrors(query)
        } catch (firstError: Exception) {
            // Single automatic retry after short delay on transient overload / 504
            Thread.sleep(2500L)
            raceMirrors(query)
        }
    }

    private fun raceMirrors(query: String): String {
        val pool = Executors.newFixedThreadPool(OVERPASS_MIRRORS.size)
        val winner = AtomicReference<String?>(null)
        val lastError = AtomicReference<Exception?>(null)
        val latch = java.util.concurrent.CountDownLatch(OVERPASS_MIRRORS.size)

        for (mirror in OVERPASS_MIRRORS) {
            pool.submit {
                try {
                    if (winner.get() != null) return@submit
                    val body = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                    val response = httpPost(mirror, body, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
                    if (response.contains("\"elements\"")) {
                        winner.compareAndSet(null, response)
                    } else {
                        lastError.compareAndSet(null, IllegalStateException("Ungültige Overpass-Antwort von $mirror"))
                    }
                } catch (e: Exception) {
                    lastError.compareAndSet(null, e)
                } finally {
                    latch.countDown()
                    if (winner.get() != null) {
                        // Wake waiting thread immediately by finishing remaining wait loop
                        pool.shutdownNow()
                    }
                }
            }
        }

        val deadline = System.currentTimeMillis() + READ_TIMEOUT_MS + CONNECT_TIMEOUT_MS
        while (winner.get() == null && latch.count > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(100L)
        }
        pool.shutdownNow()

        return winner.get() ?: throw (lastError.get() ?: IllegalStateException("Alle Overpass-Server haben nicht rechtzeitig geantwortet."))
    }

    private fun fetchWikipediaGeosearch(lat: Double, lon: Double, radiusMeters: Int): String {
        val latStr = String.format(Locale.US, "%.6f", lat)
        val lonStr = String.format(Locale.US, "%.6f", lon)
        val r = radiusMeters.coerceIn(100, 10000)
        val url = "https://de.wikipedia.org/w/api.php?action=query&list=geosearch" +
            "&gscoord=$latStr|$lonStr&gsradius=$r&gslimit=100&format=json"
        return httpGet(url, 8_000, 10_000)
    }

    internal fun parseOverpassJson(jsonString: String, userLat: Double, userLon: Double): List<PoiItem> {
        val root = JSONObject(jsonString)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val result = mutableListOf<PoiItem>()

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            val type = el.optString("type", "node")
            val id = el.optLong("id", -1L)
            if (id < 0L) continue

            val tagsObj = el.optJSONObject("tags") ?: continue
            val tags = mutableMapOf<String, String>()
            val keys = tagsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                tags[k] = tagsObj.optString(k, "")
            }

            val rawName = tags["name:de"]?.takeIf { it.isNotBlank() }
                ?: tags["name"]?.takeIf { it.isNotBlank() }
                ?: continue
            if (PoiClassifier.isNoiseName(rawName)) continue

            val category = PoiClassifier.classifyOsmTags(tags) ?: continue

            val center = el.optJSONObject("center")
            val lat = when {
                el.has("lat") -> el.optDouble("lat", Double.NaN)
                center != null -> center.optDouble("lat", Double.NaN)
                else -> Double.NaN
            }
            val lon = when {
                el.has("lon") -> el.optDouble("lon", Double.NaN)
                center != null -> center.optDouble("lon", Double.NaN)
                else -> Double.NaN
            }
            if (lat.isNaN() || lon.isNaN()) continue

            val straightMeters = GeoUtils.haversineMeters(userLat, userLon, lat, lon)
            val heritageInfo = listOfNotNull(
                tags["heritage"]?.takeIf { it.isNotBlank() }?.let { "Denkmalschutz ($it)" },
                tags["historic"]?.takeIf { it.isNotBlank() && it != "yes" }
            ).joinToString(" · ").ifBlank { null }

            result.add(
                PoiItem(
                    id = "osm_${type}_$id",
                    name = rawName.trim(),
                    category = category,
                    lat = lat,
                    lon = lon,
                    straightLineMeters = straightMeters,
                    address = PoiClassifier.extractAddress(tags),
                    description = PoiClassifier.extractDescription(tags),
                    openingHours = tags["opening_hours"]?.takeIf { it.isNotBlank() },
                    website = tags["contact:website"]?.takeIf { it.isNotBlank() }
                        ?: tags["website"]?.takeIf { it.isNotBlank() },
                    wikipediaUrl = PoiClassifier.extractWikipediaUrl(tags),
                    phone = tags["contact:phone"]?.takeIf { it.isNotBlank() }
                        ?: tags["phone"]?.takeIf { it.isNotBlank() },
                    cuisine = tags["cuisine"]?.replace(';', ',')?.takeIf { it.isNotBlank() },
                    startDate = tags["start_date"]?.takeIf { it.isNotBlank() },
                    heritageInfo = heritageInfo,
                    source = PoiSource.OPENSTREETMAP
                )
            )
        }

        return result
    }

    internal fun parseWikipediaJson(jsonString: String, userLat: Double, userLon: Double): List<PoiItem> {
        val root = JSONObject(jsonString)
        val queryObj = root.optJSONObject("query") ?: return emptyList()
        val geoList = queryObj.optJSONArray("geosearch") ?: return emptyList()
        val result = mutableListOf<PoiItem>()

        for (i in 0 until geoList.length()) {
            val entry = geoList.optJSONObject(i) ?: continue
            val pageId = entry.optLong("pageid", -1L)
            val title = entry.optString("title", "").trim()
            val lat = entry.optDouble("lat", Double.NaN)
            val lon = entry.optDouble("lon", Double.NaN)
            if (pageId < 0 || title.isBlank() || lat.isNaN() || lon.isNaN()) continue

            val category = PoiClassifier.classifyWikipediaTitle(title) ?: continue
            val encodedTitle = URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8.name())
            val straightMeters = GeoUtils.haversineMeters(userLat, userLon, lat, lon)

            result.add(
                PoiItem(
                    id = "wiki_$pageId",
                    name = title,
                    category = category,
                    lat = lat,
                    lon = lon,
                    straightLineMeters = straightMeters,
                    wikipediaUrl = "https://de.wikipedia.org/wiki/$encodedTitle",
                    source = PoiSource.WIKIPEDIA
                )
            )
        }
        return result
    }

    private fun enrichWithOsrmWalkingTimes(
        userLat: Double,
        userLon: Double,
        items: List<PoiItem>
    ): List<PoiItem> {
        if (items.isEmpty()) return items
        val candidates = items.take(MAX_OSRM_DESTINATIONS)
        val coords = StringBuilder()
        coords.append(String.format(Locale.US, "%.6f,%.6f", userLon, userLat))
        for (item in candidates) {
            coords.append(";")
            coords.append(String.format(Locale.US, "%.6f,%.6f", item.lon, item.lat))
        }
        val destIndices = (1..candidates.size).joinToString(";")
        val url = "https://routing.openstreetmap.de/routed-foot/table/v1/foot/$coords" +
            "?sources=0&destinations=$destIndices&annotations=distance,duration"

        val json = JSONObject(httpGet(url, OSRM_TIMEOUT_MS, OSRM_TIMEOUT_MS))
        if (json.optString("code") != "Ok") return items

        val distancesRow = json.optJSONArray("distances")?.optJSONArray(0)
        val durationsRow = json.optJSONArray("durations")?.optJSONArray(0)
        if (distancesRow == null || durationsRow == null) return items

        return items.mapIndexed { idx, item ->
            if (idx >= candidates.size || item.straightLineMeters < 40.0) {
                item
            } else {
                val dist = if (!distancesRow.isNull(idx)) distancesRow.optDouble(idx, Double.NaN) else Double.NaN
                val dur = if (!durationsRow.isNull(idx)) durationsRow.optDouble(idx, Double.NaN) else Double.NaN
                if (!dist.isNaN() && dist > 0.0 && dist < item.straightLineMeters * 3.5) {
                    item.copy(
                        walkingDistanceMeters = dist,
                        walkingMinutes = if (!dur.isNaN() && dur > 0.0) {
                            kotlin.math.max(1, kotlin.math.round(dur / 60.0).toInt())
                        } else {
                            GeoUtils.estimateWalkingMinutes(dist)
                        }
                    )
                } else {
                    item
                }
            }
        }
    }

    private fun httpGet(urlString: String, connectTimeout: Int, readTimeout: Int): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            this.connectTimeout = connectTimeout
            this.readTimeout = readTimeout
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        return readResponse(conn)
    }

    private fun httpPost(urlString: String, body: String, connectTimeout: Int, readTimeout: Int): String {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            this.connectTimeout = connectTimeout
            this.readTimeout = readTimeout
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setFixedLengthStreamingMode(bytes.size)
        }
        conn.outputStream.use { it.write(bytes) }
        return readResponse(conn)
    }

    private fun readResponse(conn: HttpURLConnection): String {
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            if (stream == null) throw IllegalStateException("HTTP $code ohne Antwort")
            val text = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: ${text.take(200)}")
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
