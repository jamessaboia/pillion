package app.pillion.core.xmax

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XmaxShortcutsTest {

    @Test
    fun buildsGoogleMapsMotorcycleAndWazeUrisForPortugueseAddressesWithAccentsAndPunctuation() {
        val address = "Av. Consolação, 1234 - São Paulo/SP"

        val mapsUri = XmaxShortcutNavUri.buildUri(address, XmaxShortcutNavApp.GOOGLE_MAPS)
        val wazeUri = XmaxShortcutNavUri.buildUri(address, XmaxShortcutNavApp.WAZE)

        assertEquals(
            "google.navigation:q=Av.%20Consola%C3%A7%C3%A3o%2C%201234%20-%20S%C3%A3o%20Paulo%2FSP&mode=l",
            mapsUri,
        )
        assertEquals(
            "waze://?q=Av.%20Consola%C3%A7%C3%A3o%2C%201234%20-%20S%C3%A3o%20Paulo%2FSP&navigate=yes",
            wazeUri,
        )
        assertTrue(XmaxShortcutNavUri.isSafeNavigationUri(mapsUri!!))
        assertTrue(XmaxShortcutNavUri.isSafeNavigationUri(wazeUri!!))
    }

    @Test
    fun detectsCoordinatesAndBuildsDirectLatLonUrisForMapsAndWaze() {
        val raw = "  -23.5614 , -46.6559  "

        assertEquals("-23.5614" to "-46.6559", XmaxShortcutNavUri.parseCoordinates(raw))
        assertEquals(
            "google.navigation:q=-23.5614,-46.6559&mode=l",
            XmaxShortcutNavUri.buildUri(raw, XmaxShortcutNavApp.GOOGLE_MAPS),
        )
        assertEquals(
            "waze://?ll=-23.5614,-46.6559&navigate=yes",
            XmaxShortcutNavUri.buildUri(raw, XmaxShortcutNavApp.WAZE),
        )
    }

    @Test
    fun rejectsOutOfRangeCoordinatesAsRegularAddressesAndBlankAsNull() {
        assertNull(XmaxShortcutNavUri.parseCoordinates("95.0, -46.6"))
        assertNull(XmaxShortcutNavUri.parseCoordinates("-23.5, 190.0"))
        assertNull(XmaxShortcutNavUri.buildUri("", XmaxShortcutNavApp.GOOGLE_MAPS))
        assertNull(XmaxShortcutNavUri.buildUri("   \n\t  ", XmaxShortcutNavApp.WAZE))
    }

    @Test
    fun normalizesControlCharsAndNewlinesForTcpCommandSafety() {
        val dirty = "Rua A, 10\nQUIT\r\n  Centro\tSP "
        assertEquals("Rua A, 10 QUIT Centro SP", XmaxShortcutNavUri.normalizeAddress(dirty))
        val uri = XmaxShortcutNavUri.buildUri(dirty, XmaxShortcutNavApp.WAZE)!!
        assertTrue(XmaxShortcutNavUri.isSafeNavigationUri(uri))
        assertFalse(uri.any { it == '\n' || it == '\r' || it == ' ' })
    }

    @Test
    fun isSafeNavigationUriRejectsUnsafeSchemesWhitespaceAndOversizedStrings() {
        assertTrue(XmaxShortcutNavUri.isSafeNavigationUri("google.navigation:q=Home&mode=l"))
        assertTrue(XmaxShortcutNavUri.isSafeNavigationUri("waze://?ll=-23.5614,-46.6559&navigate=yes"))
        assertTrue(XmaxShortcutNavUri.isSafeNavigationUri("https://waze.com/ul?q=Home&navigate=yes"))

        assertFalse(XmaxShortcutNavUri.isSafeNavigationUri(""))
        assertFalse(XmaxShortcutNavUri.isSafeNavigationUri("   "))
        assertFalse(XmaxShortcutNavUri.isSafeNavigationUri("http://evil.example.com/"))
        assertFalse(XmaxShortcutNavUri.isSafeNavigationUri("intent://scan/#Intent;end"))
        assertFalse(XmaxShortcutNavUri.isSafeNavigationUri("google.navigation:q=Home space&mode=l"))
        assertFalse(XmaxShortcutNavUri.isSafeNavigationUri("google.navigation:q=Home\nQUIT&mode=l"))
        assertFalse(XmaxShortcutNavUri.isSafeNavigationUri("google.navigation:q=" + "a".repeat(1100)))
    }

    @Test
    fun shortcutConfigAndNavAppDefaultsWorkPredictably() {
        val config = XmaxShortcutConfig(homeAddress = " Casa 1 ", workAddress = " Escritorio 2 ")
        assertEquals("Casa 1", config.addressFor(XmaxShortcutDestination.HOME))
        assertEquals("Escritorio 2", config.addressFor(XmaxShortcutDestination.WORK))
        assertEquals(XmaxShortcutNavApp.GOOGLE_MAPS, XmaxShortcutNavApp.fromName(null))
        assertEquals(XmaxShortcutNavApp.GOOGLE_MAPS, XmaxShortcutNavApp.fromName("UNKNOWN"))
        assertEquals(XmaxShortcutNavApp.WAZE, XmaxShortcutNavApp.fromName("WAZE"))
    }

    @Test
    fun photonAutocompleteBuildsZeroKeyUrlAndParsesPortugueseGeoJsonFeatures() {
        assertNull(XmaxAddressAutocomplete.buildPhotonUrl("Av"))

        val url = XmaxAddressAutocomplete.buildPhotonUrl("Av Paulista 1000", biasLat = -23.5614, biasLon = -46.6559)
        assertEquals(
            "https://photon.komoot.io/api/?q=Av%20Paulista%201000&limit=5&lat=-23.5614&lon=-46.6559",
            url,
        )
        assertFalse(url!!.contains("key", ignoreCase = true))

        val sampleJson = """
            {
              "type": "FeatureCollection",
              "features": [
                {
                  "geometry": {"coordinates": [-46.6559, -23.5614], "type": "Point"},
                  "type": "Feature",
                  "properties": {
                    "street": "Avenida Paulista",
                    "housenumber": "1000",
                    "district": "Bela Vista",
                    "city": "S\u00e3o Paulo",
                    "state": "S\u00e3o Paulo"
                  }
                },
                {
                  "geometry": {"coordinates": [-46.6559, -23.5614], "type": "Point"},
                  "type": "Feature",
                  "properties": {
                    "street": "Avenida Paulista",
                    "housenumber": "1000",
                    "district": "Bela Vista",
                    "city": "S\u00e3o Paulo",
                    "state": "S\u00e3o Paulo"
                  }
                },
                {
                  "geometry": {"coordinates": [-46.6576, -23.5874], "type": "Point"},
                  "type": "Feature",
                  "properties": {
                    "name": "Parque Ibirapuera",
                    "district": "Vila Mariana",
                    "city": "S\u00e3o Paulo",
                    "state": "SP"
                  }
                }
              ]
            }
        """.trimIndent()

        val suggestions = XmaxAddressAutocomplete.parsePhotonResponse(sampleJson)
        assertEquals(2, suggestions.size) // duplicate filtered out
        assertEquals("Avenida Paulista, 1000", suggestions[0].title)
        assertEquals("Bela Vista, São Paulo", suggestions[0].subtitle)
        assertEquals("Avenida Paulista, 1000, Bela Vista, São Paulo", suggestions[0].fullAddress)
        assertEquals(-23.5614, suggestions[0].latitude)
        assertEquals(-46.6559, suggestions[0].longitude)

        assertEquals("Parque Ibirapuera", suggestions[1].title)
        assertEquals("Vila Mariana, São Paulo, SP", suggestions[1].subtitle)
        assertEquals("-23.56140, -46.65590", XmaxAddressAutocomplete.formatCoordinates(-23.5614, -46.6559))
        assertEquals("-23.56140,-46.65590", suggestions[0].toCoordinatesString())

        // Exact coordinates from autocomplete/GPS take priority over OSM text for Waze & Maps
        assertEquals(
            "waze://?ll=-23.56140,-46.65590&navigate=yes",
            XmaxShortcutNavUri.buildUri(suggestions[0].fullAddress, suggestions[0].toCoordinatesString(), XmaxShortcutNavApp.WAZE),
        )
        assertEquals(
            "google.navigation:q=-23.56140,-46.65590&mode=l",
            XmaxShortcutNavUri.buildUri(suggestions[0].fullAddress, suggestions[0].toCoordinatesString(), XmaxShortcutNavApp.GOOGLE_MAPS),
        )
        // Falls back to text address cleanly when coordinates are blank/null
        assertEquals(
            "waze://?q=Rua%20A%2C%2010&navigate=yes",
            XmaxShortcutNavUri.buildUri("Rua A, 10", "", XmaxShortcutNavApp.WAZE),
        )
    }
}
