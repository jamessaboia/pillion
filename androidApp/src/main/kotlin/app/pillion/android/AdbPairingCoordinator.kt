package app.pillion.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import app.pillion.MainActivity
import app.pillion.core.DashResolution
import app.pillion.core.DashStage
import app.pillion.core.i18n.AppStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AdbPairingEndpoint(val host: String, val port: Int)

data class AdbPairingState(
    val stage: DashStage = DashStage.Idle,
    val message: String? = null,
    val endpoint: AdbPairingEndpoint? = null,
    val quickReconnectActive: Boolean = false,
)

private data class PairingSubmission(
    val code: String,
    val endpoint: AdbPairingEndpoint?,
)

/**
 * Coordinates the no-PC Wireless-debugging bootstrap & post-reboot auto-reconnect:
 *
 * 1. discover the ephemeral `_adb-tls-pairing._tcp` service while the system pairing dialog is open
 *    and drop a fresh Heads-Up notification with a `RemoteInput` action so the user can type the
 *    6-digit code right over Settings without switching apps or using split screen;
 * 2. for already-paired phones after a reboot, discover `_adb-tls-connect._tcp` and automatically
 *    authenticate with the saved RSA key (zero 6-digit code), upgrade to offline loopback, and
 *    pre-warm `DashServer`; and
 * 3. persist readiness immediately so process death on One UI never loses a completed setup.
 */
object AdbPairingCoordinator {
    const val ACTION_PAIR_CODE = "app.pillion.action.PAIR_CODE"
    const val KEY_PAIRING_CODE = "app.pillion.extra.PAIRING_CODE"

