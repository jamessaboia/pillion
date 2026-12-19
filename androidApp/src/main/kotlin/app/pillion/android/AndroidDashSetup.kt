package app.pillion.android

import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.pillion.core.DashSetup
import app.pillion.core.DashStage
import app.pillion.core.DashState
import app.pillion.core.i18n.AppStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Android [DashSetup]: the one-time pair/connect via the in-app ADB bootstrap ([PillionAdb]). Casting
 * itself is automatic and lives in [CaptureService] (mirror while unlocked, dash while locked), so
 * this only handles getting the shell connection ready. Single responsibility: the setup handshake.
 */
class AndroidDashSetup(
    context: Context,
    private val requestNotificationPermission: (startAssistantOnGrant: Boolean) -> Unit = {},
) : DashSetup {
    private val context = context.applicationContext
    private val settings = AndroidSettingsStore(this.context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(DashState())
    override val state: StateFlow<DashState> = _state.asStateFlow()
    @Volatile private var helperPrepared = false

    init {
        scope.launch {
            if (DashHelper.isRunning(this@AndroidDashSetup.context)) {
                helperPrepared = true
                settings.setDashEnabled(true)
                _state.value = DashState(DashStage.Connected, AppStrings.current().adbSetupReadyOffline)
            }
            AdbPairingCoordinator.state.collect { state ->
                _state.value = DashState(
                    stage = state.stage,
                    message = state.message,
                    portReady = state.endpoint != null,
                )
                if (state.stage == DashStage.Connected && !helperPrepared) {
                    helperPrepared = true
                    prepareHelper()
                }
            }
        }
    }

    override fun ensureNotificationPermission() {
        requestNotificationPermission(false)
    }

    override fun startPairingAssistant() {
        requestNotificationPermission(true)
        AdbPairingCoordinator.start(context)
    }

    override fun openWirelessDebuggingSettings() {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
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
        val strings = AppStrings.current()
        _state.value = DashState(DashStage.Connecting, strings.adbSetupPreparingOffline)
        runCatching {
            DashHelper.ensureRunning(context, DashHelper.DEFAULT_QUALITY, settings.dashResolution(), preferExisting = true)
        }.onSuccess {
            settings.setDashEnabled(true)
            _state.value = DashState(
                DashStage.Connected,
                strings.adbSetupReadyOffline,
            )
        }.onFailure { t ->
            helperPrepared = false
            _state.value = DashState(
                DashStage.Error,
                t.message ?: strings.adbNotifPairFailedRetry,
            )
        }
    }
}
