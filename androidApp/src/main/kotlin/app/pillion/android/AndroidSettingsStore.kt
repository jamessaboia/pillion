package app.pillion.android

import android.content.Context
import app.pillion.core.DashDpi
import app.pillion.core.DashMargins
import app.pillion.core.DashMarginColor
import app.pillion.core.DashResolution
import app.pillion.core.SettingsStore
import app.pillion.core.ThemeMode
import app.pillion.core.xmax.XmaxAutoStopPolicy
import app.pillion.core.xmax.XmaxFuelAssistant
import app.pillion.core.xmax.XmaxShortcutNavApp
import app.pillion.core.xmax.XmaxShortcutNavUri
import app.pillion.core.xmax.XmaxTouringCopilot

/** [SettingsStore] backed by SharedPreferences. Single responsibility: persist preferences. */
class AndroidSettingsStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences("pillion.settings", Context.MODE_PRIVATE)

    override fun themeMode(): ThemeMode =
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null) ?: ThemeMode.DARK.name) }
            .getOrDefault(ThemeMode.DARK)

    override fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
    }

    override fun dashEnabled(): Boolean = prefs.getBoolean(KEY_DASH_ENABLED, false)

    override fun setDashEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DASH_ENABLED, enabled).apply()
    }

    override fun pendingPairingUntilMs(): Long = prefs.getLong(KEY_PENDING_PAIRING_UNTIL_MS, 0L)

    override fun setPendingPairingUntilMs(untilMs: Long) {
        // Use commit() so process death immediately after switching to Developer Options never drops it.
        prefs.edit().putLong(KEY_PENDING_PAIRING_UNTIL_MS, untilMs).commit()
    }

    override fun dashResolution(): DashResolution =
        DashResolution.fromName(prefs.getString(KEY_DASH_RESOLUTION, null))

    override fun setDashResolution(resolution: DashResolution) {
        prefs.edit().putString(KEY_DASH_RESOLUTION, resolution.name).apply()
    }

    override fun dashDpi(): Int = DashDpi.snap(prefs.getInt(KEY_DASH_DPI, DashDpi.DEFAULT))
    override fun setDashDpi(dpi: Int) { prefs.edit().putInt(KEY_DASH_DPI, DashDpi.snap(dpi)).apply() }

    override fun dashMargins(): DashMargins {
        // Existing saved values (including zero) win over clean-install defaults.
        val defaults = DashMargins()
        return DashMargins.clamped(
            prefs.getInt("dash_left_margin", defaults.left),
            prefs.getInt("dash_bottom_margin", defaults.bottom),
        )
    }
    override fun setDashMargins(margins: DashMargins) {
        val safe = DashMargins.clamped(margins.left, margins.bottom)
        prefs.edit().putInt("dash_left_margin", safe.left).putInt("dash_bottom_margin", safe.bottom).apply()
    }
    override fun dashMarginColor() = DashMarginColor.fromName(prefs.getString("dash_margin_color", null))
    override fun setDashMarginColor(color: DashMarginColor) { prefs.edit().putString("dash_margin_color", color.name).apply() }

    override fun dashAppPackage(): String? = prefs.getString(KEY_DASH_APP, null)

    override fun setDashAppPackage(packageName: String?) {
        prefs.edit().putString(KEY_DASH_APP, packageName).apply()
    }

    override fun selectedBikeId(): String? = prefs.getString(KEY_BIKE, null)

    override fun setSelectedBikeId(id: String) {
        prefs.edit().putString(KEY_BIKE, id).apply()
    }

    override fun autoStopMinutes(): Int =
        XmaxAutoStopPolicy.sanitizeTimeoutMinutes(
            prefs.getInt(KEY_AUTO_STOP_MINUTES, XmaxAutoStopPolicy.DEFAULT_TIMEOUT_MINUTES),
        )

    override fun setAutoStopMinutes(minutes: Int) {
        prefs.edit().putInt(KEY_AUTO_STOP_MINUTES, XmaxAutoStopPolicy.sanitizeTimeoutMinutes(minutes)).apply()
    }

    override fun btPromptEnabled(): Boolean = prefs.getBoolean(KEY_BT_PROMPT_ENABLED, true)

    override fun setBtPromptEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BT_PROMPT_ENABLED, enabled).apply()
    }

    override fun weatherAlertsEnabled(): Boolean = prefs.getBoolean(KEY_WEATHER_ALERTS_ENABLED, true)

    override fun setWeatherAlertsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEATHER_ALERTS_ENABLED, enabled).apply()
    }

    override fun sunsetAlertsEnabled(): Boolean = prefs.getBoolean(KEY_SUNSET_ALERTS_ENABLED, true)

    override fun setSunsetAlertsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SUNSET_ALERTS_ENABLED, enabled).apply()
    }

    override fun breakReminderMinutes(): Int =
        XmaxTouringCopilot.sanitizeBreakIntervalMinutes(
            prefs.getInt(KEY_BREAK_REMINDER_MINUTES, XmaxTouringCopilot.DEFAULT_BREAK_INTERVAL_MINUTES),
        )

    override fun setBreakReminderMinutes(minutes: Int) {
        prefs.edit()
            .putInt(KEY_BREAK_REMINDER_MINUTES, XmaxTouringCopilot.sanitizeBreakIntervalMinutes(minutes))
            .apply()
    }

    override fun homeAddress(): String = prefs.getString(KEY_HOME_ADDRESS, "").orEmpty()

    override fun setHomeAddress(address: String) {
        val cleaned = XmaxShortcutNavUri.normalizeAddress(address)
        prefs.edit().putString(KEY_HOME_ADDRESS, cleaned).apply()
    }

    override fun homeCoordinates(): String = prefs.getString(KEY_HOME_COORDS, "").orEmpty()

    override fun setHomeCoordinates(coordinates: String) {
        val canonical = XmaxShortcutNavUri.parseCoordinates(coordinates)
            ?.let { "${it.first},${it.second}" }
            .orEmpty()
        prefs.edit().putString(KEY_HOME_COORDS, canonical).apply()
    }

    override fun workAddress(): String = prefs.getString(KEY_WORK_ADDRESS, "").orEmpty()

    override fun setWorkAddress(address: String) {
        val cleaned = XmaxShortcutNavUri.normalizeAddress(address)
        prefs.edit().putString(KEY_WORK_ADDRESS, cleaned).apply()
    }

    override fun workCoordinates(): String = prefs.getString(KEY_WORK_COORDS, "").orEmpty()

    override fun setWorkCoordinates(coordinates: String) {
        val canonical = XmaxShortcutNavUri.parseCoordinates(coordinates)
            ?.let { "${it.first},${it.second}" }
            .orEmpty()
        prefs.edit().putString(KEY_WORK_COORDS, canonical).apply()
    }

    override fun shortcutNavApp(): XmaxShortcutNavApp =
        XmaxShortcutNavApp.fromName(prefs.getString(KEY_SHORTCUT_NAV_APP, null))

    override fun setShortcutNavApp(app: XmaxShortcutNavApp) {
        prefs.edit().putString(KEY_SHORTCUT_NAV_APP, app.name).apply()
    }

    override fun fuelAssistantEnabled(): Boolean = prefs.getBoolean(KEY_FUEL_ASSISTANT_ENABLED, true)

    override fun setFuelAssistantEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_FUEL_ASSISTANT_ENABLED, enabled).apply()
    }

    override fun fuelTankRangeKm(): Int =
        XmaxFuelAssistant.sanitizeTankRangeKm(
            prefs.getInt(KEY_FUEL_TANK_RANGE_KM, XmaxFuelAssistant.DEFAULT_TANK_RANGE_KM),
        )

    override fun setFuelTankRangeKm(rangeKm: Int) {
        prefs.edit()
            .putInt(KEY_FUEL_TANK_RANGE_KM, XmaxFuelAssistant.sanitizeTankRangeKm(rangeKm))
            .apply()
    }

    override fun fuelRiddenMeters(): Long = prefs.getLong(KEY_FUEL_RIDDEN_METERS, 0L).coerceAtLeast(0L)

    override fun setFuelRiddenMeters(meters: Long) {
        prefs.edit().putLong(KEY_FUEL_RIDDEN_METERS, meters.coerceAtLeast(0L)).apply()
    }

    override fun fuelLastResetAtMs(): Long = prefs.getLong(KEY_FUEL_LAST_RESET_AT_MS, 0L).coerceAtLeast(0L)

    override fun setFuelLastResetAtMs(timestampMs: Long) {
        prefs.edit().putLong(KEY_FUEL_LAST_RESET_AT_MS, timestampMs.coerceAtLeast(0L)).apply()
    }

    private companion object {
        const val KEY_THEME = "theme_mode"
        const val KEY_DASH_ENABLED = "dash_enabled"
        const val KEY_PENDING_PAIRING_UNTIL_MS = "pending_pairing_until_ms"
        const val KEY_DASH_RESOLUTION = "dash_resolution"
        const val KEY_BIKE = "selected_bike_id"
        const val KEY_DASH_APP = "dash_app_package"
        const val KEY_DASH_DPI = "dash_dpi"
        const val KEY_AUTO_STOP_MINUTES = "auto_stop_minutes"
        const val KEY_BT_PROMPT_ENABLED = "bt_prompt_enabled"
        const val KEY_WEATHER_ALERTS_ENABLED = "weather_alerts_enabled"
        const val KEY_SUNSET_ALERTS_ENABLED = "sunset_alerts_enabled"
        const val KEY_BREAK_REMINDER_MINUTES = "break_reminder_minutes"
        const val KEY_HOME_ADDRESS = "shortcut_home_address"
        const val KEY_HOME_COORDS = "shortcut_home_coords"
        const val KEY_WORK_ADDRESS = "shortcut_work_address"
        const val KEY_WORK_COORDS = "shortcut_work_coords"
        const val KEY_SHORTCUT_NAV_APP = "shortcut_nav_app"
        const val KEY_FUEL_ASSISTANT_ENABLED = "fuel_assistant_enabled"
        const val KEY_FUEL_TANK_RANGE_KM = "fuel_tank_range_km"
        const val KEY_FUEL_RIDDEN_METERS = "fuel_ridden_meters"
        const val KEY_FUEL_LAST_RESET_AT_MS = "fuel_last_reset_at_ms"
    }
}
