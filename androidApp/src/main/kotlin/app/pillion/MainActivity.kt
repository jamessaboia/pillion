package app.pillion

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.asImageBitmap
import app.pillion.android.AndroidDashAppCatalog
import app.pillion.android.AndroidDashSetup
import app.pillion.android.AndroidMirrorController
import app.pillion.android.AndroidSettingsStore
import app.pillion.android.AndroidWifiLink
import app.pillion.android.AndroidXmaxActionExecutor
import app.pillion.android.AdbPairingCoordinator
import app.pillion.android.CaptureService
import app.pillion.android.DashHelper
import app.pillion.android.DiagnosticLogs
import app.pillion.android.GitHubUpdateChecker
import app.pillion.android.SdlMirrorController
import app.pillion.android.XmaxAddressLookup
import app.pillion.android.XmaxBatteryMonitor
import app.pillion.android.XmaxBluetoothPromptReceiver
import app.pillion.android.XmaxDashRenderer
import app.pillion.android.XmaxInstalledAppsResolver
import app.pillion.android.XmaxMediaNotificationListener
import app.pillion.android.XmaxMediaSessionBridge
import app.pillion.android.XmaxOverpassClient
import app.pillion.android.sdl.ProjectionHolder
import app.pillion.android.sdl.SdlService
import app.pillion.core.AppInfo
import app.pillion.core.MirrorController
import app.pillion.core.MirrorSettings
import app.pillion.core.CastMode
import app.pillion.core.headunit.HeadUnitProfile
import app.pillion.core.headunit.registerBuiltInHeadUnits
import app.pillion.core.xmax.XmaxNowPlaying
import app.pillion.core.xmax.XmaxPhoneBattery
import app.pillion.ui.App
import app.pillion.ui.XmaxPreviewFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Owns the Android framework plumbing for a session: runtime permissions, the MediaProjection consent
 * dialog, and starting/stopping the right foreground service for the selected head unit — the NaviLite
 * [CaptureService] (Bluetooth) or the [SdlService] (USB). The Compose UI only sees [MirrorController].
 */
class MainActivity : ComponentActivity() {

