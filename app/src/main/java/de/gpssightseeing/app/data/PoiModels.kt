package de.gpssightseeing.app.data

import android.graphics.Color

enum class PoiCategory(
    val displayName: String,
    val singularName: String,
    val colorHex: String,
    val colorInt: Int,
    val glyph: String,
    val sortPriority: Int
) {
    HISTORIC_BRIDGE(
        displayName = "Historische Brücken",
        singularName = "Historische Brücke",
        colorHex = "#00695C",
        colorInt = Color.parseColor("#00695C"),
        glyph = "B",
        sortPriority = 1
    ),
    MUSEUM(
        displayName = "Museen",
        singularName = "Museum",
        colorHex = "#6A1B9A",
        colorInt = Color.parseColor("#6A1B9A"),
        glyph = "M",
        sortPriority = 2
    ),
    HISTORIC_BUILDING(
        displayName = "Historische Gebäude",
        singularName = "Historisches Gebäude",
        colorHex = "#283593",
        colorInt = Color.parseColor("#283593"),
        glyph = "H",
        sortPriority = 3
    ),
    SIGHT(
        displayName = "Sehenswürdigkeiten",
        singularName = "Sehenswürdigkeit",
        colorHex = "#E65100",
        colorInt = Color.parseColor("#E65100"),
        glyph = "S",
        sortPriority = 4
    ),
    CAFE(
        displayName = "Cafés",
        singularName = "Café",
        colorHex = "#6D4C41",
        colorInt = Color.parseColor("#6D4C41"),
        glyph = "C",
        sortPriority = 5
    ),
    RESTAURANT(
        displayName = "Restaurants",
        singularName = "Restaurant",
        colorHex = "#C62828",
        colorInt = Color.parseColor("#C62828"),
        glyph = "R",
        sortPriority = 6
    )
}

enum class PoiSource {
    OPENSTREETMAP,
    WIKIPEDIA
}

data class GeoPointData(
    val lat: Double,
    val lon: Double,
    val accuracyMeters: Float? = null,
    val isDemo: Boolean = false,
    val label: String? = null
)

data class PoiItem(
    val id: String,
    val name: String,
    val category: PoiCategory,
    val lat: Double,
    val lon: Double,
    val straightLineMeters: Double,
    val walkingDistanceMeters: Double? = null,
    val walkingMinutes: Int? = null,
    val address: String? = null,
    val description: String? = null,
    val openingHours: String? = null,
    val website: String? = null,
    val wikipediaUrl: String? = null,
    val phone: String? = null,
    val cuisine: String? = null,
    val startDate: String? = null,
    val heritageInfo: String? = null,
    val source: PoiSource = PoiSource.OPENSTREETMAP
) {
    /** Effective distance used for sorting and display. */
    val effectiveDistanceMeters: Double
        get() = if (straightLineMeters < 40.0) {
            straightLineMeters
        } else {
            walkingDistanceMeters ?: (straightLineMeters * 1.2)
        }

    /** Estimated walking minutes (~4.7 km/h). */
    val effectiveWalkingMinutes: Int
        get() = if (straightLineMeters < 40.0) {
            1
        } else {
            walkingMinutes ?: GeoUtils.estimateWalkingMinutes(effectiveDistanceMeters)
        }
}
