package app.pillion.core

/**
 * Persists user preferences across launches. The UI depends on this abstraction (DIP); platforms
 * provide it (Android: SharedPreferences). A null store simply means "use defaults" (e.g. previews).
 */
interface SettingsStore {
    fun themeMode(): ThemeMode
    fun setThemeMode(mode: ThemeMode)

    /** Whether the user has opted into "dedicated dash display" mode (completed onboarding). */
    fun dashEnabled(): Boolean
    fun setDashEnabled(enabled: Boolean)

    /**
     * Wall-clock epoch deadline (`System.currentTimeMillis`) until which an in-progress Wireless
     * Debugging pairing flow should resume directly on the code-entry step if One UI / Android
     * kills and recreates the app process while the user is in Developer options. `0L` = inactive.
     */
    fun pendingPairingUntilMs(): Long = 0L
    fun setPendingPairingUntilMs(untilMs: Long) {}

    /** Virtual display resolution for the dedicated dash helper. */
    fun dashResolution(): DashResolution
    fun setDashResolution(resolution: DashResolution)

    fun dashDpi(): Int = DashDpi.DEFAULT
    fun setDashDpi(dpi: Int) {}
    fun dashMargins(): DashMargins = DashMargins()
    fun setDashMargins(margins: DashMargins) {}
    fun dashMarginColor(): DashMarginColor = DashMarginColor.Black
    fun setDashMarginColor(color: DashMarginColor) {}

    /** Package selected for dedicated VD. Null means no choice yet. */
    fun dashAppPackage(): String? = null
    fun setDashAppPackage(packageName: String?) {}

    /** The head-unit the user picked at onboarding ([app.pillion.core.headunit.HeadUnitProfile.id]),
     *  or null if they haven't chosen yet (→ show the bike-selection screen). */
    fun selectedBikeId(): String?
    fun setSelectedBikeId(id: String)

    /** Minutes disconnected before XMAX Ride auto-stops (`10`, `15`, `20`, or `0` = Off). */
    fun autoStopMinutes(): Int = app.pillion.core.xmax.XmaxAutoStopPolicy.DEFAULT_TIMEOUT_MINUTES
    fun setAutoStopMinutes(minutes: Int) {}

    /** Whether to show a 1-tap notification when the bonded Yamaha XMAX 300 connects over BT. */
    fun btPromptEnabled(): Boolean = true
    fun setBtPromptEnabled(enabled: Boolean) {}

    /** Whether to query zero-cost Open-Meteo for rain-ahead alerts on `svc=3` & Launcher pill. */
    fun weatherAlertsEnabled(): Boolean = true
    fun setWeatherAlertsEnabled(enabled: Boolean) {}

    /** Whether to show 1-shot pre-sunset & post-sunset ETA alerts on `svc=3` (with offline fallback). */
    fun sunsetAlertsEnabled(): Boolean = true
    fun setSunsetAlertsEnabled(enabled: Boolean) {}

    /** Continuous riding minutes before firing a gentle `svc=3` break reminder (`60`, `90`, `120`, or `0` = Off). */
    fun breakReminderMinutes(): Int = app.pillion.core.xmax.XmaxTouringCopilot.DEFAULT_BREAK_INTERVAL_MINUTES
    fun setBreakReminderMinutes(minutes: Int) {}

    /** Saved Home address for handlebar long-press Select (`svc=53`). */
    fun homeAddress(): String = ""
    fun setHomeAddress(address: String) {}

    /** Optional exact `"lat,lon"` coordinates saved alongside [homeAddress] (from autocomplete/GPS). */
    fun homeCoordinates(): String = ""
    fun setHomeCoordinates(coordinates: String) {}

    /** Saved Work address for handlebar long-press Select (`svc=54`). */
    fun workAddress(): String = ""
    fun setWorkAddress(address: String) {}

    /** Optional exact `"lat,lon"` coordinates saved alongside [workAddress] (from autocomplete/GPS). */
    fun workCoordinates(): String = ""
    fun setWorkCoordinates(coordinates: String) {}

    /** Preferred navigation app (Google Maps or Waze) for Home / Work Select shortcuts. */
    fun shortcutNavApp(): app.pillion.core.xmax.XmaxShortcutNavApp =
        app.pillion.core.xmax.XmaxShortcutNavApp.GOOGLE_MAPS
    fun setShortcutNavApp(app: app.pillion.core.xmax.XmaxShortcutNavApp) {}

    /** Whether the software-only Fuel Range Assistant is enabled on Home & `svc=3`. */
    fun fuelAssistantEnabled(): Boolean = true
    fun setFuelAssistantEnabled(enabled: Boolean) {}

    /** Estimated full-tank range for the Yamaha XMAX 300 (`280`, `300`, `330`, or `360` km). */
    fun fuelTankRangeKm(): Int = app.pillion.core.xmax.XmaxFuelAssistant.DEFAULT_TANK_RANGE_KM
    fun setFuelTankRangeKm(rangeKm: Int) {}

    /** Accumulated ridden distance in meters since the last "Full tank" reset. */
    fun fuelRiddenMeters(): Long = 0L
    fun setFuelRiddenMeters(meters: Long) {}

    /** Wall-clock epoch ms of the last "Full tank" reset (`0L` = not calibrated yet). */
    fun fuelLastResetAtMs(): Long = 0L
    fun setFuelLastResetAtMs(timestampMs: Long) {}
}
