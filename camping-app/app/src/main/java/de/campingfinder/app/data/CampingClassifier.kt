package de.campingfinder.app.data

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

object CampingClassifier {

    private val TENT_KEYWORDS = listOf(
        "zeltplatz", "zeltwiese", "naturcamping", "naturzeltplatz",
        "trekking", "biwak", "jugendzeltplatz", "waldcamping", "boofen"
    )

    fun classifyOsmTags(tags: Map<String, String>): CampingCategory? {
        val tourism = tags["tourism"]?.lowercase(Locale.ROOT)
        if (tourism == "caravan_site") {
            return CampingCategory.CARAVAN_SITE
        }
        if (tourism != "camp_site") {
            return null
        }

        val campSiteType = tags["camp_site"]?.lowercase(Locale.ROOT)
        val backcountry = tags["backcountry"]?.lowercase(Locale.ROOT)
        val tents = tags["tents"]?.lowercase(Locale.ROOT)
        val caravans = tags["caravans"]?.lowercase(Locale.ROOT)
        val motorhomes = tags["motorhome"]?.lowercase(Locale.ROOT)
        val name = tags["name"]?.lowercase(Locale.GERMANY).orEmpty()

        val isTentOnly = (tents == "yes" && (caravans == "no" || motorhomes == "no")) ||
            backcountry == "yes" ||
            campSiteType == "basic" ||
            TENT_KEYWORDS.any { name.contains(it) }

        return if (isTentOnly) CampingCategory.TENT_SITE else CampingCategory.CAMP_SITE
    }

    fun isPositiveTag(value: String?): Boolean {
        val v = value?.trim()?.lowercase(Locale.ROOT) ?: return false
        return v.isNotEmpty() && v != "no" && v != "none" && v != "false" && v != "0"
    }

    fun extractDisplayName(tags: Map<String, String>, category: CampingCategory): String? {
        val explicit = tags["name:de"]?.takeIf { it.isNotBlank() }
            ?: tags["name"]?.takeIf { it.isNotBlank() }
            ?: tags["official_name"]?.takeIf { it.isNotBlank() }
            ?: tags["operator"]?.takeIf { it.isNotBlank() }?.let { "${category.singularName} ($it)" }

        if (!explicit.isNullOrBlank() && explicit.trim().length >= 3) {
            return explicit.trim()
        }

        // Fallback only if meaningful contact/address info exists
        val city = tags["addr:city"]?.takeIf { it.isNotBlank() }
        val hasUsefulMeta = !tags["website"].isNullOrBlank() ||
            !tags["phone"].isNullOrBlank() ||
            !tags["capacity"].isNullOrBlank() ||
            !tags["addr:street"].isNullOrBlank()
        return if (city != null && hasUsefulMeta) {
            "${category.singularName} $city"
        } else {
            null
        }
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

    fun extractFeeInfo(tags: Map<String, String>): String? {
        val fee = tags["fee"]?.trim()?.lowercase(Locale.ROOT)
        val charge = tags["charge"]?.trim()
        return when {
            !charge.isNullOrBlank() -> charge
            fee == "no" -> "Kostenlos"
            fee == "yes" -> "Gebührenpflichtig"
            else -> null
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

    fun metadataScore(item: CampingItem): Int {
        var score = 0
        if (!item.website.isNullOrBlank()) score += 3
        if (!item.phone.isNullOrBlank()) score += 2
        if (!item.address.isNullOrBlank()) score += 2
        if (!item.openingHours.isNullOrBlank()) score += 2
        if (!item.capacity.isNullOrBlank()) score += 2
        if (!item.stars.isNullOrBlank()) score += 2
        if (!item.wikipediaUrl.isNullOrBlank()) score += 2
        if (item.hasPower) score += 1
        if (item.dogsAllowed) score += 1
        if (item.hasWifi) score += 1
        if (item.hasDumpStation) score += 1
        return score
    }

    fun deduplicateAndSort(items: List<CampingItem>, maxRadiusKm: Int): List<CampingItem> {
        val maxMeters = maxRadiusKm * 1000.0 + 250.0
        val withinRadius = items.filter { it.straightLineMeters <= maxMeters }
        val kept = mutableListOf<CampingItem>()

        for (candidate in withinRadius.sortedByDescending { metadataScore(it) }) {
            val candNorm = GeoUtils.normalizeName(candidate.name)
            val dupIndex = kept.indexOfFirst { existing ->
                val dist = GeoUtils.haversineMeters(existing.lat, existing.lon, candidate.lat, candidate.lon)
                if (dist > 150.0) return@indexOfFirst false
                val existingNorm = GeoUtils.normalizeName(existing.name)
                existingNorm == candNorm ||
                    (dist <= 60.0 && existing.category == candidate.category)
            }

            if (dupIndex >= 0) {
                val existing = kept[dupIndex]
                kept[dupIndex] = existing.copy(
                    address = existing.address ?: candidate.address,
                    description = existing.description ?: candidate.description,
                    openingHours = existing.openingHours ?: candidate.openingHours,
                    website = existing.website ?: candidate.website,
                    wikipediaUrl = existing.wikipediaUrl ?: candidate.wikipediaUrl,
                    phone = existing.phone ?: candidate.phone,
                    email = existing.email ?: candidate.email,
                    capacity = existing.capacity ?: candidate.capacity,
                    stars = existing.stars ?: candidate.stars,
                    feeInfo = existing.feeInfo ?: candidate.feeInfo,
                    hasPower = existing.hasPower || candidate.hasPower,
                    dogsAllowed = existing.dogsAllowed || candidate.dogsAllowed,
                    hasWifi = existing.hasWifi || candidate.hasWifi,
                    hasDumpStation = existing.hasDumpStation || candidate.hasDumpStation,
                    tentsAllowed = existing.tentsAllowed ?: candidate.tentsAllowed,
                    caravansAllowed = existing.caravansAllowed ?: candidate.caravansAllowed
                )
            } else {
                kept.add(candidate)
            }
        }

        return kept.sortedWith(
            compareBy<CampingItem> { it.straightLineMeters }
                .thenBy { it.category.sortPriority }
                .thenBy { it.name.lowercase(Locale.GERMANY) }
        )
    }
}
