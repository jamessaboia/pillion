package app.pillion.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import app.pillion.core.DashSetup
import app.pillion.core.DashStage
import app.pillion.core.DashDpi
import app.pillion.core.DashMargins
import app.pillion.core.DashMarginColor
import app.pillion.core.DashAppCatalog
import app.pillion.core.DashResolution
import app.pillion.core.MirrorController
import app.pillion.core.CastMode
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import app.pillion.core.MirrorSettings
import app.pillion.core.SettingsStore
import app.pillion.core.ThemeMode
import app.pillion.core.UpdateChecker
import app.pillion.core.WifiLink
import app.pillion.core.nowMs
import app.pillion.core.headunit.HeadUnitProfile
import app.pillion.core.headunit.HeadUnitRegistry
import app.pillion.core.xmax.XmaxActionExecutor
import app.pillion.core.xmax.XmaxAddressSuggestion
import app.pillion.core.xmax.XmaxDashController
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxFuelAssistant
import app.pillion.core.xmax.XmaxGasStation
import app.pillion.core.xmax.XmaxGasStationLookupResult
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.XmaxNavGuidance
import app.pillion.core.xmax.XmaxNowPlaying
import app.pillion.core.xmax.XmaxPhoneBattery
import app.pillion.core.xmax.XmaxResolvedPlace
import app.pillion.core.xmax.XmaxShortcutNavApp
import app.pillion.core.xmax.XmaxTouringCopilot
import app.pillion.core.xmax.defaultXmaxMenuItems

/** The upstream Pillion GitHub repository — linked in About & Licenses for attribution. */
const val REPO_URL = "https://github.com/alexandrevega/pillion"
const val POLYFORM_LICENSE_URL = "https://polyformproject.org/licenses/noncommercial/1.0.0"
private const val PENDING_PAIRING_TTL_MS = 15L * 60L * 1000L

/**
 * XMAX Ride entry point: locks directly to the Yamaha XMAX 300 NaviLite Bluetooth profile and
 * routes between Touring Home, TFT Simulator, Wireless Debugging Setup, and XMAX Settings.
 */
