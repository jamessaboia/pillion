package app.pillion.core

import kotlinx.coroutines.flow.StateFlow

/** Recognized Android manufacturer families for tailored Developer Options onboarding guides. */
enum class DashDeviceBrand {
    SAMSUNG,
    XIAOMI,
    MOTOROLA,
    GENERIC,
}

/** Pure KMP classifier mapping `Build.MANUFACTURER` / `Build.BRAND` to a tailored setup guide. */
fun classifyDeviceBrand(manufacturer: String?, brand: String? = null): DashDeviceBrand {
    val combined = "${manufacturer.orEmpty()} ${brand.orEmpty()}".lowercase()
    return when {
        "samsung" in combined -> DashDeviceBrand.SAMSUNG
        "xiaomi" in combined || "redmi" in combined || "poco" in combined -> DashDeviceBrand.XIAOMI
        "motorola" in combined || combined.split(' ', '-', '_').any { it == "moto" } -> DashDeviceBrand.MOTOROLA
        else -> DashDeviceBrand.GENERIC
    }
}

/** Lifecycle of the dedicated-dash setup and session. */
enum class DashStage {
    /** Not connected — needs pairing (first time) or a reconnect. */
    Idle,
    Pairing,
    Connecting,
    /** Shell bootstrap is ready; the dash can be cast. */
    Connected,
    /** The helper is running and streaming the foreground app to the dash. */
    Casting,
    Error,
}

data class DashState(
    val stage: DashStage = DashStage.Idle,
    val message: String? = null,
    val portReady: Boolean = false,
    val wifiConnected: Boolean = true,
    val developerOptionsEnabled: Boolean = true,
    val deviceBrand: DashDeviceBrand = DashDeviceBrand.GENERIC,
    val quickReconnectActive: Boolean = false,
)

/**
 * Drives the "dedicated dash display" feature for the UI (onboarding + settings). The UI depends
 * only on this abstraction (DIP); Android provides the implementation backed by the in-app ADB
 * bootstrap, the privileged capture helper, and the foreground service. Platforms that can't offer
 * it (e.g. iOS) simply pass `null` and the feature is hidden.
 *
 * Single responsibility: expose the connect/cast lifecycle as state + intents — it knows nothing
 * about Compose, and the screens know nothing about ADB.
 */
interface DashSetup {
    val state: StateFlow<DashState>

    /** Request notification permission upfront when entering the setup wizard (no-op if already granted). */
    fun ensureNotificationPermission() {}

    /** Refresh live Wi-Fi, Developer Options, and runtime readiness flags (e.g. on Activity resume). */
    fun refreshEnvironment() {}

    /** Open Android's About Phone screen so the user can enable Developer Options. */
    fun openAboutPhoneSettings() {}

    /** Start pairing service discovery and show the notification used to enter the pairing code. */
    fun startPairingAssistant()

    /** Start post-reboot mDNS reconnect discovery reusing the saved key (zero 6-digit code). */
    fun startQuickReconnect() {
        connect()
    }

    /** Cancel background pairing/reconnect discovery and active setup notifications. */
    fun stopAssistants() {}

    /** Open Android's Developer options screen (highlighting Wireless debugging where supported). */
    fun openWirelessDebuggingSettings()

    /** Pair using auto-discovered port, or parse a fallback "port code" submission. */
    fun pair(code: String)

    /** Pair once using the code + port from Wireless debugging → "Pair device with pairing code". */
    fun pair(host: String, pairingPort: Int, code: String)

    /** Connect to the phone's own adbd (mDNS auto-discovery, reusing the stored pairing key). */
    fun connect()
}
