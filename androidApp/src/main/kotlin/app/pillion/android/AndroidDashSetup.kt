package app.pillion.android

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import app.pillion.core.DashDeviceBrand
import app.pillion.core.DashResolution
import app.pillion.core.DashSetup
import app.pillion.core.DashStage
import app.pillion.core.DashState
import app.pillion.core.classifyDeviceBrand
import app.pillion.core.i18n.AppStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Android [DashSetup]: drives one-time pairing, post-reboot zero-code auto-reconnect, live
 * environment detection (Wi-Fi, Developer Options, manufacturer brand), and highlighted Settings
 * shortcuts. Single responsibility: bridge Android setup capabilities into [DashState].
 */
class AndroidDashSetup(
    context: Context,
    private val requestNotificationPermission: (onGranted: (() -> Unit)?) -> Unit = {},
) : DashSetup {
    private val context = context.applicationContext
    private val settings = AndroidSettingsStore(this.context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val deviceBrand: DashDeviceBrand = classifyDeviceBrand(Build.MANUFACTURER, Build.BRAND)
    private val _state = MutableStateFlow(
        DashState(
            wifiConnected = isWifiConnected(),
            developerOptionsEnabled = isDeveloperOptionsEnabled(),
            deviceBrand = deviceBrand,
        ),
    )
    override val state: StateFlow<DashState> = _state.asStateFlow()
    @Volatile private var helperPrepared = false

    init {
        scope.launch {
            if (DashHelper.isRunning(this@AndroidDashSetup.context)) {
                helperPrepared = true
                settings.setDashEnabled(true)
                _state.update {
                    it.copy(
                        stage = DashStage.Connected,
                        message = AppStrings.current().adbSetupReadyOffline,
                        wifiConnected = isWifiConnected(),
                        developerOptionsEnabled = isDeveloperOptionsEnabled(),
                        deviceBrand = deviceBrand,
                    )
                }
            }
            AdbPairingCoordinator.state.collect { coordState ->
                _state.update { current ->
                    current.copy(
                        stage = coordState.stage,
                        message = coordState.message,
                        portReady = coordState.endpoint != null,
                        wifiConnected = isWifiConnected(),
                        developerOptionsEnabled = isDeveloperOptionsEnabled(),
                        deviceBrand = deviceBrand,
                        quickReconnectActive = coordState.quickReconnectActive,
                    )
                }
                if (coordState.stage == DashStage.Connected && !helperPrepared) {
                    helperPrepared = true
                    prepareHelper()
                } else if (coordState.stage != DashStage.Connected) {
                    helperPrepared = false
                }
            }
        }
    }

    override fun ensureNotificationPermission() {
        requestNotificationPermission(null)
    }

    override fun refreshEnvironment() {
        val wifi = isWifiConnected()
        val devEnabled = isDeveloperOptionsEnabled()
        _state.update { current ->
            current.copy(
                wifiConnected = wifi,
                developerOptionsEnabled = devEnabled,
                deviceBrand = deviceBrand,
            )
        }
        scope.launch {
            if (DashHelper.isOfflineCapableReady(context)) {
                settings.setDashEnabled(true)
                settings.setPendingPairingUntilMs(0L)
                _state.update { current ->
                    if (current.stage == DashStage.Connected) current
                    else current.copy(
                        stage = DashStage.Connected,
                        message = AppStrings.current().adbSetupReadyOffline,
                    )
                }
            }
        }
    }

    override fun openAboutPhoneSettings() {
        val aboutIntent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(aboutIntent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }

    override fun startPairingAssistant() {
        refreshEnvironment()
        requestNotificationPermission { AdbPairingCoordinator.start(context) }
        AdbPairingCoordinator.start(context)
    }

    override fun startQuickReconnect() {
        refreshEnvironment()
        requestNotificationPermission { AdbPairingCoordinator.startQuickReconnect(context) }
        AdbPairingCoordinator.startQuickReconnect(context)
    }

    override fun stopAssistants() {
        AdbPairingCoordinator.stop(context)
    }

    override fun openWirelessDebuggingSettings() {
        if (!isDeveloperOptionsEnabled()) {
            openAboutPhoneSettings()
            return
        }
        val highlightArgs = Bundle().apply {
            putString(EXTRA_FRAGMENT_ARG_KEY, KEY_WIRELESS_DEBUGGING)
        }
        val highlightedIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(EXTRA_FRAGMENT_ARG_KEY, KEY_WIRELESS_DEBUGGING)
            .putExtra(EXTRA_SHOW_FRAGMENT_ARGS, highlightArgs)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(highlightedIntent) }
            .onFailure {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }

    override fun pair(code: String) {
        AdbPairingCoordinator.pairWithDiscoveredEndpoint(context, code)
    }

    override fun pair(host: String, pairingPort: Int, code: String) {
        AdbPairingCoordinator.pairExplicit(context, AdbPairingEndpoint(host, pairingPort), code)
    }

    override fun connect() {
        helperPrepared = false
        AdbPairingCoordinator.connect(context)
    }

    private fun prepareHelper() {
        if (DashHelper.isRunning(context)) {
            settings.setDashEnabled(true)
            return
        }
        val strings = AppStrings.current()
        _state.update { it.copy(stage = DashStage.Connecting, message = strings.adbSetupPreparingOffline) }
        runCatching {
            DashHelper.ensureRunning(context, DashHelper.DEFAULT_QUALITY, DashResolution.Scale22, preferExisting = true)
        }.onSuccess {
            settings.setDashEnabled(true)
            _state.update { it.copy(stage = DashStage.Connected, message = strings.adbSetupReadyOffline) }
        }.onFailure { t ->
            helperPrepared = false
            _state.update { it.copy(stage = DashStage.Error, message = t.message ?: strings.adbNotifPairFailedRetry) }
        }
    }

    private fun isDeveloperOptionsEnabled(): Boolean =
        runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        }.getOrDefault(false)

    private fun isWifiConnected(): Boolean =
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }.getOrDefault(false)

    private companion object {
        const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
        const val EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args"
        const val KEY_WIRELESS_DEBUGGING = "toggle_adb_wireless"
    }
}
