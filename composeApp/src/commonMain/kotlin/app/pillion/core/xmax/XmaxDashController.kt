package app.pillion.core.xmax

import app.pillion.core.Logger
import app.pillion.core.NaviFrameView
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import app.pillion.core.nowMs as platformNowMs
import app.pillion.protocol.ServiceType
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Pure, thread-safe state machine driving the dedicated XMAX Dash Coolwalk & Live Map cockpit.
 *
 * Glove-safe handlebar ergonomics (never relies on Yamaha's Select menu for Spotify controls):
 * - [XmaxDeckMode.LAUNCHER] (3 items: Google Maps, Waze, Spotify):
 *   - `svc=52` (▼ Down): cycles focus circularly downward (`0 → 1 → 2 → 0`, max 2 clicks).
 *   - `svc=51` (▲ Up): immediately opens/confirms the focused item without leaving the canvas.
 *   - `svc=49` (Hold Select → Stop Route): stays safely in `LAUNCHER` (1-way menu return prevents
 *     accidental double-toggles when Yamaha's native submenu stays open).
 * - [XmaxDeckMode.SPOTIFY_DECK] (in-canvas direct media controls):
 *   - `svc=51` (▲ Up): Next Track immediately.
 *   - `svc=52` (▼ Down, single click): Play / Pause after a short [spotifyBackDoubleTapWindowMs]
 *     debounce window so a rapid double-click never pauses music.
 *   - `svc=52` + `svc=52` (▼▼ rapid double-click ≤ [spotifyBackDoubleTapWindowMs]): immediately
 *     exits back to [XmaxDeckMode.LAUNCHER] without leaving the canvas or touching Select.
 *   - `svc=49` (Hold Select → Stop Route): also exits cleanly back to [XmaxDeckMode.LAUNCHER].
 * - [XmaxDeckMode.LIVE_MAP] (real Google Maps / Waze via `DashServer` `VirtualDisplay`):
 *   - `svc=51` (▲ Up): Next Track when Spotify has an active/paused track (`nowPlaying != null`),
 *     flashing confirmation on the native Yamaha `svc=3` bottom bar without hiding the map.
 *   - `svc=52` (▼ Down, single click): Play / Pause (also resumes if paused) after
 *     [spotifyBackDoubleTapWindowMs] debounce when `nowPlaying != null`, flashing on `svc=3`.
 *   - `svc=52` + `svc=52` (▼▼ rapid double-click ≤ [spotifyBackDoubleTapWindowMs]): cancels any
 *     pending single-down Play/Pause and returns immediately to [XmaxDeckMode.LAUNCHER].
 *   - `svc=49` (Hold Select → Stop Route): switches back to [XmaxDeckMode.LAUNCHER] immediately
 *     while keeping the map warm on the virtual display (no phone wake in pocket).
 */
class XmaxDashController(
    initialItems: List<XmaxMenuItem> = defaultXmaxMenuItems(),
    isPreview: Boolean = false,
    initialLiveMapReady: Boolean = false,
    private val actionExecutor: XmaxActionExecutor = DEFAULT_ACTION_EXECUTOR,
    private val stringsProvider: () -> Strings = { AppStrings.current() },
    private val nowMs: () -> Long = { platformNowMs() },
    private val feedbackDurationMs: Long = DEFAULT_FEEDBACK_DURATION_MS,
    private val spotifyBackDoubleTapWindowMs: Long = DEFAULT_SPOTIFY_BACK_DOUBLE_TAP_WINDOW_MS,
    private val rainAlertCooldownMs: Long = DEFAULT_RAIN_ALERT_COOLDOWN_MS,
    private val scheduleDelayed: (delayMs: Long, block: () -> Unit) -> () -> Unit = ::defaultScheduleDelayed,
    private val onManualLiveMapExit: () -> Unit = {},
    private val localClockProvider: () -> Pair<Int, Int>? = { null },
    private val sunsetAlertsEnabledProvider: () -> Boolean = { true },
    private val breakReminderMinutesProvider: () -> Int = { XmaxTouringCopilot.DEFAULT_BREAK_INTERVAL_MINUTES },
    initialFuelRiddenMeters: Long = 0L,
    initialFuelLastResetAtMs: Long = 0L,
    private val fuelEnabledProvider: () -> Boolean = { true },
    private val fuelTankRangeKmProvider: () -> Int = { XmaxFuelAssistant.DEFAULT_TANK_RANGE_KM },
    private val onFuelRiddenMetersPersist: (Long) -> Unit = {},
    private val onFuelAlertTriggered: ((XmaxFuelAlert) -> Unit)? = null,
) {
    private val _state = MutableStateFlow(
        XmaxDashState(
            items = initialItems,
            selectedIndex = 0,
            liveMapReady = initialLiveMapReady,
            isPreview = isPreview,
        ),
    )
    val state: StateFlow<XmaxDashState> = _state.asStateFlow()

    private val _roadBarText = MutableStateFlow(formatXmaxRoadBarText(_state.value, stringsProvider()))
    /** Live string mirrored to Yamaha's native bottom bar (`CUR_ROAD_NAME_UPDATE svc=3`). */
    val roadBarText: StateFlow<String> = _roadBarText.asStateFlow()

    private val _fuelRiddenMeters = MutableStateFlow(initialFuelRiddenMeters.coerceAtLeast(0L))
    /** Live ridden meters since the last "Full tank" reset (observed by Phone Home only). */
    val fuelRiddenMeters: StateFlow<Long> = _fuelRiddenMeters.asStateFlow()

    private val spotifyDownLock = Any()
    private var pendingSpotifyDownSeq: Long = 0L
    private var pendingSpotifyDownAtMs: Long? = null
    private var pendingSpotifyDownCancel: (() -> Unit)? = null

    private val liveMapUpLock = Any()
    private var pendingLiveMapUpSeq: Long = 0L
    private var pendingLiveMapUpAtMs: Long? = null
    private var pendingLiveMapUpCancel: (() -> Unit)? = null

    private val roadBarFlashLock = Any()
    private var roadBarFlashSeq: Long = 0L
    private var roadBarFlashText: String? = null
    private var roadBarFlashCancel: (() -> Unit)? = null

    private val batteryAlertLock = Any()
    private var warnedBattery20 = false
    private var warnedBattery10 = false
    private var warnedTempWarm = false
    private var warnedTempHot = false

    private val weatherAlertLock = Any()
    private var lastRainAlertAtMs: Long? = null

    private val touringAlertLock = Any()
    private val sunsetAlertTracker = XmaxSunsetAlertTracker()
    private val breakReminderTracker = XmaxBreakReminderTracker()
    private val fuelTracker = XmaxFuelTracker(
        initialRiddenMeters = initialFuelRiddenMeters,
        initialLastResetAtMs = initialFuelLastResetAtMs,
    )

    @Volatile private var lastNavButtonAtMs: Long? = null
    @Volatile private var lastNavServiceType: Int? = null
    @Volatile private var burstStartAtMs: Long? = null
    @Volatile private var sameButtonStreak: Int = 0

    /** Exposed for unit tests verifying Hold-▲/▼ cadence burst tracking. */
    val lastCadenceStreak: Int
        get() = sameButtonStreak

    /** Entry point wired directly to `MirrorEngine(onInboundFrame = ...)`. */
    fun onInboundFrame(frame: NaviFrameView) {
        when (frame.serviceType) {
            ServiceType.APP_MAP_ZOOM_IN_REQUEST -> onUpPressed()
            ServiceType.APP_MAP_ZOOM_OUT_REQUEST -> onDownPressed()
            ServiceType.APP_STOP_ROUTE_REQUEST -> confirmSelected(source = SOURCE_SELECT_49)
            ServiceType.APP_GO_HOME_REQUEST ->
                triggerNavigationShortcut(XmaxShortcutDestination.HOME, source = SOURCE_SELECT_53)
            ServiceType.APP_GO_OFFICE_REQUEST ->
                triggerNavigationShortcut(XmaxShortcutDestination.WORK, source = SOURCE_SELECT_54)
            ServiceType.MCU_VEHICLE_SPEED_UPDATE -> onVehicleSpeedFrame(frame.payload)
            ServiceType.APP_START_ROUTE_REQUEST,
            ServiceType.APP_SKIP_NEXT_WAYPOINT_REQUEST -> onOtherNativeSelectCommand(frame.serviceType)
            else -> Unit
        }
    }

    /**
     * Handles physical/simulated Up (`svc=51`):
     * - `LAUNCHER`: 1-click confirm/open focused item immediately.
     * - `SPOTIFY_DECK`: 1-click Next Track immediately (cancels any pending single-down debounce).
     * - `LIVE_MAP`:
     *   - 1 click triggers Spotify Next Track after [spotifyBackDoubleTapWindowMs] when
     *     `nowPlaying != null`, flashing confirmation on Yamaha's native `svc=3` bar.
     *   - 2 rapid clicks (`▲▲` ≤ [spotifyBackDoubleTapWindowMs]) cancel Next Track and trigger a
     *     temporary Zoom Out ("peek ahead") on Google Maps / Waze, working even without Spotify.
     */
    fun onUpPressed() {
        val now = nowMs()
        val current = _state.value
        logButtonCadence(ServiceType.APP_MAP_ZOOM_IN_REQUEST, now, current.deckMode)

        when (current.deckMode) {
            XmaxDeckMode.LAUNCHER -> {
                cancelPendingGestures()
                confirmSelected(source = SOURCE_UP_CONFIRM)
            }
            XmaxDeckMode.SPOTIFY_DECK -> {
                cancelPendingGestures()
                executeSpotifyAction(
                    action = XmaxSpotifyAction.NEXT,
                    stateSnapshot = current,
                    source = SOURCE_UP_DIRECT,
                    now = now,
                )
            }
            XmaxDeckMode.LIVE_MAP -> {
                cancelPendingSpotifyDown()
                handleLiveMapUpPress(now)
            }
        }
    }

    /**
     * Handles physical/simulated Down (`svc=52`):
     * - `LAUNCHER`: moves focus circularly downward (`0 → 1 → 2 → 0`).
     * - `SPOTIFY_DECK`: 1 click triggers Play / Pause after [spotifyBackDoubleTapWindowMs];
     *   a second click within [spotifyBackDoubleTapWindowMs] (`▼▼`) cancels Play/Pause and
     *   exits cleanly back to `LAUNCHER` without touching Yamaha's Select menu.
     * - `LIVE_MAP`: stays on map safely (logs cadence burst for Hold-▼ probe).
     */
    fun onDownPressed() {
        val now = nowMs()
        val before = _state.value
        logButtonCadence(ServiceType.APP_MAP_ZOOM_OUT_REQUEST, now, before.deckMode)

        when (before.deckMode) {
            XmaxDeckMode.LAUNCHER -> {
                var focusLog: String? = null
                _state.update { current ->
                    if (current.items.isEmpty() || current.deckMode != XmaxDeckMode.LAUNCHER) {
                        return@update current
                    }
                    val nextIndex = (current.selectedIndex + 1) % current.items.size
                    focusLog = "xmax-dash: focus deck=LAUNCHER index=$nextIndex item=${current.items[nextIndex].id.name} via=DOWN"
                    current.copy(
                        selectedIndex = nextIndex,
                        version = current.version + 1,
                    )
                }
                focusLog?.let { Logger.d(it) }
            }
            XmaxDeckMode.SPOTIFY_DECK -> handleSpotifyDownPress(now)
            XmaxDeckMode.LIVE_MAP -> handleLiveMapDownPress(now)
        }
    }

    /**
     * Handles Select (`svc=49`) or `LAUNCHER` 1-click `▲` confirmation:
     * - `SOURCE_SELECT_49` (`svc=49` Stop Route): stops any active route cleanly and returns to
     *   `LAUNCHER` with Hero + `svc=3` confirmation (or exits `SPOTIFY_DECK` when idle); remains a
     *   safe 1-way no-op in `LAUNCHER` when no route is active (preventing accidental toggles when
     *   Yamaha's native submenu stays open).
     * - `SOURCE_UP_CONFIRM` (`▲` in `LAUNCHER`): opens focused item (Spotify → `SPOTIFY_DECK`;
     *   Maps/Waze → `LIVE_MAP`).
     */
    fun confirmSelected(source: String = SOURCE_SELECT_49) {
        if (source == SOURCE_SELECT_49) {
            onStopRouteRequested(source)
            return
        }
        val now = nowMs()
        val snapshot = _state.value

        when (snapshot.deckMode) {
            XmaxDeckMode.LAUNCHER -> {
                val item = snapshot.selectedItem ?: return
                executeLauncherConfirmation(item, snapshot, source, now)
            }
            XmaxDeckMode.SPOTIFY_DECK -> {
                cancelPendingGestures()
                exitSpotifyDeckToLauncher(source)
            }
            XmaxDeckMode.LIVE_MAP -> {
                cancelPendingGestures()
                exitLiveMapToLauncher(source)
            }
        }
    }

    /**
     * Handles Yamaha's long-press Select hands-free navigation shortcuts (`svc=53` Home, `svc=54` Work).
     * Launches the configured destination directly into `LIVE_MAP` when Live Map is ready, or surfaces
     * a clear warning without disrupting an active map if address/app/setup is missing.
     */
    fun triggerNavigationShortcut(
        destination: XmaxShortcutDestination,
        source: String = when (destination) {
            XmaxShortcutDestination.HOME -> SOURCE_SELECT_53
            XmaxShortcutDestination.WORK -> SOURCE_SELECT_54
        },
    ) {
        cancelPendingGestures()
        val now = nowMs()
        val strings = stringsProvider()
        val snapshot = _state.value
        val viaTag = viaBadge(source)

        if (!snapshot.liveMapReady) {
            Logger.d("xmax-dash: shortcut dest=${destination.name} liveMapReady=false via=$source")
            flashRoadBarText(strings.roadBarLiveMapOff, ROAD_BAR_SHORTCUT_FLASH_DURATION_MS)
            if (snapshot.deckMode != XmaxDeckMode.LIVE_MAP) {
                val feedback = XmaxActionFeedback(
                    title = strings.tftLiveMapOffTitle,
                    subtitle = formatSubtitle(strings.tftLiveMapOffSubtitle, viaTag),
                    kind = XmaxFeedbackKind.WARNING,
                    expiresAtMs = now + feedbackDurationMs,
                )
                _state.update { current ->
                    current.copy(activeFeedback = feedback, version = current.version + 1)
                }
            }
            return
        }

        val result = runCatching { actionExecutor.navigateToShortcut(destination, snapshot) }
        result.fold(
            onSuccess = { outcome ->
                when (outcome) {
                    is XmaxShortcutOutcome.Started -> {
                        Logger.d("xmax-dash: shortcut dest=${destination.name} outcome=STARTED(${outcome.appId.name}) via=$source")
                        val feedback = XmaxActionFeedback(
                            title = outcome.title,
                            subtitle = formatSubtitle(outcome.subtitle, viaTag),
                            kind = XmaxFeedbackKind.CONFIRMED,
                            expiresAtMs = now + feedbackDurationMs,
                        )
                        _state.update { current ->
                            val targetIndex = current.items.indexOfFirst { it.id == outcome.appId }
                                .takeIf { it >= 0 } ?: current.selectedIndex
                            current.copy(
                                selectedIndex = targetIndex,
                                deckMode = XmaxDeckMode.LIVE_MAP,
                                activeLiveMapApp = outcome.appId,
                                activeFeedback = feedback,
                                version = current.version + 1,
                            )
                        }
                        if (outcome.roadBarFlash.isNotBlank()) {
                            flashRoadBarText(outcome.roadBarFlash, ROAD_BAR_SHORTCUT_FLASH_DURATION_MS)
                        }
                    }
                    is XmaxShortcutOutcome.Warning -> {
                        Logger.d("xmax-dash: shortcut dest=${destination.name} outcome=WARNING(${outcome.title}) via=$source")
                        if (outcome.roadBarFlash.isNotBlank()) {
                            flashRoadBarText(outcome.roadBarFlash, ROAD_BAR_SHORTCUT_FLASH_DURATION_MS)
                        }
                        if (snapshot.deckMode != XmaxDeckMode.LIVE_MAP) {
                            val feedback = XmaxActionFeedback(
                                title = outcome.title,
                                subtitle = formatSubtitle(outcome.subtitle, viaTag),
                                kind = XmaxFeedbackKind.WARNING,
                                expiresAtMs = now + feedbackDurationMs,
                            )
                            _state.update { current ->
                                current.copy(activeFeedback = feedback, version = current.version + 1)
                            }
                        }
                    }
                }
            },
            onFailure = { error ->
                Logger.e("xmax-dash: shortcut failed for ${destination.name}", error)
                if (snapshot.deckMode != XmaxDeckMode.LIVE_MAP) {
                    val feedback = XmaxActionFeedback(
                        title = strings.feedbackActionFailed.uppercase(),
                        subtitle = formatSubtitle(
                            if (destination == XmaxShortcutDestination.HOME) strings.nativeGoHome else strings.nativeGoOffice,
                            viaTag,
                        ),
                        kind = XmaxFeedbackKind.WARNING,
                        expiresAtMs = now + feedbackDurationMs,
                    )
                    _state.update { current ->
                        current.copy(activeFeedback = feedback, version = current.version + 1)
                    }
                }
            },
        )
    }

    private fun onStopRouteRequested(source: String) {
        cancelPendingGestures()
        val now = nowMs()
        val strings = stringsProvider()
        val snapshot = _state.value
        val viaTag = viaBadge(source)

        val stopOutcome = runCatching { actionExecutor.stopActiveRoute(snapshot) }
            .onFailure { Logger.e("xmax-dash: stopActiveRoute failed", it) }
            .getOrDefault(XmaxStopRouteOutcome.NoActiveRoute)

        val hasActiveRouteOrMap = snapshot.deckMode == XmaxDeckMode.LIVE_MAP ||
            snapshot.activeLiveMapApp != null ||
            snapshot.navGuidance != null ||
            stopOutcome is XmaxStopRouteOutcome.Stopped

        if (hasActiveRouteOrMap) {
            val stopped = stopOutcome as? XmaxStopRouteOutcome.Stopped
            val title = stopped?.title ?: strings.tftRouteStoppedTitle
            val subtitle = stopped?.subtitle ?: strings.tftRouteStoppedSubtitle
            val roadFlash = stopped?.roadBarFlash ?: strings.roadBarRouteStopped
            Logger.d("xmax-dash: stop-route from=${snapshot.deckMode.name} activeMap=${snapshot.activeLiveMapApp?.name} via=$source")
            clearRoadBarFlash(sync = false)
            _state.update { current ->
                val mapIndex = current.activeLiveMapApp?.let { activeId ->
                    current.items.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
                } ?: current.selectedIndex
                current.copy(
                    deckMode = XmaxDeckMode.LAUNCHER,
                    selectedIndex = mapIndex,
                    activeLiveMapApp = null,
                    activeFeedback = XmaxActionFeedback(
                        title = title,
                        subtitle = formatSubtitle(subtitle, viaTag),
                        kind = XmaxFeedbackKind.CONFIRMED,
                        expiresAtMs = now + feedbackDurationMs,
                    ),
                    version = current.version + 1,
                )
            }
            if (roadFlash.isNotBlank()) {
                flashRoadBarText(roadFlash, ROAD_BAR_SHORTCUT_FLASH_DURATION_MS)
            } else {
                syncRoadBarText()
            }
            runCatching { onManualLiveMapExit() }
            return
        }

        when (snapshot.deckMode) {
            XmaxDeckMode.SPOTIFY_DECK -> exitSpotifyDeckToLauncher(source)
            XmaxDeckMode.LAUNCHER -> Logger.d("xmax-dash: select-49 ignored in LAUNCHER (no active route)")
            XmaxDeckMode.LIVE_MAP -> exitLiveMapToLauncher(source)
        }
    }

    /** Updates whether the background `DashServer` Live Map pipeline is ready to promote Maps/Waze. */
    fun setLiveMapReady(ready: Boolean) {
        _state.update { current ->
            if (current.liveMapReady == ready) current
            else {
                val nextMode = if (!ready && current.deckMode == XmaxDeckMode.LIVE_MAP) {
                    XmaxDeckMode.LAUNCHER
                } else {
                    current.deckMode
                }
                val nextActiveMap = if (!ready) null else current.activeLiveMapApp
                current.copy(
                    liveMapReady = ready,
                    deckMode = nextMode,
                    activeLiveMapApp = nextActiveMap,
                    version = current.version + 1,
                )
            }
        }
    }

    /**
     * CarPlay-style auto-entry into `LIVE_MAP` when the rider locks the phone with an active
     * Google Maps or Waze session while the TFT is sitting on `LAUNCHER`.
     *
     * Respects `SPOTIFY_DECK` and existing `LIVE_MAP` states, and never executes if Live Map is
     * unavailable or the app is not installed.
     */
    fun autoEnterLiveMap(appId: XmaxAppId): Boolean {
        if (appId != XmaxAppId.GOOGLE_MAPS && appId != XmaxAppId.WAZE) return false
        val snapshot = _state.value
        if (snapshot.deckMode != XmaxDeckMode.LAUNCHER || !snapshot.liveMapReady) return false
        val index = snapshot.items.indexOfFirst { it.id == appId && it.installed }
        if (index < 0) return false
        val item = snapshot.items[index]
        val strings = stringsProvider()
        val now = nowMs()
        Logger.d("xmax-dash: auto-enter LIVE_MAP app=${appId.name} via=POCKET_LOCK")
        _state.update { current ->
            if (current.deckMode != XmaxDeckMode.LAUNCHER || !current.liveMapReady) {
                current
            } else {
                current.copy(
                    selectedIndex = index,
                    deckMode = XmaxDeckMode.LIVE_MAP,
                    activeLiveMapApp = appId,
                    activeFeedback = XmaxActionFeedback(
                        title = item.label.uppercase(),
                        subtitle = strings.tftLiveMapOpeningSubtitle,
                        kind = XmaxFeedbackKind.CONFIRMED,
                        expiresAtMs = now + feedbackDurationMs,
                    ),
                    version = current.version + 1,
                )
            }
        }
        return _state.value.deckMode == XmaxDeckMode.LIVE_MAP && _state.value.activeLiveMapApp == appId
    }

    /** Called when the phone unlocks and reclaims the map app back onto display 0. */
    fun onLiveMapDemoted() {
        cancelPendingGestures()
        clearRoadBarFlash()
        Logger.d("xmax-dash: live-map demoted -> returning to LAUNCHER")
        _state.update { current ->
            if (current.deckMode != XmaxDeckMode.LIVE_MAP && current.activeLiveMapApp == null) {
                current
            } else {
                current.copy(
                    deckMode = if (current.deckMode == XmaxDeckMode.LIVE_MAP) XmaxDeckMode.LAUNCHER else current.deckMode,
                    activeLiveMapApp = null,
                    activeFeedback = null,
                    version = current.version + 1,
                )
            }
        }
    }

    /**
     * Called when the promoted navigation app closes/detaches to phone Display 0 (or produces a
     * persistent empty black virtual display frame), matching CarPlay behavior by returning cleanly
     * to the Launcher with the map item focused.
     */
    fun onLiveMapClosed() {
        cancelPendingGestures()
        clearRoadBarFlash()
        Logger.d("xmax-dash: live-map closed/detached -> auto-returning to LAUNCHER")
        _state.update { current ->
            if (current.deckMode != XmaxDeckMode.LIVE_MAP && current.activeLiveMapApp == null) {
                current
            } else {
                val mapIndex = current.activeLiveMapApp?.let { activeId ->
                    current.items.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
                } ?: current.selectedIndex
                current.copy(
                    deckMode = XmaxDeckMode.LAUNCHER,
                    selectedIndex = mapIndex,
                    activeLiveMapApp = null,
                    activeFeedback = null,
                    version = current.version + 1,
                )
            }
        }
    }

    /**
     * Called when a `LIVE_MAP` promotion fails to deliver any fresh frame within the startup timeout,
     * guaranteeing the cockpit never stays silently stuck in `LIVE_MAP` ignoring single-`▼` presses.
     */
    fun onLiveMapStartTimeout() {
        cancelPendingGestures()
        clearRoadBarFlash()
        val now = nowMs()
        val strings = stringsProvider()
        Logger.d("xmax-dash: live-map start timeout -> returning to LAUNCHER with warning")
        _state.update { current ->
            if (current.deckMode != XmaxDeckMode.LIVE_MAP) {
                current
            } else {
                val mapIndex = current.activeLiveMapApp?.let { activeId ->
                    current.items.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
                } ?: current.selectedIndex
                current.copy(
                    deckMode = XmaxDeckMode.LAUNCHER,
                    selectedIndex = mapIndex,
                    activeLiveMapApp = null,
                    activeFeedback = XmaxActionFeedback(
                        title = strings.tftLiveMapTimeoutTitle,
                        subtitle = strings.tftLiveMapTimeoutSubtitle,
                        kind = XmaxFeedbackKind.WARNING,
                        expiresAtMs = now + feedbackDurationMs,
                    ),
                    version = current.version + 1,
                )
            }
        }
    }

    /** Updates link status reflected in the left status strip header. */
    fun setLinkConnected(connected: Boolean) {
        _state.update { current ->
            if (current.linkConnected == connected) current
            else current.copy(linkConnected = connected, version = current.version + 1)
        }
    }

    /** Updates live phone battery & thermal telemetry displayed in the top-left strip and `svc=3` alerts. */
    fun updateBattery(battery: XmaxPhoneBattery?) {
        val normalized = battery?.copy(percent = battery.percent.coerceIn(0, 100))
        _state.update { current ->
            if (current.battery == normalized) current
            else current.copy(battery = normalized, version = current.version + 1)
        }
        val thermalAlert = checkThermalAlert(normalized)
        val alertPercent = checkLowBatteryAlert(normalized, _state.value.deckMode)
        val strings = stringsProvider()
        if (thermalAlert != null) {
            val (isHot, degreesC) = thermalAlert
            val prefix = if (isHot) strings.roadBarPhoneHotPrefix else strings.roadBarPhoneWarmPrefix
            Logger.d("xmax-dash: phone thermal alert ${degreesC}C (hot=$isHot) via svc=3")
            flashRoadBarText("${prefix}${degreesC}C", ROAD_BAR_THERMAL_FLASH_DURATION_MS)
        } else if (alertPercent != null) {
            Logger.d("xmax-dash: low phone battery alert ${alertPercent}% via svc=3")
            flashRoadBarText("${strings.roadBarBatteryLowPrefix}${alertPercent}%", ROAD_BAR_BATTERY_FLASH_DURATION_MS)
        }
    }

    /**
     * Updates the latest ambient & rain-ahead weather snapshot (Open-Meteo).
     * Only bumps `state.version` on meaningful visual changes (preserving static-frame dedupe)
     * and fires a one-shot `5 s` `svc=3` rain alert with a 20-minute cooldown while wet.
     */
    fun updateWeather(snapshot: XmaxWeatherSnapshot?) {
        _state.update { current ->
            if (current.weather == snapshot) current
            else {
                val displayChanged = hasMeaningfulWeatherDisplayChange(current.weather, snapshot)
                current.copy(
                    weather = snapshot,
                    version = if (displayChanged) current.version + 1 else current.version,
                )
            }
        }
        val alert = snapshot?.let(::evaluateRainAlert)
        val now = nowMs()
        val shouldFlash = synchronized(weatherAlertLock) {
            if (alert == null) {
                // Re-arm immediately once conditions dry out so a later storm warns promptly.
                lastRainAlertAtMs = null
                false
            } else {
                val prev = lastRainAlertAtMs
                if (prev == null || (now - prev) >= rainAlertCooldownMs) {
                    lastRainAlertAtMs = now
                    true
                } else {
                    false
                }
            }
        }
        if (shouldFlash && alert != null) {
            val barText = formatXmaxRainBarText(alert, stringsProvider())
            Logger.d("xmax-dash: rain-ahead alert via svc=3 -> $barText")
            flashRoadBarText(barText, ROAD_BAR_RAIN_FLASH_DURATION_MS)
        }
    }

    private fun checkThermalAlert(battery: XmaxPhoneBattery?): Pair<Boolean, Int>? =
        synchronized(batteryAlertLock) {
            val tempTenths = battery?.temperatureTenthsC
            if (tempTenths == null) {
                warnedTempWarm = false
                warnedTempHot = false
                return@synchronized null
            }
            if (tempTenths < THERMAL_ALERT_WARM_RESET_TENTHS_C) warnedTempWarm = false
            if (tempTenths < THERMAL_ALERT_HOT_RESET_TENTHS_C) warnedTempHot = false
            when {
                tempTenths >= THERMAL_ALERT_HOT_TENTHS_C && !warnedTempHot -> {
                    warnedTempHot = true
                    warnedTempWarm = true
                    true to (tempTenths / 10)
                }
                tempTenths >= THERMAL_ALERT_WARM_TENTHS_C && !warnedTempWarm -> {
                    warnedTempWarm = true
                    false to (tempTenths / 10)
                }
                else -> null
            }
        }

    private fun checkLowBatteryAlert(battery: XmaxPhoneBattery?, deckMode: XmaxDeckMode): Int? =
        synchronized(batteryAlertLock) {
            if (battery == null || battery.isCharging) {
                warnedBattery20 = false
                warnedBattery10 = false
                return@synchronized null
            }
            if (battery.percent > BATTERY_ALERT_20_RESET) warnedBattery20 = false
            if (battery.percent > BATTERY_ALERT_10_RESET) warnedBattery10 = false
            if (deckMode != XmaxDeckMode.LIVE_MAP) return@synchronized null
            when {
                battery.percent <= BATTERY_ALERT_10_THRESHOLD && !warnedBattery10 -> {
                    warnedBattery10 = true
                    warnedBattery20 = true
                    battery.percent
                }
                battery.percent <= BATTERY_ALERT_20_THRESHOLD && !warnedBattery20 -> {
                    warnedBattery20 = true
                    battery.percent
                }
                else -> null
            }
        }

    /** Updates live Spotify / active media playback metadata shown in the Hero Card & `svc=3` bar. */
    fun updateNowPlaying(nowPlaying: XmaxNowPlaying?) {
        val cleaned = nowPlaying?.takeIf { it.title.isNotBlank() }?.let {
            it.copy(title = it.title.trim(), artist = it.artist.trim())
        }
        val prev = _state.value.nowPlaying
        _state.update { current ->
            if (current.nowPlaying == cleaned) current
            else current.copy(nowPlaying = cleaned, version = current.version + 1)
        }
        val trackChanged = cleaned != null && prev != null && cleaned.title != prev.title
        if (trackChanged && cleaned.isPlaying) {
            // Reveal the newly started track for ~3 s across both Google Maps (over TBT streets)
            // and Waze, superseding any transient ">> Next track" flash immediately.
            flashRoadBarText(formatXmaxTrackFlashText(cleaned), ROAD_BAR_TRACK_CHANGE_FLASH_DURATION_MS)
        } else if (cleaned?.title != prev?.title) {
            clearRoadBarFlash(sync = false)
            syncRoadBarText()
        } else {
            syncRoadBarText()
        }
    }

    /**
     * Updates today's local sunset time (from Open-Meteo `daily=sunset` or offline solar math).
     * Only bumps `state.version` if `etaAfterSunset` visually changes (preserving static dedupe).
     */
    fun updateSunset(sunset: XmaxSunsetInfo?) {
        val nowMinutes = localClockProvider()?.second
        _state.update { current ->
            val nextEtaAfter = if (nowMinutes != null) {
                XmaxTouringCopilot.isArrivalAfterSunset(current.navGuidance, sunset, nowMinutes)
            } else {
                false
            }
            if (current.sunset == sunset && current.etaAfterSunset == nextEtaAfter) {
                current
            } else {
                current.copy(
                    sunset = sunset,
                    etaAfterSunset = nextEtaAfter,
                    version = if (current.etaAfterSunset != nextEtaAfter) current.version + 1 else current.version,
                )
            }
        }
        evaluateTouringAlerts()
    }

    /**
     * Evaluates time-based Touring Co-Pilot alerts (1-shot ETA after sunset & 45-min pre-sunset
     * heads-up) and keeps `state.etaAfterSunset` synchronized with the local clock.
     */
    fun evaluateTouringAlerts() {
        val clock = localClockProvider() ?: return
        val (dayKey, nowMinutes) = clock
        val current = _state.value
        val etaAfter = XmaxTouringCopilot.isArrivalAfterSunset(current.navGuidance, current.sunset, nowMinutes)
        if (current.etaAfterSunset != etaAfter) {
            _state.update { state ->
                if (state.etaAfterSunset == etaAfter) state
                else state.copy(etaAfterSunset = etaAfter, version = state.version + 1)
            }
        }
        val alert = synchronized(touringAlertLock) {
            sunsetAlertTracker.evaluate(
                enabled = sunsetAlertsEnabledProvider(),
                nav = current.navGuidance,
                sunset = current.sunset,
                dayKey = dayKey,
                nowMinutesOfDay = nowMinutes,
            )
        }
        if (alert != null) {
            val barText = XmaxTouringCopilot.formatXmaxSunsetBarText(alert, stringsProvider())
            Logger.d("xmax-dash: sunset alert via svc=3 -> $barText")
            flashRoadBarText(barText, ROAD_BAR_TOURING_ALERT_DURATION_MS)
        }
    }

    /** Simulator helper to preview an active Google Maps route whose ETA passes today's sunset. */
    fun simulateSunsetComparison(sunset: XmaxSunsetInfo?, simulatedNowMinutesOfDay: Int = 17 * 60 + 30) {
        val current = _state.value
        val etaAfter = XmaxTouringCopilot.isArrivalAfterSunset(current.navGuidance, sunset, simulatedNowMinutesOfDay)
        _state.update { state ->
            state.copy(
                sunset = sunset,
                etaAfterSunset = etaAfter,
                version = state.version + 1,
            )
        }
        if (etaAfter && sunset != null) {
            val barText = XmaxTouringCopilot.formatXmaxSunsetBarText(
                XmaxSunsetAlert.ArrivalAfterSunset(sunset.timeText),
                stringsProvider(),
            )
            flashRoadBarText(barText, ROAD_BAR_TOURING_ALERT_DURATION_MS)
        }
    }

    /** Simulator helper to trigger a 1-shot pre-sunset heads-up flash on `svc=3`. */
    fun simulatePreSunsetAlert(minutesRemaining: Int = XmaxTouringCopilot.PRE_SUNSET_LEAD_MINUTES) {
        val barText = XmaxTouringCopilot.formatXmaxSunsetBarText(
            XmaxSunsetAlert.ApproachingSunset(minutesRemaining),
            stringsProvider(),
        )
        flashRoadBarText(barText, ROAD_BAR_TOURING_ALERT_DURATION_MS)
    }

    /** Simulator helper to trigger a 1-shot break reminder flash on `svc=3`. */
    fun simulateBreakReminder(intervalMinutes: Int = XmaxTouringCopilot.DEFAULT_BREAK_INTERVAL_MINUTES) {
        val barText = XmaxTouringCopilot.formatXmaxBreakBarText(intervalMinutes, stringsProvider())
        flashRoadBarText(barText, ROAD_BAR_TOURING_ALERT_DURATION_MS)
    }

    /** Synchronizes fuel accumulator when the rider taps "Full tank" on Phone Home during a live session. */
    fun syncFuelFromStorage(riddenMeters: Long, lastResetAtMs: Long) {
        val currentMeters = synchronized(touringAlertLock) {
            fuelTracker.syncFromStorage(riddenMeters, lastResetAtMs)
            fuelTracker.currentRiddenMeters
        }
        _fuelRiddenMeters.value = currentMeters
    }

    /** Feeds passive GPS coordinates as distance fallback ONLY when `svc=65` has been silent > 15 s. */
    fun onPassiveGpsLocation(point: XmaxGeoPoint) {
        val tick = synchronized(touringAlertLock) {
            val result = fuelTracker.onGpsSample(
                point = point,
                nowMs = nowMs(),
                enabled = fuelEnabledProvider(),
                tankRangeKm = fuelTankRangeKmProvider(),
                nav = _state.value.navGuidance,
            )
            result to fuelTracker.currentRiddenMeters
        }
        _fuelRiddenMeters.value = tick.second
        tick.first.persistRiddenMeters?.let { runCatching { onFuelRiddenMetersPersist(it) } }
        tick.first.alert?.let(::dispatchFuelAlert)
    }

    /** Persists any remaining unpersisted ridden meters cleanly on session stop. */
    fun flushFuelRiddenMeters() {
        val meters = synchronized(touringAlertLock) { fuelTracker.flushRiddenMeters() }
        if (meters != null) {
            runCatching { onFuelRiddenMetersPersist(meters) }
        }
    }

    /** Flashes a formatted ASCII-safe fuel alert (`<= 64 B`) onto Yamaha's native `svc=3` bottom bar. */
    fun flashFuelAlert(alert: XmaxFuelAlert, nearestStationKm: Double? = null) {
        val barText = XmaxFuelAssistant.formatRoadBarAlert(
            alert = alert,
            nearestStationKm = nearestStationKm,
            strings = stringsProvider(),
        )
        Logger.d("xmax-dash: fuel alert via svc=3 -> $barText")
        flashRoadBarText(barText, ROAD_BAR_TOURING_ALERT_DURATION_MS)
    }

    /** Simulator helper to preview fuel alerts (with or without nearby Overpass station) on `svc=3`. */
    fun simulateFuelAlert(alert: XmaxFuelAlert, nearestStationKm: Double? = null) {
        flashFuelAlert(alert, nearestStationKm)
    }

    private fun dispatchFuelAlert(alert: XmaxFuelAlert) {
        val callback = onFuelAlertTriggered
        if (callback != null) {
            runCatching { callback(alert) }.onFailure { flashFuelAlert(alert, null) }
        } else {
            flashFuelAlert(alert, null)
        }
    }

    /** Updates live Google Maps Turn-by-Turn navigation guidance shown in the Hero Card & `svc=3` bar. */
    fun updateNavigation(guidance: XmaxNavGuidance?) {
        val cleaned = guidance?.let {
            it.copy(
                distance = it.distance.trim(),
                instruction = it.instruction.trim(),
                roadName = it.roadName.trim(),
                eta = it.eta.trim(),
            )
        }?.takeIf { it.distance.isNotBlank() || it.instruction.isNotBlank() || it.roadName.isNotBlank() }

        if (cleaned == null) {
            synchronized(touringAlertLock) {
                sunsetAlertTracker.onNavigationCleared()
                fuelTracker.onNavigationCleared()
            }
        }
        val nowMinutes = localClockProvider()?.second
        _state.update { current ->
            val nextEtaAfter = if (nowMinutes != null) {
                XmaxTouringCopilot.isArrivalAfterSunset(cleaned, current.sunset, nowMinutes)
            } else {
                false
            }
            if (current.navGuidance == cleaned && current.etaAfterSunset == nextEtaAfter) current
            else current.copy(
                navGuidance = cleaned,
                etaAfterSunset = nextEtaAfter,
                version = current.version + 1,
            )
        }
        syncRoadBarText()
        evaluateTouringAlerts()
        val fuelAlert = synchronized(touringAlertLock) {
            fuelTracker.onNavigationUpdated(
                nav = cleaned,
                enabled = fuelEnabledProvider(),
                tankRangeKm = fuelTankRangeKmProvider(),
            )
        }
        if (fuelAlert != null) {
            dispatchFuelAlert(fuelAlert)
        }
    }

    /** Updates whether Android Notification Access is granted for live Spotify + Maps TBT. */
    fun setMediaAccessGranted(granted: Boolean) {
        _state.update { current ->
            if (current.mediaAccessGranted == granted) current
            else current.copy(mediaAccessGranted = granted, version = current.version + 1)
        }
    }

    /** Clears silently stored bike speed back to null (used by local simulator/tests). */
    fun clearSpeed() {
        _state.update { current ->
            if (current.speed == null) current
            else current.copy(speed = null, version = current.version + 1)
        }
    }

    /** Convenience helper for local preview buttons to inject real binary `svc=65` frames. */
    fun simulateSpeed(value: Int, unit: SpeedUnit = SpeedUnit.KMH) {
        onInboundFrame(
            NaviFrameView(
                serviceType = ServiceType.MCU_VEHICLE_SPEED_UPDATE,
                payload = buildVehicleSpeedPayload(value, unit),
                frameType = 1,
                payloadDataType = 0,
            ),
        )
    }

    /** Convenience helper for local preview buttons to inject a native Select menu command. */
    fun simulateNativeMenuCommand(serviceType: Int) {
        onInboundFrame(
            NaviFrameView(
                serviceType = serviceType,
                payload = byteArrayOf(),
                frameType = 1,
                payloadDataType = 0,
            ),
        )
    }

    /**
     * Returns a render-ready snapshot with any expired Hero feedback cleared.
     * Avoids background timer coroutines for feedback expiration.
     */
    fun snapshot(now: Long = nowMs()): XmaxDashState {
        val current = _state.value
        val validFeedback = current.activeFeedback?.takeIf { now < it.expiresAtMs }
        return if (validFeedback === current.activeFeedback) current
        else current.copy(activeFeedback = validFeedback)
    }

    private fun handleSpotifyDownPress(now: Long) {
        var triggerBack = false
        var scheduledSeq: Long? = null

        synchronized(spotifyDownLock) {
            val prevAt = pendingSpotifyDownAtMs
            val isDoubleDown = prevAt != null && (now - prevAt) in 0..spotifyBackDoubleTapWindowMs
            if (isDoubleDown) {
                pendingSpotifyDownSeq++
                pendingSpotifyDownAtMs = null
                pendingSpotifyDownCancel?.invoke()
                pendingSpotifyDownCancel = null
                triggerBack = true
            } else {
                pendingSpotifyDownCancel?.invoke()
                val seq = ++pendingSpotifyDownSeq
                pendingSpotifyDownAtMs = now
                scheduledSeq = seq
                pendingSpotifyDownCancel = scheduleDelayed(spotifyBackDoubleTapWindowMs) {
                    firePendingSpotifyDown(seq)
                }
            }
        }

        if (triggerBack) {
            exitSpotifyDeckToLauncher(SOURCE_DOUBLE_DOWN_BACK)
        } else if (spotifyBackDoubleTapWindowMs <= 0L) {
            scheduledSeq?.let(::firePendingSpotifyDown)
        }
    }

    private fun firePendingSpotifyDown(seq: Long) {
        val shouldExecute = synchronized(spotifyDownLock) {
            if (seq != pendingSpotifyDownSeq || pendingSpotifyDownAtMs == null) {
                false
            } else {
                pendingSpotifyDownAtMs = null
                pendingSpotifyDownCancel = null
                true
            }
        }
        if (!shouldExecute) return
        val current = _state.value
        if (current.deckMode != XmaxDeckMode.SPOTIFY_DECK) return
        executeSpotifyAction(
            action = XmaxSpotifyAction.TOGGLE_PLAY_PAUSE,
            stateSnapshot = current,
            source = SOURCE_DOWN_DIRECT,
            now = nowMs(),
        )
    }

    private fun cancelPendingSpotifyDown() {
        synchronized(spotifyDownLock) {
            pendingSpotifyDownSeq++
            pendingSpotifyDownAtMs = null
            pendingSpotifyDownCancel?.invoke()
            pendingSpotifyDownCancel = null
        }
    }

    private fun cancelPendingLiveMapUp() {
        synchronized(liveMapUpLock) {
            pendingLiveMapUpSeq++
            pendingLiveMapUpAtMs = null
            pendingLiveMapUpCancel?.invoke()
            pendingLiveMapUpCancel = null
        }
    }

    private fun cancelPendingGestures() {
        cancelPendingSpotifyDown()
        cancelPendingLiveMapUp()
    }

    private fun handleLiveMapUpPress(now: Long) {
        var triggerZoomOut = false
        var scheduledSeq: Long? = null

        synchronized(liveMapUpLock) {
            val prevAt = pendingLiveMapUpAtMs
            val isDoubleUp = prevAt != null && (now - prevAt) in 0..spotifyBackDoubleTapWindowMs
            if (isDoubleUp) {
                pendingLiveMapUpSeq++
                pendingLiveMapUpAtMs = null
                pendingLiveMapUpCancel?.invoke()
                pendingLiveMapUpCancel = null
                triggerZoomOut = true
            } else {
                pendingLiveMapUpCancel?.invoke()
                val seq = ++pendingLiveMapUpSeq
                pendingLiveMapUpAtMs = now
                scheduledSeq = seq
                pendingLiveMapUpCancel = scheduleDelayed(spotifyBackDoubleTapWindowMs) {
                    firePendingLiveMapUp(seq)
                }
            }
        }

        if (triggerZoomOut) {
            executeLiveMapZoomOut(_state.value, SOURCE_DOUBLE_UP_ZOOM_OUT)
        } else if (spotifyBackDoubleTapWindowMs <= 0L) {
            scheduledSeq?.let(::firePendingLiveMapUp)
        }
    }

    private fun firePendingLiveMapUp(seq: Long) {
        val shouldExecute = synchronized(liveMapUpLock) {
            if (seq != pendingLiveMapUpSeq || pendingLiveMapUpAtMs == null) {
                false
            } else {
                pendingLiveMapUpAtMs = null
                pendingLiveMapUpCancel = null
                true
            }
        }
        if (!shouldExecute) return
        val current = _state.value
        if (current.deckMode != XmaxDeckMode.LIVE_MAP) return
        if (current.nowPlaying == null) return
        executeLiveMapSpotifyAction(
            action = XmaxSpotifyAction.NEXT,
            stateSnapshot = current,
            source = SOURCE_UP_DIRECT,
        )
    }

    private fun executeLiveMapZoomOut(stateSnapshot: XmaxDashState, source: String) {
        val strings = stringsProvider()
        val result = runCatching { actionExecutor.zoomOutLiveMap(stateSnapshot) }
        val outcomeTag = result.fold(
            onSuccess = { outcome ->
                when (outcome) {
                    is XmaxActionOutcome.Success -> "SUCCESS(${outcome.title})"
                    is XmaxActionOutcome.Warning -> "WARNING(${outcome.title})"
                }
            },
            onFailure = { error ->
                Logger.e("xmax-dash: live-map zoom-out failed", error)
                "ERROR(${error.message ?: error::class.simpleName})"
            },
        )
        Logger.d("xmax-dash: live-map-zoom-out outcome=$outcomeTag via=$source")
        if (result.getOrNull() is XmaxActionOutcome.Success) {
            flashRoadBarText(strings.roadBarPeekAhead, ROAD_BAR_FLASH_DURATION_MS)
        }
    }

    private fun handleLiveMapDownPress(now: Long) {
        cancelPendingLiveMapUp()
        var triggerBack = false
        var scheduledSeq: Long? = null

        synchronized(spotifyDownLock) {
            val prevAt = pendingSpotifyDownAtMs
            val isDoubleDown = prevAt != null && (now - prevAt) in 0..spotifyBackDoubleTapWindowMs
            if (isDoubleDown) {
                pendingSpotifyDownSeq++
                pendingSpotifyDownAtMs = null
                pendingSpotifyDownCancel?.invoke()
                pendingSpotifyDownCancel = null
                triggerBack = true
            } else {
                pendingSpotifyDownCancel?.invoke()
                val seq = ++pendingSpotifyDownSeq
                pendingSpotifyDownAtMs = now
                scheduledSeq = seq
                pendingSpotifyDownCancel = scheduleDelayed(spotifyBackDoubleTapWindowMs) {
                    firePendingLiveMapDown(seq)
                }
            }
        }

        if (triggerBack) {
            exitLiveMapToLauncher(SOURCE_DOUBLE_DOWN_BACK)
        } else if (spotifyBackDoubleTapWindowMs <= 0L) {
            scheduledSeq?.let(::firePendingLiveMapDown)
        }
    }

    private fun firePendingLiveMapDown(seq: Long) {
        val shouldExecute = synchronized(spotifyDownLock) {
            if (seq != pendingSpotifyDownSeq || pendingSpotifyDownAtMs == null) {
                false
            } else {
                pendingSpotifyDownAtMs = null
                pendingSpotifyDownCancel = null
                true
            }
        }
        if (!shouldExecute) return
        val current = _state.value
        if (current.deckMode != XmaxDeckMode.LIVE_MAP) return
        if (current.nowPlaying == null) return
        executeLiveMapSpotifyAction(
            action = XmaxSpotifyAction.TOGGLE_PLAY_PAUSE,
            stateSnapshot = current,
            source = SOURCE_DOWN_DIRECT,
        )
    }

    private fun executeLiveMapSpotifyAction(
        action: XmaxSpotifyAction,
        stateSnapshot: XmaxDashState,
        source: String,
    ) {
        val strings = stringsProvider()
        val result = runCatching { actionExecutor.executeSpotifyAction(action, stateSnapshot) }
        val outcomeTag = result.fold(
            onSuccess = { outcome ->
                when (outcome) {
                    is XmaxActionOutcome.Success -> "SUCCESS(${outcome.title})"
                    is XmaxActionOutcome.Warning -> "WARNING(${outcome.title})"
                }
            },
            onFailure = { error ->
                Logger.e("xmax-dash: live-map spotify action failed for ${action.name}", error)
                "ERROR(${error.message ?: error::class.simpleName})"
            },
        )
        Logger.d("xmax-dash: live-map-spotify action=${action.name} outcome=$outcomeTag via=$source")
        if (result.getOrNull() is XmaxActionOutcome.Success) {
            val (flashText, durationMs) = when (action) {
                XmaxSpotifyAction.NEXT -> strings.roadBarNextTrack to ROAD_BAR_FLASH_DURATION_MS
                XmaxSpotifyAction.TOGGLE_PLAY_PAUSE ->
                    if (stateSnapshot.nowPlaying?.isPlaying == true) {
                        strings.roadBarPaused to ROAD_BAR_PAUSE_FLASH_DURATION_MS
                    } else {
                        val resumeText = stateSnapshot.nowPlaying
                            ?.takeIf { it.title.isNotBlank() }
                            ?.let(::formatXmaxTrackFlashText)
                            ?: strings.roadBarPlaying
                        resumeText to ROAD_BAR_FLASH_DURATION_MS
                    }
                else -> null to 0L
            }
            if (!flashText.isNullOrBlank() && durationMs > 0L) {
                flashRoadBarText(flashText, durationMs)
            }
        }
    }

    private fun flashRoadBarText(text: String, durationMs: Long = ROAD_BAR_FLASH_DURATION_MS) {
        val seq = synchronized(roadBarFlashLock) {
            roadBarFlashCancel?.invoke()
            val nextSeq = ++roadBarFlashSeq
            roadBarFlashText = text
            roadBarFlashCancel = scheduleDelayed(durationMs) {
                val cleared = synchronized(roadBarFlashLock) {
                    if (roadBarFlashSeq == nextSeq) {
                        roadBarFlashText = null
                        roadBarFlashCancel = null
                        true
                    } else {
                        false
                    }
                }
                if (cleared) syncRoadBarText()
            }
            nextSeq
        }
        if (seq > 0L) syncRoadBarText()
    }

    private fun clearRoadBarFlash(sync: Boolean = true) {
        val hadFlash = synchronized(roadBarFlashLock) {
            val existed = roadBarFlashText != null || roadBarFlashCancel != null
            roadBarFlashSeq++
            roadBarFlashText = null
            roadBarFlashCancel?.invoke()
            roadBarFlashCancel = null
            existed
        }
        if (sync && hadFlash) syncRoadBarText()
    }

    private fun exitLiveMapToLauncher(source: String) {
        clearRoadBarFlash()
        val snapshot = _state.value
        Logger.d("xmax-dash: exit-deck mode=LAUNCHER from=LIVE_MAP activeMap=${snapshot.activeLiveMapApp?.name} via=$source")
        _state.update { current ->
            val mapIndex = current.activeLiveMapApp?.let { activeId ->
                current.items.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
            } ?: current.selectedIndex
            current.copy(
                deckMode = XmaxDeckMode.LAUNCHER,
                selectedIndex = mapIndex,
                activeFeedback = null,
                version = current.version + 1,
            )
        }
        runCatching { onManualLiveMapExit() }
    }

    private fun exitSpotifyDeckToLauncher(source: String) {
        Logger.d("xmax-dash: exit-deck mode=LAUNCHER from=SPOTIFY_DECK via=$source")
        _state.update { current ->
            val spotifyIndex = current.items.indexOfFirst { it.id == XmaxAppId.SPOTIFY }
                .takeIf { it >= 0 } ?: current.selectedIndex
            current.copy(
                deckMode = XmaxDeckMode.LAUNCHER,
                selectedIndex = spotifyIndex,
                activeFeedback = null,
                version = current.version + 1,
            )
        }
    }

    private fun logButtonCadence(serviceType: Int, now: Long, deckMode: XmaxDeckMode) {
        val prevAt = lastNavButtonAtMs
        val prevSvc = lastNavServiceType
        val dt = if (prevAt != null) now - prevAt else -1L
        val continuingBurst = prevSvc == serviceType && dt in 0..CADENCE_BURST_MAX_GAP_MS
        if (continuingBurst) {
            sameButtonStreak += 1
        } else {
            sameButtonStreak = 1
            burstStartAtMs = now
        }
        val burstMs = burstStartAtMs?.let { now - it } ?: 0L
        lastNavButtonAtMs = now
        lastNavServiceType = serviceType
        Logger.d("xmax-dash: input svc=$serviceType dtMs=$dt streak=$sameButtonStreak burstMs=$burstMs deck=${deckMode.name}")
    }

    private fun executeLauncherConfirmation(
        item: XmaxMenuItem,
        stateSnapshot: XmaxDashState,
        source: String,
        now: Long,
    ) {
        val strings = stringsProvider()
        val viaTag = viaBadge(source)

        if (!item.installed) {
            val feedback = XmaxActionFeedback(
                title = strings.tftNoApp,
                subtitle = "${item.label} · $viaTag",
                kind = XmaxFeedbackKind.WARNING,
                expiresAtMs = now + feedbackDurationMs,
            )
            Logger.d("xmax-dash: confirm item=${item.id.name} installed=false outcome=NOT_INSTALLED via=$source")
            _state.update { current ->
                current.copy(activeFeedback = feedback, version = current.version + 1)
            }
            return
        }

        if (item.id == XmaxAppId.SPOTIFY) {
            Logger.d("xmax-dash: enter-deck mode=SPOTIFY_DECK via=$source")
            _state.update { current ->
                current.copy(
                    deckMode = XmaxDeckMode.SPOTIFY_DECK,
                    activeFeedback = null,
                    version = current.version + 1,
                )
            }
            return
        }

        // Google Maps / Waze -> Live Visual Map via DashServer when ready; graceful fallback otherwise.
        if (!stateSnapshot.liveMapReady) {
            val feedback = XmaxActionFeedback(
                title = strings.tftLiveMapOffTitle,
                subtitle = formatSubtitle(strings.tftLiveMapOffSubtitle, viaTag),
                kind = XmaxFeedbackKind.WARNING,
                expiresAtMs = now + feedbackDurationMs,
            )
            Logger.d("xmax-dash: confirm item=${item.id.name} liveMapReady=false outcome=LIVE_MAP_OFF via=$source")
            _state.update { current ->
                current.copy(activeFeedback = feedback, version = current.version + 1)
            }
            return
        }

        val result = runCatching { actionExecutor.execute(item, stateSnapshot) }
        val (feedback, outcomeTag) = outcomeToFeedback(
            result = result,
            fallbackTitle = item.label.uppercase(),
            logLabel = item.id.name,
            viaTag = viaTag,
            now = now,
            strings = strings,
        )
        val enteredLiveMap = result.getOrNull() is XmaxActionOutcome.Success
        Logger.d("xmax-dash: confirm item=${item.id.name} liveMapReady=true enteredLiveMap=$enteredLiveMap outcome=$outcomeTag via=$source")
        _state.update { current ->
            if (enteredLiveMap) {
                current.copy(
                    deckMode = XmaxDeckMode.LIVE_MAP,
                    activeLiveMapApp = item.id,
                    activeFeedback = feedback,
                    version = current.version + 1,
                )
            } else {
                current.copy(
                    activeFeedback = feedback,
                    version = current.version + 1,
                )
            }
        }
    }

    private fun executeSpotifyAction(
        action: XmaxSpotifyAction,
        stateSnapshot: XmaxDashState,
        source: String,
        now: Long,
    ) {
        val strings = stringsProvider()
        val viaTag = viaBadge(source)
        val result = runCatching { actionExecutor.executeSpotifyAction(action, stateSnapshot) }
        val (feedback, outcomeTag) = outcomeToFeedback(
            result = result,
            fallbackTitle = when (action) {
                XmaxSpotifyAction.NEXT -> strings.spotifyNextTrackUpper
                XmaxSpotifyAction.PREVIOUS -> strings.spotifyPrevTrackUpper
                XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> "SPOTIFY"
                XmaxSpotifyAction.BACK -> strings.feedbackLauncher
            },
            logLabel = "SPOTIFY_${action.name}",
            viaTag = viaTag,
            now = now,
            strings = strings,
        )
        Logger.d("xmax-dash: spotify-action action=${action.name} outcome=$outcomeTag via=$source")
        _state.update { current ->
            current.copy(activeFeedback = feedback, version = current.version + 1)
        }
    }

    private fun outcomeToFeedback(
        result: Result<XmaxActionOutcome>,
        fallbackTitle: String,
        logLabel: String,
        viaTag: String,
        now: Long,
        strings: Strings,
    ): Pair<XmaxActionFeedback, String> = result.fold(
        onSuccess = { outcome ->
            when (outcome) {
                is XmaxActionOutcome.Success -> XmaxActionFeedback(
                    title = outcome.title,
                    subtitle = formatSubtitle(outcome.subtitle, viaTag),
                    kind = XmaxFeedbackKind.CONFIRMED,
                    expiresAtMs = now + feedbackDurationMs,
                ) to "SUCCESS(${outcome.title})"
                is XmaxActionOutcome.Warning -> XmaxActionFeedback(
                    title = outcome.title,
                    subtitle = formatSubtitle(outcome.subtitle, viaTag),
                    kind = XmaxFeedbackKind.WARNING,
                    expiresAtMs = now + feedbackDurationMs,
                ) to "WARNING(${outcome.title})"
            }
        },
        onFailure = { error ->
            Logger.e("xmax-dash: action executor failed for $logLabel", error)
            XmaxActionFeedback(
                title = fallbackTitle,
                subtitle = "${strings.feedbackActionFailed} · $viaTag",
                kind = XmaxFeedbackKind.WARNING,
                expiresAtMs = now + feedbackDurationMs,
            ) to "ERROR(${error.message ?: error::class.simpleName})"
        },
    )

    private fun viaBadge(source: String): String = when (source) {
        SOURCE_UP_CONFIRM, SOURCE_UP_DIRECT -> "▲"
        SOURCE_DOUBLE_UP_ZOOM_OUT -> "▲▲"
        SOURCE_DOWN_DIRECT -> "▼"
        SOURCE_DOUBLE_DOWN_BACK -> "▼▼"
        SOURCE_SELECT_49, SOURCE_SELECT_53, SOURCE_SELECT_54 -> "SEL"
        else -> source
    }

    private fun formatSubtitle(subtitle: String, viaTag: String): String =
        if (subtitle.isBlank()) viaTag else "$subtitle · $viaTag"

    private fun syncRoadBarText() {
        val flash = synchronized(roadBarFlashLock) { roadBarFlashText }
        val formatted = flash ?: formatXmaxRoadBarText(_state.value, stringsProvider())
        if (_roadBarText.value != formatted) {
            _roadBarText.value = formatted
        }
    }

    private fun onVehicleSpeedFrame(payload: ByteArray) {
        val parsed = parseVehicleSpeed(payload) ?: return
        var logLine: String? = null
        _state.update { current ->
            if (current.speed == parsed) return@update current
            logLine = "xmax-dash: speed=${parsed.value} ${parsed.unit.label}"
            current.copy(
                speed = parsed,
                version = current.version + 1,
            )
        }
        logLine?.let { Logger.d(it) }

        val now = nowMs()
        val (triggeredBreakMinutes, fuelTick, currentFuelMeters) = synchronized(touringAlertLock) {
            val breakMins = breakReminderTracker.onSpeedSample(
                speedValue = parsed.value,
                nowMs = now,
                intervalMinutes = breakReminderMinutesProvider(),
            )
            val tick = fuelTracker.onSpeedSample(
                speedValue = parsed.value,
                unit = parsed.unit,
                nowMs = now,
                enabled = fuelEnabledProvider(),
                tankRangeKm = fuelTankRangeKmProvider(),
                nav = _state.value.navGuidance,
            )
            Triple(breakMins, tick, fuelTracker.currentRiddenMeters)
        }
        if (_fuelRiddenMeters.value != currentFuelMeters) {
            _fuelRiddenMeters.value = currentFuelMeters
        }
        fuelTick.persistRiddenMeters?.let { runCatching { onFuelRiddenMetersPersist(it) } }
        if (triggeredBreakMinutes != null) {
            val barText = XmaxTouringCopilot.formatXmaxBreakBarText(triggeredBreakMinutes, stringsProvider())
            Logger.d("xmax-dash: break reminder (${triggeredBreakMinutes}m) via svc=3 -> $barText")
            flashRoadBarText(barText, ROAD_BAR_TOURING_ALERT_DURATION_MS)
        }
        fuelTick.alert?.let(::dispatchFuelAlert)
    }

    private fun onOtherNativeSelectCommand(serviceType: Int) {
        val now = nowMs()
        val strings = stringsProvider()
        val name = ServiceType.nameOf(serviceType)
        Logger.d("xmax-dash: native-select svc=$serviceType($name)")
        val shortLabel = when (serviceType) {
            ServiceType.APP_GO_HOME_REQUEST -> strings.nativeGoHome
            ServiceType.APP_GO_OFFICE_REQUEST -> strings.nativeGoOffice
            ServiceType.APP_SKIP_NEXT_WAYPOINT_REQUEST -> strings.nativeSkipWaypoint
            ServiceType.APP_START_ROUTE_REQUEST -> strings.nativeStartRoute
            else -> name
        }
        _state.update { current ->
            current.copy(
                activeFeedback = XmaxActionFeedback(
                    title = "SVC $serviceType",
                    subtitle = shortLabel,
                    kind = XmaxFeedbackKind.DIAGNOSTIC,
                    expiresAtMs = now + feedbackDurationMs,
                ),
                version = current.version + 1,
            )
        }
    }

    companion object {
        const val DEFAULT_FEEDBACK_DURATION_MS = 2500L
        const val DEFAULT_SPOTIFY_BACK_DOUBLE_TAP_WINDOW_MS = 450L
        const val ROAD_BAR_FLASH_DURATION_MS = 1800L
        const val ROAD_BAR_SHORTCUT_FLASH_DURATION_MS = 2800L
        const val ROAD_BAR_PAUSE_FLASH_DURATION_MS = 2000L
        const val ROAD_BAR_TRACK_CHANGE_FLASH_DURATION_MS = 3000L
        const val ROAD_BAR_BATTERY_FLASH_DURATION_MS = 4000L
        const val ROAD_BAR_THERMAL_FLASH_DURATION_MS = 4000L
        const val ROAD_BAR_RAIN_FLASH_DURATION_MS = 5000L
        const val ROAD_BAR_TOURING_ALERT_DURATION_MS = 5000L
        const val DEFAULT_RAIN_ALERT_COOLDOWN_MS = 20L * 60L * 1000L
        const val BATTERY_ALERT_20_THRESHOLD = 20
        const val BATTERY_ALERT_20_RESET = 25
        const val BATTERY_ALERT_10_THRESHOLD = 10
        const val BATTERY_ALERT_10_RESET = 15
        const val THERMAL_ALERT_WARM_TENTHS_C = 430
        const val THERMAL_ALERT_WARM_RESET_TENTHS_C = 400
        const val THERMAL_ALERT_HOT_TENTHS_C = 460
        const val THERMAL_ALERT_HOT_RESET_TENTHS_C = 430
        const val CADENCE_BURST_MAX_GAP_MS = 600L
        const val SOURCE_UP_CONFIRM = "UP_CONFIRM"
        const val SOURCE_UP_DIRECT = "UP_DIRECT"
        const val SOURCE_DOUBLE_UP_ZOOM_OUT = "DOUBLE_UP_ZOOM_OUT"
        const val SOURCE_DOWN_DIRECT = "DOWN_DIRECT"
        const val SOURCE_DOUBLE_DOWN_BACK = "DOUBLE_DOWN_BACK"
        const val SOURCE_SELECT_49 = "SELECT_49"
        const val SOURCE_SELECT_53 = "SELECT_53"
        const val SOURCE_SELECT_54 = "SELECT_54"

        private val debounceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private fun defaultScheduleDelayed(delayMs: Long, block: () -> Unit): () -> Unit {
            val job = debounceScope.launch {
                delay(delayMs)
                block()
            }
            return { job.cancel() }
        }

        val DEFAULT_ACTION_EXECUTOR: XmaxActionExecutor = XmaxActionExecutor { item, _ ->
            val strings = AppStrings.current()
            XmaxActionOutcome.Success(item.label.uppercase(), strings.tftLiveMapOpeningSubtitle)
        }
    }
}
