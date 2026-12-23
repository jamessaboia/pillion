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

class XmaxTouringCopilotTest {

    @Test
    fun offlineNoaaSunsetMatchesReferenceLocationsWithinFiveMinutes() {
        // São Paulo (-23.5505, -46.6333), Dec 22 (day 356), UTC-3 (-180 min) -> ~18:53 (1133 min)
        val spSunset = assertNotNull(
            XmaxTouringCopilot.computeOfflineSunsetMinutesOfDay(
                latitudeDeg = -23.5505,
                longitudeDeg = -46.6333,
                dayOfYear = 356,
                utcOffsetMinutes = -180,
            ),
        )
        assertTrue(abs(spSunset - (18 * 60 + 53)) <= 5, "Expected SP sunset ~18:53, got ${XmaxTouringCopilot.formatMinutesOfDay(spSunset)}")

        // Manaus (-3.1190, -60.0217), Dec 22 (day 356), UTC-4 (-240 min) -> ~18:08 (1088 min)
        val manausSunset = assertNotNull(
            XmaxTouringCopilot.computeOfflineSunsetMinutesOfDay(
                latitudeDeg = -3.1190,
                longitudeDeg = -60.0217,
                dayOfYear = 356,
                utcOffsetMinutes = -240,
            ),
        )
        assertTrue(abs(manausSunset - (18 * 60 + 8)) <= 5, "Expected Manaus sunset ~18:08, got ${XmaxTouringCopilot.formatMinutesOfDay(manausSunset)}")

        // Lisbon (38.7223, -9.1393), Jun 21 (day 172), UTC+1 (+60 min) -> ~21:05 (1265 min)
        val lisbonSunset = assertNotNull(
            XmaxTouringCopilot.computeOfflineSunsetMinutesOfDay(
                latitudeDeg = 38.7223,
                longitudeDeg = -9.1393,
                dayOfYear = 172,
                utcOffsetMinutes = 60,
            ),
        )
        assertTrue(abs(lisbonSunset - (21 * 60 + 5)) <= 5, "Expected Lisbon sunset ~21:05, got ${XmaxTouringCopilot.formatMinutesOfDay(lisbonSunset)}")

        // Invalid & polar day/night return null safely
        assertNull(XmaxTouringCopilot.computeOfflineSunsetMinutesOfDay(95.0, 0.0, 100, 0))
        assertNull(XmaxTouringCopilot.computeOfflineSunsetMinutesOfDay(80.0, 15.0, 172, 120))
        assertNull(XmaxTouringCopilot.computeOfflineSunsetMinutesOfDay(-23.5, -46.6, 0, -180))
    }

    @Test
    fun parsesOpenMeteoIsoLocalSunsetTimestamp() {
        assertEquals(18 * 60 + 47, XmaxTouringCopilot.parseIsoLocalTimeMinutes("2026-12-22T18:47"))
        assertEquals("18:47", XmaxTouringCopilot.formatMinutesOfDay(18 * 60 + 47))
        assertEquals(0, XmaxTouringCopilot.parseIsoLocalTimeMinutes("2026-12-22T00:00"))
        assertNull(XmaxTouringCopilot.parseIsoLocalTimeMinutes(null))
        assertNull(XmaxTouringCopilot.parseIsoLocalTimeMinutes("2026-12-22"))
        assertNull(XmaxTouringCopilot.parseIsoLocalTimeMinutes("2026-12-22T25:99"))
    }

    @Test
    fun detectsArrivalAfterSunsetIncludingMidnightRollover() {
        val sunset = XmaxSunsetInfo(minutesOfDay = 18 * 60 + 15, timeText = "18:15", dayKey = 2026356)

        val beforeSunset = XmaxNavGuidance(
            distance = "350 m",
            instruction = "Av. Paulista",
            remainingDistanceText = "25 km",
            remainingDistanceKm = 25.0,
            arrivalTimeText = "17:40",
            arrivalMinutesOfDay = 17 * 60 + 40,
            remainingDurationMinutes = 30,
        )
        assertFalse(XmaxTouringCopilot.isArrivalAfterSunset(beforeSunset, sunset, nowMinutesOfDay = 17 * 60 + 10))

        val afterSunset = beforeSunset.copy(
            arrivalTimeText = "18:50",
            arrivalMinutesOfDay = 18 * 60 + 50,
            remainingDurationMinutes = 100,
        )
        assertTrue(XmaxTouringCopilot.isArrivalAfterSunset(afterSunset, sunset, nowMinutesOfDay = 17 * 60 + 10))
        // Once already past sunset, no daylight-to-dusk arrival warning
        assertFalse(XmaxTouringCopilot.isArrivalAfterSunset(afterSunset, sunset, nowMinutesOfDay = 18 * 60 + 20))

        // Post-midnight arrival (depart 17:00, 8h trip -> arrives 01:00 next day)
        val overnight = beforeSunset.copy(
            arrivalTimeText = "01:00",
            arrivalMinutesOfDay = 60,
            remainingDurationMinutes = 480,
        )
        assertTrue(XmaxTouringCopilot.isArrivalAfterSunset(overnight, sunset, nowMinutesOfDay = 17 * 60))
    }

