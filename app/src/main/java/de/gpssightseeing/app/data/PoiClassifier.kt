package de.gpssightseeing.app.data

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

object PoiClassifier {

    private val CRYPTIC_CODE_REGEX = Regex("^[A-Z]{1,4}[-_ ]?\\d{1,5}[A-Z]?$")
    private val YEAR_REGEX = Regex("(\\d{3,4})")

    private val NOISE_SUBSTRINGS = listOf(
        "gmbh", "e.v.", "e. v.", "ag ", "kg ", "ohg", "ug ",
        "haltestelle", "u-bahnhof", "s-bahnhof", "busbahnhof",
        "bahnhofstraße", "sparkasse", "volksbank", "apotheke",
        "parkhaus", "tiefgarage", "tankstelle", "supermarkt",
        "discouter", "rewe", "aldi", "lidl", "edeka", "penny",
        "kindergarten", "kita ", "grundschule", "gymnasium",
        "realschule", "krankenhaus", "klinikum"
    )

    private val BRIDGE_KEYWORDS = listOf(
        "brücke", "bruecke", "bridge", "steg", "viadukt", "aquädukt", "aquadukt"
    )

    private val MUSEUM_KEYWORDS = listOf(
        "museum", "galerie", "gallery", "sammlung", "ausstellung"
    )

    private val HISTORIC_BUILDING_KEYWORDS = listOf(
        "schloss", "burg", "palais", "palast", "rathaus", "dom ", "münster",
        "kirche", "kapelle", "kloster", "abtei", "residenz", "villa ",
        "gutshof", "fachwerkhaus", "stadttor", "torgebäude", "ruine",
        "festung", "zitadelle", "bastion", "speicher", "zeughaus",
        "basilika", "kathedrale", "synagoge", "stiftskirche"
    )

    fun isNoiseName(rawName: String?): Boolean {
        val name = rawName?.trim() ?: return true
        if (name.length < 3) return true
        val lower = name.lowercase(Locale.GERMANY)
        if (lower.startsWith("liste ")) return true
        if (lower.startsWith("stolperstein")) return true
        if (lower == "unbekannt" || lower == "unnamed" || lower == "denkmal") return true
        if (CRYPTIC_CODE_REGEX.matches(name)) return true
        if (NOISE_SUBSTRINGS.any { lower.contains(it) }) return true
        return false
    }

    fun isNoiseWikipediaTitle(title: String?): Boolean {
        val clean = title?.trim() ?: return true
        if (isNoiseName(clean)) return true
        val lower = clean.lowercase(Locale.GERMANY)
        val extraNoise = listOf(
            "hotel ", "pension ", "gasthof ", "bahnhof ", "friedhof ",
            "schule ", "verein", "verband", "straßenbahn", "buslinie",
            "bundesstraße", "autobahn", "wahlkreis", "landtag", "ministerium"
        )
        return extraNoise.any { lower.contains(it) }
    }

    fun parseYear(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val match = YEAR_REGEX.find(raw) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        return if (year in 500..2030) year else null
    }

