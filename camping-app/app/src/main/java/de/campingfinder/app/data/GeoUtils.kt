package de.campingfinder.app.data

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object GeoUtils {
    private const val EARTH_RADIUS_METERS = 6371000.0
    private const val ROAD_FACTOR = 1.25
    private const val AVG_DRIVE_KMH = 70.0

    // Matches "48.1351, 11.5820" or "48.1351 11.5820" or "-33.8688, 151.2093"
    private val DOT_COORDS_REGEX = Regex("^\\s*(-?\\d{1,2}\\.\\d+)\\s*[,;\\s]\\s*(-?\\d{1,3}\\.\\d+)\\s*$")
    // Matches German decimal commas separated by semicolon or whitespace: "48,1351; 11,5820"
    private val COMMA_COORDS_REGEX = Regex("^\\s*(-?\\d{1,2},\\d+)\\s*[;\\s]+\\s*(-?\\d{1,3},\\d+)\\s*$")

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)

        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(rLat1) * cos(rLat2) * sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_METERS * c
    }

    fun estimateDrivingMinutes(straightLineMeters: Double): Int {
        if (straightLineMeters <= 500.0) return 1
        val roadKm = (straightLineMeters / 1000.0) * ROAD_FACTOR
        val minutes = (roadKm / AVG_DRIVE_KMH) * 60.0
        return max(1, minutes.roundToInt())
    }

    fun formatDistance(meters: Double): String {
        return when {
            meters < 1000.0 -> "${meters.roundToInt()} m"
            meters < 100_000.0 -> String.format(Locale.GERMANY, "%.1f km", meters / 1000.0)
            else -> "${(meters / 1000.0).roundToInt()} km"
        }
    }

    fun formatDuration(minutes: Int): String {
        return if (minutes < 60) {
            "$minutes min"
        } else {
            val h = minutes / 60
            val m = minutes % 60
            if (m == 0) "$h Std." else "$h Std. $m min"
        }
    }

    fun formatDistanceAndDrive(item: CampingItem): String {
        val dist = formatDistance(item.straightLineMeters)
        val drive = formatDuration(item.estimatedDriveMinutes)
        return "$dist Luftlinie · ca. $drive Fahrt"
    }

    fun parseCoordinatesInput(raw: String): SearchLocation? {
        val trimmed = raw.trim()
        val matchDot = DOT_COORDS_REGEX.matchEntire(trimmed)
        if (matchDot != null) {
            val lat = matchDot.groupValues[1].toDoubleOrNull() ?: return null
            val lon = matchDot.groupValues[2].toDoubleOrNull() ?: return null
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                val label = String.format(Locale.US, "%.4f, %.4f", lat, lon)
                return SearchLocation(lat = lat, lon = lon, label = label, isManual = true)
            }
        }
        val matchComma = COMMA_COORDS_REGEX.matchEntire(trimmed)
        if (matchComma != null) {
            val lat = matchComma.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
            val lon = matchComma.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                val label = String.format(Locale.US, "%.4f, %.4f", lat, lon)
                return SearchLocation(lat = lat, lon = lon, label = label, isManual = true)
            }
        }
        return null
    }

    fun googleMapsDirectionsUrl(lat: Double, lon: Double): String {
        val dest = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        return "https://www.google.com/maps/dir/?api=1&travelmode=driving&destination=$dest"
    }

    fun googleMapsPlaceUrl(lat: Double, lon: Double): String {
        val query = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        return "https://www.google.com/maps/search/?api=1&query=$query"
    }

    fun googleMapsGeoUri(lat: Double, lon: Double, label: String): String {
        val coords = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        val encodedLabel = URLEncoder.encode(label, StandardCharsets.UTF_8.name())
        return "geo:$coords?q=$coords($encodedLabel)"
    }

    fun googleMapsNearbyCampingUrl(lat: Double, lon: Double): String {
        val coords = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        return "https://www.google.com/maps/search/?api=1&query=Campingplatz&center=$coords"
    }

    fun normalizeName(raw: String): String {
        return raw.lowercase(Locale.GERMANY)
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
            .replace(Regex("[^a-z0-9]"), "")
    }
}
