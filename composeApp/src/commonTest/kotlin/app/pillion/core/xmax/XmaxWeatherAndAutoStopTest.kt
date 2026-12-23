package app.pillion.core.xmax

import app.pillion.core.DashControlResponder
import app.pillion.core.i18n.StringsEn
import app.pillion.core.i18n.StringsPtBr
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XmaxWeatherAndAutoStopTest {

    @Test
    fun autoStopBackoffStepsCorrectly() {
        assertEquals(1_500L, XmaxAutoStopPolicy.reconnectDelayMs(0L))
        assertEquals(1_500L, XmaxAutoStopPolicy.reconnectDelayMs(2L * 60_000L))
        assertEquals(5_000L, XmaxAutoStopPolicy.reconnectDelayMs(3L * 60_000L))
        assertEquals(5_000L, XmaxAutoStopPolicy.reconnectDelayMs(9L * 60_000L))
        assertEquals(10_000L, XmaxAutoStopPolicy.reconnectDelayMs(10L * 60_000L))
        assertEquals(10_000L, XmaxAutoStopPolicy.reconnectDelayMs(18L * 60_000L))
    }

    @Test
    fun autoStopTriggersAtConfiguredTimeoutAndRespectsOff() {
        assertEquals(15, XmaxAutoStopPolicy.sanitizeTimeoutMinutes(99))
        assertEquals(0, XmaxAutoStopPolicy.sanitizeTimeoutMinutes(0))
        assertEquals(10, XmaxAutoStopPolicy.sanitizeTimeoutMinutes(10))
        assertEquals(20, XmaxAutoStopPolicy.sanitizeTimeoutMinutes(20))

        assertFalse(XmaxAutoStopPolicy.shouldAutoStop(14L * 60_000L + 59_000L, 15))
        assertTrue(XmaxAutoStopPolicy.shouldAutoStop(15L * 60_000L, 15))
        assertTrue(XmaxAutoStopPolicy.shouldAutoStop(10L * 60_000L, 10))
        assertFalse(XmaxAutoStopPolicy.shouldAutoStop(12L * 60L * 60_000L, 0))
    }

    @Test
    fun btPromptDebounceSuppressesMultiProfileBurstsWithin30Seconds() {
        assertFalse(XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs = 100_000L, lastPromptAtMs = 0L))
        assertTrue(XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs = 100_000L, lastPromptAtMs = 100_000L))
        assertTrue(XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs = 102_500L, lastPromptAtMs = 100_000L))
        assertTrue(XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs = 129_999L, lastPromptAtMs = 100_000L))
        assertFalse(XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs = 130_000L, lastPromptAtMs = 100_000L))
        assertFalse(XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs = 160_000L, lastPromptAtMs = 100_000L))
        // Defensive: clock moving backwards never permanently suppresses
        assertFalse(XmaxAutoStopPolicy.shouldSuppressBtPrompt(nowMs = 95_000L, lastPromptAtMs = 100_000L))
    }

    @Test
    fun projectPointAheadIsAccurateTo15Km() {
        val origin = XmaxGeoPoint(-23.5505, -46.6333) // São Paulo
        for (bearing in listOf(0.0, 45.0, 90.0, 180.0, 235.0)) {
            val ahead = projectPointAhead(origin.latitude, origin.longitude, bearing, 15.0)
            val distKm = distanceKmBetween(origin, ahead)
            assertTrue(abs(distKm - 15.0) < 0.05, "bearing=$bearing dist=$distKm")
        }
        val north = projectPointAhead(origin.latitude, origin.longitude, 0.0, 15.0)
        assertTrue(north.latitude > origin.latitude)
        val east = projectPointAhead(origin.latitude, origin.longitude, 90.0, 15.0)
        assertTrue(east.longitude > origin.longitude)
    }

    @Test
    fun openMeteoUrlHasNoApiKeyAndSupportsSingleAndDualCoordinates() {
        val cur = XmaxGeoPoint(-23.5505, -46.6333)
        val ahead = XmaxGeoPoint(-23.4156, -46.6333)

        val single = buildOpenMeteoUrl(cur)
        assertTrue(single.startsWith("https://api.open-meteo.com/v1/forecast?"))
        assertTrue("latitude=-23.5505" in single)
        assertTrue("longitude=-46.6333" in single)
        assertTrue("daily=sunset&forecast_days=1" in single)
        assertFalse("apikey" in single.lowercase())

        val dual = buildOpenMeteoUrl(cur, ahead)
        assertTrue("latitude=-23.5505,-23.4156" in dual)
        assertTrue("longitude=-46.6333,-46.6333" in dual)
    }

    @Test
    fun dryWeatherProducesNoAlertAndRainAheadFormatsWithinSvc3Budget() {
        val dry = XmaxWeatherSnapshot(
            temperatureC = 25,
            condition = XmaxWeatherCondition.CLEAR,
            localRainProbPct = 15,
            localRainMmPerH = 0.0,
            aheadRainProbPct = 25,
            aheadRainMmPerH = 0.1,
        )
        assertNull(evaluateRainAlert(dry))
        assertNull(formatXmaxWeatherPillText(dry, StringsPtBr))
        assertNull(formatXmaxWeatherPillText(dry, StringsEn))

        val rainAhead = dry.copy(aheadRainProbPct = 75, aheadRainMmPerH = 2.1, aheadDistanceKm = 15)
        val alert = assertNotNull(evaluateRainAlert(rainAhead))
        assertTrue(alert.isAhead)
        assertEquals(15, alert.distanceKm)
        assertEquals(75, alert.probabilityPct)

        val ptBar = formatXmaxRainBarText(alert, StringsPtBr)
        val enBar = formatXmaxRainBarText(alert, StringsEn)
        assertEquals("! Chuva 15km · 75%", ptBar)
        assertEquals("! Rain 15km · 75%", enBar)
        assertTrue(DashControlResponder.roadNamePayload(ptBar).size <= 64)
        assertTrue(DashControlResponder.roadNamePayload(enBar).size <= 64)
        assertEquals("Chuva 15km · 75%", formatXmaxWeatherPillText(rainAhead, StringsPtBr))
        assertEquals("Rain 15km · 75%", formatXmaxWeatherPillText(rainAhead, StringsEn))
    }

    @Test
    fun controllerWeatherUpdatesRespectStaticDedupeAndRainCooldown() {
        var now = 1_000L
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        val controller = XmaxDashController(
            stringsProvider = { StringsPtBr },
            nowMs = { now },
            rainAlertCooldownMs = 20L * 60_000L,
            scheduleDelayed = { delayMs, block ->
                scheduled += delayMs to block
                {}
            },
        )

        val dry1 = XmaxWeatherSnapshot(
            temperatureC = 24,
            condition = XmaxWeatherCondition.CLEAR,
            localRainProbPct = 10,
            localRainMmPerH = 0.0,
            fetchedAtMs = now,
        )
        controller.updateWeather(dry1)
        val versionAfterDry1 = controller.state.value.version
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Same dry state (even with a temp change) must NOT bump version (preserves static dedupe).
        now += 12L * 60_000L
        controller.updateWeather(dry1.copy(temperatureC = 26, fetchedAtMs = now))
        assertEquals(versionAfterDry1, controller.state.value.version)
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Rain ahead detected -> flashes svc=3 for 5 s.
        val wetAhead = dry1.copy(aheadRainProbPct = 80, aheadRainMmPerH = 3.0, fetchedAtMs = now)
        controller.updateWeather(wetAhead)
        assertEquals("! Chuva 15km · 80%", controller.roadBarText.value)
        assertEquals(XmaxDashController.ROAD_BAR_RAIN_FLASH_DURATION_MS, scheduled.last().first)

        // Flash expires back to clean road bar.
        scheduled.last().second.invoke()
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Another wet update within 20 min cooldown must NOT nag again.
        now += 10L * 60_000L
        controller.updateWeather(wetAhead.copy(aheadRainProbPct = 85, fetchedAtMs = now))
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Drying out re-arms immediately for a subsequent storm.
        now += 2L * 60_000L
        controller.updateWeather(dry1.copy(fetchedAtMs = now))
        now += 1L * 60_000L
        controller.updateWeather(wetAhead.copy(aheadRainProbPct = 70, fetchedAtMs = now))
        assertEquals("! Chuva 15km · 70%", controller.roadBarText.value)
    }

    @Test
    fun wmoCodesMapToExpectedRiderConditions() {
        assertEquals(XmaxWeatherCondition.CLEAR, wmoCodeToWeatherCondition(0))
        assertEquals(XmaxWeatherCondition.CLOUDY, wmoCodeToWeatherCondition(3))
        assertEquals(XmaxWeatherCondition.FOG, wmoCodeToWeatherCondition(45))
        assertEquals(XmaxWeatherCondition.RAIN, wmoCodeToWeatherCondition(63))
        assertEquals(XmaxWeatherCondition.STORM, wmoCodeToWeatherCondition(95))
    }
}