    fun classifyOsmTags(tags: Map<String, String>): PoiCategory? {
        val tourism = tags["tourism"]?.lowercase(Locale.ROOT)
        val amenity = tags["amenity"]?.lowercase(Locale.ROOT)
        val historic = tags["historic"]?.lowercase(Locale.ROOT)
        val heritage = tags["heritage"]?.lowercase(Locale.ROOT)
        val manMade = tags["man_made"]?.lowercase(Locale.ROOT)
        val bridge = tags["bridge"]?.lowercase(Locale.ROOT)
        val building = tags["building"]?.lowercase(Locale.ROOT)
        val name = tags["name"]?.lowercase(Locale.GERMANY).orEmpty()
        val hasWiki = !tags["wikipedia"].isNullOrBlank() || !tags["wikidata"].isNullOrBlank()
        val startYear = parseYear(tags["start_date"])

        // 1. Historic bridges first (highest specificity)
        val isBridgeElement = manMade == "bridge" || !bridge.isNullOrBlank() || historic == "bridge"
        if (isBridgeElement) {
            val isHistoricBridge = historic != null ||
                heritage != null ||
                (startYear != null && startYear <= 1975) ||
                (hasWiki && BRIDGE_KEYWORDS.any { name.contains(it) }) ||
                (name.contains("alte ") && BRIDGE_KEYWORDS.any { name.contains(it) }) ||
                (name.contains("historische") && BRIDGE_KEYWORDS.any { name.contains(it) })
            if (isHistoricBridge) return PoiCategory.HISTORIC_BRIDGE
        }

        // 2. Museums & galleries
        if (tourism == "museum" || tourism == "gallery") {
            return PoiCategory.MUSEUM
        }

        // 3. Cafés
        if (amenity == "cafe") {
            return PoiCategory.CAFE
        }

        // 4. Restaurants
        if (amenity == "restaurant") {
            return PoiCategory.RESTAURANT
        }

        // 5. Historic buildings & heritage architecture
        val historicBuildingValues = setOf(
            "building", "castle", "palace", "manor", "ruins", "fort",
            "citywalls", "church", "cathedral", "chapel", "monastery",
            "abbey", "house", "farm", "barn", "mill", "warehouse",
            "town_hall", "city_gate", "tower", "gate", "hospital",
            "barracks", "school", "university"
        )
        val notableBuildingValues = setOf(
            "castle", "cathedral", "church", "chapel", "palace", "monastery", "abbey"
        )
        if (historic in historicBuildingValues) {
            return PoiCategory.HISTORIC_BUILDING
        }
        if (building in notableBuildingValues && (historic != null || heritage != null || hasWiki || (startYear != null && startYear <= 1965))) {
            return PoiCategory.HISTORIC_BUILDING
        }
        if (amenity == "place_of_worship" && (historic != null || heritage != null || hasWiki || (startYear != null && startYear <= 1965))) {
            return PoiCategory.HISTORIC_BUILDING
        }
        if (!heritage.isNullOrBlank() && historic !in setOf("monument", "memorial", "statue", "wayside_shrine", "wayside_cross", "boundary_stone", "fountain")) {
            return PoiCategory.HISTORIC_BUILDING
        }
        if (startYear != null && startYear <= 1945 && !building.isNullOrBlank() && building != "no" && !name.isNullOrBlank()) {
            return PoiCategory.HISTORIC_BUILDING
        }

        // 6. General sights & landmarks
        val sightTourismValues = setOf("attraction", "viewpoint", "artwork", "monument")
        val sightHistoricValues = setOf(
            "monument", "memorial", "statue", "fountain", "wayside_shrine",
            "wayside_cross", "boundary_stone", "archaeological_site", "pillory"
        )
        if (tourism in sightTourismValues || historic in sightHistoricValues) {
            return PoiCategory.SIGHT
        }
        if (amenity == "fountain" && !name.isNullOrBlank()) {
            return PoiCategory.SIGHT
        }

        return null
    }

    fun classifyWikipediaTitle(title: String): PoiCategory? {
        if (isNoiseWikipediaTitle(title)) return null
        val lower = title.lowercase(Locale.GERMANY)
        return when {
            BRIDGE_KEYWORDS.any { lower.contains(it) } -> PoiCategory.HISTORIC_BRIDGE
            MUSEUM_KEYWORDS.any { lower.contains(it) } -> PoiCategory.MUSEUM
            HISTORIC_BUILDING_KEYWORDS.any { lower.contains(it) } -> PoiCategory.HISTORIC_BUILDING
            lower.contains("café") || lower.contains("kaffeehaus") -> PoiCategory.CAFE
            lower.contains("restaurant") || lower.contains("brauerei") || lower.contains("wirtshaus") -> PoiCategory.RESTAURANT
            else -> PoiCategory.SIGHT
        }
    }