    private const val CHANNEL_STATUS_ID = "pillion_adb_pairing_status"
    private const val CHANNEL_HEADS_UP_ID = "pillion_adb_pairing_heads_up"
    private const val NOTIFICATION_ID = 42
    private const val PAIRING_SERVICE_TYPE = "_adb-tls-pairing._tcp."
    private const val PAIRING_SERVICE_TYPE_NORMALIZED = "_adb-tls-pairing._tcp"
    private const val CONNECT_SERVICE_TYPE = "_adb-tls-connect._tcp."
    private const val CONNECT_SERVICE_TYPE_NORMALIZED = "_adb-tls-connect._tcp"
    private const val LOCALHOST = "127.0.0.1"
    private const val TAG = "Pillion"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AdbPairingState())
    val state: StateFlow<AdbPairingState> = _state.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var reconnectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var resolving = false
    @Volatile private var resolvingReconnect = false
    @Volatile private var attemptingQuickReconnect = false

    fun start(context: Context) {
        val appContext = context.applicationContext
        stopReconnectDiscovery(appContext)
        attemptingQuickReconnect = false
        ensureChannels(appContext)
        val strings = AppStrings.current()
        _state.value = _state.value.copy(
            stage = if (_state.value.stage == DashStage.Connected) DashStage.Connected else DashStage.Idle,
            message = strings.adbNotifWaitingDialog,
            quickReconnectActive = false,
        )
        postPairingNotification(
            context = appContext,
            title = strings.adbNotifTitle,
            text = strings.adbNotifPromptInitial,
            headsUp = false,
        )
        startPairingDiscovery(appContext)
    }

    /**
     * Post-reboot zero-code reconnect flow: listens for `_adb-tls-connect._tcp` while the user
     * switches Wireless debugging ON, automatically authenticates with the saved key, upgrades
     * to offline loopback (`127.0.0.1:5555`), starts `DashServer`, and pops a Heads-Up banner.
     */
    fun startQuickReconnect(context: Context) {
        val appContext = context.applicationContext
        stopPairingDiscovery(appContext)
        ensureChannels(appContext)
        val strings = AppStrings.current()

        if (DashHelper.isOfflineCapableReady(appContext)) {
            val settings = AndroidSettingsStore(appContext)
            settings.setDashEnabled(true)
            settings.setPendingPairingUntilMs(0L)
            _state.value = AdbPairingState(
                stage = DashStage.Connected,
                message = strings.adbSetupReadyOffline,
                quickReconnectActive = true,
            )
            return
        }

        attemptingQuickReconnect = false
        _state.value = AdbPairingState(
            stage = DashStage.Idle,
            message = strings.adbNotifReconnectWaiting,
            quickReconnectActive = true,
        )
        postPairingNotification(
            context = appContext,
            title = strings.adbNotifTitle,
            text = strings.adbNotifReconnectWaiting,
            ongoing = true,
            showReplyAction = false,
            headsUp = false,
        )
        startReconnectDiscovery(appContext)
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        stopPairingDiscovery(appContext)
        stopReconnectDiscovery(appContext)
        attemptingQuickReconnect = false
        releaseMulticastLock()
        appContext.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    fun pairWithDiscoveredEndpoint(context: Context, input: String) {
        scope.launch { pairWithDiscoveredEndpointBlocking(context.applicationContext, input.trim()) }
    }

    fun pairExplicit(context: Context, endpoint: AdbPairingEndpoint, code: String) {
        scope.launch { pair(context.applicationContext, endpoint, code.trim()) }
    }

    fun connect(context: Context) {
        val appContext = context.applicationContext
        val strings = AppStrings.current()
        _state.value = _state.value.copy(stage = DashStage.Connecting, message = strings.adbNotifReconnectFound)
        scope.launch {
            runCatching { PillionAdb.getInstance(appContext).autoConnectDevice(appContext, timeoutMs = 15_000) }
                .onSuccess { connected ->
                    if (connected) {
                        completeConnectedBootstrap(appContext, fromQuickReconnect = _state.value.quickReconnectActive)
                    } else {
                        _state.value = _state.value.copy(
                            stage = DashStage.Error,
                            message = strings.adbNotifReconnectFailed,
                        )
                    }
                }
                .onFailure { t ->
                    _state.value = _state.value.copy(
                        stage = DashStage.Error,
                        message = t.message ?: strings.adbNotifReconnectFailed,
                    )
                }
        }
    }

    private suspend fun pairWithDiscoveredEndpointBlocking(context: Context, input: String) {
        val strings = AppStrings.current()
        val submission = parsePairingSubmission(input)
        if (submission == null) {
            _state.value = _state.value.copy(
                stage = DashStage.Error,
                message = strings.adbNotifInvalidCode,
            )
            postPairingNotification(context, strings.adbNotifTitle, strings.adbNotifInvalidCode, headsUp = false)
            return
        }

        val endpoint = submission.endpoint
            ?: waitForEndpoint()
            ?: run {
                Log.d(TAG, "adb pairing: no cached endpoint, restarting discovery for code submit")
                restartPairingDiscovery(context)
                waitForEndpoint()
            }
        if (endpoint == null) {
            _state.value = _state.value.copy(
                stage = DashStage.Error,
                message = strings.adbNotifPortMissing,
            )
            postPairingNotification(context, strings.adbNotifTitle, strings.adbNotifPortMissing, headsUp = false)
            return
        }

        pair(context, endpoint, submission.code)
    }

    private suspend fun waitForEndpoint(timeoutMs: Long = 12_000): AdbPairingEndpoint? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            state.value.endpoint?.let { return it }
            delay(150)
        }
        return state.value.endpoint
    }

    private fun pair(context: Context, endpoint: AdbPairingEndpoint, code: String) {
        val strings = AppStrings.current()
        val hosts = listOf(LOCALHOST, endpoint.host).distinct()
        _state.value = _state.value.copy(
            stage = DashStage.Pairing,
            message = "${strings.adbNotifPairingOnPortPrefix}${endpoint.port})…",
            endpoint = endpoint,
            quickReconnectActive = false,
        )
        postPairingNotification(
            context = context,
            title = strings.adbNotifTitle,
            text = "${strings.adbNotifPairingOnPortPrefix}${endpoint.port})…",
            headsUp = false,
        )

        var lastFailure: Throwable? = null
        for (host in hosts) {
            runCatching {
                PillionAdb.getInstance(context).pairDevice(host, endpoint.port, code)
            }.onSuccess {
                _state.value = _state.value.copy(stage = DashStage.Connecting, message = strings.adbSetupPreparingOffline)
                val connected = PillionAdb.getInstance(context).autoConnectDevice(context, timeoutMs = 15_000)
                if (connected) {
                    completeConnectedBootstrap(context, fromQuickReconnect = false)
                } else {
                    _state.value = _state.value.copy(
                        stage = DashStage.Error,
                        message = strings.adbNotifPairFailedRetry,
                    )
                    postPairingNotification(
                        context = context,
                        title = strings.adbNotifTitle,
                        text = strings.adbNotifPairFailedRetry,
                        headsUp = false,
                    )
                }
                return
            }.onFailure { lastFailure = it }
        }

        _state.value = _state.value.copy(
            stage = DashStage.Error,
            message = lastFailure?.message ?: strings.adbNotifPairFailedRetry,
        )
        postPairingNotification(
            context = context,
            title = strings.adbNotifTitle,
            text = strings.adbNotifPairFailedRetry,
            headsUp = false,
        )
    }

    private fun completeConnectedBootstrap(context: Context, fromQuickReconnect: Boolean) {
        val strings = AppStrings.current()
        // Persist immediately before UI returns so process death on One UI / Android 16
        // never loses a completed pairing/reconnect, and clear any in-progress onboarding resume flag.
        val settings = AndroidSettingsStore(context)
        settings.setDashEnabled(true)
        settings.setPendingPairingUntilMs(0L)
        runCatching {
            DashHelper.ensureRunning(context, DashHelper.DEFAULT_QUALITY, DashResolution.Scale22)
        }.onFailure { err ->
            Log.w(TAG, "adb pairing: background helper pre-warm failed (${err.message}); will retry in UI")
        }
        stopPairingDiscovery(context)
        stopReconnectDiscovery(context)
        releaseMulticastLock()
        attemptingQuickReconnect = false
        _state.value = _state.value.copy(
            stage = DashStage.Connected,
            message = strings.adbSetupReadyOffline,
            quickReconnectActive = fromQuickReconnect,
        )
        postPairingNotification(
            context = context,
            title = strings.adbNotifReconnectSuccessTitle,
            text = if (fromQuickReconnect) strings.adbNotifReconnectSuccessBody else strings.adbNotifConnectedTapReturn,
            ongoing = false,
            showReplyAction = false,
            showOpenAction = true,
            headsUp = true,
        )
    }

    private fun parsePairingSubmission(input: String): PairingSubmission? {
        if (input.isBlank()) return null
        val hostPort = Regex("""(\d{1,3}(?:\.\d{1,3}){3})\s*:\s*(\d{1,5})""").find(input)
        val numbers = Regex("""\d+""").findAll(input).map { it.value }.toList()
        val compactDigits = input.filter { it.isDigit() }
        val code = numbers.firstOrNull { it.length == 6 }
            ?: compactDigits.takeIf { it.length == 6 }
            ?: return null

        val host = hostPort?.groupValues?.getOrNull(1) ?: LOCALHOST
        val port = hostPort?.groupValues?.getOrNull(2)?.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: numbers.firstNotNullOfOrNull { number ->
                number.toIntOrNull()?.takeIf { number != code && it in 1..65535 }
            }
        return PairingSubmission(code = code, endpoint = port?.let { AdbPairingEndpoint(host, it) })
    }

    private fun acquireMulticastLock(context: Context) {
        if (multicastLock?.isHeld == true) return
        multicastLock = runCatching {
            context.getSystemService(WifiManager::class.java)
                .createMulticastLock("pillion-adb-pairing")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }.getOrNull()
    }

    private fun releaseMulticastLock() {
        multicastLock?.let { if (it.isHeld) it.release() }
        multicastLock = null
    }

    private fun startPairingDiscovery(context: Context) {
        if (discoveryListener != null) return
        acquireMulticastLock(context)

        val nsd = context.getSystemService(NsdManager::class.java)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.d(TAG, "adb pairing: discovery started for $serviceType")
                _state.value = _state.value.copy(
                    stage = DashStage.Idle,
                    message = AppStrings.current().adbNotifWaitingDialog,
                    quickReconnectActive = false,
                )
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "adb pairing: service found ${serviceInfo.serviceName} ${serviceInfo.serviceType}")
                if (serviceInfo.serviceType.trimEnd('.') != PAIRING_SERVICE_TYPE_NORMALIZED || resolving) return
                resolving = true
                @Suppress("DEPRECATION")
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        resolving = false
                        Log.w(TAG, "adb pairing: resolve failed $errorCode for ${serviceInfo.serviceName}")
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        resolving = false
                        @Suppress("DEPRECATION")
                        val host = serviceInfo.host?.hostAddress ?: LOCALHOST
                        val endpoint = AdbPairingEndpoint(host, serviceInfo.port)
                        Log.d(TAG, "adb pairing: resolved ${serviceInfo.serviceName} to $host:${serviceInfo.port}")
                        val strings = AppStrings.current()
                        val msg = "${strings.adbNotifPortFoundPrefix}${endpoint.port}${strings.adbNotifPortFoundSuffix}"
                        val current = _state.value
                        val nextStage = if (current.stage == DashStage.Error) DashStage.Idle else current.stage
                        _state.value = current.copy(
                            stage = nextStage,
                            endpoint = endpoint,
                            message = msg,
                            quickReconnectActive = false,
                        )
                        // Drop a fresh Heads-Up banner right over Settings the moment the user
                        // opens "Pair device with pairing code" so they can reply in 1 tap.
                        postPairingNotification(
                            context = context,
                            title = strings.adbNotifPortHeadsUpTitle,
                            text = strings.adbNotifPortHeadsUpBody,
                            ongoing = true,
                            showReplyAction = true,
                            headsUp = true,
                        )
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "adb pairing: service lost ${serviceInfo.serviceName}")
                val current = _state.value
                if (current.stage == DashStage.Pairing ||
                    current.stage == DashStage.Connecting ||
                    current.stage == DashStage.Connected
                ) {
                    return
                }
                val strings = AppStrings.current()
                _state.value = current.copy(
                    stage = DashStage.Idle,
                    endpoint = null,
                    message = strings.adbNotifDialogClosedHint,
                )
                postPairingNotification(
                    context = context,
                    title = strings.adbNotifTitle,
                    text = strings.adbNotifPromptInitial,
                    headsUp = false,
                )
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "adb pairing: discovery stopped for $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener = null
                Log.w(TAG, "adb pairing: discovery failed $errorCode for $serviceType")
                _state.value = _state.value.copy(
                    stage = DashStage.Error,
                    message = "ADB service discovery failed ($errorCode). Use split screen as fallback.",
                )
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "adb pairing: stop discovery failed $errorCode for $serviceType")
            }
        }

        discoveryListener = listener
        runCatching { nsd.discoverServices(PAIRING_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { t ->
                discoveryListener = null
                _state.value = _state.value.copy(
                    stage = DashStage.Error,
                    message = t.message ?: "ADB service discovery failed",
                )
            }
    }

    private fun startReconnectDiscovery(context: Context) {
        if (reconnectDiscoveryListener != null) return
        acquireMulticastLock(context)

        val nsd = context.getSystemService(NsdManager::class.java)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                Log.d(TAG, "adb quick-reconnect: discovery started for $serviceType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "adb quick-reconnect: service found ${serviceInfo.serviceName} ${serviceInfo.serviceType}")
                if (serviceInfo.serviceType.trimEnd('.') != CONNECT_SERVICE_TYPE_NORMALIZED ||
                    resolvingReconnect ||
                    attemptingQuickReconnect
                ) {
                    return
                }
                resolvingReconnect = true
                @Suppress("DEPRECATION")
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        resolvingReconnect = false
                        Log.w(TAG, "adb quick-reconnect: resolve failed $errorCode for ${serviceInfo.serviceName}")
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        resolvingReconnect = false
                        @Suppress("DEPRECATION")
                        val host = serviceInfo.host?.hostAddress ?: LOCALHOST
                        val port = serviceInfo.port
                        if (attemptingQuickReconnect) return
                        attemptingQuickReconnect = true
                        Log.i(TAG, "adb quick-reconnect: resolved $host:$port — attempting zero-code connect")
                        scope.launch {
                            attemptQuickReconnectToEndpoint(context, host, port)
                        }
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "adb quick-reconnect: service lost ${serviceInfo.serviceName}")
            }

            override fun onDiscoveryStopped(serviceType: String) {
                Log.d(TAG, "adb quick-reconnect: discovery stopped for $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                reconnectDiscoveryListener = null
                Log.w(TAG, "adb quick-reconnect: discovery failed $errorCode")
                _state.value = _state.value.copy(
                    stage = DashStage.Error,
                    message = AppStrings.current().adbNotifReconnectFailed,
                    quickReconnectActive = true,
                )
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "adb quick-reconnect: stop discovery failed $errorCode")
            }
        }

        reconnectDiscoveryListener = listener
        runCatching { nsd.discoverServices(CONNECT_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { t ->
                reconnectDiscoveryListener = null
                _state.value = _state.value.copy(
                    stage = DashStage.Error,
                    message = t.message ?: AppStrings.current().adbNotifReconnectFailed,
                    quickReconnectActive = true,
                )
            }
    }

    private fun attemptQuickReconnectToEndpoint(context: Context, host: String, port: Int) {
        val strings = AppStrings.current()
        _state.value = _state.value.copy(
            stage = DashStage.Connecting,
            message = strings.adbNotifReconnectFound,
            quickReconnectActive = true,
        )
        val adb = PillionAdb.getInstance(context)
        val hosts = listOf(LOCALHOST, host).distinct()
        var connected = false
        for (candidate in hosts) {
            val ok = runCatching { adb.connectDevice(candidate, port) }.getOrDefault(false)
            if (ok || adb.isConnected()) {
                connected = true
                break
            }
        }
        if (!connected) {
            connected = runCatching { adb.autoConnectDevice(context, timeoutMs = 8_000) }.getOrDefault(false) ||
                adb.isConnected()
        }

        if (connected) {
            completeConnectedBootstrap(context, fromQuickReconnect = true)
        } else {
            attemptingQuickReconnect = false
            stopReconnectDiscovery(context)
            releaseMulticastLock()
            Log.w(TAG, "adb quick-reconnect: saved key rejected or connect failed — offering 6-digit fallback")
            _state.value = _state.value.copy(
                stage = DashStage.Error,
                message = strings.adbNotifReconnectFailed,
                quickReconnectActive = true,
            )
            postPairingNotification(
                context = context,
                title = strings.adbNotifTitle,
                text = strings.adbNotifReconnectFailed,
                ongoing = false,
                showReplyAction = false,
                showOpenAction = true,
                headsUp = true,
            )
        }
    }

    private fun restartPairingDiscovery(context: Context) {
        stopPairingDiscovery(context)
        startPairingDiscovery(context)
    }

    private fun stopPairingDiscovery(context: Context) {
        val nsd = context.getSystemService(NsdManager::class.java)
        discoveryListener?.let { listener -> runCatching { nsd.stopServiceDiscovery(listener) } }
        discoveryListener = null
        resolving = false
    }

    private fun stopReconnectDiscovery(context: Context) {
        val nsd = context.getSystemService(NsdManager::class.java)
        reconnectDiscoveryListener?.let { listener -> runCatching { nsd.stopServiceDiscovery(listener) } }
        reconnectDiscoveryListener = null
        resolvingReconnect = false
    }

    private fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val strings = AppStrings.current()
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_STATUS_ID,
                strings.adbNotifChannelName,
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_HEADS_UP_ID,
                strings.adbNotifHeadsUpChannelName,
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                enableVibration(true)
            },
        )
    }

    private fun postPairingNotification(
        context: Context,
        title: String,
        text: String,
        ongoing: Boolean = true,
        showReplyAction: Boolean = true,
        showOpenAction: Boolean = false,
        headsUp: Boolean = false,
    ) {
        val strings = AppStrings.current()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = _state.value.copy(message = strings.adbNotifAllowNotifHint)
            return
        }

        val replyIntent = Intent(context, AdbPairingCodeReceiver::class.java).setAction(ACTION_PAIR_CODE)
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            0,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(strings.adbNotifEnterCodeLabel)
            .build()
        val replyAction = Notification.Action.Builder(
            android.R.drawable.ic_menu_send,
            strings.adbNotifEnterCodeAction,
            replyPendingIntent,
        ).addRemoteInput(remoteInput).build()

        val contentIntent = openPillionPendingIntent(context)
        val openAction = Notification.Action.Builder(
            android.R.drawable.ic_menu_view,
            strings.adbNotifOpenAppAction,
            contentIntent,
        ).build()

        val channelId = if (headsUp) CHANNEL_HEADS_UP_ID else CHANNEL_STATUS_ID
        val builder = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        })
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(!headsUp)
            .setContentIntent(contentIntent)

        if (showOpenAction) {
            builder.addAction(openAction)
        } else if (showReplyAction) {
            builder.addAction(replyAction)
        }

        val manager = context.getSystemService(NotificationManager::class.java)
        if (headsUp) {
            // Cancel prior low-importance status notification so Android 13-16 triggers a fresh
            // Heads-Up banner over Settings immediately.
            manager.cancel(NOTIFICATION_ID)
        }
        manager.notify(NOTIFICATION_ID, builder.build())
    }

    private fun openPillionPendingIntent(context: Context): PendingIntent {
        val intent = (context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(context, MainActivity::class.java)).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        return PendingIntent.getActivity(
            context,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