    private var pendingSettings = MirrorSettings()
    private var pendingSdl = false // whether the in-flight projection grant is for the SDL/USB path
    private val settingsStore by lazy { AndroidSettingsStore(applicationContext) }
    private val wifiLink by lazy { AndroidWifiLink(applicationContext, ::requestWifiPermissions) }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val xmaxMediaAccessGranted = MutableStateFlow(false)
    private val weatherLocationGranted = MutableStateFlow(false)
    private val dashRuntimeReady = MutableStateFlow(true)
    private val xmaxPreviewBattery = MutableStateFlow<XmaxPhoneBattery?>(null)
    private val xmaxPreviewNowPlaying = MutableStateFlow<XmaxNowPlaying?>(null)
    private var previewBatteryMonitor: XmaxBatteryMonitor? = null
    private var previewMediaBridge: XmaxMediaSessionBridge? = null

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            if (pendingSdl) {
                // SDL path: hand the capture grant to the SDL stack; the session connects on USB attach
                // (or now, if the bike is already plugged in) and mirrors once the dash activates us.
                ProjectionHolder.resultCode = result.resultCode
                ProjectionHolder.resultData = data
                ProjectionHolder.projection = null
                startSdlService()
            } else {
                CaptureService.resultCode = result.resultCode
                CaptureService.resultData = data
                val intent = Intent(this, CaptureService::class.java)
                    .putExtra(CaptureService.EXTRA_QUALITY, pendingSettings.quality)
                    .putExtra(CaptureService.EXTRA_MAX_FPS, pendingSettings.maxFps)
                    .putExtra(CaptureService.EXTRA_DASH_ENABLED, false)
                    .putExtra(CaptureService.EXTRA_DASH_WIDTH, pendingSettings.dashResolution.width)
                    .putExtra(CaptureService.EXTRA_DASH_HEIGHT, pendingSettings.dashResolution.height)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
                else startService(intent)
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.all { it }) requestProjection()
    }

    // Wi-Fi scan & Open-Meteo rain-ahead radar both use Android location permissions.
    private val wifiPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        weatherLocationGranted.value = hasWeatherLocationPermission()
    }

    private var pendingNotifGrantAction: (() -> Unit)? = null
    private var dashSetupRef: AndroidDashSetup? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingNotifGrantAction
        pendingNotifGrantAction = null
        if (granted) action?.invoke()
    }

    private val startupPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerBuiltInHeadUnits()
        // Play forbids self-updating outside Play; Play installs get their updates from the store.
        val updateChecker = if (installedFromPlay()) null else GitHubUpdateChecker(AppInfo.REPO)
        val dashSetup = AndroidDashSetup(
            context = applicationContext,
            requestNotificationPermission = ::requestNotificationPermission,
        )
        dashSetupRef = dashSetup
        val xmaxInstalledItems = XmaxInstalledAppsResolver.resolveItems(applicationContext)
        xmaxMediaAccessGranted.value = XmaxMediaSessionBridge.isNotificationAccessGranted(applicationContext)
        weatherLocationGranted.value = hasWeatherLocationPermission()
        refreshDashRuntimeReady()
        xmaxPreviewBattery.value = XmaxBatteryMonitor.readOnce(applicationContext)
        val mediaBridge = XmaxMediaSessionBridge(
            context = applicationContext,
            onNowPlayingChanged = { xmaxPreviewNowPlaying.value = it },
            onAccessChanged = { xmaxMediaAccessGranted.value = it },
        )
        previewMediaBridge = mediaBridge
        val previewActionExecutor = AndroidXmaxActionExecutor(
            context = applicationContext,
            mediaBridge = mediaBridge,
            settingsStore = settingsStore,
        )
        previewBatteryMonitor = XmaxBatteryMonitor(applicationContext) {
            xmaxPreviewBattery.value = it
        }
        val samplePreviewAlbumArt = XmaxDashRenderer.createSampleAlbumArtJpeg()
        val streetCrossInstalled = runCatching {
            packageManager.getLaunchIntentForPackage(PKG_GARMIN_STREETCROSS) != null
        }.getOrDefault(false)
        setContent {
            App(
                ::controllerFor, updateChecker, settingsStore, dashSetup,
                dashAppCatalog = AndroidDashAppCatalog(applicationContext),
                onStartDash = ::startDash,
                onStopDash = ::stopMirroring,
                onStartXmaxDash = ::startXmaxDash,
                onStopXmaxDash = ::stopMirroring,
                xmaxInstalledItems = xmaxInstalledItems,
                xmaxLiveController = CaptureService.xmaxController,
                xmaxMediaAccessGranted = xmaxMediaAccessGranted,
                onOpenMediaAccessSettings = { XmaxMediaSessionBridge.openNotificationAccessSettings(this) },
                onOpenAppInfoSettings = { XmaxMediaSessionBridge.openAppInfoSettings(this) },
                xmaxPreviewBattery = xmaxPreviewBattery,
                xmaxPreviewNowPlaying = xmaxPreviewNowPlaying,
                xmaxPreviewNavigation = XmaxMediaNotificationListener.activeNavigation,
                xmaxPreviewActionExecutor = previewActionExecutor,
                renderXmaxPreview = { dashState ->
                    val np = dashState.nowPlaying
                    val effectiveState = if (
                        dashState.isPreview &&
                        np != null &&
                        np.albumArtBytes == null &&
                        np.title == "Blinding Lights"
                    ) {
                        dashState.copy(nowPlaying = np.copy(albumArtBytes = samplePreviewAlbumArt))
                    } else {
                        dashState
                    }
                    val jpeg = XmaxDashRenderer.renderJpeg(effectiveState)
                    val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    XmaxPreviewFrame(image = bitmap.asImageBitmap(), jpegBytes = jpeg.size)
                },
                castMode = CaptureService.mode,
                dashRuntimeReady = dashRuntimeReady,
                channelBusyHint = CaptureService.channelBusyHint,
                streetCrossInstalled = streetCrossInstalled,
                onOpenBusyChannelSettings = { openBusyChannelAppSettings(streetCrossInstalled) },
                weatherLocationGranted = weatherLocationGranted,
                onRequestLocationPermission = ::requestWeatherLocationPermission,
                onSearchAddress = { query -> XmaxAddressLookup.search(applicationContext, query) },
                onResolveCurrentLocation = { XmaxAddressLookup.resolveCurrentLocation(applicationContext) },
                onFindNearbyGasStation = {
                    XmaxOverpassClient.findNearbyStations(applicationContext, forAutoAlert = false)
                },
                onOpenGasStation = { station ->
                    XmaxOverpassClient.openStationInNavApp(this, station, settingsStore.shortcutNavApp())
                },
                onTestBtPrompt = ::testBtPromptNotification,
                onShareLogs = { DiagnosticLogs.share(this) },
                wifiLink = wifiLink,
            )
        }
        requestStartupPermissionsIfNeeded()
        maybeAutoStartFromPrompt(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        maybeAutoStartFromPrompt(intent)
    }

    private fun maybeAutoStartFromPrompt(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTO_START_COCKPIT, false) != true) return
        intent.removeExtra(EXTRA_AUTO_START_COCKPIT)
        if (CaptureService.mode.value != CastMode.NONE) return
        val settings = MirrorSettings(
            quality = 45,
            maxFps = 5,
            dashResolution = settingsStore.dashResolution(),
            dashDpi = settingsStore.dashDpi(),
            dashMargins = settingsStore.dashMargins(),
            dashMarginColor = settingsStore.dashMarginColor(),
        )
        startXmaxDash(settings)
    }

    private fun requestStartupPermissionsIfNeeded() {
        val missing = requiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            startupPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun testBtPromptNotification() {
        if (XmaxBluetoothPromptReceiver.showTestPrompt(this)) return
        requestNotificationPermission {
            XmaxBluetoothPromptReceiver.showTestPrompt(this)
        }
    }

    private fun hasWeatherLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestWeatherLocationPermission() {
        val wanted = listOf(
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) runOnUiThread { locationPermissionLauncher.launch(wanted.toTypedArray()) }
    }

    override fun onStart() {
        super.onStart()
        previewBatteryMonitor?.start()
        previewMediaBridge?.start()
    }

    override fun onResume() {
        super.onResume()
        xmaxMediaAccessGranted.value = XmaxMediaSessionBridge.isNotificationAccessGranted(applicationContext)
        weatherLocationGranted.value = hasWeatherLocationPermission()
        refreshDashRuntimeReady()
        dashSetupRef?.refreshEnvironment()
        previewMediaBridge?.refresh()
        CaptureService.refreshXmaxMediaAccess()
    }

    override fun onStop() {
        previewBatteryMonitor?.stop()
        previewMediaBridge?.stop()
        super.onStop()
    }

    override fun onDestroy() {
        ioScope.cancel()
        super.onDestroy()
    }

    private fun refreshDashRuntimeReady() {
        if (!settingsStore.dashEnabled()) {
            dashRuntimeReady.value = false
            return
        }
        ioScope.launch {
            dashRuntimeReady.value = DashHelper.isOfflineCapableReady(applicationContext)
        }
    }

    @Suppress("DEPRECATION")
    private fun installedFromPlay(): Boolean = runCatching {
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            packageManager.getInstallSourceInfo(packageName).installingPackageName
        } else {
            packageManager.getInstallerPackageName(packageName)
        }
        installer == "com.android.vending"
    }.getOrDefault(false)

    /** Resolve the [MirrorController] for the selected head unit (DIP — the UI doesn't know which). */
    private fun controllerFor(profile: HeadUnitProfile): MirrorController =
        if (profile.requiresUsb) {
            SdlMirrorController(
                onStart = { settings -> pendingSdl = true; startMirroring(settings) },
                onStop = ::stopSdl,
            )
        } else {
            AndroidMirrorController(
                onStart = { settings -> pendingSdl = false; startMirroring(settings) },
                onStop = ::stopMirroring,
            )
        }

    private fun startMirroring(settings: MirrorSettings) {
        if (CaptureService.mode.value != CastMode.NONE) return
        pendingSettings = settings
        val missing = requiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) requestProjection() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun requestProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private val xmaxPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.all { it }) launchXmaxDashService(pendingSettings)
    }

    private fun startXmaxDash(settings: MirrorSettings) {
        if (CaptureService.mode.value != CastMode.NONE) return
        pendingSettings = settings
        val missing = requiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) launchXmaxDashService(settings)
        else xmaxPermissionLauncher.launch(missing.toTypedArray())
    }

    private fun launchXmaxDashService(settings: MirrorSettings) {
        val intent = Intent(this, CaptureService::class.java)
            .putExtra(CaptureService.EXTRA_XMAX_DASH_ENABLED, true)
            .putExtra(CaptureService.EXTRA_QUALITY, settings.quality)
            .putExtra(CaptureService.EXTRA_MAX_FPS, settings.maxFps)
            .putExtra(CaptureService.EXTRA_DASH_WIDTH, settings.dashResolution.width)
            .putExtra(CaptureService.EXTRA_DASH_HEIGHT, settings.dashResolution.height)
            .putExtra(CaptureService.EXTRA_DASH_DPI, settings.dashDpi)
            .putExtra(CaptureService.EXTRA_DASH_CONFIGURED, settingsStore.dashEnabled())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private val dashPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted.values.all { it }) launchDashService(pendingSettings)
    }

    private fun startDash(settings: MirrorSettings) {
        if (CaptureService.mode.value != CastMode.NONE) return
        pendingSettings = settings
        val missing = requiredPermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) launchDashService(settings)
        else dashPermissionLauncher.launch(missing.toTypedArray())
    }

    private fun launchDashService(settings: MirrorSettings) {
        val packageName = settingsStore.dashAppPackage() ?: return
        val component = packageManager.getLaunchIntentForPackage(packageName)?.component ?: return
        val intent = Intent(this, CaptureService::class.java)
            .putExtra(CaptureService.EXTRA_DASH_ENABLED, true)
            .putExtra(CaptureService.EXTRA_DASH_COMPONENT, component.flattenToString())
            .putExtra(CaptureService.EXTRA_DASH_DPI, settings.dashDpi)
            .putExtra(CaptureService.EXTRA_MARGIN_LEFT, settings.dashMargins.left)
            .putExtra(CaptureService.EXTRA_MARGIN_BOTTOM, settings.dashMargins.bottom)
            .putExtra(CaptureService.EXTRA_MARGIN_COLOR, settings.dashMarginColor.name)
            .putExtra(CaptureService.EXTRA_QUALITY, settings.quality)
            .putExtra(CaptureService.EXTRA_MAX_FPS, settings.maxFps)
            .putExtra(CaptureService.EXTRA_DASH_WIDTH, settings.dashResolution.width)
            .putExtra(CaptureService.EXTRA_DASH_HEIGHT, settings.dashResolution.height)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun stopMirroring() {
        startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
    }

    private fun startSdlService() {
        val intent = Intent(this, SdlService::class.java)
            .putExtra(SdlService.EXTRA_APP_ID, SdlService.APP_ID_GARMIN)
            .putExtra(SdlService.EXTRA_MIRROR, true)
        val wifi = wifiLink.target()
        if (wifi != null) {
            // The bike's hotspot has no internet, so Android routes via mobile data by default — pin the
            // process to the Wi-Fi network or the TCP connect to the dash never leaves the phone.
            getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(wifi.network)
            intent.putExtra(SdlService.EXTRA_TCP_HOST, wifi.host).putExtra(SdlService.EXTRA_TCP_PORT, wifi.port)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
    }

    private fun stopSdl() {
        // ACTION_STOP (not stopService) so the service latches "user stopped" and the receiver won't
        // auto-revive it while the USB cable is still connected.
        startService(Intent(this, SdlService::class.java).setAction(SdlService.ACTION_STOP))
        getSystemService(ConnectivityManager::class.java).bindProcessToNetwork(null)
    }

    private fun requestWifiPermissions() {
        val wanted = buildList {
            // Android 12+ ignores a FINE-only request; ask for both (SSID reads need FINE).
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) runOnUiThread { wifiPermissionLauncher.launch(wanted.toTypedArray()) }
    }

    private fun requiredPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun requestNotificationPermission(onGranted: (() -> Unit)?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingNotifGrantAction = onGranted
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openBusyChannelAppSettings(streetCrossInstalled: Boolean) {
        val intent = if (streetCrossInstalled) {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", PKG_GARMIN_STREETCROSS, null)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onFailure {
                runCatching {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }

    companion object {
        const val EXTRA_AUTO_START_COCKPIT = "app.pillion.extra.AUTO_START_COCKPIT"
        private const val PKG_GARMIN_STREETCROSS = "com.garmin.android.apps.streetcross"
    }
}
