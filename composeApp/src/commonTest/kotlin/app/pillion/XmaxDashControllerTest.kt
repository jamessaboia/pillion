package app.pillion

import app.pillion.core.ByteChannel
import app.pillion.core.MirrorEngine
import app.pillion.core.NaviFrameView
import app.pillion.core.ScreenSource
import app.pillion.core.nowMs
import app.pillion.core.sleepMs
import app.pillion.core.xmax.DEFAULT_XMAX_ROAD_BAR_TEXT
import app.pillion.core.xmax.PKG_GOOGLE_MAPS
import app.pillion.core.xmax.PKG_SPOTIFY
import app.pillion.core.xmax.PKG_WAZE
import app.pillion.core.xmax.SpeedUnit
import app.pillion.core.xmax.XmaxActionExecutor
import app.pillion.core.xmax.XmaxActionOutcome
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashController
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxDeckMode
import app.pillion.core.xmax.XmaxFeedbackKind
import app.pillion.core.xmax.XmaxManeuverIcon
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.XmaxNavGuidance
import app.pillion.core.xmax.XmaxNowPlaying
import app.pillion.core.xmax.XmaxPhoneBattery
import app.pillion.core.xmax.XmaxSpotifyAction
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
    fun rapidUpOrDownScrollingNeverTriggersAccidentalConfirmation() {
        var clock = 1_000L
        var executedCount = 0
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY)),
            actionExecutor = XmaxActionExecutor { item, _ ->
                executedCount++
                XmaxActionOutcome.Success(item.label.uppercase(), "Opening on phone")
            },
            nowMs = { clock },
        )

        // Rapid consecutive Up presses (even 100 ms apart) must ONLY scroll circularly up.
        repeat(5) {
            clock += 100L
            controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        }
        assertEquals(0, executedCount)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertNull(controller.state.value.activeFeedback)
        // 0 -> 2 -> 1 -> 0 -> 2 -> 1
        assertEquals(1, controller.state.value.selectedIndex)

        // Wait past rock window, then rapid consecutive Down presses must ONLY scroll down.
        clock += 1_000L
        repeat(5) {
            clock += 100L
            controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        }
        assertEquals(0, executedCount)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertNull(controller.state.value.activeFeedback)
        // 1 -> 2 -> 0 -> 1 -> 2 -> 0
        assertEquals(0, controller.state.value.selectedIndex)
    }

    @Test
    fun rockConfirmUpThenDownWithinWindowRestoresAnchorAndConfirms() {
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

        // Rock gesture: Up moves to 0 temporarily; Down within 450 ms naturally lands back on 1 and confirms Waze.
        clock += 600L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(0, controller.state.value.selectedIndex)
        assertNull(controller.state.value.activeFeedback)

        clock += 320L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        assertEquals(1, controller.state.value.selectedIndex)
        assertEquals(listOf(XmaxAppId.WAZE), executed)
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.CONFIRMED, feedback.kind)
        assertEquals("WAZE", feedback.title)
        assertTrue(feedback.subtitle.contains("Opening on phone"))
        assertTrue(feedback.subtitle.contains("▲▼"))
    }

    @Test
    fun downAfterRockWindowExpiresSimplyScrollsWithoutConfirming() {
        var clock = 1_000L
        var executed = 0
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE)),
            actionExecutor = XmaxActionExecutor { item, _ ->
                executed++
                XmaxActionOutcome.Success(item.label.uppercase(), "")
            },
            nowMs = { clock },
            rockConfirmWindowMs = 450L,
        )

        controller.onUpPressed() // 0 -> 2, arms anchor=0
        clock += 500L // > 450 ms overshoot correction
        controller.onDownPressed() // 2 -> 0, must NOT confirm

        assertEquals(0, controller.state.value.selectedIndex)
        assertEquals(0, executed)
        assertNull(controller.state.value.activeFeedback)
    }

    @Test
    fun rockConfirmOnUninstalledAppShowsWarningAndSkipsExecutor() {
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
        clock += 200L
        controller.onDownPressed()

        assertEquals(2, controller.state.value.selectedIndex)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertFalse(called, "actionExecutor must not run for uninstalled apps")
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.WARNING, feedback.kind)
        assertEquals("NO APP", feedback.title)
        assertTrue(feedback.subtitle.contains("Spotify"))
        assertTrue(feedback.subtitle.contains("▲▼"))
    }

    @Test
    fun confirmingInstalledSpotifyEntersSpotifyDeckAndExecutesAllMediaControls() {
        var clock = 1_000L
        val spotifyCalls = mutableListOf<XmaxSpotifyAction>()
        val executor = object : XmaxActionExecutor {
            override fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome =
                XmaxActionOutcome.Success(item.label.uppercase(), "Opened")

            override fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome {
                spotifyCalls += action
                return when (action) {
                    XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> XmaxActionOutcome.Success("PAUSED", "Starboy")
                    XmaxSpotifyAction.NEXT -> XmaxActionOutcome.Success("NEXT TRACK", "Starboy")
                    XmaxSpotifyAction.PREVIOUS -> XmaxActionOutcome.Success("PREV TRACK", "Starboy")
                    XmaxSpotifyAction.BACK -> XmaxActionOutcome.Success("LAUNCHER", "")
                }
            }
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_SPOTIFY)),
            actionExecutor = executor,
            nowMs = { clock },
        )

        // Move to Spotify (index 2) and rock-confirm to enter SPOTIFY_DECK
        controller.onDownPressed()
        controller.onDownPressed()
        assertEquals(XmaxAppId.SPOTIFY, controller.state.value.selectedItem?.id)

        clock += 600L
        controller.onUpPressed()
        clock += 200L
        controller.onDownPressed()

        assertEquals(XmaxDeckMode.SPOTIFY_DECK, controller.state.value.deckMode)
        assertEquals(0, controller.state.value.spotifySelectedIndex)
        assertEquals(XmaxSpotifyAction.TOGGLE_PLAY_PAUSE, controller.state.value.selectedSpotifyAction)

        // Rock-confirm Play/Pause (index 0)
        clock += 600L
        controller.onUpPressed()
        clock += 180L
        controller.onDownPressed()
        assertEquals(listOf(XmaxSpotifyAction.TOGGLE_PLAY_PAUSE), spotifyCalls)
        assertEquals("PAUSED", controller.state.value.activeFeedback?.title)
        assertEquals(XmaxDeckMode.SPOTIFY_DECK, controller.state.value.deckMode)

        // Move down to Next Track (index 1) and rock-confirm
        clock += 600L
        controller.onDownPressed()
        assertEquals(XmaxSpotifyAction.NEXT, controller.state.value.selectedSpotifyAction)
        clock += 600L
        controller.onUpPressed()
        clock += 200L
        controller.onDownPressed()
        assertEquals(listOf(XmaxSpotifyAction.TOGGLE_PLAY_PAUSE, XmaxSpotifyAction.NEXT), spotifyCalls)
        assertEquals("NEXT TRACK", controller.state.value.activeFeedback?.title)

        // Move down to Prev Track (index 2) and confirm via Select (49)
        clock += 600L
        controller.onDownPressed()
        assertEquals(XmaxSpotifyAction.PREVIOUS, controller.state.value.selectedSpotifyAction)
        controller.onInboundFrame(frame(ServiceType.APP_STOP_ROUTE_REQUEST))
        assertEquals(
            listOf(XmaxSpotifyAction.TOGGLE_PLAY_PAUSE, XmaxSpotifyAction.NEXT, XmaxSpotifyAction.PREVIOUS),
            spotifyCalls,
        )
        assertEquals("PREV TRACK", controller.state.value.activeFeedback?.title)

        // Move down to Back (index 3) and rock-confirm -> returns to LAUNCHER focused on Spotify
        clock += 600L
        controller.onDownPressed()
        assertEquals(XmaxSpotifyAction.BACK, controller.state.value.selectedSpotifyAction)
        clock += 600L
        controller.onUpPressed()
        clock += 200L
        controller.onDownPressed()

        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(XmaxAppId.SPOTIFY, controller.state.value.selectedItem?.id)
        assertNull(controller.state.value.activeFeedback)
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
        controller.confirmSelected(XmaxDashController.SOURCE_ROCK_CONFIRM)
        val err = controller.state.value.activeFeedback
        assertNotNull(err)
        assertEquals(XmaxFeedbackKind.WARNING, err.kind)
        assertTrue(err.subtitle.contains("Action failed"))
        assertTrue(err.subtitle.contains("▲▼"))
    }

    @Test
    fun selectMenu49ConfirmsFocusedItemAndClearsPendingRock() {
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

        // Subsequent Down must navigate normally (not rock-confirm).
        clock += 200L
        controller.onDownPressed()
        assertEquals(2, controller.state.value.selectedIndex)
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
    fun roadBarTextFollowsPriorityNavigationOverSpotifyOverDefault() {
        val controller = XmaxDashController(initialItems = defaultXmaxMenuItems(setOf(PKG_SPOTIFY)))
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Paused Spotify stays on default fallback
        controller.updateNowPlaying(XmaxNowPlaying(title = "Starboy", artist = "The Weeknd", isPlaying = false))
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Playing Spotify promotes track to native bottom bar
        controller.updateNowPlaying(XmaxNowPlaying(title = "Starboy", artist = "The Weeknd", isPlaying = true))
        assertEquals("Starboy - The Weeknd", controller.roadBarText.value)

        // Active Google Maps TBT overrides Spotify on native bottom bar
        controller.updateNavigation(
            XmaxNavGuidance(
                distance = "350 m",
                instruction = "Vire à direita na Av. Paulista",
                roadName = "Av. Paulista",
                eta = "12 min",
                maneuver = XmaxManeuverIcon.TURN_RIGHT,
            ),
        )
        assertEquals("350 m · Av. Paulista", controller.roadBarText.value)

        // Clearing navigation falls back smoothly to active Spotify track
        controller.updateNavigation(null)
        assertEquals("Starboy - The Weeknd", controller.roadBarText.value)

        // Clearing Spotify falls back to "XMAX Dash"
        controller.updateNowPlaying(null)
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)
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

        assertNull(parseVehicleSpeed(byteArrayOf(0, 42)))
        assertNull(parseVehicleSpeed(byteArrayOf(0, 0xFF.toByte(), 0x05)))

        val controller = XmaxDashController(initialItems = defaultXmaxMenuItems())
        controller.onInboundFrame(frame(ServiceType.MCU_VEHICLE_SPEED_UPDATE, buildVehicleSpeedPayload(82, SpeedUnit.KMH)))
        assertEquals(82, controller.state.value.speed?.value)
        assertNull(controller.state.value.activeFeedback)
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
        val secData = ByteArray(16) { 0x0a }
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