@Composable
fun App(
    controllerFor: (HeadUnitProfile) -> MirrorController,
    @Suppress("UNUSED_PARAMETER") updateChecker: UpdateChecker? = null,
    settingsStore: SettingsStore? = null,
    dashSetup: DashSetup? = null,
    @Suppress("UNUSED_PARAMETER") dashAppCatalog: DashAppCatalog? = null,
    @Suppress("UNUSED_PARAMETER") onStartDash: ((MirrorSettings) -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") onStopDash: (() -> Unit)? = null,
    onStartXmaxDash: ((MirrorSettings) -> Unit)? = null,
    onStopXmaxDash: (() -> Unit)? = null,
    xmaxInstalledItems: List<XmaxMenuItem> = defaultXmaxMenuItems(),
    xmaxLiveController: StateFlow<XmaxDashController?> = MutableStateFlow(null),
    xmaxMediaAccessGranted: StateFlow<Boolean> = MutableStateFlow(false),
    onOpenMediaAccessSettings: (() -> Unit)? = null,
    onOpenAppInfoSettings: (() -> Unit)? = null,
    xmaxPreviewBattery: StateFlow<XmaxPhoneBattery?> = MutableStateFlow(null),
    xmaxPreviewNowPlaying: StateFlow<XmaxNowPlaying?> = MutableStateFlow(null),
    xmaxPreviewNavigation: StateFlow<XmaxNavGuidance?> = MutableStateFlow(null),
    xmaxPreviewActionExecutor: XmaxActionExecutor? = null,
    renderXmaxPreview: ((XmaxDashState) -> XmaxPreviewFrame)? = null,
    castMode: StateFlow<CastMode> = MutableStateFlow(CastMode.NONE),
    dashRuntimeReady: StateFlow<Boolean> = MutableStateFlow(true),
    channelBusyHint: StateFlow<Boolean> = MutableStateFlow(false),
    streetCrossInstalled: Boolean = false,
    onOpenBusyChannelSettings: (() -> Unit)? = null,
    weatherLocationGranted: StateFlow<Boolean> = MutableStateFlow(true),
    onRequestLocationPermission: (() -> Unit)? = null,
    onSearchAddress: (suspend (String) -> List<XmaxAddressSuggestion>)? = null,
    onResolveCurrentLocation: (suspend () -> XmaxResolvedPlace?)? = null,
    onFindNearbyGasStation: (suspend () -> XmaxGasStationLookupResult)? = null,
    onOpenGasStation: ((XmaxGasStation) -> Unit)? = null,
    onTestBtPrompt: (() -> Unit)? = null,
    onShareLogs: (() -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") wifiLink: WifiLink? = null,
) {
    var themeMode by remember { mutableStateOf(settingsStore?.themeMode() ?: ThemeMode.DARK) }
    var autoStopMinutes by remember {
        mutableStateOf(settingsStore?.autoStopMinutes() ?: app.pillion.core.xmax.XmaxAutoStopPolicy.DEFAULT_TIMEOUT_MINUTES)
    }
    var btPromptEnabled by remember { mutableStateOf(settingsStore?.btPromptEnabled() ?: true) }
    var weatherAlertsEnabled by remember { mutableStateOf(settingsStore?.weatherAlertsEnabled() ?: true) }
    var sunsetAlertsEnabled by remember { mutableStateOf(settingsStore?.sunsetAlertsEnabled() ?: true) }
    var breakReminderMinutes by remember {
        mutableStateOf(settingsStore?.breakReminderMinutes() ?: XmaxTouringCopilot.DEFAULT_BREAK_INTERVAL_MINUTES)
    }
    var fuelAssistantEnabled by remember { mutableStateOf(settingsStore?.fuelAssistantEnabled() ?: true) }
    var fuelTankRangeKm by remember {
        mutableStateOf(settingsStore?.fuelTankRangeKm() ?: XmaxFuelAssistant.DEFAULT_TANK_RANGE_KM)
    }
    var fuelRiddenMeters by remember { mutableStateOf(settingsStore?.fuelRiddenMeters() ?: 0L) }
    var fuelLastResetAtMs by remember { mutableStateOf(settingsStore?.fuelLastResetAtMs() ?: 0L) }
    var homeAddress by remember { mutableStateOf(settingsStore?.homeAddress().orEmpty()) }
    var workAddress by remember { mutableStateOf(settingsStore?.workAddress().orEmpty()) }
    var shortcutNavApp by remember { mutableStateOf(settingsStore?.shortcutNavApp() ?: XmaxShortcutNavApp.GOOGLE_MAPS) }
    PillionTheme(themeMode) {
        // Exclusive Yamaha XMAX 300 app: auto-bind the NaviLite Bluetooth profile without multi-bike onboarding.
        val profile = remember {
            HeadUnitRegistry.all().firstOrNull { !it.requiresUsb } ?: HeadUnitRegistry.all().first()
        }
        LaunchedEffect(profile.id) {
            if (settingsStore?.selectedBikeId() != profile.id) {
                settingsStore?.setSelectedBikeId(profile.id)
            }
        }

        val controller = remember(profile.id) { controllerFor(profile) }
        val state by controller.state.collectAsState()
        val activeMode by castMode.collectAsState()
        val runtimeReady by dashRuntimeReady.collectAsState()
        val busyHint by channelBusyHint.collectAsState()
        val hasWeatherLocation by weatherLocationGranted.collectAsState()
        val quality = 45
        val maxFps = 5
        val shouldResumePairing = remember(settingsStore, dashSetup) {
            dashSetup != null && (settingsStore?.pendingPairingUntilMs() ?: 0L) > nowMs()
        }
        var showSettings by rememberSaveable { mutableStateOf(false) }
        var showDashOnboarding by rememberSaveable { mutableStateOf(shouldResumePairing) }
        var dashOnboardingInitialStep by rememberSaveable { mutableStateOf(if (shouldResumePairing) 3 else 0) }
        var dashOnboardingQuickReconnect by rememberSaveable { mutableStateOf(false) }
        var showXmaxPreview by rememberSaveable { mutableStateOf(false) }
        val liveXmaxController by xmaxLiveController.collectAsState()
        val mediaAccessGranted by xmaxMediaAccessGranted.collectAsState()
        val previewBattery by xmaxPreviewBattery.collectAsState()
        val previewNowPlaying by xmaxPreviewNowPlaying.collectAsState()
        val previewNavigation by xmaxPreviewNavigation.collectAsState()
        val localPreviewController = remember(xmaxInstalledItems, xmaxPreviewActionExecutor) {
            XmaxDashController(
                initialItems = xmaxInstalledItems,
                isPreview = true,
                initialLiveMapReady = settingsStore?.dashEnabled() ?: false,
                actionExecutor = xmaxPreviewActionExecutor ?: XmaxDashController.DEFAULT_ACTION_EXECUTOR,
            )
        }
        LaunchedEffect(mediaAccessGranted, localPreviewController) {
            localPreviewController.setMediaAccessGranted(mediaAccessGranted)
        }
        LaunchedEffect(previewBattery, localPreviewController) {
            localPreviewController.updateBattery(previewBattery)
        }
        LaunchedEffect(previewNowPlaying, localPreviewController) {
            localPreviewController.updateNowPlaying(previewNowPlaying)
        }
        LaunchedEffect(previewNavigation, localPreviewController) {
            localPreviewController.updateNavigation(previewNavigation)
        }
        var dashEnabled by remember { mutableStateOf(settingsStore?.dashEnabled() ?: false) }
        val dashSetupState = dashSetup?.state?.collectAsState()?.value
        LaunchedEffect(dashSetupState?.stage) {
            if (dashSetupState?.stage == DashStage.Connected) {
                settingsStore?.setPendingPairingUntilMs(0L)
                if (!dashEnabled) {
                    dashEnabled = true
                    settingsStore?.setDashEnabled(true)
                }
            }
        }
        val effectiveDashRuntimeReady = runtimeReady || dashSetupState?.stage == DashStage.Connected
        LaunchedEffect(dashEnabled, effectiveDashRuntimeReady, localPreviewController) {
            localPreviewController.setLiveMapReady(dashEnabled && effectiveDashRuntimeReady)
        }
        val dashResolution = remember { settingsStore?.dashResolution() ?: DashResolution.Scale22 }
        val dashDpi = remember { settingsStore?.dashDpi() ?: DashDpi.MIN }
        val dashMargins = remember { settingsStore?.dashMargins() ?: DashMargins(left = 50, bottom = 46) }
        val dashMarginColor = remember { settingsStore?.dashMarginColor() ?: DashMarginColor.Black }

        BackHandler(enabled = showSettings || showDashOnboarding || showXmaxPreview) {
            when {
                showXmaxPreview -> showXmaxPreview = false
                showDashOnboarding -> {
                    dashSetup?.stopAssistants()
                    settingsStore?.setPendingPairingUntilMs(0L)
                    showDashOnboarding = false
                }
                else -> showSettings = false
            }
        }

        if (showXmaxPreview && renderXmaxPreview != null) {
            XmaxPreviewScreen(
                controller = liveXmaxController ?: localPreviewController,
                isLiveSession = liveXmaxController != null,
                mediaAccessGranted = mediaAccessGranted,
                onOpenMediaAccessSettings = onOpenMediaAccessSettings,
                onOpenAppInfoSettings = onOpenAppInfoSettings,
                realBattery = previewBattery,
                realNowPlaying = previewNowPlaying,
                realNavigation = previewNavigation,
                renderPreview = renderXmaxPreview,
                onBack = { showXmaxPreview = false },
            )
        } else if (showDashOnboarding && dashSetup != null) {
            DashOnboarding(
                dash = dashSetup,
                initialStep = dashOnboardingInitialStep,
                quickReconnectMode = dashOnboardingQuickReconnect,
                onPairingStarted = {
                    settingsStore?.setPendingPairingUntilMs(nowMs() + PENDING_PAIRING_TTL_MS)
                },
                onPairingCancelled = {
                    settingsStore?.setPendingPairingUntilMs(0L)
                },
                onOptOut = {
                    settingsStore?.setPendingPairingUntilMs(0L)
                    dashEnabled = false; settingsStore?.setDashEnabled(false); showDashOnboarding = false
                },
                onFinish = {
                    settingsStore?.setPendingPairingUntilMs(0L)
                    dashEnabled = true; settingsStore?.setDashEnabled(true); showDashOnboarding = false
                },
                onClose = {
                    settingsStore?.setPendingPairingUntilMs(0L)
                    showDashOnboarding = false
                },
            )
        } else if (showSettings) {
            SettingsScreen(
                themeMode = themeMode,
                onThemeMode = { themeMode = it; settingsStore?.setThemeMode(it) },
                dashSupported = dashSetup != null,
                dashEnabled = dashEnabled,
                onSetUpDash = {
                    dashOnboardingQuickReconnect = dashEnabled && !effectiveDashRuntimeReady
                    dashOnboardingInitialStep = 0
                    showDashOnboarding = true
                },
                onDisableDash = {
                    settingsStore?.setPendingPairingUntilMs(0L)
                    dashEnabled = false; settingsStore?.setDashEnabled(false)
                },
                homeAddress = homeAddress,
                onHomeAddress = { address, coords ->
                    homeAddress = address
                    settingsStore?.setHomeAddress(address)
                    settingsStore?.setHomeCoordinates(coords.orEmpty())
                },
                workAddress = workAddress,
                onWorkAddress = { address, coords ->
                    workAddress = address
                    settingsStore?.setWorkAddress(address)
                    settingsStore?.setWorkCoordinates(coords.orEmpty())
                },
                shortcutNavApp = shortcutNavApp,
                onShortcutNavApp = { app ->
                    shortcutNavApp = app
                    settingsStore?.setShortcutNavApp(app)
                },
                onSearchAddress = onSearchAddress,
                onResolveCurrentLocation = onResolveCurrentLocation,
                autoStopMinutes = autoStopMinutes,
                onAutoStopMinutes = { mins ->
                    autoStopMinutes = mins
                    settingsStore?.setAutoStopMinutes(mins)
                },
                btPromptEnabled = btPromptEnabled,
                onBtPromptEnabled = { enabled ->
                    btPromptEnabled = enabled
                    settingsStore?.setBtPromptEnabled(enabled)
                },
                onTestBtPrompt = onTestBtPrompt,
                weatherAlertsEnabled = weatherAlertsEnabled,
                onWeatherAlertsEnabled = { enabled ->
                    weatherAlertsEnabled = enabled
                    settingsStore?.setWeatherAlertsEnabled(enabled)
                    if (enabled) onRequestLocationPermission?.invoke()
                },
                sunsetAlertsEnabled = sunsetAlertsEnabled,
                onSunsetAlertsEnabled = { enabled ->
                    sunsetAlertsEnabled = enabled
                    settingsStore?.setSunsetAlertsEnabled(enabled)
                    if (enabled) onRequestLocationPermission?.invoke()
                },
                breakReminderMinutes = breakReminderMinutes,
                onBreakReminderMinutes = { mins ->
                    breakReminderMinutes = mins
                    settingsStore?.setBreakReminderMinutes(mins)
                },
                fuelAssistantEnabled = fuelAssistantEnabled,
                onFuelAssistantEnabled = { enabled ->
                    fuelAssistantEnabled = enabled
                    settingsStore?.setFuelAssistantEnabled(enabled)
                },
                fuelTankRangeKm = fuelTankRangeKm,
                onFuelTankRangeKm = { km ->
                    fuelTankRangeKm = km
                    settingsStore?.setFuelTankRangeKm(km)
                },
                weatherLocationGranted = hasWeatherLocation,
                onRequestLocationPermission = onRequestLocationPermission,
                onShareLogs = onShareLogs,
                onBack = { showSettings = false },
            )
        } else {
            val liveDashState = liveXmaxController?.state?.collectAsState()?.value
            val liveFuelMeters = liveXmaxController?.fuelRiddenMeters?.collectAsState()?.value
            LaunchedEffect(liveFuelMeters) {
                if (liveFuelMeters != null && liveFuelMeters != fuelRiddenMeters) {
                    fuelRiddenMeters = liveFuelMeters
                }
            }
            val effectiveRiddenMeters = liveFuelMeters ?: fuelRiddenMeters
            val fuelSnapshot = XmaxFuelAssistant.snapshot(
                enabled = fuelAssistantEnabled,
                tankRangeKm = fuelTankRangeKm,
                riddenMeters = effectiveRiddenMeters,
                lastResetAtMs = fuelLastResetAtMs,
            )
            HomeScreen(
                state = state,
                liveDashState = liveDashState,
                onOpenSettings = { showSettings = true },
                castMode = activeMode,
                onStartXmaxDash = {
                    onStartXmaxDash?.invoke(MirrorSettings(quality, maxFps, dashResolution, dashDpi, dashMargins, dashMarginColor))
                        ?: controller.start(MirrorSettings(quality, maxFps, dashResolution, dashDpi, dashMargins, dashMarginColor))
                },
                onStopXmaxDash = { onStopXmaxDash?.invoke() ?: controller.stop() },
                onOpenXmaxPreview = if (renderXmaxPreview != null) {
                    { showXmaxPreview = true }
                } else {
                    null
                },
                xmaxMediaAccessGranted = mediaAccessGranted,
                onOpenMediaAccessSettings = onOpenMediaAccessSettings,
                onOpenAppInfoSettings = onOpenAppInfoSettings,
                onOpenDashSetup = if (dashSetup != null) {
                    {
                        dashOnboardingQuickReconnect = dashEnabled && !effectiveDashRuntimeReady
                        dashOnboardingInitialStep = if (dashEnabled && effectiveDashRuntimeReady) 2 else 0
                        showDashOnboarding = true
                    }
                } else {
                    null
                },
                dashReady = dashEnabled,
                dashRuntimeReady = effectiveDashRuntimeReady,
                autoStopMinutes = autoStopMinutes,
                channelBusyHint = busyHint,
                streetCrossInstalled = streetCrossInstalled,
                onOpenBusyChannelSettings = onOpenBusyChannelSettings,
                fuelSnapshot = fuelSnapshot,
                onResetFullTank = {
                    val resetAt = nowMs()
                    fuelRiddenMeters = 0L
                    fuelLastResetAtMs = resetAt
                    settingsStore?.setFuelRiddenMeters(0L)
                    settingsStore?.setFuelLastResetAtMs(resetAt)
                    liveXmaxController?.syncFuelFromStorage(0L, resetAt)
                },
                onFindNearbyGasStation = onFindNearbyGasStation,
                onOpenGasStation = onOpenGasStation,
                onRequestLocationPermission = onRequestLocationPermission,
            )
        }
    }
}