    fun extractWikipediaUrl(tags: Map<String, String>): String? {
        val raw = tags["wikipedia"]?.trim() ?: return null
        if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
        val colonIdx = raw.indexOf(':')
        val (lang, title) = if (colonIdx in 2..3) {
            raw.substring(0, colonIdx).lowercase(Locale.ROOT) to raw.substring(colonIdx + 1)
        } else {
            "de" to raw
        }
        if (title.isBlank()) return null
        val encoded = URLEncoder.encode(title.replace(' ', '_'), StandardCharsets.UTF_8.name())
        return "https://$lang.wikipedia.org/wiki/$encoded"
    }

    fun extractAddress(tags: Map<String, String>): String? {
        val street = tags["addr:street"]?.trim()
        val houseNumber = tags["addr:housenumber"]?.trim()
        val postcode = tags["addr:postcode"]?.trim()
        val city = tags["addr:city"]?.trim()

        val line1 = listOfNotNull(street, houseNumber).joinToString(" ").trim()
        val line2 = listOfNotNull(postcode, city).joinToString(" ").trim()
        return listOf(line1, line2).filter { it.isNotBlank() }.joinToString(", ").ifBlank { null }
    }

    fun extractDescription(tags: Map<String, String>): String? {
        return tags["description:de"]
            ?: tags["description"]
            ?: tags["inscription"]
            ?: tags["heritage:operator"]
    }

    fun metadataScore(item: PoiItem): Int {
        var score = 0
        if (!item.wikipediaUrl.isNullOrBlank()) score += 4
        if (!item.description.isNullOrBlank()) score += 2
        if (!item.address.isNullOrBlank()) score += 2
        if (!item.openingHours.isNullOrBlank()) score += 2
        if (!item.website.isNullOrBlank()) score += 1
        if (!item.phone.isNullOrBlank()) score += 1
        if (!item.startDate.isNullOrBlank()) score += 2
        if (!item.heritageInfo.isNullOrBlank()) score += 2
        if (item.source == PoiSource.OPENSTREETMAP) score += 2
        return score
    }

    fun deduplicateAndSort(
        items: List<PoiItem>,
        maxRadiusMeters: Int
    ): List<PoiItem> {
        val withinRadius = items.filter { it.straightLineMeters <= maxRadiusMeters + 15.0 }
        val kept = mutableListOf<PoiItem>()

        for (candidate in withinRadius.sortedByDescending { metadataScore(it) }) {
            val candNorm = GeoUtils.normalizeName(candidate.name)
            val duplicateIndex = kept.indexOfFirst { existing ->
                val dist = GeoUtils.haversineMeters(existing.lat, existing.lon, candidate.lat, candidate.lon)
                if (dist > 45.0) return@indexOfFirst false
                val existingNorm = GeoUtils.normalizeName(existing.name)
                existingNorm == candNorm ||
                    (dist <= 25.0 && (existingNorm.contains(candNorm) || candNorm.contains(existingNorm)) && candNorm.length >= 5)
            }

            if (duplicateIndex >= 0) {
                val existing = kept[duplicateIndex]
                // Merge useful fields from candidate into existing richer item
                kept[duplicateIndex] = existing.copy(
                    wikipediaUrl = existing.wikipediaUrl ?: candidate.wikipediaUrl,
                    description = existing.description ?: candidate.description,
                    address = existing.address ?: candidate.address,
                    openingHours = existing.openingHours ?: candidate.openingHours,
                    website = existing.website ?: candidate.website,
                    phone = existing.phone ?: candidate.phone,
                    cuisine = existing.cuisine ?: candidate.cuisine,
                    startDate = existing.startDate ?: candidate.startDate,
                    heritageInfo = existing.heritageInfo ?: candidate.heritageInfo,
                    category = if (existing.category == PoiCategory.SIGHT && candidate.category != PoiCategory.SIGHT) {
                        candidate.category
                    } else {
                        existing.category
                    }
                )
            } else {
                kept.add(candidate)
            }
        }

        return kept.sortedWith(
            compareBy<PoiItem> { it.effectiveDistanceMeters }
                .thenBy { it.category.sortPriority }
                .thenBy { it.name.lowercase(Locale.GERMANY) }
        )
    }
}