    @Test
    fun heroTripSummaryFormatsCleanlyWithoutClutter() {
        val full = XmaxNavGuidance(
            distance = "350 m",
            instruction = "Av. Paulista",
            eta = "2 h 15 min (168 km) · 16:40",
            remainingDistanceText = "168 km",
            arrivalTimeText = "16:40",
        )
        assertEquals("168 km · 16:40", XmaxTouringCopilot.formatHeroTripSummary(full, "Navigating"))

        val arrivalOnly = full.copy(remainingDistanceText = null)
        assertEquals("16:40", XmaxTouringCopilot.formatHeroTripSummary(arrivalOnly, "Navigating"))

        val fallback = XmaxNavGuidance(distance = "200 m", instruction = "Rua X")
        assertEquals("Navigating", XmaxTouringCopilot.formatHeroTripSummary(fallback, "Navigating"))
    }

    @Test
    fun sunsetAlertTrackerIsOneShotPerRouteAndOncePerDay() {
        val tracker = XmaxSunsetAlertTracker()
        val sunset = XmaxSunsetInfo(minutesOfDay = 18 * 60 + 30, timeText = "18:30", dayKey = 2026356)
        val lateNav = XmaxNavGuidance(
            distance = "500 m",
            instruction = "Rod. Castelo Branco",
            arrivalTimeText = "19:05",
            arrivalMinutesOfDay = 19 * 60 + 5,
            remainingDurationMinutes = 125,
        )

        // Disabled -> never fires
        assertNull(tracker.evaluate(enabled = false, nav = lateNav, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 17 * 60))

        // 1st evaluation with ETA > sunset -> fires ArrivalAfterSunset
        val first = tracker.evaluate(enabled = true, nav = lateNav, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 17 * 60)
        assertTrue(first is XmaxSunsetAlert.ArrivalAfterSunset)

        // Minor ETA jitter during same route -> does NOT re-fire
        val jitterNav = lateNav.copy(arrivalTimeText = "19:07", arrivalMinutesOfDay = 19 * 60 + 7)
        assertNull(tracker.evaluate(enabled = true, nav = jitterNav, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 17 * 60 + 5))

        // Entering 45-min pre-sunset window -> fires ApproachingSunset once
        val approaching = tracker.evaluate(enabled = true, nav = jitterNav, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 17 * 60 + 45)
        assertEquals(XmaxSunsetAlert.ApproachingSunset(45), approaching)
        assertNull(tracker.evaluate(enabled = true, nav = jitterNav, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 18 * 60))

        // Route cleared & new route started -> ETA-after-sunset re-arms cleanly
        assertNull(tracker.evaluate(enabled = true, nav = null, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 18 * 60 + 5))
        val rearmed = tracker.evaluate(enabled = true, nav = lateNav, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 18 * 60 + 6)
        assertTrue(rearmed is XmaxSunsetAlert.ArrivalAfterSunset)

        // After sunset -> silent
        assertNull(tracker.evaluate(enabled = true, nav = lateNav, sunset = sunset, dayKey = 2026356, nowMinutesOfDay = 18 * 60 + 35))
    }

    @Test
    fun breakReminderAccumulatesOnlyWhenMovingAndResetsAfterTenMinuteStop() {
        val tracker = XmaxBreakReminderTracker()
        var now = 1_000L

        // Parked idling at 0 km/h for 20 min -> 0 riding time, never triggers
        repeat(120) {
            assertNull(tracker.onSpeedSample(speedValue = 0, nowMs = now, intervalMinutes = 60))
            now += 10_000L
        }
        assertEquals(0L, tracker.currentRidingMs)

        // Ride continuously for 40 min at 80 km/h (5 s samples)
        assertNull(tracker.onSpeedSample(speedValue = 80, nowMs = now, intervalMinutes = 60))
        repeat(40 * 12) {
            now += 5_000L
            assertNull(tracker.onSpeedSample(speedValue = 80, nowMs = now, intervalMinutes = 60))
        }
        assertEquals(40L * 60_000L, tracker.currentRidingMs)

        // 5-min red light / toll stop (< 10 min) -> does NOT reset and does NOT add stopped time
        repeat(5 * 12) {
            now += 5_000L
            assertNull(tracker.onSpeedSample(speedValue = 0, nowMs = now, intervalMinutes = 60))
        }
        assertEquals(40L * 60_000L, tracker.currentRidingMs)

        // Resume riding for 20 more min -> hits 60 min threshold and fires ONCE
        var triggered: Int? = null
        repeat(20 * 12) {
            now += 5_000L
            val res = tracker.onSpeedSample(speedValue = 85, nowMs = now, intervalMinutes = 60)
            if (res != null) {
                assertNull(triggered, "Break reminder must be 1-shot per stretch")
                triggered = res
            }
        }
        assertEquals(60, triggered)

        // Continued riding does not spam
        now += 5_000L
        assertNull(tracker.onSpeedSample(speedValue = 85, nowMs = now, intervalMinutes = 60))

        // 10-min coffee / ignition-off stop -> resets cleanly & re-arms
        now += 10L * 60_000L
        assertNull(tracker.onSpeedSample(speedValue = 70, nowMs = now, intervalMinutes = 60))
        assertEquals(0L, tracker.currentRidingMs)

        // Disabled (0 = Off) never fires even after 2h
        repeat(120 * 12) {
            now += 5_000L
            assertNull(tracker.onSpeedSample(speedValue = 90, nowMs = now, intervalMinutes = 0))
        }
    }

