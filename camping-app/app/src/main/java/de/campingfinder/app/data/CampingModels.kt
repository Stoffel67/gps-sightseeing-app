package de.campingfinder.app.data

import android.graphics.Color

enum class CampingCategory(
    val displayName: String,
    val singularName: String,
    val colorHex: String,
    val colorInt: Int,
    val glyph: String,
    val sortPriority: Int
) {
    CAMP_SITE(
        displayName = "Campingplätze",
        singularName = "Campingplatz",
        colorHex = "#2E7D32",
        colorInt = Color.parseColor("#2E7D32"),
        glyph = "C",
        sortPriority = 1
    ),
    CARAVAN_SITE(
        displayName = "Wohnmobil-Stellplätze",
        singularName = "Wohnmobil-Stellplatz",
        colorHex = "#1565C0",
        colorInt = Color.parseColor("#1565C0"),
        glyph = "W",
        sortPriority = 2
    ),
    TENT_SITE(
        displayName = "Zelt- & Naturplätze",
        singularName = "Zelt- / Naturplatz",
        colorHex = "#00695C",
        colorInt = Color.parseColor("#00695C"),
        glyph = "Z",
        sortPriority = 3
    )
}

enum class AmenityFilter(
    val displayName: String
) {
    POWER("Strom"),
    DOGS("Hunde"),
    WIFI("WLAN"),
    DUMP_STATION("Entsorgung")
}

data class SearchLocation(
    val lat: Double,
    val lon: Double,
    val label: String,
    val isManual: Boolean,
    val accuracyMeters: Float? = null
)

data class GeocodingResult(
    val name: String,
    val subtitle: String,
    val lat: Double,
    val lon: Double
) {
    val displayLabel: String
        get() = if (subtitle.isNotBlank()) "$name, $subtitle" else name
}

data class CampingItem(
    val id: String,
    val name: String,
    val category: CampingCategory,
    val lat: Double,
    val lon: Double,
    val straightLineMeters: Double,
    val address: String? = null,
    val description: String? = null,
    val openingHours: String? = null,
    val website: String? = null,
    val wikipediaUrl: String? = null,
    val phone: String? = null,
    val email: String? = null,
    val capacity: String? = null,
    val stars: String? = null,
    val feeInfo: String? = null,
    val hasPower: Boolean = false,
    val dogsAllowed: Boolean = false,
    val hasWifi: Boolean = false,
    val hasDumpStation: Boolean = false,
    val tentsAllowed: Boolean? = null,
    val caravansAllowed: Boolean? = null
) {
    val distanceKm: Double
        get() = straightLineMeters / 1000.0

    val estimatedDriveMinutes: Int
        get() = GeoUtils.estimateDrivingMinutes(straightLineMeters)

    fun matchesAmenity(filter: AmenityFilter): Boolean = when (filter) {
        AmenityFilter.POWER -> hasPower
        AmenityFilter.DOGS -> dogsAllowed
        AmenityFilter.WIFI -> hasWifi
        AmenityFilter.DUMP_STATION -> hasDumpStation
    }

    fun amenityBadges(): List<String> = buildList {
        if (hasPower) add("Strom")
        if (dogsAllowed) add("Hunde")
        if (hasWifi) add("WLAN")
        if (hasDumpStation) add("Entsorgung")
    }
}
