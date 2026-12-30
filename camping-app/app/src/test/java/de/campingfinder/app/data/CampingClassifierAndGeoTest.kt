package de.campingfinder.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CampingClassifierAndGeoTest {

    @Test
    fun classifiesCampingCategoriesCorrectly() {
        assertEquals(
            CampingCategory.CAMP_SITE,
            CampingClassifier.classifyOsmTags(mapOf("tourism" to "camp_site", "name" to "Camping am See"))
        )
        assertEquals(
            CampingCategory.CARAVAN_SITE,
            CampingClassifier.classifyOsmTags(mapOf("tourism" to "caravan_site", "name" to "Wohnmobilstellplatz Nord"))
        )
        assertEquals(
            CampingCategory.TENT_SITE,
            CampingClassifier.classifyOsmTags(
                mapOf("tourism" to "camp_site", "tents" to "yes", "caravans" to "no", "name" to "Waldcamping")
            )
        )
        assertEquals(
            CampingCategory.TENT_SITE,
            CampingClassifier.classifyOsmTags(
                mapOf("tourism" to "camp_site", "backcountry" to "yes", "name" to "Trekkingplatz Eifel")
            )
        )
        assertNull(
            CampingClassifier.classifyOsmTags(mapOf("tourism" to "hotel", "name" to "Stadthotel"))
        )
    }

    @Test
    fun parsesDirectCoordinatesFormats() {
        val dotComma = GeoUtils.parseCoordinatesInput("48.1351, 11.5820")
        assertNotNull(dotComma)
        assertEquals(48.1351, dotComma!!.lat, 0.0001)
        assertEquals(11.5820, dotComma.lon, 0.0001)
        assertTrue(dotComma.isManual)

        val dotSpace = GeoUtils.parseCoordinatesInput("52.5200 13.4050")
        assertNotNull(dotSpace)
        assertEquals(52.5200, dotSpace!!.lat, 0.0001)

        val germanComma = GeoUtils.parseCoordinatesInput("49,8917; 10,8865")
        assertNotNull(germanComma)
        assertEquals(49.8917, germanComma!!.lat, 0.0001)
        assertEquals(10.8865, germanComma.lon, 0.0001)

        assertNull(GeoUtils.parseCoordinatesInput("München"))
        assertNull(GeoUtils.parseCoordinatesInput("199.0, 10.0"))
    }

    @Test
    fun formatsDistancesDrivingTimeAndGoogleMapsDrivingUrl() {
        assertEquals("850 m", GeoUtils.formatDistance(850.0))
        assertEquals("14,3 km", GeoUtils.formatDistance(14_320.0))
        assertEquals("128 km", GeoUtils.formatDistance(128_400.0))
        assertEquals("45 min", GeoUtils.formatDuration(45))
        assertEquals("2 Std.", GeoUtils.formatDuration(120))
        assertEquals("1 Std. 45 min", GeoUtils.formatDuration(105))

        val dirUrl = GeoUtils.googleMapsDirectionsUrl(48.1351, 11.5820)
        assertEquals("https://www.google.com/maps/dir/?api=1&travelmode=driving&destination=48.135100,11.582000", dirUrl)
    }

    @Test
    fun parsesOverpassJsonExtractsAmenitiesAndRespectsRadius() {
        val repo = CampingRepository()
        val json = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 1,
                  "lat": 48.2000,
                  "lon": 11.6000,
                  "tags": {
                    "tourism": "camp_site",
                    "name": "Camping Ammersee",
                    "power_supply": "yes",
                    "dog": "leashed",
                    "internet_access": "wlan",
                    "fee": "yes",
                    "stars": "4",
                    "capacity": "120"
                  }
                },
                {
                  "type": "way",
                  "id": 2,
                  "center": { "lat": 48.2002, "lon": 11.6002 },
                  "tags": {
                    "tourism": "camp_site",
                    "name": "Camping Ammersee",
                    "website": "https://example.de",
                    "sanitary_dump_station": "yes"
                  }
                },
                {
                  "type": "node",
                  "id": 3,
                  "lat": 49.5000,
                  "lon": 11.6000,
                  "tags": {
                    "tourism": "caravan_site",
                    "name": "Weit Weg Platz"
                  }
                }
              ]
            }
        """.trimIndent()

        val raw = repo.parseOverpassJson(json, 48.1351, 11.5820)
        assertEquals(3, raw.size)

        val filtered60 = CampingClassifier.deduplicateAndSort(raw, 60)
        assertEquals(1, filtered60.size) // merged duplicate + excluded 152 km away item

        val merged = filtered60.first()
        assertEquals("Camping Ammersee", merged.name)
        assertTrue(merged.hasPower)
        assertTrue(merged.dogsAllowed)
        assertTrue(merged.hasWifi)
        assertTrue(merged.hasDumpStation)
        assertEquals("https://example.de", merged.website)
        assertEquals("4", merged.stars)
        assertEquals("Gebührenpflichtig", merged.feeInfo)

        val filtered180 = CampingClassifier.deduplicateAndSort(raw, 180)
        assertEquals(2, filtered180.size)
        assertFalse(filtered180[0].straightLineMeters > filtered180[1].straightLineMeters)
    }

    @Test
    fun parsesNominatimAndPhotonGeocodingJson() {
        val repo = CampingRepository()
        val nominatimJson = """
            [
              {
                "lat": "48.1371079",
                "lon": "11.5753822",
                "name": "München",
                "display_name": "München, Bayern, Deutschland",
                "address": { "state": "Bayern", "country": "Deutschland" }
              }
            ]
        """.trimIndent()
        val nomRes = repo.parseNominatimJson(nominatimJson)
        assertEquals(1, nomRes.size)
        assertEquals("München", nomRes[0].name)
        assertEquals("Bayern · Deutschland", nomRes[0].subtitle)

        val photonJson = """
            {
              "features": [
                {
                  "geometry": { "coordinates": [10.8865, 49.8917] },
                  "properties": {
                    "name": "Bamberg",
                    "state": "Bayern",
                    "country": "Deutschland"
                  }
                }
              ]
            }
        """.trimIndent()
        val photRes = repo.parsePhotonJson(photonJson)
        assertEquals(1, photRes.size)
        assertEquals("Bamberg", photRes[0].name)
        assertEquals(49.8917, photRes[0].lat, 0.0001)
    }
}
