package de.gpssightseeing.app.data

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
    private const val WALKING_SPEED_METERS_PER_MIN = 4700.0 / 60.0 // ~4.7 km/h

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

    fun estimateWalkingMinutes(distanceMeters: Double): Int {
        if (distanceMeters <= 0.0) return 1
        return max(1, (distanceMeters / WALKING_SPEED_METERS_PER_MIN).roundToInt())
    }

    fun formatDistance(meters: Double): String {
        return if (meters < 1000.0) {
            "${meters.roundToInt()} m"
        } else {
            val km = meters / 1000.0
            String.format(Locale.GERMANY, "%.1f km", km)
        }
    }

    fun formatWalkingSummary(item: PoiItem): String {
        val distStr = formatDistance(item.effectiveDistanceMeters)
        val mins = item.effectiveWalkingMinutes
        val exactTag = if (item.walkingDistanceMeters != null && item.straightLineMeters >= 40.0) "" else " ca."
        return "$distStr ·$exactTag $mins min zu Fuß"
    }

    fun googleMapsDirectionsUrl(lat: Double, lon: Double): String {
        val dest = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        return "https://www.google.com/maps/dir/?api=1&travelmode=walking&destination=$dest"
    }

    fun googleMapsPlaceUrl(lat: Double, lon: Double, label: String): String {
        val query = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        return "https://www.google.com/maps/search/?api=1&query=$query"
    }

    fun googleMapsGeoUri(lat: Double, lon: Double, label: String): String {
        val coords = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        val encodedLabel = URLEncoder.encode(label, StandardCharsets.UTF_8.name())
        return "geo:$coords?q=$coords($encodedLabel)"
    }

    fun googleMapsNearbyUrl(lat: Double, lon: Double): String {
        val coords = String.format(Locale.US, "%.6f,%.6f", lat, lon)
        return "https://www.google.com/maps/search/?api=1&query=Sehensw%C3%BCrdigkeiten&center=$coords"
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
