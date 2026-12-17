package app.pillion.core.xmax

import app.pillion.core.Logger
import app.pillion.core.NaviFrameView
import app.pillion.core.nowMs as platformNowMs
import app.pillion.protocol.ServiceType
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure, thread-safe state machine driving the dedicated XMAX Dash Coolwalk cockpit.
 *
 * Consumes inbound NaviLite frames forwarded by `MirrorEngine.onInboundFrame`:
 * - `svc=51` (Up): moves focus circularly Up immediately and arms a short rock-confirm window.
 *   Repeated `51` presses NEVER confirm (eliminates accidental confirmations when scrolling fast).
 * - `svc=52` (Down): if received within [rockConfirmWindowMs] of `51`, naturally steps focus back
 *   to the pre-`51` item and confirms it (`ROCK_CONFIRM`, badge `▲▼`). Otherwise moves focus
 *   circularly Down normally.
 * - `svc=49` (Native Select -> Stop Route): confirms the currently focused item (`SELECT_49`, badge `SEL`).
 * - `svc=48, 50, 53, 54` (Other native Select-menu options): logs and flashes a Hero diagnostic card.
 * - `svc=65` (Vehicle speed): silently parses and stores live bike speed in background state.
 *
 * Supports two vertical decks:
 * - [XmaxDeckMode.LAUNCHER]: Google Maps, Waze, Spotify (confirming Spotify enters [XmaxDeckMode.SPOTIFY_DECK]).
 * - [XmaxDeckMode.SPOTIFY_DECK]: Play/Pause, Next Track, Prev Track, Back (screen-off media controls).
 */
