package app.pillion.core.xmax

import app.pillion.core.Logger
import app.pillion.core.NaviFrameView
import app.pillion.core.nowMs as platformNowMs
import app.pillion.protocol.ServiceType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Pure, thread-safe state machine driving the dedicated XMAX Dash launcher.
 *
 * Consumes inbound NaviLite frames forwarded by `MirrorEngine.onInboundFrame`:
 * - `svc=51` (Up): moves focus circularly Up immediately; a second `51` within
 *   [doubleTapWindowMs] restores the pre-first-press item and confirms it (`DOUBLE_UP`).
 * - `svc=52` (Down): moves focus circularly Down and cancels any pending double-Up.
 * - `svc=49` (Native Select -> Stop Route): confirms the currently focused item (`SELECT_49`).
 * - `svc=48, 50, 53, 54` (Other native Select-menu options): logs and flashes a diagnostic toast.
 * - `svc=65` (Vehicle speed): decodes live speed into the left telemetry panel.
 */
class XmaxDashController(
    initialItems: List<XmaxMenuItem> = defaultXmaxMenuItems(),
    isPreview: Boolean = false,
    private val nowMs: () -> Long = { platformNowMs() },
    private val doubleTapWindowMs: Long = DEFAULT_DOUBLE_TAP_WINDOW_MS,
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

    /** Handles physical/simulated Up (`svc=51`) with double-tap confirm support. */
    fun onUpPressed() {
        val now = nowMs()
        var logLine: String? = null
        _state.update { current ->
            if (current.items.isEmpty()) return@update current
            val anchor = current.pendingUpAnchor
            val anchorAt = current.pendingUpAtMs
            val isDoubleUp = anchor != null &&
                anchorAt != null &&
                (now - anchorAt) in 0..doubleTapWindowMs

            if (isDoubleUp) {
                val targetIndex = anchor.coerceIn(0, current.items.lastIndex)
                val item = current.items[targetIndex]
                logLine = "xmax-dash: confirm item=${item.id.name} installed=${item.installed} via=$SOURCE_DOUBLE_UP"
                current.copy(
                    selectedIndex = targetIndex,
                    activeFeedback = feedbackForConfirmation(item, SOURCE_DOUBLE_UP, now),
                    pendingUpAnchor = null,
                    pendingUpAtMs = null,
                    version = current.version + 1,
                )
            } else {
                val nextIndex = (current.selectedIndex - 1 + current.items.size) % current.items.size
                logLine = "xmax-dash: focus index=$nextIndex item=${current.items[nextIndex].id.name} via=UP"
                current.copy(
                    selectedIndex = nextIndex,
                    pendingUpAnchor = current.selectedIndex,
                    pendingUpAtMs = now,
                    version = current.version + 1,
                )
            }
        }
        logLine?.let { Logger.d(it) }
    }

    /** Handles physical/simulated Down (`svc=52`), resetting any pending double-Up window. */
    fun onDownPressed() {
        var logLine: String? = null
        _state.update { current ->
            if (current.items.isEmpty()) return@update current
            val nextIndex = (current.selectedIndex + 1) % current.items.size
            logLine = "xmax-dash: focus index=$nextIndex item=${current.items[nextIndex].id.name} via=DOWN"
            current.copy(
                selectedIndex = nextIndex,
                pendingUpAnchor = null,
                pendingUpAtMs = null,
                version = current.version + 1,
            )
        }
        logLine?.let { Logger.d(it) }
    }

    /** Confirms the currently focused launcher item (triggered by `svc=49` or simulator). */
    fun confirmSelected(source: String = SOURCE_SELECT_49) {
        val now = nowMs()
        var logLine: String? = null
        _state.update { current ->
            val item = current.selectedItem ?: return@update current
            logLine = "xmax-dash: confirm item=${item.id.name} installed=${item.installed} via=$source"
            current.copy(
                activeFeedback = feedbackForConfirmation(item, source, now),
                pendingUpAnchor = null,
                pendingUpAtMs = null,
                version = current.version + 1,
            )
        }
        logLine?.let { Logger.d(it) }
    }

    /** Updates link status reflected in the telemetry panel header. */
    fun setLinkConnected(connected: Boolean) {
        _state.update { current ->
            if (current.linkConnected == connected) current
            else current.copy(linkConnected = connected, version = current.version + 1)
        }
    }

    /** Clears speed back to unknown (`--`), used by the local preview simulator. */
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
     * Returns a render-ready snapshot with the given [clockText] and any expired feedback cleared.
     * Avoids background timer coroutines for toast expiration.
     */
    fun snapshot(clockText: String, now: Long = nowMs()): XmaxDashState {
        val current = _state.value
        val validFeedback = current.activeFeedback?.takeIf { now < it.expiresAtMs }
        return current.copy(
            clockText = clockText,
            activeFeedback = validFeedback,
        )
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
                    message = "Menu cmd: svc=$serviceType ($shortLabel)",
                    kind = XmaxFeedbackKind.DIAGNOSTIC,
                    expiresAtMs = now + feedbackDurationMs,
                ),
                pendingUpAnchor = null,
                pendingUpAtMs = null,
                version = current.version + 1,
            )
        }
    }

    private fun feedbackForConfirmation(
        item: XmaxMenuItem,
        source: String,
        now: Long,
    ): XmaxActionFeedback {
        val viaTag = when (source) {
            SOURCE_DOUBLE_UP -> "▲▲"
            SOURCE_SELECT_49 -> "SEL"
            else -> source
        }
        return if (item.installed) {
            XmaxActionFeedback(
                message = "✓ ${item.label} ($viaTag) — launch in SPEC-04",
                kind = XmaxFeedbackKind.CONFIRMED,
                expiresAtMs = now + feedbackDurationMs,
            )
        } else {
            XmaxActionFeedback(
                message = "${item.label} not installed ($viaTag)",
                kind = XmaxFeedbackKind.NOT_INSTALLED,
                expiresAtMs = now + feedbackDurationMs,
            )
        }
    }

    companion object {
        const val DEFAULT_DOUBLE_TAP_WINDOW_MS = 650L
        const val DEFAULT_FEEDBACK_DURATION_MS = 2500L
        const val SOURCE_DOUBLE_UP = "DOUBLE_UP"
        const val SOURCE_SELECT_49 = "SELECT_49"
    }
}
