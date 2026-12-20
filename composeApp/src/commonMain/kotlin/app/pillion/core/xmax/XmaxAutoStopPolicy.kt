package app.pillion.core.xmax

/**
 * Pure policy governing post-ignition reconnect backoff and automatic idle shutdown
 * for `CastMode.XMAX_DASH`, preventing the 12-hour touring WakeLock from draining the
 * phone battery if the rider parks and forgets to stop the Cockpit.
 */
object XmaxAutoStopPolicy {
    /** Default idle disconnect window before auto-stopping the Cockpit (covers fuel/coffee stops). */
    const val DEFAULT_TIMEOUT_MINUTES = 15

    /** User-selectable timeout options in Settings (`0` = disabled / never auto-stop). */
    val VALID_TIMEOUT_OPTIONS_MINUTES: List<Int> = listOf(10, 15, 20, 0)

    /** Fast reconnect phase (0..3 min): instant recovery on quick ignition cycles or fuel stops. */
    const val FAST_RECONNECT_WINDOW_MS = 3L * 60L * 1000L
    const val FAST_RECONNECT_DELAY_MS = 1_500L

    /** Medium reconnect phase (3..10 min): gentler RFCOMM polling. */
    const val MEDIUM_RECONNECT_WINDOW_MS = 10L * 60L * 1000L
    const val MEDIUM_RECONNECT_DELAY_MS = 5_000L

    /** Slow reconnect phase (> 10 min until auto-stop): minimal battery draw. */
    const val SLOW_RECONNECT_DELAY_MS = 10_000L

    /** Minimum gap between 1-tap BT prompt notifications to ignore Yamaha multi-profile bursts. */
    const val BT_PROMPT_DEBOUNCE_MS = 30_000L

    /** Snaps any persisted value to a supported timeout option. */
    fun sanitizeTimeoutMinutes(minutes: Int): Int =
        if (minutes in VALID_TIMEOUT_OPTIONS_MINUTES) minutes else DEFAULT_TIMEOUT_MINUTES

    /**
     * Returns the RFCOMM reconnect backoff interval for a given continuous [disconnectedMs] duration.
     */
    fun reconnectDelayMs(disconnectedMs: Long): Long = when {
        disconnectedMs < FAST_RECONNECT_WINDOW_MS -> FAST_RECONNECT_DELAY_MS
        disconnectedMs < MEDIUM_RECONNECT_WINDOW_MS -> MEDIUM_RECONNECT_DELAY_MS
        else -> SLOW_RECONNECT_DELAY_MS
    }

    /**
     * Returns true once the session has remained disconnected continuously for at least
     * [timeoutMinutes] minutes (always false when [timeoutMinutes] is `0` / disabled).
     */
    fun shouldAutoStop(disconnectedMs: Long, timeoutMinutes: Int): Boolean {
        val safeMinutes = sanitizeTimeoutMinutes(timeoutMinutes)
        if (safeMinutes <= 0) return false
        return disconnectedMs >= safeMinutes.toLong() * 60_000L
    }

    /**
     * Returns true when a newly arrived `ACTION_ACL_CONNECTED` broadcast falls inside the
     * [windowMs] debounce window after [lastPromptAtMs], suppressing duplicate vibration bursts
     * while Yamaha's Bluetooth profiles finish connecting.
     */
    fun shouldSuppressBtPrompt(
        nowMs: Long,
        lastPromptAtMs: Long,
        windowMs: Long = BT_PROMPT_DEBOUNCE_MS,
    ): Boolean {
        if (lastPromptAtMs <= 0L || windowMs <= 0L) return false
        val elapsed = nowMs - lastPromptAtMs
        return elapsed in 0L until windowMs
    }
}