class XmaxDashController(
    initialItems: List<XmaxMenuItem> = defaultXmaxMenuItems(),
    isPreview: Boolean = false,
    private val actionExecutor: XmaxActionExecutor = DEFAULT_ACTION_EXECUTOR,
    private val nowMs: () -> Long = { platformNowMs() },
    private val rockConfirmWindowMs: Long = DEFAULT_ROCK_CONFIRM_WINDOW_MS,
    private val feedbackDurationMs: Long = DEFAULT_FEEDBACK_DURATION_MS,
) {
    private val _state = MutableStateFlow(
        XmaxDashState(
            items = initialItems,
            selectedIndex = 0,
            isPreview = isPreview,
        ),
    )
    val state: StateFlow<XmaxDashState> = _state.asStateFlow()

    private val _roadBarText = MutableStateFlow(formatXmaxRoadBarText(_state.value))
    /** Live string mirrored to Yamaha's native bottom bar (`CUR_ROAD_NAME_UPDATE svc=3`). */
    val roadBarText: StateFlow<String> = _roadBarText.asStateFlow()

    @Volatile private var lastNavButtonAtMs: Long? = null

    /** Entry point wired directly to `MirrorEngine(onInboundFrame = ...)`. */
    fun onInboundFrame(frame: NaviFrameView) {
        when (frame.serviceType) {
            ServiceType.APP_MAP_ZOOM_IN_REQUEST -> onUpPressed()
            ServiceType.APP_MAP_ZOOM_OUT_REQUEST -> onDownPressed()
            ServiceType.APP_STOP_ROUTE_REQUEST -> confirmSelected(source = SOURCE_SELECT_49)
            ServiceType.MCU_VEHICLE_SPEED_UPDATE -> onVehicleSpeedFrame(frame.payload)
            ServiceType.APP_START_ROUTE_REQUEST,
            ServiceType.APP_SKIP_NEXT_WAYPOINT_REQUEST,
            ServiceType.APP_GO_HOME_REQUEST,
            ServiceType.APP_GO_OFFICE_REQUEST -> onOtherNativeSelectCommand(frame.serviceType)
            else -> Unit
        }
    }

    /**
     * Handles physical/simulated Up (`svc=51`): always scrolls focus circularly up and arms the
     * alternating Rock Confirm (`▲ -> ▼`) anchor. Rapid `▲▲▲` presses never trigger confirmation.
     */
    fun onUpPressed() {
        val now = nowMs()
        logButtonCadence(ServiceType.APP_MAP_ZOOM_IN_REQUEST, now)
        var focusLog: String? = null

        _state.update { current ->
            when (current.deckMode) {
                XmaxDeckMode.LAUNCHER -> {
                    if (current.items.isEmpty()) return@update current
                    val nextIndex = (current.selectedIndex - 1 + current.items.size) % current.items.size
                    focusLog = "xmax-dash: focus deck=LAUNCHER index=$nextIndex item=${current.items[nextIndex].id.name} via=UP"
                    current.copy(
                        selectedIndex = nextIndex,
                        pendingRockAnchor = current.selectedIndex,
                        pendingRockAtMs = now,
                        version = current.version + 1,
                    )
                }
                XmaxDeckMode.SPOTIFY_DECK -> {
                    val size = SPOTIFY_DECK_ACTIONS.size
                    val nextIndex = (current.spotifySelectedIndex - 1 + size) % size
                    focusLog = "xmax-dash: focus deck=SPOTIFY_DECK index=$nextIndex action=${SPOTIFY_DECK_ACTIONS[nextIndex].name} via=UP"
                    current.copy(
                        spotifySelectedIndex = nextIndex,
                        pendingRockAnchor = current.spotifySelectedIndex,
                        pendingRockAtMs = now,
                        version = current.version + 1,
                    )
                }
            }
        }
        focusLog?.let { Logger.d(it) }
    }

    /**
     * Handles physical/simulated Down (`svc=52`): if pressed within [rockConfirmWindowMs] after Up,
     * restores the pre-Up item and confirms it (`ROCK_CONFIRM`); otherwise moves focus down normally.
     */
    fun onDownPressed() {
        val now = nowMs()
        logButtonCadence(ServiceType.APP_MAP_ZOOM_OUT_REQUEST, now)

        var pendingExecution: PendingConfirmation? = null
        var focusLog: String? = null

        _state.update { current ->
            val anchor = current.pendingRockAnchor
            val anchorAt = current.pendingRockAtMs
            val isRockConfirm = anchor != null &&
                anchorAt != null &&
                (now - anchorAt) in 0..rockConfirmWindowMs

            if (isRockConfirm) {
                focusLog = null
                when (current.deckMode) {
                    XmaxDeckMode.LAUNCHER -> {
                        if (current.items.isEmpty()) return@update current
                        val targetIndex = anchor.coerceIn(0, current.items.lastIndex)
                        val updated = current.copy(
                            selectedIndex = targetIndex,
                            pendingRockAnchor = null,
                            pendingRockAtMs = null,
                            version = current.version + 1,
                        )
                        pendingExecution = PendingConfirmation.LauncherItem(
                            item = updated.items[targetIndex],
                            snapshot = updated,
                        )
                        updated
                    }
                    XmaxDeckMode.SPOTIFY_DECK -> {
                        val targetIndex = anchor.coerceIn(0, SPOTIFY_DECK_ACTIONS.lastIndex)
                        val updated = current.copy(
                            spotifySelectedIndex = targetIndex,
                            pendingRockAnchor = null,
                            pendingRockAtMs = null,
                            version = current.version + 1,
                        )
                        pendingExecution = PendingConfirmation.SpotifyControl(
                            action = SPOTIFY_DECK_ACTIONS[targetIndex],
                            snapshot = updated,
                        )
                        updated
                    }
                }
            } else {
                pendingExecution = null
                when (current.deckMode) {
                    XmaxDeckMode.LAUNCHER -> {
                        if (current.items.isEmpty()) return@update current
                        val nextIndex = (current.selectedIndex + 1) % current.items.size
                        focusLog = "xmax-dash: focus deck=LAUNCHER index=$nextIndex item=${current.items[nextIndex].id.name} via=DOWN"
                        current.copy(
                            selectedIndex = nextIndex,
                            pendingRockAnchor = null,
                            pendingRockAtMs = null,
                            version = current.version + 1,
                        )
                    }
                    XmaxDeckMode.SPOTIFY_DECK -> {
                        val size = SPOTIFY_DECK_ACTIONS.size
                        val nextIndex = (current.spotifySelectedIndex + 1) % size
                        focusLog = "xmax-dash: focus deck=SPOTIFY_DECK index=$nextIndex action=${SPOTIFY_DECK_ACTIONS[nextIndex].name} via=DOWN"
                        current.copy(
                            spotifySelectedIndex = nextIndex,
                            pendingRockAnchor = null,
                            pendingRockAtMs = null,
                            version = current.version + 1,
                        )
                    }
                }
            }
        }

        focusLog?.let { Logger.d(it) }
        pendingExecution?.let { dispatchConfirmation(it, SOURCE_ROCK_CONFIRM, now) }
    }

    /** Confirms the currently focused item in the active deck (triggered by `svc=49` or simulator). */
    fun confirmSelected(source: String = SOURCE_SELECT_49) {
        val now = nowMs()
        var pendingExecution: PendingConfirmation? = null

        _state.update { current ->
            val cleared = current.copy(
                pendingRockAnchor = null,
                pendingRockAtMs = null,
            )
            pendingExecution = when (cleared.deckMode) {
                XmaxDeckMode.LAUNCHER -> {
                    val item = cleared.selectedItem ?: return@update current
                    PendingConfirmation.LauncherItem(item = item, snapshot = cleared)
                }
                XmaxDeckMode.SPOTIFY_DECK -> {
                    PendingConfirmation.SpotifyControl(
                        action = cleared.selectedSpotifyAction,
                        snapshot = cleared,
                    )
                }
            }
            cleared
        }

        pendingExecution?.let { dispatchConfirmation(it, source, now) }
    }

    /** Updates link status reflected in the left status strip header. */
    fun setLinkConnected(connected: Boolean) {
        _state.update { current ->
            if (current.linkConnected == connected) current
            else current.copy(linkConnected = connected, version = current.version + 1)
        }
    }

    /** Updates live phone battery telemetry displayed in the top-left status strip. */
    fun updateBattery(battery: XmaxPhoneBattery?) {
        val normalized = battery?.copy(percent = battery.percent.coerceIn(0, 100))
        _state.update { current ->
            if (current.battery == normalized) current
            else current.copy(battery = normalized, version = current.version + 1)
        }
    }

    /** Updates live Spotify / active media playback metadata shown in the Hero Card & `svc=3` bar. */
    fun updateNowPlaying(nowPlaying: XmaxNowPlaying?) {
        val cleaned = nowPlaying?.takeIf { it.title.isNotBlank() }?.let {
            it.copy(title = it.title.trim(), artist = it.artist.trim())
        }
        _state.update { current ->
            if (current.nowPlaying == cleaned) current
            else current.copy(nowPlaying = cleaned, version = current.version + 1)
        }
        syncRoadBarText()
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

        _state.update { current ->
            if (current.navGuidance == cleaned) current
            else current.copy(navGuidance = cleaned, version = current.version + 1)
        }
        syncRoadBarText()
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

    private fun logButtonCadence(serviceType: Int, now: Long) {
        val prev = lastNavButtonAtMs
        lastNavButtonAtMs = now
        val dt = if (prev != null) now - prev else -1L
        Logger.d("xmax-dash: input svc=$serviceType dtMs=$dt")
    }

    private fun dispatchConfirmation(
        target: PendingConfirmation,
        source: String,
        now: Long,
    ) {
        when (target) {
            is PendingConfirmation.LauncherItem -> executeLauncherConfirmation(
                item = target.item,
                stateSnapshot = target.snapshot,
                source = source,
                now = now,
            )
            is PendingConfirmation.SpotifyControl -> executeSpotifyDeckConfirmation(
                action = target.action,
                stateSnapshot = target.snapshot,
                source = source,
                now = now,
            )
        }
    }

    private fun executeLauncherConfirmation(
        item: XmaxMenuItem,
        stateSnapshot: XmaxDashState,
        source: String,
        now: Long,
    ) {
        val viaTag = viaBadge(source)

        if (!item.installed) {
            val feedback = XmaxActionFeedback(
                title = "NO APP",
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

        // Confirming installed Spotify enters the dedicated screen-off Spotify Controls Deck.
        if (item.id == XmaxAppId.SPOTIFY) {
            Logger.d("xmax-dash: enter-deck mode=SPOTIFY_DECK via=$source")
            _state.update { current ->
                current.copy(
                    deckMode = XmaxDeckMode.SPOTIFY_DECK,
                    spotifySelectedIndex = 0,
                    activeFeedback = null,
                    pendingRockAnchor = null,
                    pendingRockAtMs = null,
                    version = current.version + 1,
                )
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
        )
        Logger.d("xmax-dash: confirm item=${item.id.name} installed=true outcome=$outcomeTag via=$source")
        _state.update { current ->
            current.copy(activeFeedback = feedback, version = current.version + 1)
        }
    }

    private fun executeSpotifyDeckConfirmation(
        action: XmaxSpotifyAction,
        stateSnapshot: XmaxDashState,
        source: String,
        now: Long,
    ) {
        if (action == XmaxSpotifyAction.BACK) {
            Logger.d("xmax-dash: exit-deck mode=LAUNCHER via=$source")
            _state.update { current ->
                val spotifyIndex = current.items.indexOfFirst { it.id == XmaxAppId.SPOTIFY }
                    .takeIf { it >= 0 } ?: current.selectedIndex
                current.copy(
                    deckMode = XmaxDeckMode.LAUNCHER,
                    selectedIndex = spotifyIndex,
                    activeFeedback = null,
                    pendingRockAnchor = null,
                    pendingRockAtMs = null,
                    version = current.version + 1,
                )
            }
            return
        }

        val viaTag = viaBadge(source)
        val result = runCatching { actionExecutor.executeSpotifyAction(action, stateSnapshot) }
        val (feedback, outcomeTag) = outcomeToFeedback(
            result = result,
            fallbackTitle = action.label.uppercase(),
            logLabel = "SPOTIFY_${action.name}",
            viaTag = viaTag,
            now = now,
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
                subtitle = "Action failed · $viaTag",
                kind = XmaxFeedbackKind.WARNING,
                expiresAtMs = now + feedbackDurationMs,
            ) to "ERROR(${error.message ?: error::class.simpleName})"
        },
    )

    private fun viaBadge(source: String): String = when (source) {
        SOURCE_ROCK_CONFIRM -> "▲▼"
        SOURCE_SELECT_49 -> "SEL"
        else -> source
    }

    private fun formatSubtitle(subtitle: String, viaTag: String): String =
        if (subtitle.isBlank()) viaTag else "$subtitle · $viaTag"

    private fun syncRoadBarText() {
        val formatted = formatXmaxRoadBarText(_state.value)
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
    }

    private fun onOtherNativeSelectCommand(serviceType: Int) {
        val now = nowMs()
        val name = ServiceType.nameOf(serviceType)
        Logger.d("xmax-dash: native-select svc=$serviceType($name)")
        val shortLabel = when (serviceType) {
            ServiceType.APP_GO_HOME_REQUEST -> "Go Home"
            ServiceType.APP_GO_OFFICE_REQUEST -> "Go Office"
            ServiceType.APP_SKIP_NEXT_WAYPOINT_REQUEST -> "Skip Waypoint"
            ServiceType.APP_START_ROUTE_REQUEST -> "Start Route"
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
                pendingRockAnchor = null,
                pendingRockAtMs = null,
                version = current.version + 1,
            )
        }
    }

    private sealed class PendingConfirmation {
        data class LauncherItem(val item: XmaxMenuItem, val snapshot: XmaxDashState) : PendingConfirmation()
        data class SpotifyControl(val action: XmaxSpotifyAction, val snapshot: XmaxDashState) : PendingConfirmation()
    }

    companion object {
        const val DEFAULT_ROCK_CONFIRM_WINDOW_MS = 450L
        const val DEFAULT_FEEDBACK_DURATION_MS = 2500L
        const val SOURCE_ROCK_CONFIRM = "ROCK_CONFIRM"
        const val SOURCE_SELECT_49 = "SELECT_49"

        val DEFAULT_ACTION_EXECUTOR: XmaxActionExecutor = XmaxActionExecutor { item, _ ->
            XmaxActionOutcome.Success(item.label.uppercase(), "Opening on phone")
        }
    }
}
