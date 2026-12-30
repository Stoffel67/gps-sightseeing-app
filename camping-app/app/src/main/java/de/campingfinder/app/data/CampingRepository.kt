package de.campingfinder.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class CampingRepository {

    companion object {
        private const val USER_AGENT = "CampingFinderApp/1.0 (Android; de.campingfinder.app)"
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 60_000
        private const val GEOCODE_TIMEOUT_MS = 10_000

        val OVERPASS_MIRRORS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter",
            "https://overpass.private.coffee/api/interpreter",
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter"
        )
    }

    fun buildOverpassQuery(lat: Double, lon: Double, radiusKm: Int): String {
        val latStr = String.format(Locale.US, "%.5f", lat)
        val lonStr = String.format(Locale.US, "%.5f", lon)
        val radiusMeters = (radiusKm.coerceIn(10, 200)) * 1000
        val timeoutSec = if (radiusKm >= 150) 60 else 45

        return """
            [out:json][timeout:$timeoutSec];
            (
              nwr(around:$radiusMeters,$latStr,$lonStr)["tourism"="camp_site"];
              nwr(around:$radiusMeters,$latStr,$lonStr)["tourism"="caravan_site"];
            );
            out center tags;
        """.trimIndent()
    }

    fun loadNearbyCampsites(lat: Double, lon: Double, radiusKm: Int): List<CampingItem> {
        val query = buildOverpassQuery(lat, lon, radiusKm)
        val json = fetchOverpassWithMirrorRace(query)
        val raw = parseOverpassJson(json, lat, lon)
        return CampingClassifier.deduplicateAndSort(raw, radiusKm)
    }

    fun geocodePlace(query: String): List<GeocodingResult> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Direct coordinate input works immediately offline
        GeoUtils.parseCoordinatesInput(trimmed)?.let { loc ->
            return listOf(
                GeocodingResult(
                    name = "Koordinaten ${loc.label}",
                    subtitle = "Direkt eingegeben",
                    lat = loc.lat,
                    lon = loc.lon
                )
            )
        }

        val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())

        // Primary: OpenStreetMap Nominatim
        try {
            val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6" +
                "&accept-language=de&addressdetails=1&q=$encoded"
            val json = httpGet(url, GEOCODE_TIMEOUT_MS, GEOCODE_TIMEOUT_MS)
            val parsed = parseNominatimJson(json)
            if (parsed.isNotEmpty()) return parsed
        } catch (_: Exception) {
            // Fall through to Photon
        }

        // Fallback: Photon (Komoot)
        val photonUrl = "https://photon.komoot.io/api/?limit=6&lang=de&q=$encoded"
        val photonJson = httpGet(photonUrl, GEOCODE_TIMEOUT_MS, GEOCODE_TIMEOUT_MS)
        return parsePhotonJson(photonJson)
    }

    fun reverseGeocode(lat: Double, lon: Double): String? {
        return try {
            val latStr = String.format(Locale.US, "%.5f", lat)
            val lonStr = String.format(Locale.US, "%.5f", lon)
            val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2" +
                "&accept-language=de&zoom=10&lat=$latStr&lon=$lonStr"
            val obj = JSONObject(httpGet(url, 6_000, 6_000))
            val addr = obj.optJSONObject("address")
            val city = addr?.optString("city")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("town")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("village")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("municipality")?.takeIf { it.isNotBlank() }
                ?: addr?.optString("county")?.takeIf { it.isNotBlank() }
            city ?: obj.optString("name").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchOverpassWithMirrorRace(query: String): String {
        return try {
            raceMirrors(query)
        } catch (_: Exception) {
            Thread.sleep(2500L)
            raceMirrors(query)
        }
    }

    private fun raceMirrors(query: String): String {
        val pool = Executors.newFixedThreadPool(OVERPASS_MIRRORS.size)
        val winner = AtomicReference<String?>(null)
        val lastError = AtomicReference<Exception?>(null)
        val latch = CountDownLatch(OVERPASS_MIRRORS.size)

        for (mirror in OVERPASS_MIRRORS) {
            pool.submit {
                try {
                    if (winner.get() != null) return@submit
                    val body = "data=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                    val response = httpPost(mirror, body, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
                    if (response.contains("\"elements\"")) {
                        winner.compareAndSet(null, response)
                    } else {
                        lastError.compareAndSet(null, IllegalStateException("Ungültige Antwort von $mirror"))
                    }
                } catch (e: Exception) {
                    lastError.compareAndSet(null, e)
                } finally {
                    latch.countDown()
                    if (winner.get() != null) {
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

        return winner.get() ?: throw (
            lastError.get()
                ?: IllegalStateException("Die Campingplatz-Suche hat nicht rechtzeitig geantwortet. Bitte versuche es erneut.")
            )
    }

    internal fun parseOverpassJson(jsonString: String, userLat: Double, userLon: Double): List<CampingItem> {
        val root = JSONObject(jsonString)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val result = mutableListOf<CampingItem>()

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

            val category = CampingClassifier.classifyOsmTags(tags) ?: continue
            val name = CampingClassifier.extractDisplayName(tags, category) ?: continue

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
            val powerSupply = tags["power_supply"] ?: tags["electricity"]
            val dogTag = tags["dog"] ?: tags["pets"]
            val wifiTag = tags["internet_access"]
            val dumpTag = tags["sanitary_dump_station"]

            result.add(
                CampingItem(
                    id = "osm_${type}_$id",
                    name = name,
                    category = category,
                    lat = lat,
                    lon = lon,
                    straightLineMeters = straightMeters,
                    address = CampingClassifier.extractAddress(tags),
                    description = tags["description:de"]?.takeIf { it.isNotBlank() }
                        ?: tags["description"]?.takeIf { it.isNotBlank() },
                    openingHours = tags["opening_hours"]?.takeIf { it.isNotBlank() },
                    website = tags["contact:website"]?.takeIf { it.isNotBlank() }
                        ?: tags["website"]?.takeIf { it.isNotBlank() },
                    wikipediaUrl = CampingClassifier.extractWikipediaUrl(tags),
                    phone = tags["contact:phone"]?.takeIf { it.isNotBlank() }
                        ?: tags["phone"]?.takeIf { it.isNotBlank() },
                    email = tags["contact:email"]?.takeIf { it.isNotBlank() }
                        ?: tags["email"]?.takeIf { it.isNotBlank() },
                    capacity = tags["capacity"]?.takeIf { it.isNotBlank() }
                        ?: tags["capacity:caravans"]?.takeIf { it.isNotBlank() },
                    stars = tags["stars"]?.takeIf { it.isNotBlank() },
                    feeInfo = CampingClassifier.extractFeeInfo(tags),
                    hasPower = CampingClassifier.isPositiveTag(powerSupply),
                    dogsAllowed = dogTag?.lowercase(Locale.ROOT) in setOf("yes", "leashed", "permissive"),
                    hasWifi = CampingClassifier.isPositiveTag(wifiTag),
                    hasDumpStation = CampingClassifier.isPositiveTag(dumpTag),
                    tentsAllowed = parseYesNo(tags["tents"]),
                    caravansAllowed = parseYesNo(tags["caravans"]) ?: parseYesNo(tags["motorhome"])
                )
            )
        }

        return result
    }

    internal fun parseNominatimJson(jsonString: String): List<GeocodingResult> {
        val arr = JSONArray(jsonString)
        val results = mutableListOf<GeocodingResult>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val lat = obj.optString("lat").toDoubleOrNull() ?: continue
            val lon = obj.optString("lon").toDoubleOrNull() ?: continue
            val displayName = obj.optString("display_name", "").trim()
            val name = obj.optString("name", "").trim()
                .ifBlank { displayName.substringBefore(",").trim() }
            if (name.isBlank()) continue

            val addr = obj.optJSONObject("address")
            val state = addr?.optString("state")?.takeIf { it.isNotBlank() }
            val country = addr?.optString("country")?.takeIf { it.isNotBlank() }
            val postcode = addr?.optString("postcode")?.takeIf { it.isNotBlank() }
            val subtitle = listOfNotNull(postcode, state, country)
                .distinct()
                .joinToString(" · ")
                .ifBlank { displayName.substringAfter(",", "").trim().take(60) }

            results.add(GeocodingResult(name = name, subtitle = subtitle, lat = lat, lon = lon))
        }
        return results
    }

    internal fun parsePhotonJson(jsonString: String): List<GeocodingResult> {
        val root = JSONObject(jsonString)
        val features = root.optJSONArray("features") ?: return emptyList()
        val results = mutableListOf<GeocodingResult>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val lon = coords.optDouble(0, Double.NaN)
            val lat = coords.optDouble(1, Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val props = f.optJSONObject("properties") ?: continue
            val name = props.optString("name", "").trim()
                .ifBlank { props.optString("city", "").trim() }
            if (name.isBlank()) continue
            val subtitle = listOfNotNull(
                props.optString("postcode").takeIf { it.isNotBlank() },
                props.optString("city").takeIf { it.isNotBlank() && it != name },
                props.optString("state").takeIf { it.isNotBlank() },
                props.optString("country").takeIf { it.isNotBlank() }
            ).distinct().joinToString(" · ")
            results.add(GeocodingResult(name = name, subtitle = subtitle, lat = lat, lon = lon))
        }
        return results
    }

    private fun parseYesNo(raw: String?): Boolean? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "yes", "designated", "only", "permissive" -> true
        "no" -> false
        else -> null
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
