package app.pillion

import app.pillion.core.ByteChannel
import app.pillion.core.MirrorEngine
import app.pillion.core.NaviFrameView
import app.pillion.core.ScreenSource
import app.pillion.core.i18n.StringsEn
import app.pillion.core.i18n.StringsPtBr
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
import app.pillion.core.xmax.XmaxShortcutDestination
import app.pillion.core.xmax.XmaxShortcutOutcome
import app.pillion.core.xmax.XmaxSpotifyAction
import app.pillion.core.xmax.XmaxStopRouteOutcome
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

    private class FakeScheduler {
        private data class Entry(val delayMs: Long, val block: () -> Unit, var cancelled: Boolean = false)
        private val pending = mutableListOf<Entry>()
        var lastScheduledDelayMs: Long? = null
            private set

        fun schedule(delayMs: Long, block: () -> Unit): () -> Unit {
            lastScheduledDelayMs = delayMs
            val entry = Entry(delayMs, block)
            pending += entry
            return { entry.cancelled = true }
        }

        fun runAll() {
            val batch = pending.toList()
            pending.clear()
            batch.filterNot { it.cancelled }.forEach { it.block() }
        }
    }

    @Test
    fun launcherDownCyclesCircularlyAndUpConfirmsInOneClick() {
        var clock = 1_000L
        val executed = mutableListOf<XmaxAppId>()
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsEn),
            initialLiveMapReady = true,
            actionExecutor = XmaxActionExecutor { item, _ ->
                executed += item.id
                XmaxActionOutcome.Success(item.label.uppercase(), "Opening on dash…")
            },
            stringsProvider = { StringsEn },
            nowMs = { clock },
        )

        repeat(4) {
            clock += 120L
            controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        }
        assertEquals(0, executed.size)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(XmaxAppId.WAZE, controller.state.value.selectedItem?.id)
        assertNull(controller.state.value.activeFeedback)

        clock += 200L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(listOf(XmaxAppId.WAZE), executed)
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(XmaxAppId.WAZE, controller.state.value.activeLiveMapApp)
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.CONFIRMED, feedback.kind)
        assertEquals("WAZE", feedback.title)
        assertTrue(feedback.subtitle.contains("▲"))
    }

    @Test
    fun select49IsOneWayMenuReturnAndNeverDoubleTogglesFromLauncher() {
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_SPOTIFY), StringsEn),
            stringsProvider = { StringsEn },
        )

        // Focus Spotify and enter via ▲
        controller.onDownPressed()
        controller.onDownPressed()
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.SPOTIFY_DECK, controller.state.value.deckMode)

        // Repeated svc=49 presses (Yamaha submenu staying open) exit once and NEVER re-enter Spotify!
        controller.onInboundFrame(frame(ServiceType.APP_STOP_ROUTE_REQUEST))
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        controller.onInboundFrame(frame(ServiceType.APP_STOP_ROUTE_REQUEST))
        controller.onInboundFrame(frame(ServiceType.APP_STOP_ROUTE_REQUEST))
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(XmaxAppId.SPOTIFY, controller.state.value.selectedItem?.id)
    }

    @Test
    fun liveMapFallbackShowsLocalizedWarningWhenDashServerNotReady() {
        var clock = 2_000L
        var executorCalled = false
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS), StringsPtBr),
            initialLiveMapReady = false,
            actionExecutor = XmaxActionExecutor { _, _ ->
                executorCalled = true
                XmaxActionOutcome.Success("OK", "")
            },
            stringsProvider = { StringsPtBr },
            nowMs = { clock },
        )

        controller.onUpPressed()
        assertFalse(executorCalled)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertNull(controller.state.value.activeLiveMapApp)
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.WARNING, feedback.kind)
        assertEquals(StringsPtBr.tftLiveMapOffTitle, feedback.title)
        assertTrue(feedback.subtitle.contains(StringsPtBr.tftLiveMapOffSubtitle))
    }

    @Test
    fun liveMapToggleWithSelect49PreservesWarmMapAndIgnoresUpDown() {
        var clock = 1_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsEn),
            initialLiveMapReady = true,
            actionExecutor = XmaxActionExecutor { item, _ ->
                XmaxActionOutcome.Success(item.label.uppercase(), "Opening")
            },
            stringsProvider = { StringsEn },
            nowMs = { clock },
        )

        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(XmaxAppId.GOOGLE_MAPS, controller.state.value.activeLiveMapApp)

        clock += 150L
        controller.onUpPressed()
        clock += 180L
        controller.onUpPressed()
        clock += 180L
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(4, controller.lastCadenceStreak)

        clock += 200L
        controller.onDownPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(1, controller.lastCadenceStreak)

        // Single Down followed by a slow Down (> 380 ms) stays safely in LIVE_MAP
        clock += 600L
        controller.onDownPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)

        // Rapid ▼▼ (180 ms) exits LIVE_MAP straight to LAUNCHER without needing Select!
        clock += 180L
        controller.onDownPressed()
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(XmaxAppId.GOOGLE_MAPS, controller.state.value.activeLiveMapApp)
        assertEquals(0, controller.state.value.selectedIndex)
        assertNull(controller.state.value.activeFeedback)

        // Re-enter LIVE_MAP and verify onLiveMapClosed() returns cleanly to LAUNCHER clearing warm map
        clock += 500L
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        controller.onLiveMapClosed()
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertNull(controller.state.value.activeLiveMapApp)
    }

    @Test
    fun confirmingUninstalledAppShowsWarningAndSkipsExecutor() {
        var clock = 2_000L
        var called = false
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS), StringsEn),
            actionExecutor = XmaxActionExecutor { _, _ ->
                called = true
                XmaxActionOutcome.Success("OK", "")
            },
            stringsProvider = { StringsEn },
            nowMs = { clock },
        )

        controller.onDownPressed()
        controller.onDownPressed()
        assertEquals(XmaxAppId.SPOTIFY, controller.state.value.selectedItem?.id)

        controller.onUpPressed()

        assertEquals(2, controller.state.value.selectedIndex)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertFalse(called, "actionExecutor must not run for uninstalled apps")
        val feedback = controller.state.value.activeFeedback
        assertNotNull(feedback)
        assertEquals(XmaxFeedbackKind.WARNING, feedback.kind)
        assertEquals("NO APP", feedback.title)
        assertTrue(feedback.subtitle.contains("Spotify"))
        assertTrue(feedback.subtitle.contains("▲"))
    }

    @Test
    fun spotifyDeckSupportsUpNextSingleDownPlayPauseAndDoubleDownBackWithoutPausing() {
        var clock = 1_000L
        val scheduler = FakeScheduler()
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
                    XmaxSpotifyAction.BACK -> XmaxActionOutcome.Success("MENU", "")
                }
            }
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_SPOTIFY), StringsEn),
            actionExecutor = executor,
            stringsProvider = { StringsEn },
            nowMs = { clock },
            spotifyBackDoubleTapWindowMs = 380L,
            scheduleDelayed = scheduler::schedule,
        )

        // Enter SPOTIFY_DECK via ▼, ▼, ▲
        controller.onDownPressed()
        controller.onDownPressed()
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.SPOTIFY_DECK, controller.state.value.deckMode)

        // 1-click ▲ -> Next Track immediately
        clock += 500L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_IN_REQUEST))
        assertEquals(listOf(XmaxSpotifyAction.NEXT), spotifyCalls)
        assertEquals("NEXT TRACK", controller.state.value.activeFeedback?.title)

        // Single ▼ -> fires Play/Pause once debounce window elapses
        clock += 500L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        assertEquals(listOf(XmaxSpotifyAction.NEXT), spotifyCalls) // deferred while awaiting 2nd tap
        clock += 400L
        scheduler.runAll()
        assertEquals(listOf(XmaxSpotifyAction.NEXT, XmaxSpotifyAction.TOGGLE_PLAY_PAUSE), spotifyCalls)
        assertEquals("PAUSED", controller.state.value.activeFeedback?.title)
        assertTrue(controller.state.value.activeFeedback!!.subtitle.contains("▼"))
        assertEquals(XmaxDeckMode.SPOTIFY_DECK, controller.state.value.deckMode)

        // Rapid ▼▼ (220 ms apart) -> exits to LAUNCHER WITHOUT firing Play/Pause!
        clock += 600L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        clock += 220L
        controller.onInboundFrame(frame(ServiceType.APP_MAP_ZOOM_OUT_REQUEST))
        scheduler.runAll()

        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(XmaxAppId.SPOTIFY, controller.state.value.selectedItem?.id)
        assertNull(controller.state.value.activeFeedback)
        assertEquals(
            listOf(XmaxSpotifyAction.NEXT, XmaxSpotifyAction.TOGGLE_PLAY_PAUSE),
            spotifyCalls,
            "Double-down back must cancel pending Play/Pause",
        )
    }

    @Test
    fun actionExecutorWarningAndExceptionProduceSafeWarningHeroFeedback() {
        var clock = 3_000L
        var shouldThrow = false
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_SPOTIFY), StringsEn),
            initialLiveMapReady = true,
            actionExecutor = XmaxActionExecutor { item, _ ->
                if (shouldThrow) error("boom")
                XmaxActionOutcome.Warning(item.label.uppercase(), "Unlock to open")
            },
            stringsProvider = { StringsEn },
            nowMs = { clock },
        )

        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        val warn = controller.state.value.activeFeedback
        assertNotNull(warn)
        assertEquals(XmaxFeedbackKind.WARNING, warn.kind)
        assertEquals("GOOGLE MAPS", warn.title)
        assertTrue(warn.subtitle.contains("Unlock to open"))
        assertTrue(warn.subtitle.contains("▲"))

        shouldThrow = true
        clock += 500L
        controller.onUpPressed()
        val err = controller.state.value.activeFeedback
        assertNotNull(err)
        assertEquals(XmaxFeedbackKind.WARNING, err.kind)
        assertTrue(err.subtitle.contains("Action failed"))
        assertTrue(err.subtitle.contains("▲"))
    }

    @Test
    fun otherNativeSelectMenuFramesEmitDiagnosticWithoutChangingFocus() {
        var clock = 1_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(strings = StringsEn),
            stringsProvider = { StringsEn },
            nowMs = { clock },
        )
        controller.onDownPressed()

        listOf(
            ServiceType.APP_START_ROUTE_REQUEST,
            ServiceType.APP_SKIP_NEXT_WAYPOINT_REQUEST,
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
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_SPOTIFY), StringsEn),
            stringsProvider = { StringsEn },
        )
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        controller.updateNowPlaying(XmaxNowPlaying(title = "Starboy", artist = "The Weeknd", isPlaying = false))
        assertEquals("|| Paused · Starboy", controller.roadBarText.value)

        controller.updateNowPlaying(XmaxNowPlaying(title = "Starboy", artist = "The Weeknd", isPlaying = true))
        assertEquals("Starboy - The Weeknd", controller.roadBarText.value)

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

        controller.updateNavigation(null)
        assertEquals("Starboy - The Weeknd", controller.roadBarText.value)

        controller.updateNowPlaying(null)
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)
    }

    @Test
    fun feedbackExpiresAutomaticallyInSnapshot() {
        var clock = 10_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS), StringsEn),
            initialLiveMapReady = true,
            stringsProvider = { StringsEn },
            nowMs = { clock },
            feedbackDurationMs = 2_500L,
        )

        controller.onUpPressed()
        assertNotNull(controller.snapshot(now = 12_499L).activeFeedback)
        assertNull(controller.snapshot(now = 12_500L).activeFeedback)
    }

    @Test
    fun batteryNowPlayingAndMediaAccessUpdateStateAndVersionCleanly() {
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_SPOTIFY), StringsEn),
            stringsProvider = { StringsEn },
        )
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

        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(strings = StringsEn),
            stringsProvider = { StringsEn },
        )
        controller.onInboundFrame(frame(ServiceType.MCU_VEHICLE_SPEED_UPDATE, buildVehicleSpeedPayload(82, SpeedUnit.KMH)))
        assertEquals(82, controller.state.value.speed?.value)
        assertNull(controller.state.value.activeFeedback)
        controller.onInboundFrame(frame(ServiceType.MCU_VEHICLE_SPEED_UPDATE, byteArrayOf(0)))
        assertEquals(82, controller.state.value.speed?.value)
    }

    @Test
    fun mirrorEngineRoutesInboundButtonsAndSpeedToController() {
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE), StringsEn),
            initialLiveMapReady = true,
            stringsProvider = { StringsEn },
        )
        val initialInbound = buildHandshakeInbound() +
            NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_OUT_REQUEST, PDT_VALUE, byteArrayOf()) +
            NaviLiteCodec.build(1, ServiceType.MCU_VEHICLE_SPEED_UPDATE, PDT_VALUE, buildVehicleSpeedPayload(74, SpeedUnit.KMH)) +
            NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_IN_REQUEST, PDT_VALUE, byteArrayOf())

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
                s.selectedIndex == 1 &&
                    s.speed?.value == 74 &&
                    s.deckMode == XmaxDeckMode.LIVE_MAP &&
                    s.activeLiveMapApp == XmaxAppId.WAZE
            }
            assertTrue(ok, "expected MirrorEngine to route Down(52), Speed(65), and Up(51) to XmaxDashController")
        } finally {
            engine.stop()
        }
    }

    @Test
    fun nowPlayingAlbumArtUpdatesIncrementVersionAndRespectContentEquality() {
        val controller = XmaxDashController(stringsProvider = { StringsEn })
        val artV1 = byteArrayOf(1, 2, 3, 4)
        val artV1Copy = byteArrayOf(1, 2, 3, 4)
        val artV2 = byteArrayOf(9, 8, 7, 6)

        controller.updateNowPlaying(
            XmaxNowPlaying(title = "Track A", artist = "Artist A", isPlaying = true, albumArtBytes = artV1),
        )
        val vAfterFirst = controller.state.value.version
        assertTrue(controller.state.value.nowPlaying?.albumArtBytes?.contentEquals(artV1) == true)

        // Structurally identical album art bytes must NOT cause a spurious redraw/version bump
        controller.updateNowPlaying(
            XmaxNowPlaying(title = "Track A", artist = "Artist A", isPlaying = true, albumArtBytes = artV1Copy),
        )
        assertEquals(vAfterFirst, controller.state.value.version)

        // New album art bytes MUST bump version and update state
        controller.updateNowPlaying(
            XmaxNowPlaying(title = "Track A", artist = "Artist A", isPlaying = true, albumArtBytes = artV2),
        )
        assertTrue(controller.state.value.version > vAfterFirst)
        assertTrue(controller.state.value.nowPlaying?.albumArtBytes?.contentEquals(artV2) == true)
    }

    @Test
    fun liveMapSupportsSpotifyUpNextSingleDownPlayPauseAndResumeWithRoadBarFlash() {
        var clock = 1_000L
        val scheduler = FakeScheduler()
        val spotifyCalls = mutableListOf<XmaxSpotifyAction>()
        val executor = object : XmaxActionExecutor {
            override fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome =
                XmaxActionOutcome.Success(item.label.uppercase(), "Abrindo")

            override fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome {
                spotifyCalls += action
                return XmaxActionOutcome.Success("OK", "")
            }
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsPtBr),
            initialLiveMapReady = true,
            actionExecutor = executor,
            stringsProvider = { StringsPtBr },
            nowMs = { clock },
            scheduleDelayed = scheduler::schedule,
        )

        // Enter LIVE_MAP on Google Maps
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)

        // Without any Spotify track loaded, ▲ and single ▼ are safe no-ops
        clock += 600L
        controller.onUpPressed()
        clock += 600L
        controller.onDownPressed()
        scheduler.runAll()
        assertTrue(spotifyCalls.isEmpty())
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)

        // Load a playing Spotify track -> single ▲ (after debounce) skips and flashes svc=3 roadBarText
        controller.updateNowPlaying(XmaxNowPlaying(title = "Blinding Lights", artist = "The Weeknd", isPlaying = true))
        assertEquals("Blinding Lights - The Weeknd", controller.roadBarText.value)

        clock += 600L
        controller.onUpPressed()
        assertTrue(spotifyCalls.isEmpty()) // waiting debounce for ▲▲ peek-ahead
        scheduler.runAll()
        assertEquals(listOf(XmaxSpotifyAction.NEXT), spotifyCalls)
        assertEquals(StringsPtBr.roadBarNextTrack, controller.roadBarText.value)
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)

        // New track metadata supersedes ">> Próxima faixa" with a 3 s new-track reveal
        controller.updateNowPlaying(XmaxNowPlaying(title = "Starboy", artist = "The Weeknd", isPlaying = true))
        assertEquals("> Starboy - The Weeknd", controller.roadBarText.value)
        assertEquals(XmaxDashController.ROAD_BAR_TRACK_CHANGE_FLASH_DURATION_MS, scheduler.lastScheduledDelayMs)
        scheduler.runAll()
        assertEquals("Starboy - The Weeknd", controller.roadBarText.value)

        // Single ▼ (after debounce) pauses Spotify and flashes "|| Pausado · Baixo=Play" (2 s) on svc=3
        clock += 600L
        controller.onDownPressed()
        assertEquals(listOf(XmaxSpotifyAction.NEXT), spotifyCalls) // still waiting debounce
        scheduler.runAll()
        assertEquals(listOf(XmaxSpotifyAction.NEXT, XmaxSpotifyAction.TOGGLE_PLAY_PAUSE), spotifyCalls)
        assertEquals("|| Pausado · Baixo=Play", controller.roadBarText.value)
        assertEquals(XmaxDashController.ROAD_BAR_PAUSE_FLASH_DURATION_MS, scheduler.lastScheduledDelayMs)
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)

        // Spotify confirms paused state; once flash expires (no Maps TBT), bar keeps "|| Pausado · Starboy"
        controller.updateNowPlaying(XmaxNowPlaying(title = "Starboy", artist = "The Weeknd", isPlaying = false))
        assertEquals("|| Pausado · Baixo=Play", controller.roadBarText.value)
        scheduler.runAll()
        assertEquals("|| Pausado · Starboy", controller.roadBarText.value)

        // When Spotify is PAUSED (nowPlaying != null, isPlaying == false), single ▼ resumes Play!
        clock += 600L
        controller.onDownPressed()
        scheduler.runAll()
        assertEquals(
            listOf(XmaxSpotifyAction.NEXT, XmaxSpotifyAction.TOGGLE_PLAY_PAUSE, XmaxSpotifyAction.TOGGLE_PLAY_PAUSE),
            spotifyCalls,
        )
        assertEquals("> Starboy - The Weeknd", controller.roadBarText.value)
    }

    @Test
    fun trackChangeRevealsNewSongForThreeSecondsOverActiveGoogleMapsTbtAndRestoresRoad() {
        var clock = 1_000L
        val scheduler = FakeScheduler()
        val executor = object : XmaxActionExecutor {
            override fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome =
                XmaxActionOutcome.Success(item.label.uppercase(), "Abrindo")

            override fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome =
                XmaxActionOutcome.Success("OK", "")
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_SPOTIFY), StringsPtBr),
            initialLiveMapReady = true,
            actionExecutor = executor,
            stringsProvider = { StringsPtBr },
            nowMs = { clock },
            scheduleDelayed = scheduler::schedule,
        )

        controller.onUpPressed()
        controller.updateNavigation(
            XmaxNavGuidance(
                distance = "400 m",
                instruction = "Vire à direita",
                roadName = "Av. Brasil",
                maneuver = XmaxManeuverIcon.TURN_RIGHT,
            ),
        )
        controller.updateNowPlaying(XmaxNowPlaying(title = "Track One", artist = "Artist A", isPlaying = true))
        // Initial track attachment does not override active Maps TBT
        assertEquals("400 m · Av. Brasil", controller.roadBarText.value)

        // 1) Manual skip via single ▲ (after debounce) shows ">> Próxima faixa", then 3 s new track name, then restores Maps road
        clock += 500L
        controller.onUpPressed()
        scheduler.runAll()
        assertEquals(StringsPtBr.roadBarNextTrack, controller.roadBarText.value)

        controller.updateNowPlaying(XmaxNowPlaying(title = "Track Two", artist = "Artist B", isPlaying = true))
        assertEquals("> Track Two - Artist B", controller.roadBarText.value)
        assertEquals(XmaxDashController.ROAD_BAR_TRACK_CHANGE_FLASH_DURATION_MS, scheduler.lastScheduledDelayMs)

        scheduler.runAll()
        assertEquals("400 m · Av. Brasil", controller.roadBarText.value)

        // 2) Automatic playlist track change also reveals new song for 3 s, then restores Maps road
        controller.updateNowPlaying(XmaxNowPlaying(title = "Track Three", artist = "", isPlaying = true))
        assertEquals("> Track Three", controller.roadBarText.value)
        assertEquals(XmaxDashController.ROAD_BAR_TRACK_CHANGE_FLASH_DURATION_MS, scheduler.lastScheduledDelayMs)

        scheduler.runAll()
        assertEquals("400 m · Av. Brasil", controller.roadBarText.value)
    }

    @Test
    fun lowPhoneBatteryFiresOneShotAlertPerThresholdInLiveMapWithChargingAndHysteresisReset() {
        val scheduler = FakeScheduler()
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE), StringsPtBr),
            initialLiveMapReady = true,
            stringsProvider = { StringsPtBr },
            scheduleDelayed = scheduler::schedule,
        )

        // In LAUNCHER (battery already visible in top strip), no svc=3 flash fires
        controller.updateBattery(XmaxPhoneBattery(percent = 18, isCharging = false))
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Enter LIVE_MAP (Waze)
        controller.onDownPressed()
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)

        // Crossing <= 20% while discharging triggers a single 4 s svc=3 alert
        controller.updateBattery(XmaxPhoneBattery(percent = 20, isCharging = false))
        assertEquals("! Bateria celular 20%", controller.roadBarText.value)
        assertEquals(XmaxDashController.ROAD_BAR_BATTERY_FLASH_DURATION_MS, scheduler.lastScheduledDelayMs)
        scheduler.runAll()
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Subsequent 19% / 15% updates do NOT spam again
        controller.updateBattery(XmaxPhoneBattery(percent = 19, isCharging = false))
        controller.updateBattery(XmaxPhoneBattery(percent = 15, isCharging = false))
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Crossing <= 10% triggers the 10% alert once
        controller.updateBattery(XmaxPhoneBattery(percent = 10, isCharging = false))
        assertEquals("! Bateria celular 10%", controller.roadBarText.value)
        scheduler.runAll()
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        controller.updateBattery(XmaxPhoneBattery(percent = 9, isCharging = false))
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)

        // Plugging in resets latches; unplugging again at 20% re-arms cleanly
        controller.updateBattery(XmaxPhoneBattery(percent = 20, isCharging = true))
        assertEquals(DEFAULT_XMAX_ROAD_BAR_TEXT, controller.roadBarText.value)
        controller.updateBattery(XmaxPhoneBattery(percent = 20, isCharging = false))
        assertEquals("! Bateria celular 20%", controller.roadBarText.value)
    }

    @Test
    fun liveMapGlovedDoubleDownWithin450msCancelsPlayPauseAndExitsToLauncher() {
        var clock = 1_000L
        val scheduler = FakeScheduler()
        val spotifyCalls = mutableListOf<XmaxSpotifyAction>()
        val executor = object : XmaxActionExecutor {
            override fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome =
                XmaxActionOutcome.Success(item.label.uppercase(), "Opening")

            override fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome {
                spotifyCalls += action
                return XmaxActionOutcome.Success("OK", "")
            }
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsEn),
            initialLiveMapReady = true,
            actionExecutor = executor,
            stringsProvider = { StringsEn },
            nowMs = { clock },
            scheduleDelayed = scheduler::schedule,
        )
        controller.updateNowPlaying(XmaxNowPlaying(title = "Starboy", artist = "The Weeknd", isPlaying = true))
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)

        // Gloved ▼▼ spaced 420 ms apart (inside 450 ms default window) exits WITHOUT pausing Spotify
        clock += 600L
        controller.onDownPressed()
        clock += 420L
        controller.onDownPressed()
        scheduler.runAll()

        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertTrue(spotifyCalls.isEmpty(), "Double-down exit from LIVE_MAP must cancel pending Play/Pause")
    }

    @Test
    fun liveMapStartTimeoutReturnsToLauncherWithWarningFeedback() {
        var clock = 5_000L
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE), StringsPtBr),
            initialLiveMapReady = true,
            actionExecutor = XmaxActionExecutor { item, _ ->
                XmaxActionOutcome.Success(item.label.uppercase(), "Abrindo")
            },
            stringsProvider = { StringsPtBr },
            nowMs = { clock },
        )

        // Focus Waze and enter LIVE_MAP
        controller.onDownPressed()
        controller.onUpPressed()
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(XmaxAppId.WAZE, controller.state.value.activeLiveMapApp)

        // Startup timeout aborts back to LAUNCHER with warning & keeps Waze focused
        clock += 6_000L
        controller.onLiveMapStartTimeout()
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertNull(controller.state.value.activeLiveMapApp)
        assertEquals(1, controller.state.value.selectedIndex)
        val warn = controller.state.value.activeFeedback
        assertNotNull(warn)
        assertEquals(XmaxFeedbackKind.WARNING, warn.kind)
        assertEquals(StringsPtBr.tftLiveMapTimeoutTitle, warn.title)
        assertEquals(StringsPtBr.tftLiveMapTimeoutSubtitle, warn.subtitle)
    }

    @Test
    fun auto_enter_live_map_promotes_from_launcher_and_respects_spotify_deck_and_readiness() {
        var now = 1_000L
        val items = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsPtBr)
        val controller = XmaxDashController(
            initialItems = items,
            initialLiveMapReady = false,
            stringsProvider = { StringsPtBr },
            nowMs = { now },
        )

        // Cannot auto-enter when Live Map helper is not ready
        assertFalse(controller.autoEnterLiveMap(XmaxAppId.GOOGLE_MAPS))
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)

        controller.setLiveMapReady(true)
        // Spotify is not a Live Map target
        assertFalse(controller.autoEnterLiveMap(XmaxAppId.SPOTIFY))

        // Enter SPOTIFY_DECK: auto-promote must NOT hijack Spotify deck
        controller.onDownPressed() // Waze
        controller.onDownPressed() // Spotify
        controller.onUpPressed() // Enter SPOTIFY_DECK
        assertEquals(XmaxDeckMode.SPOTIFY_DECK, controller.state.value.deckMode)
        assertFalse(controller.autoEnterLiveMap(XmaxAppId.WAZE))
        assertEquals(XmaxDeckMode.SPOTIFY_DECK, controller.state.value.deckMode)

        // Return to LAUNCHER -> autoEnterLiveMap(WAZE) focuses Waze and enters LIVE_MAP
        controller.confirmSelected()
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertTrue(controller.autoEnterLiveMap(XmaxAppId.WAZE))
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(XmaxAppId.WAZE, controller.state.value.activeLiveMapApp)
        assertEquals(XmaxAppId.WAZE, controller.state.value.selectedItem?.id)
        assertEquals(StringsPtBr.tftLiveMapOpeningSubtitle, controller.state.value.activeFeedback?.subtitle)
    }

    @Test
    fun manual_live_map_exit_invokes_callback_only_on_user_exit() {
        var now = 1_000L
        var manualExits = 0
        val items = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsPtBr)
        val controller = XmaxDashController(
            initialItems = items,
            initialLiveMapReady = true,
            stringsProvider = { StringsPtBr },
            nowMs = { now },
            scheduleDelayed = { _, _ -> {} },
            onManualLiveMapExit = { manualExits++ },
        )

        // Enter LIVE_MAP -> exit via double-down (▼▼) increments manualExits
        assertTrue(controller.autoEnterLiveMap(XmaxAppId.GOOGLE_MAPS))
        controller.onDownPressed()
        now += 150L
        controller.onDownPressed()
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(1, manualExits)

        // Enter LIVE_MAP -> exit via svc=49 increments manualExits
        assertTrue(controller.autoEnterLiveMap(XmaxAppId.WAZE))
        controller.confirmSelected()
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(2, manualExits)

        // System demote / close must NOT trigger manual exit suppression
        assertTrue(controller.autoEnterLiveMap(XmaxAppId.GOOGLE_MAPS))
        controller.onLiveMapDemoted()
        assertEquals(2, manualExits)

        assertTrue(controller.autoEnterLiveMap(XmaxAppId.GOOGLE_MAPS))
        controller.onLiveMapClosed()
        assertEquals(2, manualExits)
    }

    @Test
    fun thermalAlertFlashesOnceAt43And46WithCoolingHysteresisAndPtBrAndEnCopy() {
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsPtBr),
            initialLiveMapReady = true,
            stringsProvider = { StringsPtBr },
            scheduleDelayed = { delayMs, block ->
                scheduled += delayMs to block
                {}
            },
        )
        controller.updateNowPlaying(XmaxNowPlaying(title = "Blinding Lights", artist = "The Weeknd", isPlaying = true))
        assertEquals("Blinding Lights - The Weeknd", controller.roadBarText.value)

        // Below 43.0 C -> no alert
        controller.updateBattery(XmaxPhoneBattery(percent = 80, isCharging = true, temperatureTenthsC = 425))
        assertEquals("Blinding Lights - The Weeknd", controller.roadBarText.value)

        // Crossing 43.0 C -> 1-shot warm alert for 4.0 s (even in LAUNCHER & while charging in glovebox)
        controller.updateBattery(XmaxPhoneBattery(percent = 80, isCharging = true, temperatureTenthsC = 432))
        assertEquals("! Celular quente 43C", controller.roadBarText.value)
        assertEquals(XmaxDashController.ROAD_BAR_THERMAL_FLASH_DURATION_MS, scheduled.last().first)

        // Flash expires -> restores normal bar
        scheduled.removeLast().second.invoke()
        assertEquals("Blinding Lights - The Weeknd", controller.roadBarText.value)

        // Staying warm (44.0 C / 41.0 C) does NOT spam
        controller.updateBattery(XmaxPhoneBattery(percent = 79, isCharging = true, temperatureTenthsC = 440))
        assertEquals("Blinding Lights - The Weeknd", controller.roadBarText.value)
        controller.updateBattery(XmaxPhoneBattery(percent = 79, isCharging = true, temperatureTenthsC = 410))
        controller.updateBattery(XmaxPhoneBattery(percent = 78, isCharging = true, temperatureTenthsC = 435))
        assertEquals("Blinding Lights - The Weeknd", controller.roadBarText.value)

        // Crossing 46.0 C -> 1-shot critical heat alert
        controller.updateBattery(XmaxPhoneBattery(percent = 78, isCharging = true, temperatureTenthsC = 465))
        assertEquals("! ALERTA CALOR 46C", controller.roadBarText.value)
        scheduled.removeLast().second.invoke()
        assertEquals("Blinding Lights - The Weeknd", controller.roadBarText.value)

        // Cooling below 40.0 C resets both warm and hot hysteresis
        controller.updateBattery(XmaxPhoneBattery(percent = 77, isCharging = false, temperatureTenthsC = 395))
        controller.updateBattery(XmaxPhoneBattery(percent = 76, isCharging = false, temperatureTenthsC = 430))
        assertEquals("! Celular quente 43C", controller.roadBarText.value)

        // Verify EN copy as well
        val enController = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS), StringsEn),
            stringsProvider = { StringsEn },
            scheduleDelayed = { _, _ -> {} },
        )
        enController.updateBattery(XmaxPhoneBattery(percent = 65, isCharging = true, temperatureTenthsC = 431))
        assertEquals("! Phone warm 43C", enController.roadBarText.value)
        enController.updateBattery(XmaxPhoneBattery(percent = 64, isCharging = true, temperatureTenthsC = 468))
        assertEquals("! HEAT ALERT 46C", enController.roadBarText.value)
    }

    @Test
    fun selectShortcuts53And54LaunchHomeAndWorkRoutesAndHandleWarningsCleanly() {
        var now = 2_000L
        val launched = mutableListOf<XmaxShortcutDestination>()
        var failMissingAddress = false
        val executor = object : XmaxActionExecutor {
            override fun execute(item: XmaxMenuItem, state: XmaxDashState) =
                XmaxActionOutcome.Success(item.label.uppercase(), "")

            override fun navigateToShortcut(
                destination: XmaxShortcutDestination,
                state: XmaxDashState,
            ): XmaxShortcutOutcome {
                launched += destination
                if (failMissingAddress) {
                    return XmaxShortcutOutcome.Warning(
                        title = StringsPtBr.tftShortcutHomeNotSetTitle,
                        subtitle = StringsPtBr.tftShortcutNotSetSubtitle,
                        roadBarFlash = StringsPtBr.roadBarHomeNotSet,
                    )
                }
                return when (destination) {
                    XmaxShortcutDestination.HOME -> XmaxShortcutOutcome.Started(
                        appId = XmaxAppId.WAZE,
                        title = StringsPtBr.tftShortcutGoingHome,
                        subtitle = "Waze",
                        roadBarFlash = StringsPtBr.roadBarGoingHome,
                    )
                    XmaxShortcutDestination.WORK -> XmaxShortcutOutcome.Started(
                        appId = XmaxAppId.GOOGLE_MAPS,
                        title = StringsPtBr.tftShortcutGoingWork,
                        subtitle = "Google Maps",
                        roadBarFlash = StringsPtBr.roadBarGoingWork,
                    )
                }
            }
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsPtBr),
            initialLiveMapReady = false,
            actionExecutor = executor,
            stringsProvider = { StringsPtBr },
            nowMs = { now },
            scheduleDelayed = { _, _ -> {} },
        )

        // When Live Map is off -> shows clear warning & stays in LAUNCHER
        controller.simulateNativeMenuCommand(ServiceType.APP_GO_HOME_REQUEST)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(StringsPtBr.tftLiveMapOffTitle, controller.state.value.activeFeedback?.title)
        assertEquals(StringsPtBr.roadBarLiveMapOff, controller.roadBarText.value)
        assertTrue(launched.isEmpty())

        // Enable Live Map -> svc=53 launches Home in Waze & focuses Waze
        controller.setLiveMapReady(true)
        controller.simulateNativeMenuCommand(ServiceType.APP_GO_HOME_REQUEST)
        assertEquals(listOf(XmaxShortcutDestination.HOME), launched)
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(XmaxAppId.WAZE, controller.state.value.activeLiveMapApp)
        assertEquals(XmaxAppId.WAZE, controller.state.value.selectedItem?.id)
        assertEquals(StringsPtBr.tftShortcutGoingHome, controller.state.value.activeFeedback?.title)
        assertEquals(StringsPtBr.roadBarGoingHome, controller.roadBarText.value)

        // Missing address warning while already in LIVE_MAP flashes svc=3 without kicking off the map
        failMissingAddress = true
        controller.simulateNativeMenuCommand(ServiceType.APP_GO_HOME_REQUEST)
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(StringsPtBr.roadBarHomeNotSet, controller.roadBarText.value)

        // svc=54 launches Work in Google Maps
        failMissingAddress = false
        controller.simulateNativeMenuCommand(ServiceType.APP_GO_OFFICE_REQUEST)
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(XmaxAppId.GOOGLE_MAPS, controller.state.value.activeLiveMapApp)
        assertEquals(StringsPtBr.tftShortcutGoingWork, controller.state.value.activeFeedback?.title)
        assertEquals(StringsPtBr.roadBarGoingWork, controller.roadBarText.value)
    }

    @Test
    fun select49StopsActiveRouteAndIsIdempotentWhenIdleInLauncher() {
        var now = 3_000L
        var stopCalls = 0
        var manualExits = 0
        val executor = object : XmaxActionExecutor {
            override fun execute(item: XmaxMenuItem, state: XmaxDashState) =
                XmaxActionOutcome.Success(item.label.uppercase(), "")

            override fun stopActiveRoute(state: XmaxDashState): XmaxStopRouteOutcome {
                stopCalls++
                return if (state.deckMode == XmaxDeckMode.LIVE_MAP || state.navGuidance != null) {
                    XmaxStopRouteOutcome.Stopped(
                        title = StringsPtBr.tftRouteStoppedTitle,
                        subtitle = StringsPtBr.tftRouteStoppedSubtitle,
                        roadBarFlash = StringsPtBr.roadBarRouteStopped,
                    )
                } else {
                    XmaxStopRouteOutcome.NoActiveRoute
                }
            }
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsPtBr),
            initialLiveMapReady = true,
            actionExecutor = executor,
            stringsProvider = { StringsPtBr },
            nowMs = { now },
            scheduleDelayed = { _, _ -> {} },
            onManualLiveMapExit = { manualExits++ },
        )

        // Idle in LAUNCHER -> svc=49 is safe no-op (no accidental Spotify/Maps launch)
        controller.simulateNativeMenuCommand(ServiceType.APP_STOP_ROUTE_REQUEST)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(0, manualExits)

        // Active route in LIVE_MAP -> svc=49 stops route, returns to LAUNCHER with Hero + svc=3 feedback
        assertTrue(controller.autoEnterLiveMap(XmaxAppId.GOOGLE_MAPS))
        controller.simulateNativeMenuCommand(ServiceType.APP_STOP_ROUTE_REQUEST)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(null, controller.state.value.activeLiveMapApp)
        assertEquals(StringsPtBr.tftRouteStoppedTitle, controller.state.value.activeFeedback?.title)
        assertEquals(StringsPtBr.roadBarRouteStopped, controller.roadBarText.value)
        assertEquals(1, manualExits)

        // Pressing svc=49 a second time (Yamahas open submenu) stays safely in LAUNCHER
        controller.simulateNativeMenuCommand(ServiceType.APP_STOP_ROUTE_REQUEST)
        assertEquals(XmaxDeckMode.LAUNCHER, controller.state.value.deckMode)
        assertEquals(1, manualExits)
        assertTrue(stopCalls >= 2)
    }

    @Test
    fun doubleUpInLiveMapTriggersPeekAheadZoomOutWithoutSkippingSpotifyWhileSingleUpSkipsAfterDebounce() {
        var now = 5_000L
        val scheduler = FakeScheduler()
        val spotifyActions = mutableListOf<XmaxSpotifyAction>()
        var zoomOutCount = 0
        val executor = object : XmaxActionExecutor {
            override fun execute(item: XmaxMenuItem, state: XmaxDashState) =
                XmaxActionOutcome.Success(item.label.uppercase(), "")

            override fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome {
                spotifyActions += action
                return XmaxActionOutcome.Success("OK", "")
            }

            override fun zoomOutLiveMap(state: XmaxDashState): XmaxActionOutcome {
                zoomOutCount++
                return XmaxActionOutcome.Success(StringsPtBr.roadBarPeekAhead, "")
            }
        }
        val controller = XmaxDashController(
            initialItems = defaultXmaxMenuItems(setOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY), StringsPtBr),
            initialLiveMapReady = true,
            actionExecutor = executor,
            stringsProvider = { StringsPtBr },
            nowMs = { now },
            scheduleDelayed = scheduler::schedule,
        )
        controller.updateNowPlaying(XmaxNowPlaying(title = "Song A", artist = "Artist", isPlaying = true))
        assertTrue(controller.autoEnterLiveMap(XmaxAppId.GOOGLE_MAPS))

        // Rapid ▲▲ (180 ms) -> triggers zoom out immediately, cancels Next Track, flashes svc=3, stays in LIVE_MAP
        controller.onUpPressed()
        now += 180L
        controller.onUpPressed()
        assertEquals(1, zoomOutCount)
        assertTrue(spotifyActions.isEmpty())
        assertEquals(XmaxDeckMode.LIVE_MAP, controller.state.value.deckMode)
        assertEquals(StringsPtBr.roadBarPeekAhead, controller.roadBarText.value)
        // Expiring scheduled callbacks confirms Next Track stayed cancelled and flash restores song bar
        scheduler.runAll()
        assertTrue(spotifyActions.isEmpty())
        assertEquals("Song A - Artist", controller.roadBarText.value)

        // Single ▲ -> waits debounce, then fires Spotify Next Track
        now += 600L
        controller.onUpPressed()
        assertTrue(spotifyActions.isEmpty())
        scheduler.runAll()
        assertEquals(listOf(XmaxSpotifyAction.NEXT), spotifyActions)
        assertEquals(1, zoomOutCount)

        // Also works with NO Spotify playing (nowPlaying == null)
        controller.updateNowPlaying(null)
        now += 600L
        controller.onUpPressed()
        now += 150L
        controller.onUpPressed()
        assertEquals(2, zoomOutCount)
        assertEquals(StringsPtBr.roadBarPeekAhead, controller.roadBarText.value)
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
