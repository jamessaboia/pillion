package app.pillion.core.xmax

import app.pillion.core.DashControlResponder
import app.pillion.core.NaviFrameView
import app.pillion.core.i18n.StringsEn
import app.pillion.core.i18n.StringsPtBr
import app.pillion.protocol.ServiceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XmaxFuelAssistantTest {

    @Test
    fun sanitizeTankRangeAcceptsValidOptionsAndDefaultsInvalid() {
        assertEquals(280, XmaxFuelAssistant.sanitizeTankRangeKm(280))
        assertEquals(300, XmaxFuelAssistant.sanitizeTankRangeKm(300))
        assertEquals(330, XmaxFuelAssistant.sanitizeTankRangeKm(330))
        assertEquals(360, XmaxFuelAssistant.sanitizeTankRangeKm(360))
        assertEquals(330, XmaxFuelAssistant.sanitizeTankRangeKm(0))
        assertEquals(330, XmaxFuelAssistant.sanitizeTankRangeKm(999))
    }

    @Test
    fun uncalibratedTrackerNeverAccumulatesOrFiresFalseAlerts() {
        val tracker = XmaxFuelTracker(initialRiddenMeters = 0L, initialLastResetAtMs = 0L)
        assertFalse(tracker.isCalibrated)

        val t1 = tracker.onSpeedSample(72, SpeedUnit.KMH, nowMs = 1_000L, enabled = true, tankRangeKm = 330, nav = null)
        val t2 = tracker.onSpeedSample(72, SpeedUnit.KMH, nowMs = 6_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertNull(t1.alert)
        assertNull(t2.alert)
        assertEquals(0L, tracker.currentRiddenMeters)
    }

    @Test
    fun integratesSvc65SpeedWithGapClampAndPersistenceStep() {
        val tracker = XmaxFuelTracker(initialRiddenMeters = 0L, initialLastResetAtMs = 1_000L)
        // 72 km/h == 20 m/s
        tracker.onSpeedSample(72, SpeedUnit.KMH, nowMs = 1_000L, enabled = true, tankRangeKm = 330, nav = null)
        // 5 s at 20 m/s == 100 m (< 250 m threshold -> no persist yet)
        val tick1 = tracker.onSpeedSample(72, SpeedUnit.KMH, nowMs = 6_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertEquals(100L, tracker.currentRiddenMeters)
        assertNull(tick1.persistRiddenMeters)

        // 60 s disconnect gap -> clamped to 10 s * 20 m/s == +200 m -> total 300 m (>= 250 m -> persists!)
        val tick2 = tracker.onSpeedSample(72, SpeedUnit.KMH, nowMs = 66_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertEquals(300L, tracker.currentRiddenMeters)
        assertEquals(300L, tick2.persistRiddenMeters)

        // Flush returns null when nothing new accumulated
        assertNull(tracker.flushRiddenMeters())
    }

    @Test
    fun convertsMphCorrectly() {
        val tracker = XmaxFuelTracker(initialRiddenMeters = 0L, initialLastResetAtMs = 1_000L)
        // 60 mph ~= 96.56 km/h ~= 26.82 m/s -> over 10 s ~= 268 m
        tracker.onSpeedSample(60, SpeedUnit.MPH, nowMs = 1_000L, enabled = true, tankRangeKm = 330, nav = null)
        tracker.onSpeedSample(60, SpeedUnit.MPH, nowMs = 11_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertTrue(tracker.currentRiddenMeters in 265L..272L)
    }

    @Test
    fun passiveGpsFallbackRunsOnlyWhenSvc65SilentAndRejectsJitterOrTeleports() {
        val tracker = XmaxFuelTracker(initialRiddenMeters = 0L, initialLastResetAtMs = 1_000L)
        val origin = XmaxGeoPoint(-3.1190, -60.0217)
        val moved1Km = projectPointAhead(origin.latitude, origin.longitude, bearingDeg = 0.0, distanceKm = 1.0)
        val jitter10m = projectPointAhead(moved1Km.latitude, moved1Km.longitude, bearingDeg = 90.0, distanceKm = 0.01)
        val teleport20Km = projectPointAhead(moved1Km.latitude, moved1Km.longitude, bearingDeg = 0.0, distanceKm = 20.0)

        // Recent svc=65 active -> GPS fallback must NOT double-count
        tracker.onSpeedSample(50, SpeedUnit.KMH, nowMs = 10_000L, enabled = true, tankRangeKm = 330, nav = null)
        tracker.onGpsSample(origin, nowMs = 12_000L, enabled = true, tankRangeKm = 330, nav = null)
        tracker.onGpsSample(moved1Km, nowMs = 20_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertEquals(0L, tracker.currentRiddenMeters)

        // After > 15 s svc=65 silence -> GPS fallback credits valid 1.0 km step (~60 km/h over 60 s)
        tracker.onGpsSample(origin, nowMs = 30_000L, enabled = true, tankRangeKm = 330, nav = null)
        val gpsTick = tracker.onGpsSample(moved1Km, nowMs = 90_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertTrue(tracker.currentRiddenMeters in 980L..1020L)
        assertNotNull(gpsTick.persistRiddenMeters)

        // Stationary 10 m jitter ignored
        val beforeJitter = tracker.currentRiddenMeters
        tracker.onGpsSample(jitter10m, nowMs = 150_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertEquals(beforeJitter, tracker.currentRiddenMeters)

        // 20 km teleport rejected
        tracker.onGpsSample(teleport20Km, nowMs = 210_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertEquals(beforeJitter, tracker.currentRiddenMeters)
    }

    @Test
    fun firesLowRangeCriticalAndRouteAlertsOneShotAndRearmsOnFullTank() {
        // 275 km ridden out of 330 km -> 55 km remaining (<= 60 km reserve)
        val tracker = XmaxFuelTracker(initialRiddenMeters = 275_000L, initialLastResetAtMs = 1_000L)

        // First moving sample fires LowRange(critical=false) once
        val first = tracker.onSpeedSample(60, SpeedUnit.KMH, nowMs = 2_000L, enabled = true, tankRangeKm = 330, nav = null)
        val lowAlert = assertIs<XmaxFuelAlert.LowRange>(first.alert)
        assertFalse(lowAlert.critical)
        assertEquals(55, lowAlert.estimatedRemainingKm)

        // Subsequent sample does NOT nag again
        val second = tracker.onSpeedSample(60, SpeedUnit.KMH, nowMs = 3_000L, enabled = true, tankRangeKm = 330, nav = null)
        assertNull(second.alert)

        // Active Google Maps route of 80 km (> 55 km - 40 km margin) fires RouteExceedsRange once
        val longRoute = XmaxNavGuidance(
            distance = "500 m",
            instruction = "Siga em frente",
            remainingDistanceText = "80 km",
            remainingDistanceKm = 80.0,
        )
        val routeAlert = assertIs<XmaxFuelAlert.RouteExceedsRange>(
            tracker.onNavigationUpdated(longRoute, enabled = true, tankRangeKm = 330),
        )
        assertEquals(80, routeAlert.remainingRouteKm)
        assertNull(tracker.onNavigationUpdated(longRoute, enabled = true, tankRangeKm = 330))

        // Clearing route and starting a new one re-arms route alert
        tracker.onNavigationUpdated(null, enabled = true, tankRangeKm = 330)
        assertIs<XmaxFuelAlert.RouteExceedsRange>(
            tracker.onNavigationUpdated(longRoute, enabled = true, tankRangeKm = 330),
        )

        // "Full tank" reset zeros meters, restores full 330 km, and clears warning latches
        tracker.resetFullTank(nowMs = 5_000L)
        assertEquals(0L, tracker.currentRiddenMeters)
        assertNull(tracker.onNavigationUpdated(longRoute, enabled = true, tankRangeKm = 330))
    }

    @Test
    fun roadBarAlertsFitWithin64Utf8BytesInBothPtBrAndEn() {
        val alerts = listOf(
            XmaxFuelAlert.RouteExceedsRange(estimatedRemainingKm = 110, remainingRouteKm = 168),
            XmaxFuelAlert.LowRange(estimatedRemainingKm = 55, critical = false),
            XmaxFuelAlert.LowRange(estimatedRemainingKm = 25, critical = true),
        )
        for (strings in listOf(StringsPtBr, StringsEn)) {
            for (alert in alerts) {
                val plain = XmaxFuelAssistant.formatRoadBarAlert(alert, nearestStationKm = null, strings = strings)
                val withStation = XmaxFuelAssistant.formatRoadBarAlert(alert, nearestStationKm = 3.6, strings = strings)
                assertTrue(plain.encodeToByteArray().size <= DashControlResponder.MAX_ROAD_NAME_BYTES, "Too long: $plain")
                assertTrue(withStation.encodeToByteArray().size <= DashControlResponder.MAX_ROAD_NAME_BYTES, "Too long: $withStation")
                assertTrue(plain.isNotBlank())
                assertTrue(withStation.contains("3.6km"))
            }
        }
    }

    @Test
    fun controllerTracksSvc65FuelAndFlashesRouteAlertOnSvc3() {
        var clock = 10_000L
        var persisted: Long? = null
        val controller = XmaxDashController(
            stringsProvider = { StringsPtBr },
            nowMs = { clock },
            initialFuelRiddenMeters = 220_000L, // 110 km left of 330 km
            initialFuelLastResetAtMs = 1_000L,
            fuelEnabledProvider = { true },
            fuelTankRangeKmProvider = { 330 },
            onFuelRiddenMetersPersist = { persisted = it },
        )

        // Inject 2 svc=65 frames at 108 km/h (30 m/s) over 10 s -> +300 m -> persists 220_300 m
        controller.onInboundFrame(
            NaviFrameView(ServiceType.MCU_VEHICLE_SPEED_UPDATE, buildVehicleSpeedPayload(108), 3, 1),
        )
        clock += 10_000L
        controller.onInboundFrame(
            NaviFrameView(ServiceType.MCU_VEHICLE_SPEED_UPDATE, buildVehicleSpeedPayload(108), 3, 1),
        )
        assertEquals(220_300L, controller.fuelRiddenMeters.value)
        assertEquals(220_300L, persisted)

        // Start 150 km Google Maps route (exceeds ~110 km remaining) -> svc=3 flashes fuel warning
        controller.updateNavigation(
            XmaxNavGuidance(
                distance = "400 m",
                instruction = "Vire à direita",
                roadName = "BR-174",
                remainingDistanceText = "150 km",
                remainingDistanceKm = 150.0,
            ),
        )
        assertTrue(controller.roadBarText.value.contains("Abastecer"))

        // Sync full tank reset from Phone Home zeroes live fuelRiddenMeters immediately
        controller.syncFuelFromStorage(riddenMeters = 0L, lastResetAtMs = 50_000L)
        assertEquals(0L, controller.fuelRiddenMeters.value)
    }

    @Test
    fun navParserCombinesPtBrSubTextArrivalWithRemoteRemainingKm() {
        val parsed = XmaxNavParser.parse(
            RawNavNotification(
                title = "350 m · Av. Constantino Nery",
                text = "Vire à direita na Av. Constantino Nery",
                subText = "Chegada: 21:36",
                remoteTexts = listOf("2 h 15 min (168 km)"),
                isOngoing = true,
                category = "navigation",
            ),
        )
        assertNotNull(parsed)
        assertEquals("350 m", parsed.distance)
        assertEquals("21:36", parsed.arrivalTimeText)
        assertEquals(168.0, parsed.remainingDistanceKm)
        assertEquals("168 km", parsed.remainingDistanceText)
        assertEquals(135, parsed.remainingDurationMinutes)
    }
}
