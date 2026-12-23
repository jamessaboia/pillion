package app.pillion.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import app.pillion.core.DashMargins
import app.pillion.core.DashMarginColor
import app.pillion.core.DashDpi
import app.pillion.core.DashResolution
import app.pillion.core.DashSetupProfile
import app.pillion.core.MirrorEngine
import app.pillion.core.NaviFrameView
import app.pillion.core.ScreenSource
import app.pillion.core.MirrorState
import app.pillion.core.CastMode
import app.pillion.core.i18n.AppStrings
import app.pillion.core.xmax.PKG_GOOGLE_MAPS
import app.pillion.core.xmax.PKG_WAZE
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxAutoStopPolicy
import app.pillion.core.xmax.XmaxDashController
import app.pillion.core.xmax.XmaxDeckMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Foreground service that hosts a mirroring session. MediaProjection requires a running
 * foreground service of type mediaProjection, so the engine lives here for its lifetime.
 * Single responsibility: own the Android service lifecycle and surface the engine's state.
 */
class CaptureService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var engine: MirrorEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var dashEnabled = false
    private var dashHelperActive = false
    private var dashSource: DashStreamScreenSource? = null
    private var dashModeSource: DashModeScreenSource? = null
    private var xmaxHybridSource: XmaxHybridScreenSource? = null
    private var xmaxBatteryMonitor: XmaxBatteryMonitor? = null
    private var xmaxWeatherMonitor: XmaxWeatherMonitor? = null
    private var xmaxMediaBridge: XmaxMediaSessionBridge? = null
    private var autoStopWatchdogJob: Job? = null
    @Volatile private var disconnectedSinceMs: Long = 0L
    private var screenReceiver: BroadcastReceiver? = null
    @Volatile private var dashPromotedAtMs = 0L
    @Volatile private var dashSawLockedKeyguard = false
    @Volatile private var xmaxPanelBlanked = false
    @Volatile private var suppressAutoPromote = false
    @Volatile private var lastDemotedAtMs = 0L
    @Volatile private var lastAutoPromotedAtMs = 0L
    @Volatile private var lastUserPresentAtMs = 0L
    @Volatile private var promotionGeneration = 0L
    private var dashTarget: String? = null
    private var ownsSession = false
    @Volatile private var stopping = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (engine != null || _mode.value != CastMode.NONE) {
            // A Stop/Start race can create a second Service instance while the old one cleans up.
            if (!ownsSession) stopSelf(startId)
            return START_NOT_STICKY
        }
        ownsSession = true
        val xmaxDashEnabled = intent?.getBooleanExtra(EXTRA_XMAX_DASH_ENABLED, false) ?: false
        dashEnabled = !xmaxDashEnabled && (intent?.getBooleanExtra(EXTRA_DASH_ENABLED, false) ?: false)
        _mode.value = when {
            xmaxDashEnabled -> CastMode.XMAX_DASH
            dashEnabled -> CastMode.DASH
            else -> CastMode.MIRROR
        }
        acquireWakeLock()
        _channelBusyHint.value = false
        _state.value = MirrorState.Connecting
        val quality = intent?.getIntExtra(EXTRA_QUALITY, 40) ?: 40
        val fps = intent?.getIntExtra(EXTRA_MAX_FPS, 15) ?: 15
        when {
            xmaxDashEnabled -> startXmaxDashSession(
                quality = quality,
                fps = fps,
                resolution = dashResolutionFrom(intent),
                dpi = DashDpi.snap(intent?.getIntExtra(EXTRA_DASH_DPI, DashDpi.DEFAULT) ?: DashDpi.DEFAULT),
                dashConfigured = intent?.getBooleanExtra(EXTRA_DASH_CONFIGURED, false) ?: false,
            )
            dashEnabled -> startDashSession(
                quality,
                fps,
                dashResolutionFrom(intent),
                intent?.getStringExtra(EXTRA_DASH_COMPONENT),
                DashDpi.snap(intent?.getIntExtra(EXTRA_DASH_DPI, DashDpi.DEFAULT) ?: DashDpi.DEFAULT),
                DashMargins.clamped(intent?.getIntExtra(EXTRA_MARGIN_LEFT, 0) ?: 0, intent?.getIntExtra(EXTRA_MARGIN_BOTTOM, 0) ?: 0),
                DashMarginColor.fromName(intent?.getStringExtra(EXTRA_MARGIN_COLOR)),
            )
            else -> startMirrorSession(quality, fps)
        }
        return START_NOT_STICKY
    }

    private fun startMirrorSession(quality: Int, fps: Int) {
        val data = resultData
        if (resultCode == 0 || data == null) {
            fail("Screen capture not granted — tap Start again")
            return
        }
        try {
            startForegroundTyped(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } catch (e: SecurityException) {
            resultCode = 0; resultData = null
            fail("Screen capture expired — tap Start again")
            return
        }
        val projection = try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mpm.getMediaProjection(resultCode, data)
        } catch (t: Throwable) {
            Log.e(TAG, "MediaProjection failed", t)
            null
        } finally {
            resultCode = 0; resultData = null
        }
        if (projection == null) {
            fail("Screen capture denied")
            return
        }
        runEngine(MediaProjectionScreenSource(this, projection, quality) {
            // The capture token is single-use: a system revocation must end the
            // mirror session, not leave RFCOMM connected awaiting frames forever.
            if (!stopping && _mode.value == CastMode.MIRROR) {
                // Do not wait for Service.onDestroy to release RFCOMM: interrupt an
                // in-flight handshake or IMAGE_ACK as soon as Android revokes capture.
                // A mere frame gap (with no onStop callback) does not reach this path.
                engine?.stop()
                stopSelf()
            }
        }, fps)
    }

    private fun startDashSession(quality: Int, fps: Int, resolution: DashResolution, component: String?, dpi: Int, margins: DashMargins, marginColor: DashMarginColor) {
        if (component.isNullOrBlank()) {
            fail("Select an app to display in Settings")
            return
        }
        try {
            startForegroundTyped(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (t: Throwable) {
            fail("VD foreground service unavailable")
            return
        }
        val source = DashStreamScreenSource(this, dpi, margins, marginColor)
        dashSource = source
        val modeSource = DashModeScreenSource(source)
        dashModeSource = modeSource
        dashTarget = component
        registerDashScreenReceiver()
        runEngine(modeSource, fps, retryInitialConnection = true)
        scope.launch(Dispatchers.IO) {
            runCatching { DashHelper.ensureRunning(this@CaptureService, quality, resolution, preferExisting = true) }
                .onSuccess {
                    if (!stopping && _mode.value == CastMode.DASH) {
                        DashHelper.startWatchdog(this@CaptureService, quality, resolution)
                        // If Start happens while already locked, no SCREEN_OFF edge will arrive.
                        val power = getSystemService(PowerManager::class.java)
                        if (power?.isInteractive == false && dashPromotedAtMs == 0L) promoteDash("already asleep at Start")
                    }
                }
                .onFailure {
                    if (!stopping) {
                        Log.e(TAG, "VD helper failed", it)
                        fail(it.message ?: "VD helper unavailable")
                    }
                }
        }
    }


    /**
     * v40's phone power/keyguard state machine.  A real POWER press during an
     * active promotion must DEMOTE and wake the system, not power down the VD.
     * The 2.5-second settle guard ignores synthetic screen edges from the helper.
     */
    private fun registerDashScreenReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action ?: return
                scope.launch(Dispatchers.IO) {
                    if (stopping || _mode.value != CastMode.DASH) return@launch
                    when (action) {
                        Intent.ACTION_SCREEN_OFF -> {
                            val promoted = dashPromotedAtMs
                            if (promoted == 0L) promoteDash("SCREEN_OFF")
                            else if (System.currentTimeMillis() - promoted >= PROMOTE_GRACE_MS) {
                                demoteDash("POWER during PROMOTE")
                            } else {
                                Log.d(TAG, "dash: ignoring synthetic SCREEN_OFF during settle")
                            }
                        }
                        Intent.ACTION_SCREEN_ON -> {
                            val promoted = dashPromotedAtMs
                            if (promoted != 0L) {
                                val age = System.currentTimeMillis() - promoted
                                if (age >= PROMOTE_GRACE_MS) demoteDash("SCREEN_ON")
                                else {
                                    // Wake generated by the promotion itself. Wait for lock
                                    // state to settle before taking action.
                                    val generation = promotionGeneration
                                    delay(PROMOTE_GRACE_MS - age + 150L)
                                    if (generation == promotionGeneration && dashPromotedAtMs != 0L &&
                                        dashSawLockedKeyguard && !isKeyguardLockedNow()) demoteDash("unlock settled")
                                }
                            }
                        }
                        Intent.ACTION_USER_PRESENT -> demoteDash("USER_PRESENT", force = true)
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
            registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        screenReceiver = receiver
    }

    private fun isKeyguardLockedNow(): Boolean {
        val manager = getSystemService(KeyguardManager::class.java) ?: return false
        return manager.isKeyguardLocked || manager.isDeviceLocked
    }

    @Synchronized
    private fun promoteDash(reason: String) {
        if (stopping || dashPromotedAtMs != 0L || _mode.value != CastMode.DASH) return
        val component = dashTarget ?: return
        val at = System.currentTimeMillis()
        dashPromotedAtMs = at
        val generation = ++promotionGeneration
        dashSawLockedKeyguard = isKeyguardLockedNow()
        dashModeSource?.promote(component)
        scope.launch(Dispatchers.IO) {
            delay(250L)
            if (generation == promotionGeneration && isKeyguardLockedNow()) dashSawLockedKeyguard = true
        }
        scope.launch(Dispatchers.IO) {
            delay(PROMOTE_GRACE_MS + 150L)
            if (generation != promotionGeneration || stopping) return@launch
            val interactive = getSystemService(PowerManager::class.java)?.isInteractive
            if (interactive == false) demoteDash("post-promote sleep recovery")
        }
    }

    @Synchronized
    private fun demoteDash(reason: String, force: Boolean = false) {
        if (stopping || (!force && dashPromotedAtMs == 0L)) return
        dashPromotedAtMs = 0L
        promotionGeneration++
        dashSawLockedKeyguard = false
        dashModeSource?.demote()
    }


    private fun startXmaxDashSession(
        quality: Int,
        fps: Int,
        resolution: DashResolution,
        dpi: Int,
        dashConfigured: Boolean,
    ) {
        try {
            startForegroundTyped(ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (t: Throwable) {
            fail("XMAX Dash foreground service unavailable")
            return
        }
        XmaxBluetoothPromptReceiver.dismiss(this)
        val settingsStore = AndroidSettingsStore(applicationContext)
        val items = XmaxInstalledAppsResolver.resolveItems(this)
        var controllerRef: XmaxDashController? = null
        var hybridRef: XmaxHybridScreenSource? = null

        val mediaBridge = XmaxMediaSessionBridge(
            context = this,
            onNowPlayingChanged = { np -> controllerRef?.updateNowPlaying(np) },
            onAccessChanged = { granted -> controllerRef?.setMediaAccessGranted(granted) },
        )
        val actionExecutor = AndroidXmaxActionExecutor(
            context = this,
            mediaBridge = mediaBridge,
            settingsStore = settingsStore,
            onPromoteLiveMap = { component -> promoteXmaxLiveMap(component, hybridRef) },
            onNavigateLiveMap = { component, uri -> navigateXmaxLiveMap(component, uri, hybridRef) },
            onStopActiveRoute = { targetPkg -> stopXmaxActiveRoute(targetPkg, hybridRef) },
            onZoomOutLiveMap = { zoomOutXmaxLiveMap(hybridRef) },
        )
        suppressAutoPromote = false
        lastDemotedAtMs = 0L
        lastAutoPromotedAtMs = 0L
        lastUserPresentAtMs = if (!isKeyguardLockedNow()) System.currentTimeMillis() else 0L
        val controller = XmaxDashController(
            initialItems = items,
            isPreview = false,
            actionExecutor = actionExecutor,
            onManualLiveMapExit = {
                suppressAutoPromote = true
                val h = hybridRef
                val c = controllerRef
                if (xmaxPanelBlanked && h != null && c != null) {
                    // Rider exited Live Map to Menu via ▼▼ while phone panel was blanked:
                    // immediately release SurfaceControl panel-off so unlocking the phone never fights DashServer.
                    scope.launch(Dispatchers.IO) {
                        demoteXmaxLiveMap("manual exit to launcher while blanked", c, h)
                    }
                }
            },
            localClockProvider = { XmaxWeatherMonitor.currentLocalDayAndMinutes() },
            sunsetAlertsEnabledProvider = { settingsStore.sunsetAlertsEnabled() },
            breakReminderMinutesProvider = { settingsStore.breakReminderMinutes() },
            initialFuelRiddenMeters = settingsStore.fuelRiddenMeters(),
            initialFuelLastResetAtMs = settingsStore.fuelLastResetAtMs(),
            fuelEnabledProvider = { settingsStore.fuelAssistantEnabled() },
            fuelTankRangeKmProvider = { settingsStore.fuelTankRangeKm() },
            onFuelRiddenMetersPersist = { meters -> settingsStore.setFuelRiddenMeters(meters) },
            onFuelAlertTriggered = { alert ->
                scope.launch(Dispatchers.IO) {
                    val nearestKm = withTimeoutOrNull(FUEL_ALERT_STATION_LOOKUP_TIMEOUT_MS) {
                        val lookup = XmaxOverpassClient.findNearbyStations(
                            context = applicationContext,
                            forAutoAlert = true,
                        )
                        (lookup as? app.pillion.core.xmax.XmaxGasStationLookupResult.Found)?.station?.distanceKm
                    }
                    if (!stopping) {
                        controllerRef?.flashFuelAlert(alert, nearestKm)
                    }
                }
            },
        )
        controllerRef = controller
        _xmaxController.value = controller

        val batteryMonitor = XmaxBatteryMonitor(this) { battery ->
            controller.updateBattery(battery)
        }
        xmaxBatteryMonitor = batteryMonitor
        xmaxMediaBridge = mediaBridge
        activeXmaxMediaBridge = mediaBridge
        batteryMonitor.start()
        mediaBridge.start()
        val weatherMonitor = XmaxWeatherMonitor(
            context = applicationContext,
            scope = scope,
            speedKmhProvider = { controller.state.value.speed?.value },
            weatherEnabledProvider = { settingsStore.weatherAlertsEnabled() },
            sunsetEnabledProvider = { settingsStore.sunsetAlertsEnabled() },
            onWeatherUpdated = { snapshot -> controller.updateWeather(snapshot) },
            onSunsetUpdated = { sunset -> controller.updateSunset(sunset) },
        )
        xmaxWeatherMonitor = weatherMonitor
        weatherMonitor.start()
        scope.launch {
            while (!stopping) {
                delay(TOURING_ALERT_TICK_MS)
                if (stopping) break
                controller.evaluateTouringAlerts()
                XmaxOverpassClient.readPassiveGeoPoint(applicationContext)?.let { pt ->
                    controller.onPassiveGpsLocation(pt)
                }
            }
        }
        startAutoStopWatchdog(settingsStore)
        scope.launch {
            XmaxMediaNotificationListener.activeNavigation.collect { nav ->
                controller.updateNavigation(nav)
            }
        }
        scope.launch {
            var lastNavPkg: String? = XmaxMediaNotificationListener.activeNavAppPackage.value
            XmaxMediaNotificationListener.activeNavAppPackage.collect { pkg ->
                if (pkg != null && pkg != lastNavPkg && !isKeyguardLockedNow()) {
                    suppressAutoPromote = false
                    lastUserPresentAtMs = System.currentTimeMillis()
                }
                lastNavPkg = pkg
            }
        }

        val uiSource = XmaxDashScreenSource(
            controller = controller,
            jpegQuality = XmaxDashRenderer.DEFAULT_JPEG_QUALITY,
        )

        // Use Scale22 (1056x528) at 160 dpi (~410 dp logical height after XMAX 50/46 margins)
        // with crisp quality 48: spacious enough that Google Maps' bottom chrome doesn't hide the
        // map while keeping road labels & arrows sharp (avoids 3x downscaling blur).
        val xmaxLiveMapResolution = DashResolution.Scale22
        val xmaxLiveMapDpi = DashDpi.MIN
        val xmaxLiveMapQuality = maxOf(quality, XMAX_LIVE_MAP_QUALITY)
        val xmaxPacedFps = minOf(fps, XMAX_MAX_FPS)

        val liveMapStream = if (dashConfigured) {
            DashStreamScreenSource(
                context = this,
                dpi = xmaxLiveMapDpi,
                margins = DashMargins(
                    left = XmaxDashRenderer.SAFE_LEFT_MARGIN_PX.toInt(),
                    bottom = XmaxDashRenderer.SAFE_BOTTOM_MARGIN_PX.toInt(),
                ),
                marginColor = DashMarginColor.Black,
                preferredVirtualWidth = xmaxLiveMapResolution.width,
                preferredQuality = xmaxLiveMapQuality,
            ).also { dashSource = it }
        } else {
            null
        }

        val hybridSource = XmaxHybridScreenSource(
            controller = controller,
            dashUi = uiSource,
            liveMap = liveMapStream,
        )
        hybridRef = hybridSource
        xmaxHybridSource = hybridSource

        if (liveMapStream != null) {
            registerXmaxScreenReceiver(controller, hybridSource)
            scope.launch(Dispatchers.IO) {
                runCatching { DashHelper.ensureRunning(this@CaptureService, xmaxLiveMapQuality, xmaxLiveMapResolution, preferExisting = true) }
                    .onSuccess {
                        if (!stopping && _mode.value == CastMode.XMAX_DASH) {
                            dashHelperActive = true
                            DashHelper.startWatchdog(this@CaptureService, xmaxLiveMapQuality, xmaxLiveMapResolution)
                            controller.setLiveMapReady(true)
                            Log.i(TAG, "xmax-dash: DashServer ready for hybrid Live Map (${xmaxLiveMapResolution.width}x${xmaxLiveMapResolution.height} @ ${xmaxLiveMapDpi}dpi q=$xmaxLiveMapQuality)")
                        }
                    }
                    .onFailure {
                        Log.w(TAG, "xmax-dash: Live Map helper unavailable; running in-process fallback (${it.message})")
                        controller.setLiveMapReady(false)
                    }
            }
        }

        runEngine(
            screen = hybridSource,
            maxFps = xmaxPacedFps,
            retryInitialConnection = true,
            onInboundFrame = controller::onInboundFrame,
            setupProfile = DashSetupProfile.XMAX_PROBE.copy(initialRoadName = controller.roadBarText.value),
            roadNameFlow = controller.roadBarText,
            deduplicateStaticFrames = true,
            staticFrameKeepaliveMs = XMAX_STATIC_KEEPALIVE_MS,
            minInterFrameGapMs = XMAX_POST_ACK_GAP_MS,
            reconnectDelayProvider = XmaxAutoStopPolicy::reconnectDelayMs,
        )
    }

    private fun startAutoStopWatchdog(settingsStore: AndroidSettingsStore) {
        disconnectedSinceMs = System.currentTimeMillis()
        autoStopWatchdogJob?.cancel()
        autoStopWatchdogJob = scope.launch {
            while (!stopping) {
                delay(AUTO_STOP_CHECK_INTERVAL_MS)
                if (stopping) break
                val since = disconnectedSinceMs
                if (since == 0L) continue // currently streaming on the bike
                val timeoutMinutes = settingsStore.autoStopMinutes()
                val disconnectedMs = (System.currentTimeMillis() - since).coerceAtLeast(0L)
                if (XmaxAutoStopPolicy.shouldAutoStop(disconnectedMs, timeoutMinutes)) {
                    Log.i(TAG, "xmax-dash: auto-stopping after $timeoutMinutes min without XMAX 300")
                    postAutoStoppedNotification(timeoutMinutes)
                    stopSelf()
                    break
                }
            }
        }
    }

    private fun postAutoStoppedNotification(timeoutMinutes: Int) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val strings = AppStrings.current()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, strings.notifChannelName, NotificationManager.IMPORTANCE_LOW),
                )
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val notif = builder
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle(strings.notifAutoStoppedTitle)
                .setContentText("${strings.notifAutoStoppedPrefix}$timeoutMinutes${strings.notifAutoStoppedSuffix}")
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIF_AUTO_STOP_ID, notif)
        }
    }

    @Synchronized
    private fun promoteXmaxLiveMap(component: String, hybrid: XmaxHybridScreenSource?): Boolean {
        if (stopping || _mode.value != CastMode.XMAX_DASH || hybrid == null || !dashHelperActive) {
            return false
        }
        val lockedOrAsleep = isKeyguardLockedNow() ||
            getSystemService(PowerManager::class.java)?.isInteractive == false
        val keepPanel = !lockedOrAsleep
        val ok = hybrid.promoteLiveMap(component, keepPanel = keepPanel)
        if (ok && !keepPanel) {
            dashPromotedAtMs = System.currentTimeMillis()
            xmaxPanelBlanked = true
            dashSawLockedKeyguard = isKeyguardLockedNow()
            promotionGeneration++
        }
        Log.i(TAG, "xmax-dash: promoteLiveMap component=$component keepPanel=$keepPanel ok=$ok")
        return ok
    }

    @Synchronized
    private fun navigateXmaxLiveMap(
        component: String,
        uri: String,
        hybrid: XmaxHybridScreenSource?,
    ): Boolean {
        if (stopping || _mode.value != CastMode.XMAX_DASH || hybrid == null || !dashHelperActive) {
            return false
        }
        val lockedOrAsleep = isKeyguardLockedNow() ||
            getSystemService(PowerManager::class.java)?.isInteractive == false
        val keepPanel = !lockedOrAsleep
        val ok = hybrid.navigateLiveMap(component, uri, keepPanel = keepPanel)
        if (ok && !keepPanel) {
            dashPromotedAtMs = System.currentTimeMillis()
            xmaxPanelBlanked = true
            dashSawLockedKeyguard = isKeyguardLockedNow()
            promotionGeneration++
        }
        Log.i(TAG, "xmax-dash: navigateLiveMap component=$component keepPanel=$keepPanel ok=$ok")
        return ok
    }

    @Synchronized
    private fun stopXmaxActiveRoute(
        targetPackage: String?,
        hybrid: XmaxHybridScreenSource?,
    ): Boolean {
        if (stopping || _mode.value != CastMode.XMAX_DASH) return false
        val hadPromoted = hybrid?.hasPromotedMap() == true
        // 1) Cleanest path (Google Maps): invoke native notification "Exit navigation" action.
        val stoppedViaNotif = XmaxMediaNotificationListener.triggerStopNavigationAction(targetPackage)
        if (stoppedViaNotif) {
            Log.i(TAG, "xmax-dash: stopActiveRoute succeeded via notification action pkg=$targetPackage")
            return true
        }
        // 2) Fallback (Waze or when no notification action exists): stop via DashServer shell UID.
        val resolvedPkg = targetPackage
            ?: hybrid?.currentPromotedComponent()?.substringBefore('/')
            ?: XmaxMediaNotificationListener.activeNavAppPackage.value
        if (resolvedPkg != null && dashHelperActive && hybrid != null) {
            val stoppedViaHelper = hybrid.stopLiveMapNavigation(resolvedPkg)
            Log.i(TAG, "xmax-dash: stopActiveRoute fallback via DashServer pkg=$resolvedPkg ok=$stoppedViaHelper")
            return stoppedViaHelper || hadPromoted
        }
        return hadPromoted
    }

    @Synchronized
    private fun zoomOutXmaxLiveMap(hybrid: XmaxHybridScreenSource?): Boolean {
        if (stopping || _mode.value != CastMode.XMAX_DASH || hybrid == null || !dashHelperActive) {
            return false
        }
        val ok = hybrid.zoomOutLiveMap()
        Log.i(TAG, "xmax-dash: zoomOutLiveMap ok=$ok")
        return ok
    }

    private fun registerXmaxScreenReceiver(
        controller: XmaxDashController,
        hybrid: XmaxHybridScreenSource,
    ) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action ?: return
                scope.launch(Dispatchers.IO) {
                    if (stopping || _mode.value != CastMode.XMAX_DASH) return@launch
                    when (action) {
                        Intent.ACTION_SCREEN_OFF -> {
                            val now = System.currentTimeMillis()
                            val promotedComponent = hybrid.currentPromotedComponent()
                            if (promotedComponent != null) {
                                if (!xmaxPanelBlanked) {
                                    if (now - lastDemotedAtMs < AUTO_PROMOTE_COOLDOWN_MS) return@launch
                                    // Phone just locked while Live Map was active (or right after tracing
                                    // a route on display 0): re-PROMOTE with blank panel so Google Maps /
                                    // Waze is moved back onto the virtual display AND display 0 turns off.
                                    dashPromotedAtMs = now
                                    xmaxPanelBlanked = true
                                    dashSawLockedKeyguard = isKeyguardLockedNow()
                                    val generation = ++promotionGeneration
                                    hybrid.promoteLiveMap(promotedComponent, keepPanel = false)
                                    Log.i(TAG, "xmax-dash: SCREEN_OFF -> re-promoted $promotedComponent for pocket Live Map")
                                    delay(250L)
                                    if (generation == promotionGeneration && isKeyguardLockedNow()) {
                                        dashSawLockedKeyguard = true
                                    }
                                } else if (now - dashPromotedAtMs >= PROMOTE_GRACE_MS) {
                                    demoteXmaxLiveMap("POWER during pocket Live Map", controller, hybrid)
                                }
                            } else if (
                                dashHelperActive &&
                                !suppressAutoPromote &&
                                lastUserPresentAtMs > lastAutoPromotedAtMs &&
                                now - lastDemotedAtMs >= AUTO_PROMOTE_COOLDOWN_MS &&
                                controller.state.value.deckMode == XmaxDeckMode.LAUNCHER
                            ) {
                                // CarPlay-style auto-promote (strictly 1-shot per real unlock):
                                // rider traced a route in Google Maps or started Waze while unlocked
                                // and locked the phone for pocket riding.
                                val navPkg = XmaxMediaNotificationListener.activeNavAppPackage.value
                                val appId = when (navPkg) {
                                    PKG_GOOGLE_MAPS -> XmaxAppId.GOOGLE_MAPS
                                    PKG_WAZE -> XmaxAppId.WAZE
                                    else -> null
                                }
                                val component = if (navPkg != null) {
                                    runCatching {
                                        packageManager.getLaunchIntentForPackage(navPkg)?.component?.flattenToString()
                                    }.getOrNull()
                                } else {
                                    null
                                }
                                if (appId != null && !component.isNullOrBlank() && controller.autoEnterLiveMap(appId)) {
                                    lastAutoPromotedAtMs = now
                                    dashPromotedAtMs = now
                                    xmaxPanelBlanked = true
                                    dashSawLockedKeyguard = isKeyguardLockedNow()
                                    val generation = ++promotionGeneration
                                    val ok = hybrid.promoteLiveMap(component, keepPanel = false)
                                    if (ok) {
                                        Log.i(TAG, "xmax-dash: SCREEN_OFF -> CarPlay auto-promoted $component")
                                        delay(250L)
                                        if (generation == promotionGeneration && isKeyguardLockedNow()) {
                                            dashSawLockedKeyguard = true
                                        }
                                    } else {
                                        xmaxPanelBlanked = false
                                        dashPromotedAtMs = 0L
                                        controller.onLiveMapClosed()
                                    }
                                }
                            }
                        }
                        Intent.ACTION_SCREEN_ON -> {
                            if (xmaxPanelBlanked && dashPromotedAtMs != 0L) {
                                val age = System.currentTimeMillis() - dashPromotedAtMs
                                if (age >= PROMOTE_GRACE_MS) {
                                    demoteXmaxLiveMap("SCREEN_ON", controller, hybrid)
                                } else {
                                    val generation = promotionGeneration
                                    delay(PROMOTE_GRACE_MS - age + 150L)
                                    if (generation == promotionGeneration && xmaxPanelBlanked &&
                                        !isKeyguardLockedNow()
                                    ) {
                                        demoteXmaxLiveMap("unlock settled", controller, hybrid)
                                    }
                                }
                            }
                        }
                        Intent.ACTION_USER_PRESENT -> {
                            if (hybrid.hasPromotedMap() || xmaxPanelBlanked) {
                                demoteXmaxLiveMap("USER_PRESENT", controller, hybrid)
                            }
                            // Only a confirmed real unlock re-arms 1-shot CarPlay auto-promote
                            // (still guarded by AUTO_PROMOTE_COOLDOWN_MS after demote).
                            lastUserPresentAtMs = System.currentTimeMillis()
                            suppressAutoPromote = false
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
        screenReceiver = receiver
    }

    @Synchronized
    private fun demoteXmaxLiveMap(
        reason: String,
        controller: XmaxDashController,
        hybrid: XmaxHybridScreenSource,
    ) {
        if (stopping) return
        Log.i(TAG, "xmax-dash: demoteLiveMap reason=$reason")
        lastDemotedAtMs = System.currentTimeMillis()
        suppressAutoPromote = true
        dashPromotedAtMs = 0L
        xmaxPanelBlanked = false
        dashSawLockedKeyguard = false
        promotionGeneration++
        hybrid.demoteLiveMap()
        controller.onLiveMapDemoted()
    }

    private fun runEngine(
        screen: ScreenSource,
        maxFps: Int,
        retryInitialConnection: Boolean = false,
        onInboundFrame: (NaviFrameView) -> Unit = {},
        setupProfile: DashSetupProfile = DashSetupProfile.XMAX_PROBE,
        roadNameFlow: StateFlow<String>? = null,
        deduplicateStaticFrames: Boolean = false,
        staticFrameKeepaliveMs: Long = 0L,
        minInterFrameGapMs: Long = 0L,
        reconnectDelayProvider: (disconnectedMs: Long) -> Long = { 1500L },
    ) {
        val mirror = MirrorEngine(
            channel = RfcommByteChannel(),
            screen = screen,
            maxFps = maxFps,
            retryInitialConnection = retryInitialConnection,
            onInboundFrame = onInboundFrame,
            setupProfile = setupProfile,
            roadNameFlow = roadNameFlow,
            deduplicateStaticFrames = deduplicateStaticFrames,
            staticFrameKeepaliveMs = staticFrameKeepaliveMs,
            minInterFrameGapMs = minInterFrameGapMs,
            reconnectDelayProvider = reconnectDelayProvider,
        )
        engine = mirror
        scope.launch {
            mirror.channelBusyHint.collect { busy ->
                _channelBusyHint.value = busy
            }
        }
        scope.launch {
            mirror.state.collect { state ->
                _state.value = state
                val isStreaming = state is MirrorState.Streaming
                _xmaxController.value?.setLinkConnected(isStreaming)
                if (isStreaming) {
                    disconnectedSinceMs = 0L
                } else if (disconnectedSinceMs == 0L) {
                    disconnectedSinceMs = System.currentTimeMillis()
                }
                val strings = AppStrings.current()
                when (state) {
                    is MirrorState.Streaming -> updateNotification("${strings.notifStreamingPrefix}${state.kbPerFrame} KB")
                    is MirrorState.Error -> { updateNotification(state.message); stopSelf() }
                    else -> {}
                }
            }
        }
        mirror.start(scope)
    }

    private fun dashResolutionFrom(intent: Intent?): DashResolution {
        val width = intent?.getIntExtra(EXTRA_DASH_WIDTH, DashResolution.DEFAULT.width)
            ?: DashResolution.DEFAULT.width
        val height = intent?.getIntExtra(EXTRA_DASH_HEIGHT, DashResolution.DEFAULT.height)
            ?: DashResolution.DEFAULT.height
        return DashResolution.values().firstOrNull { it.width == width && it.height == height }
            ?: DashResolution.DEFAULT
    }

    private fun killHelper() {
        runCatching { PillionAdb.getInstance(this).runShell("pkill -f app.pillion.server.DashServer") }
    }

    private fun fail(message: String) {
        if (stopping) return
        _state.value = MirrorState.Error(message)
        stopSelf()
    }

    override fun onDestroy() {
        if (!ownsSession) {
            // ACTION_STOP or a rejected Start may create a short-lived Service instance.
            // It must not unlock the previous session's still-running cleanup.
            scope.cancel()
            super.onDestroy()
            return
        }
        stopping = true
        runCatching { _xmaxController.value?.flushFuelRiddenMeters() }
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        xmaxBatteryMonitor?.stop()
        xmaxBatteryMonitor = null
        xmaxWeatherMonitor?.stop()
        xmaxWeatherMonitor = null
        autoStopWatchdogJob?.cancel()
        autoStopWatchdogJob = null
        xmaxMediaBridge?.stop()
        if (activeXmaxMediaBridge === xmaxMediaBridge) activeXmaxMediaBridge = null
        xmaxMediaBridge = null
        dashPromotedAtMs = 0L
        promotionGeneration++
        engine?.stop()
        DashHelper.stopWatchdog()
        scope.cancel()
        releaseWakeLock()
        val source = dashSource
        val shouldKillHelper = dashEnabled || dashHelperActive
        dashHelperActive = false
        xmaxHybridSource = null
        xmaxPanelBlanked = false
        // Release UI / BT-prompt session locks immediately so a blocked DashHelper / ADB call
        // inside scope can never freeze the app on "Connected" or suppress 1-tap BT prompts.
        _xmaxController.value = null
        _channelBusyHint.value = false
        _state.value = MirrorState.Idle
        _mode.value = CastMode.NONE
        Thread({
            try {
                // First stop the image source, then give cancelling coroutines a bounded grace window.
                runCatching { source?.quit() }
                runBlocking {
                    val joined = withTimeoutOrNull(CLEANUP_JOIN_TIMEOUT_MS) {
                        scope.coroutineContext[Job]?.join()
                        true
                    }
                    if (joined == null) {
                        Log.w(TAG, "session cleanup: timed out waiting for background IO jobs after ${CLEANUP_JOIN_TIMEOUT_MS}ms")
                    }
                }
                if (source != null && shouldKillHelper) {
                    // ensureRunning() uses this same monitor. Never kill a newly spawned helper
                    // before the old startup operation has completed.
                    synchronized(DashHelper) {
                        killHelper()
                        if (!DashHelper.waitUntilStopped()) {
                            Log.w(TAG, "dash: helper exit timeout; releasing session lock")
                        }
                    }
                }
            } finally {
                if (_mode.value == CastMode.NONE) {
                    _xmaxController.value = null
                    _channelBusyHint.value = false
                    _state.value = MirrorState.Idle
                }
            }
        }, "pillion-session-cleanup").start()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Keep the CPU running so the Bluetooth stream survives screen dimming / Doze during a ride. */
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pillion:mirror").apply {
            setReferenceCounted(false)
            acquire(MAX_SESSION_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    /** Foreground with the right service type: mediaProjection for mirror, connectedDevice for dash. */
    private fun startForegroundTyped(type: Int) {
        val notification = buildNotification(AppStrings.current().notifConnecting)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, type)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(text: String): Notification {
        val strings = AppStrings.current()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, strings.notifChannelName, NotificationManager.IMPORTANCE_LOW),
            )
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(strings.notifTitle)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle(strings.notifTitle)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .build()
        }
    }

    private fun updateNotification(text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
        }
    }

    companion object {
        private const val PROMOTE_GRACE_MS = 2500L
        /** Prevents any delayed/synthetic SCREEN_OFF right after demote/unlock from re-blanking the panel. */
        private const val AUTO_PROMOTE_COOLDOWN_MS = 5000L
        private const val CLEANUP_JOIN_TIMEOUT_MS = 3_000L
        private const val TOURING_ALERT_TICK_MS = 60_000L
        private const val FUEL_ALERT_STATION_LOOKUP_TIMEOUT_MS = 2_500L
        private const val XMAX_LIVE_MAP_QUALITY = 48
        /**
         * Cap Live Map to ~5 fps with a guaranteed 65 ms post-ACK breathing gap so the Yamaha
         * XMAX 300 CCU (`006-B3952-03`) never saturates its JPEG/VSYNC decode pipeline on
         * 12–14 KB active-route frames (preserving full Scale22 quality 48 sharpness).
         */
        private const val XMAX_MAX_FPS = 5
        private const val XMAX_POST_ACK_GAP_MS = 65L
        /**
         * Yamaha XMAX 300 CCU (`006-B3952-03`) shows a blue loading spinner after ~5 s of zero
         * image frames and drops Bluetooth ACL after ~30–35 s of image silence. A gentle 1500 ms
         * (~0.67 fps) heartbeat keeps ≥ 3 frames inside any 5 s window while cutting static JPEG
         * decodes by 3x vs 500 ms and still pushing every button/UI change with 0 ms delay.
         */
        private const val XMAX_STATIC_KEEPALIVE_MS = 1500L
        private const val NOTIF_ID = 1
        private const val NOTIF_AUTO_STOP_ID = 1202
        private const val AUTO_STOP_CHECK_INTERVAL_MS = 15_000L
        private const val CHANNEL_ID = "pillion"
        private const val TAG = "Pillion"
        private const val MAX_SESSION_MS = 12L * 60 * 60 * 1000 // 12h full-day touring cap
        const val ACTION_STOP = "app.pillion.action.STOP"
        const val EXTRA_QUALITY = "quality"
        const val EXTRA_MAX_FPS = "maxFps"
        /** When true, the session switches to the dedicated dash display whenever the phone is locked. */
        const val EXTRA_DASH_ENABLED = "dashEnabled"
        /** When true, runs the hybrid XMAX Dash cockpit (Canvas UI + optional DashServer Live Map). */
        const val EXTRA_XMAX_DASH_ENABLED = "xmaxDashEnabled"
        /** Hints whether Wireless Debugging DashSetup has been paired on this device. */
        const val EXTRA_DASH_CONFIGURED = "dashConfigured"
        const val EXTRA_DASH_COMPONENT = "dashComponent"
        const val EXTRA_DASH_DPI = "dashDpi"
        const val EXTRA_MARGIN_LEFT = "marginLeft"
        const val EXTRA_MARGIN_BOTTOM = "marginBottom"
        const val EXTRA_MARGIN_COLOR = "marginColor"
        const val EXTRA_DASH_WIDTH = "dashWidth"
        const val EXTRA_DASH_HEIGHT = "dashHeight"

        // Handed over by the Activity after the user grants screen capture.
        @Volatile var resultCode: Int = 0
        @Volatile var resultData: Intent? = null

        private val _state = MutableStateFlow<MirrorState>(MirrorState.Idle)
        val state: StateFlow<MirrorState> = _state.asStateFlow()
        private val _channelBusyHint = MutableStateFlow(false)
        val channelBusyHint: StateFlow<Boolean> = _channelBusyHint.asStateFlow()
        private val _mode = MutableStateFlow(CastMode.NONE)
        val mode: StateFlow<CastMode> = _mode.asStateFlow()
        private val _xmaxController = MutableStateFlow<XmaxDashController?>(null)
        val xmaxController: StateFlow<XmaxDashController?> = _xmaxController.asStateFlow()

        @Volatile private var activeXmaxMediaBridge: XmaxMediaSessionBridge? = null

        /** Re-checks Notification Access when returning from Android Settings during an active session. */
        fun refreshXmaxMediaAccess() {
            activeXmaxMediaBridge?.refresh()
        }
    }
}
