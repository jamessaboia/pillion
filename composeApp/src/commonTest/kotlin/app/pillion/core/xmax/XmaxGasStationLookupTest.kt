package app.pillion.core.xmax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XmaxGasStationLookupTest {

    @Test
    fun buildOverpassQueryValidatesCoordinatesAndClampsParameters() {
        val query = XmaxGasStationLookup.buildOverpassQuery(
            latitude = -3.11902,
            longitude = -60.02173,
            radiusMeters = 5_000,
        )
        assertNotNull(query)
        assertTrue(query.contains("amenity\"=\"fuel\""))
        assertTrue(query.contains("around:5000,-3.11902,-60.02173"))
        assertTrue(query.contains("out center tags"))

        assertNull(XmaxGasStationLookup.buildOverpassQuery(latitude = 95.0, longitude = 0.0))
        assertNull(XmaxGasStationLookup.buildOverpassQuery(latitude = Double.NaN, longitude = 0.0))
    }

    @Test
    fun parseOverpassResponseSortsNearestFirstDeduplicatesAndAppliesFallbacks() {
        val sampleJson = """
            {
              "version": 0.6,
              "elements": [
                {
                  "type": "node",
                  "id": 101,
                  "lat": -3.1000,
                  "lon": -60.0217,
                  "tags": { "amenity": "fuel", "name": "Posto Atem", "brand": "Atem" }
                },
                {
                  "type": "way",
                  "id": 202,
                  "center": { "lat": -3.1140, "lon": -60.0217 },
                  "tags": { "amenity": "fuel", "name": "Posto S\u00e3o Jos\u00e9", "brand": "Ipiranga" }
                },
                {
                  "type": "node",
                  "id": 203,
                  "lat": -3.11405,
                  "lon": -60.02172,
                  "tags": { "amenity": "fuel", "brand": "Ipiranga" }
                },
                {
                  "type": "node",
                  "id": 304,
                  "lat": -3.1180,
                  "lon": -60.0217,
                  "tags": { "amenity": "fuel" }
                }
              ]
            }
        """.trimIndent()

        val stations = XmaxGasStationLookup.parseOverpassResponse(
            json = sampleJson,
            originLat = -3.1190,
            originLon = -60.0217,
            fallbackName = "Posto de combustível",
        )

        // Expect 3 deduplicated stations (202 & 203 are ~6 m apart -> merged)
        assertEquals(3, stations.size)
        // Nearest is unnamed node 304 (~111 m north) -> uses fallbackName
        assertEquals("Posto de combustível", stations[0].name)
        assertTrue(stations[0].distanceKm < 0.2)
        // Second is way 202 (~556 m north) with decoded Unicode name
        assertEquals("Posto São José", stations[1].name)
        assertEquals("Ipiranga", stations[1].brand)
        assertTrue(stations[1].distanceKm in 0.4..0.7)
        // Third is Posto Atem (~2.1 km north)
        assertEquals("Posto Atem", stations[2].name)
        assertTrue(stations[2].distanceKm > stations[1].distanceKm)
    }

    @Test
    fun parseOverpassResponseHandlesMalformedOrEmptyJsonSafely() {
        assertTrue(XmaxGasStationLookup.parseOverpassResponse("", 0.0, 0.0, "Gas").isEmpty())
        assertTrue(XmaxGasStationLookup.parseOverpassResponse("{}", 0.0, 0.0, "Gas").isEmpty())
        assertTrue(XmaxGasStationLookup.parseOverpassResponse("{\"elements\": [", 0.0, 0.0, "Gas").isEmpty())
    }

    @Test
    fun formatDistanceAndNavigationDeepLinks() {
        assertEquals("450 m", XmaxGasStationLookup.formatDistance(0.45, useCommaDecimal = true))
        assertEquals("1,8 km", XmaxGasStationLookup.formatDistance(1.82, useCommaDecimal = true))
        assertEquals("1.8 km", XmaxGasStationLookup.formatDistance(1.82, useCommaDecimal = false))
        assertEquals("14 km", XmaxGasStationLookup.formatDistance(14.3, useCommaDecimal = true))

        val station = XmaxGasStation(
            name = "Posto Atem",
            brand = "Atem",
            latitude = -3.11902,
            longitude = -60.02173,
            distanceKm = 1.2,
        )
        assertEquals(
            "google.navigation:q=-3.11902,-60.02173&mode=l",
            station.buildNavigationUri(XmaxShortcutNavApp.GOOGLE_MAPS),
        )
        assertEquals(
            "waze://?ll=-3.11902,-60.02173&navigate=yes",
            station.buildNavigationUri(XmaxShortcutNavApp.WAZE),
        )
    }
}
