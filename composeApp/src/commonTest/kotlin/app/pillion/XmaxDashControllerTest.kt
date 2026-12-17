package app.pillion

import app.pillion.core.ByteChannel
import app.pillion.core.MirrorEngine
import app.pillion.core.NaviFrameView
import app.pillion.core.ScreenSource
import app.pillion.core.nowMs
import app.pillion.core.sleepMs
import app.pillion.core.xmax.PKG_GOOGLE_MAPS
import app.pillion.core.xmax.PKG_SPOTIFY
import app.pillion.core.xmax.PKG_WAZE
import app.pillion.core.xmax.SpeedUnit
import app.pillion.core.xmax.XmaxActionExecutor
import app.pillion.core.xmax.XmaxActionOutcome
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashController
import app.pillion.core.xmax.XmaxFeedbackKind
import app.pillion.core.xmax.XmaxNowPlaying
import app.pillion.core.xmax.XmaxPhoneBattery
import app.pillion.core.xmax.buildVehicleSpeedPayload
import app.pillion.core.xmax.defaultXmaxMenuItems
import app.pillion.core.xmax.parseVehicleSpeed
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.PDT_VALUE
import app.pillion.protocol.ServiceType
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel

class XmaxDashControllerTest {

    private fun frame(serviceType: Int, payload: ByteArray = byteArrayOf()): NaviFrameView =
        NaviFrameView(
            serviceType = serviceType,
            payload = payload,
            frameType = 1,
            payloadDataType = PDT_VALUE,
        )