    @Test
    fun controllerFiresTouringSvc3AlertsWithin64ByteBudgetAndPreservesStaticDedupe() {
        var now = 10_000L
        var clockDay = 2026356
        var clockMinutes = 17 * 60 + 0
        var breakInterval = 90
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        val controller = XmaxDashController(
            stringsProvider = { StringsPtBr },
            nowMs = { now },
            scheduleDelayed = { delayMs, block ->
                scheduled += delayMs to block
                {}
            },
            localClockProvider = { clockDay to clockMinutes },
            sunsetAlertsEnabledProvider = { true },
            breakReminderMinutesProvider = { breakInterval },
        )

        val sunset = XmaxSunsetInfo(minutesOfDay = 18 * 60 + 15, timeText = "18:15", dayKey = clockDay)
        val versionBeforeSunset = controller.state.value.version
        controller.updateSunset(sunset)
        // No route active -> etaAfterSunset remains false -> version unchanged (static dedupe preserved!)
        assertEquals(versionBeforeSunset, controller.state.value.version)
        assertFalse(controller.state.value.etaAfterSunset)

        // Active Google Maps route arriving after sunset -> Hero flag turns true & svc=3 warns once
        controller.updateNavigation(
            XmaxNavGuidance(
                distance = "350 m",
                instruction = "Vire à direita na Rod. Bandeirantes",
                roadName = "Rod. Bandeirantes",
                eta = "2 h 15 min (168 km) · 19:15",
                remainingDistanceText = "168 km",
                remainingDistanceKm = 168.0,
                arrivalTimeText = "19:15",
                arrivalMinutesOfDay = 19 * 60 + 15,
                remainingDurationMinutes = 135,
            ),
        )
        assertTrue(controller.state.value.etaAfterSunset)
        assertEquals("! Chegada apos por do sol", controller.roadBarText.value)
        assertTrue(DashControlResponder.roadNamePayload(controller.roadBarText.value).size <= 64)

        // Expire flash -> returns to live street TBT
        scheduled.last().second.invoke()
        assertEquals("350 m · Rod. Bandeirantes", controller.roadBarText.value)

        // Advance clock into 45-min pre-sunset window
        clockMinutes = 17 * 60 + 30
        controller.evaluateTouringAlerts()
        assertEquals("! Por do sol em 45min", controller.roadBarText.value)
        assertTrue(DashControlResponder.roadNamePayload(controller.roadBarText.value).size <= 64)
        scheduled.last().second.invoke()

        // Drive silently with svc=65 > 0 for 90 min -> fires gentle break reminder
        controller.simulateSpeed(80)
        repeat(90 * 6) {
            now += 10_000L
            controller.simulateSpeed(80)
        }
        assertEquals("Pausa recomendada · 1h30", controller.roadBarText.value)
        assertTrue(DashControlResponder.roadNamePayload(controller.roadBarText.value).size <= 64)

        // Verify EN formatters also stay well under 64 bytes
        val enAfter = XmaxTouringCopilot.formatXmaxSunsetBarText(XmaxSunsetAlert.ArrivalAfterSunset("18:15"), StringsEn)
        val enPre = XmaxTouringCopilot.formatXmaxSunsetBarText(XmaxSunsetAlert.ApproachingSunset(45), StringsEn)
        val enBreak = XmaxTouringCopilot.formatXmaxBreakBarText(90, StringsEn)
        assertEquals("! Arrival after sunset", enAfter)
        assertEquals("! Sunset in 45min", enPre)
        assertEquals("Break recommended · 1h30", enBreak)
        assertTrue(DashControlResponder.roadNamePayload(enAfter).size <= 64)
        assertTrue(DashControlResponder.roadNamePayload(enPre).size <= 64)
        assertTrue(DashControlResponder.roadNamePayload(enBreak).size <= 64)
    }
}
