package de.gpssightseeing.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoiClassifierAndGeoTest {

    @Test
    fun classifiesAllSixCategoriesCorrectly() {
        assertEquals(
            PoiCategory.HISTORIC_BRIDGE,
            PoiClassifier.classifyOsmTags(
                mapOf("man_made" to "bridge", "historic" to "bridge", "name" to "Obere Brücke")
            )
        )
        assertEquals(
            PoiCategory.HISTORIC_BRIDGE,
            PoiClassifier.classifyOsmTags(
                mapOf("man_made" to "bridge", "start_date" to "1455", "name" to "Untere Brücke")
            )
        )
        assertEquals(
            PoiCategory.MUSEUM,
            PoiClassifier.classifyOsmTags(mapOf("tourism" to "museum", "name" to "Stadtmuseum"))
        )
        assertEquals(
            PoiCategory.MUSEUM,
            PoiClassifier.classifyOsmTags(mapOf("tourism" to "gallery", "name" to "Kunsthalle"))
        )
        assertEquals(
            PoiCategory.CAFE,
            PoiClassifier.classifyOsmTags(mapOf("amenity" to "cafe", "name" to "Café Krumm"))
        )
        assertEquals(
            PoiCategory.RESTAURANT,
            PoiClassifier.classifyOsmTags(mapOf("amenity" to "restaurant", "name" to "Ratskeller"))
        )
        assertEquals(
            PoiCategory.HISTORIC_BUILDING,
            PoiClassifier.classifyOsmTags(mapOf("historic" to "castle", "name" to "Altenburg"))
        )
        assertEquals(
            PoiCategory.HISTORIC_BUILDING,
            PoiClassifier.classifyOsmTags(
                mapOf("amenity" to "place_of_worship", "wikipedia" to "de:Bamberger Dom", "name" to "Bamberger Dom")
            )
        )
        assertEquals(
            PoiCategory.SIGHT,
            PoiClassifier.classifyOsmTags(mapOf("tourism" to "viewpoint", "name" to "Rosengarten"))
        )
        assertEquals(
            PoiCategory.SIGHT,
            PoiClassifier.classifyOsmTags(mapOf("historic" to "monument", "name" to "Gabelmann"))
        )
    }

    @Test
    fun ignoresModernNonHistoricBridge() {
        assertNull(
            PoiClassifier.classifyOsmTags(
                mapOf("man_made" to "bridge", "name" to "Autobahnbrücke Nord")
            )
        )
        assertNull(
            PoiClassifier.classifyOsmTags(
                mapOf("bridge" to "yes", "start_date" to "2018", "name" to "Neue Südbrücke")
            )
        )
    }

    @Test
    fun filtersNoiseNamesAndCrypticCodes() {
        assertTrue(PoiClassifier.isNoiseName("Liste der Baudenkmäler"))
        assertTrue(PoiClassifier.isNoiseName("Bäckerei Müller GmbH"))
        assertTrue(PoiClassifier.isNoiseName("Haltestelle Zentrum"))
        assertTrue(PoiClassifier.isNoiseName("KR12"))
        assertTrue(PoiClassifier.isNoiseName("Stolperstein Max Mustermann"))
        assertTrue(PoiClassifier.isNoiseName("ab"))
        assertFalse(PoiClassifier.isNoiseName("Altes Rathaus"))
        assertFalse(PoiClassifier.isNoiseName("Café Zuckerhut"))
    }

    @Test
    fun extractsWikipediaUrlAndAddress() {
        val url = PoiClassifier.extractWikipediaUrl(mapOf("wikipedia" to "de:Altes Rathaus (Bamberg)"))
        assertEquals("https://de.wikipedia.org/wiki/Altes_Rathaus_%28Bamberg%29", url)

        val address = PoiClassifier.extractAddress(
            mapOf(
                "addr:street" to "Obere Brücke",
                "addr:housenumber" to "1",
                "addr:postcode" to "96047",
                "addr:city" to "Bamberg"
            )
        )
        assertEquals("Obere Brücke 1, 96047 Bamberg", address)
    }

    @Test
    fun computesDistanceFormattingAndGoogleMapsUrls() {
        val dist = GeoUtils.haversineMeters(49.8917, 10.8865, 49.8917, 10.8935)
        // ~0.007 deg lon at 49.9 deg lat is ~500 m
        assertTrue("Expected ~500 m, got $dist", dist in 470.0..530.0)

        assertEquals("320 m", GeoUtils.formatDistance(320.4))
        assertEquals("1,2 km", GeoUtils.formatDistance(1200.0))
        assertEquals(6, GeoUtils.estimateWalkingMinutes(470.0))

        val dirUrl = GeoUtils.googleMapsDirectionsUrl(49.8917, 10.8865)
        assertTrue(dirUrl.startsWith("https://www.google.com/maps/dir/?api=1&travelmode=walking&destination=49.891700,10.886500"))
    }

    @Test
    fun parsesOverpassAndWikipediaJsonAndDeduplicates() {
        val repo = OverpassRepository()
        val overpassJson = """
            {
              "elements": [
                {
                  "type": "node",
                  "id": 101,
                  "lat": 49.8918,
                  "lon": 10.8868,
                  "tags": {
                    "name": "Altes Rathaus",
                    "historic": "town_hall",
                    "addr:street": "Obere Brücke",
                    "addr:housenumber": "1"
                  }
                },
                {
                  "type": "way",
                  "id": 202,
                  "center": { "lat": 49.8919, "lon": 10.8870 },
                  "tags": {
                    "name": "Obere Brücke",
                    "man_made": "bridge",
                    "historic": "bridge",
                    "start_date": "1455"
                  }
                },
                {
                  "type": "node",
                  "id": 303,
                  "lat": 49.8920,
                  "lon": 10.8866,
                  "tags": {
                    "name": "KR12",
                    "historic": "monument"
                  }
                },
                {
                  "type": "node",
                  "id": 404,
                  "lat": 49.9100,
                  "lon": 10.9100,
                  "tags": {
                    "name": "Weit Weg Café",
                    "amenity": "cafe"
                  }
                }
              ]
            }
        """.trimIndent()

        val osmItems = repo.parseOverpassJson(overpassJson, 49.8917, 10.8865)
        assertEquals(3, osmItems.size) // KR12 filtered out

        val wikiJson = """
            {
              "query": {
                "geosearch": [
                  {
                    "pageid": 999,
                    "title": "Altes Rathaus (Bamberg)",
                    "lat": 49.8918,
                    "lon": 10.8868
                  },
                  {
                    "pageid": 1000,
                    "title": "Liste der Baudenkmäler in Bamberg",
                    "lat": 49.8919,
                    "lon": 10.8866
                  }
                ]
              }
            }
        """.trimIndent()

        val wikiItems = repo.parseWikipediaJson(wikiJson, 49.8917, 10.8865)
        assertEquals(1, wikiItems.size) // Liste filtered out

        val finalList = PoiClassifier.deduplicateAndSort(osmItems + wikiItems, 500)
        assertEquals(2, finalList.size) // "Weit Weg Café" outside 500 m, Rathaus merged

        val rathaus = finalList.firstOrNull { it.name.contains("Rathaus") }
        assertNotNull(rathaus)
        assertEquals(PoiCategory.HISTORIC_BUILDING, rathaus?.category)
        assertNotNull(rathaus?.wikipediaUrl)
    }

    @Test
    fun shortStraightLineDistanceUsesStraightLineInsteadOfSnappedWalkingDistance() {
        val item = PoiItem(
            id = "test_1",
            name = "Brunnen direkt vor mir",
            category = PoiCategory.SIGHT,
            lat = 49.8917,
            lon = 10.8865,
            straightLineMeters = 20.0,
            walkingDistanceMeters = 180.0,
            walkingMinutes = 3
        )
        assertEquals(20.0, item.effectiveDistanceMeters, 0.01)
        assertEquals(1, item.effectiveWalkingMinutes)
    }
}