    @Test
    fun singleUpAndDownWrapCircularly() {
        var clock = 1_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE)),
            nowMs = { clock },
        )

        assertEquals(0, controller.state.value.selectedIndex)

        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        assertEquals(1, controller.state.value.selectedIndex)
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        assertEquals(2, controller.state.value.selectedIndex)
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        assertEquals(0, controller.state.value.selectedIndex)

        // Slow Up presses (> 650 ms apart) wrap cleanly backward without confirming.
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(2, controller.state.value.selectedIndex)
        clock += 1_000L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(1, controller.state.value.selectedIndex)
        clock += 1_000L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(0, controller.state.value.selectedIndex)
        assertNull(controller.state.value.activeFeedback)
    }

    @Test
    fun doubleUpWithinWindowRestoresAnchorAndExecutesActionOnce() {
        var clock = 1_000L
        val executed = mutableListOf<XmaxAppId>()
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE)),
            actionExecutor = XmaxActionExecutor { item, _ ->
                executed += item.id
                XmaxActionOutcome.Success(item.label.uppercase(), "Opening on phone")
            },
            nowMs = { clock },
        )

        // Move focus to index 1 (Waze, installed)
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        assertEquals(XmaxAppId.WAZE, controller.state.value.selectedItem?.id)

        // First Up temporarily moves to 0; second Up within 650 ms restores anchor 1 and confirms Waze.
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(0, controller.state.value.selectedIndex)
        assertNull(controller.state.value.activeFeedback)

        clock += 400L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(1, controller.state.value.selectedIndex)
        assertEquals(listOf(XmaxAppId.WAZE), executed)
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.CONFIRMED, feedback.kind)
        assertEquals("WAZE", feedback.title)
        assertTrue(feedback.subtitle.contains("Opening on phone"))
        assertTrue(feedback.subtitle.contains("▲▲"))
    }

    @Test
    fun doubleUpOnUninstalledAppShowsWarningAndSkipsExecutor() {
        var clock = 2_000L
        var called = false
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS)), // Spotify not installed
            actionExecutor = XmaxActionExecutor { _, _ ->
                called = true
                XmaxActionOutcome.Success("OK", "")
            },
            nowMs = { clock },
        )

        // Move to index 2 (Spotify)
        controller.onDownPressed()
        controller.onDownPressed()
        assertEquals(XmaxAppId.SPOTIFY, controller.state.value.selectedItem?.id)

        controller.onUpPressed()
        clock += 300L
        controller.onUpPressed()

        assertEquals(2, controller.state.value.selectedIndex)
        assertFalse(called, "actionExecutor must not run for uninstalled apps")
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.WARNING, feedback.kind)
        assertEquals("NO APP", feedback.title)
        assertTrue(feedback.subtitle.contains("Spotify"))
    }

    @Test
    fun actionExecutorWarningAndExceptionProduceSafeWarningHeroFeedback() {
        var clock = 3_000L
        var shouldThrow = false
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_SPOTIFY)),
            actionExecutor = XmaxActionExecutor { item, _ ->
                if (shouldThrow) error("boom")
                XmaxActionOutcome.Warning(item.label.uppercase(), "Unlock to open")
            },
            nowMs = { clock },
        )

        controller.confirmSelected(XmaxDashController.SOURCE_SELECT_49)
        val warn = controller.state.value.activeFeedback
        assertNotNull(warn)
        assertEquals(XmaxFeedbackKind.WARNING, warn.kind)
        assertEquals("GOOGLE MAPS", warn.title)
        assertTrue(warn.subtitle.contains("Unlock to open"))
        assertTrue(warn.subtitle.contains("SEL"))

        shouldThrow = true
        clock += 500L
        controller.confirmSelected(XmaxDashController.SOURCE_DOUBLE_UP)
        val err = controller.state.value.activeFeedback
        assertNotNull(err)
        assertEquals(XmaxFeedbackKind.WARNING, err.kind)
        assertTrue(err.subtitle.contains("Action failed"))
    }

    @Test
    fun upFollowedByDownCancelsPendingDoubleUp() {
        var clock = 1_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS)),
            nowMs = { clock },
        )

        controller.onUpPressed() // 0 -> 2, arms pendingUp
        clock += 200L
        controller.onDownPressed() // 2 -> 0, clears pendingUp
        clock += 200L
        controller.onUpPressed() // 0 -> 2, must NOT confirm

        assertEquals(2, controller.state.value.selectedIndex)
        assertNull(controller.state.value.activeFeedback)
    }

    @Test
    fun tripleUpConfirmsOnceAndStartsFreshNavigation() {
        var clock = 1_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS)),
            nowMs = { clock },
        )

        controller.onUpPressed() // 0 -> 2
        clock += 250L
        controller.onUpPressed() // restores 0 & confirms Google Maps, clears pendingUp
        val firstConfirmExpiry = controller.state.value.activeFeedback?.expiresAtMs
        assertEquals(0, controller.state.value.selectedIndex)
        assertNotNull(firstConfirmExpiry)

        clock += 250L
        controller.onUpPressed() // fresh single Up: 0 -> 2, must NOT re-confirm
        assertEquals(2, controller.state.value.selectedIndex)
        assertEquals(firstConfirmExpiry, controller.state.value.activeFeedback?.expiresAtMs)
    }

    @Test
    fun selectMenu49ConfirmsFocusedItemAndClearsPendingUp() {
        var clock = 5_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE)),
            nowMs = { clock },
        )

        controller.onDownPressed() // index 1 (Waze)
        controller.onInboundFrame(frame(ServiceType.APP_STOP_ROUTE_REQUEST))

        assertEquals(1, controller.state.value.selectedIndex)
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.CONFIRMED, feedback.kind)
        assertEquals("WAZE", feedback.title)
        assertTrue(feedback.subtitle.contains("SEL"))

        // Subsequent Up within 650 ms must navigate normally (not double-confirm).
        clock += 200L
        controller.onUpPressed()
        assertEquals(0, controller.state.value.selectedIndex)
    }

    @Test
    fun otherNativeSelectMenuFramesEmitDiagnosticWithoutChangingFocus() {
        var clock = 1_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(),
            nowMs = { clock },
        )
        controller.onDownPressed() // index 1

        listOf(
            ServiceType.APP_START_ROUTE_REQUEST,
            ServiceType.APP_SKIP_NEXT_WAYPOINT_REQUEST,
            ServiceType.APP_GO_HOME_REQUEST,
            ServiceType.APP_GO_OFFICE_REQUEST,
        ).forEach { svc ->
            clock += 100L
            controller.onInboundFrame(frame(svc))
            assertEquals(1, controller.state.value.selectedIndex)
            val feedback = controller.state.value.activeFeedback
            assertNotNull(feedback)
            assertEquals(XmaxFeedbackKind.DIAGNOSTIC, feedback.kind)
            assertEquals("SVC $svc", feedback.title)
        }
    }

    @Test
    fun feedbackExpiresAutomaticallyInSnapshot() {
        var clock = 10_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS)),
            nowMs = { clock },
            feedbackDurationMs = 2_500L,
        )

        controller.confirmSelected(XmaxDashController.SOURCE_SELECT_49)
        assertNotNull(controller.snapshot(now = 12_499L).activeFeedback)
        assertNull(controller.snapshot(now = 12_500L).activeFeedback)
    }

    @Test
    fun batteryNowPlayingAndMediaAccessUpdateStateAndVersionCleanly() {
        val controller = XmaxDashController(initialItems = defaultXmaxMenuItems(setOf(PKG_SPOTIFY)))
        val v0 = controller.state.value.version

        controller.updateBattery(XmaxPhoneBattery(percent = 120, isCharging = true))
        val v1 = controller.state.value.version
        assertEquals(XmaxPhoneBattery(100, true), controller.state.value.battery)
        assertTrue(v1 > v0)

        // Identical battery update is a no-op (does not churn JPEG cache)
        controller.updateBattery(XmaxPhoneBattery(percent = 100, isCharging = true))
        assertEquals(v1, controller.state.value.version)

        controller.setMediaAccessGranted(true)
        assertTrue(controller.state.value.mediaAccessGranted)
        val v2 = controller.state.value.version
        assertTrue(v2 > v1)

        controller.updateNowPlaying(XmaxNowPlaying(title = "  Starboy  ", artist = "  The Weeknd ", isPlaying = true))
        val np = controller.state.value.nowPlaying
        assertNotNull(np)
        assertEquals("Starboy", np.title)
        assertEquals("The Weeknd", np.artist)
        assertTrue(np.isPlaying)

        // Blank track title clears Now Playing back to null
        controller.updateNowPlaying(XmaxNowPlaying(title = "   ", artist = "Unknown", isPlaying = true))
        assertNull(controller.state.value.nowPlaying)
    }

    @Test
    fun vehicleSpeedParserHandlesKmhMphAndMalformedPayloadsSilently() {
        val kmh = parseVehicleSpeed(buildVehicleSpeedPayload(68, SpeedUnit.KMH))
        assertNotNull(kmh)
        assertEquals(68, kmh.value)
        assertEquals(SpeedUnit.KMH, kmh.unit)

        val mph = parseVehicleSpeed(buildVehicleSpeedPayload(55, SpeedUnit.MPH))
        assertNotNull(mph)
        assertEquals(55, mph.value)
        assertEquals(SpeedUnit.MPH, mph.unit)

        // Truncated payload
        assertNull(parseVehicleSpeed(byteArrayOf(0, 42)))
        // Implausible speed (> 350)
        assertNull(parseVehicleSpeed(byteArrayOf(0, 0xFF.toByte(), 0x05)))

        val controller = XmaxDashController(initialItems = defaultXmaxMenuItems())
        controller.onInboundFrame(frame(ServiceType.MCU_VEHICLE_SPEED_UPDATE, buildVehicleSpeedPayload(82, SpeedUnit.KMH)))
        assertEquals(82, controller.state.value.speed?.value)
        assertNull(controller.state.value.activeFeedback)
        // Malformed payload must not clobber last valid speed
        controller.onInboundFrame(frame(ServiceType.MCU_VEHICLE_SPEED_UPDATE, byteArrayOf(0)))
        assertEquals(82, controller.state.value.speed?.value)
    }

    @Test
    fun mirrorEngineRoutesInboundButtonsAndSpeedToController() {
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE)),
        )
        val initialInbound = buildHandshakeInbound() +
            NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_OUT_REQUEST, PDT_VALUE, byteArrayOf()) +
            NaviLiteCodec.build(1, ServiceType.MCU_VEHICLE_SPEED_UPDATE, PDT_VALUE, buildVehicleSpeedPayload(74, SpeedUnit.KMH)) +
            NaviLiteCodec.build(1, ServiceType.APP_STOP_ROUTE_REQUEST, PDT_VALUE, byteArrayOf())

        val channel = SimpleReplayChannel(initialInbound)
        val silentScreen = object : ScreenSource {
            override fun start() = Unit
            override fun latestFrame(): ByteArray? = null
            override fun stop() = Unit
        }

        val engine = MirrorEngine(
            channel = channel,
            screen = silentScreen,
            onInboundFrame = controller::onInboundFrame,
        )
        val scope = CoroutineScope(Job())
        engine.start(scope)
        try {
            val ok = waitUntil {
                val s = controller.state.value
                s.selectedIndex == 1 && s.speed?.value == 74 && s.activeFeedback?.kind == XmaxFeedbackKind.CONFIRMED
            }
            assertTrue(ok, "expected MirrorEngine to route Down(52), Speed(65), and Select(49) to XmaxDashController")
        } finally {
            engine.stop()
        }
    }

    private fun buildHandshakeInbound(): ByteArray {
        val secData = ByteArray(16) { 0x0a } // XOR 0x0a -> zeros (safe nonce)
        return NaviLiteCodec.build(1, ServiceType.ESN_UPDATE, PDT_VALUE, "YCCU".encodeToByteArray()) +
            NaviLiteCodec.build(1, ServiceType.AUTH_ACK, PDT_VALUE, byteArrayOf(1)) +
            NaviLiteCodec.build(1, ServiceType.SEC_DATA, PDT_VALUE, secData)
    }

    private fun waitUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
        val deadline = nowMs() + timeoutMs
        while (!condition() && nowMs() < deadline) sleepMs(10)
        return condition()
    }

    private class SimpleReplayChannel(private val initial: ByteArray) : ByteChannel {
        private var offset = 0
        @Volatile private var closed = false
        private val extra = Channel<ByteArray>(Channel.UNLIMITED)

        override fun open() {
            closed = false
        }

        override fun write(bytes: ByteArray) = Unit

        override fun read(buffer: ByteArray): Int {
            while (!closed) {
                if (offset < initial.size) {
                    val n = minOf(buffer.size, initial.size - offset)
                    initial.copyInto(buffer, 0, offset, offset + n)
                    offset += n
                    return n
                }
                val more = extra.tryReceive().getOrNull()
                if (more != null) {
                    val n = minOf(buffer.size, more.size)
                    more.copyInto(buffer, 0, 0, n)
                    return n
                }
                sleepMs(5)
            }
            throw RuntimeException("closed")
        }

        override fun close() {
            closed = true
        }
    }
}
