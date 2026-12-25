package app.pillion.core.i18n

/**
 * Compiler-enforced PT-BR / EN string table for all XMAX Ride surfaces (TFT canvas, controller
 * outcomes, HomeScreen, SettingsScreen, XmaxPreviewScreen, DashOnboarding, and notifications).
 *
 * Every property intentionally omits default values so adding a new string requires providing both
 * [StringsPtBr] and [StringsEn] translations at compile time.
 */
interface Strings {
    // ---- Brand ----
    val brandName: String
    val brandBadge: String

    // ---- TFT Status & Badges ----
    val tftBtLive: String
    val tftBtWait: String
    val tftSim: String
    val tftReady: String
    val tftLiveBadge: String
    val tftNavBadge: String
    val tftPlayBadge: String
    val tftNoApp: String
    val tftMediaAccess: String
    val tftOpenBadge: String
    val tftBackBadge: String
    val tftPaused: String
    val tftPlaying: String
    val tftNowPlaying: String
    val tftSpotifyPaused: String
    val tftMapsTbt: String
    val tftNavigatingPocket: String
    val tftNavigating: String
    val tftNotInstalled: String
    val tftInstallOnPhone: String
    val tftEnableInApp: String
    val tftEnableAccessShort: String
    val tftNavigationSubtitle: String
    val tftMusicControlsSubtitle: String
    val tftSpotifyPlayingHint: String
    val tftLauncherControlsHint: String
    val tftSpotifyControlsHint: String
    val tftLiveMapOpeningTitle: String
    val tftLiveMapOpeningSubtitle: String
    val tftLiveMapReadyHint: String
    val tftLiveMapOffTitle: String
    val tftLiveMapOffSubtitle: String
    val tftLiveMapReturnHint: String
    val tftLiveMapTimeoutTitle: String
    val tftLiveMapTimeoutSubtitle: String
    val tftLiveMapControlsTitle: String
    val tftLiveMapLoadingWait: String
    val tftLiveMapMediaShortcuts: String
    val roadBarNextTrack: String
    val roadBarPlaying: String
    val roadBarPaused: String
    val roadBarPausedPrefix: String
    val roadBarBatteryLowPrefix: String
    val roadBarPhoneWarmPrefix: String
    val roadBarPhoneHotPrefix: String
    val roadBarRainAheadPrefix: String
    val roadBarRainSoonPrefix: String
    val roadBarSunsetInPrefix: String
    val roadBarArrivalAfterSunset: String
    val roadBarBreakPrefix: String
    val roadBarFuelRefuelAheadPrefix: String
    val roadBarFuelRefuelShortPrefix: String
    val roadBarFuelLeftSuffix: String
    val roadBarFuelLowPrefix: String
    val roadBarFuelLowShortPrefix: String
    val roadBarFuelStationPrefix: String
    val tftShortcutGoingHome: String
    val tftShortcutGoingWork: String
    val tftShortcutHomeNotSetTitle: String
    val tftShortcutWorkNotSetTitle: String
    val tftShortcutNotSetSubtitle: String
    val tftShortcutDeviceLockedTitle: String
    val tftShortcutDeviceLockedSubtitle: String
    val tftRouteStoppedTitle: String
    val tftRouteStoppedSubtitle: String
    val roadBarGoingHome: String
    val roadBarGoingWork: String
    val roadBarHomeNotSet: String
    val roadBarWorkNotSet: String
    val roadBarDeviceLocked: String
    val roadBarRouteStopped: String
    val roadBarPeekAhead: String
    val roadBarLiveMapOff: String
    val roadBarAppMissingPrefix: String
    val tftWeatherClear: String
    val tftWeatherCloudy: String
    val tftWeatherFog: String
    val tftWeatherRainShort: String
    val tftWeatherStorm: String

    // ---- TFT Spotify 1-Click Deck ----
    val spotifyNextTrack: String
    val spotifyPlay: String
    val spotifyPause: String
    val spotifyPlayPause: String
    val spotifyPrevTrack: String
    val spotifyBackToMenu: String
    val spotifyNextTrackUpper: String
    val spotifyPrevTrackUpper: String
    val spotifyPlayPauseSent: String
    val spotifyNoActivePlayer: String
    val spotifyDeckHint: String

    // ---- Controller & Action Feedback ----
    val feedbackActionFailed: String
    val feedbackUnlockToOpen: String
    val feedbackOpeningOnPhone: String
    val feedbackLauncher: String
    val nativeGoHome: String
    val nativeGoOffice: String
    val nativeSkipWaypoint: String
    val nativeStartRoute: String

    // ---- HomeScreen ----
    val homeTagline: String
    val homeSettingsCd: String
    val homeUpdateAvailablePrefix: String
    val homeConnecting: String
    val homeConnectingAutoStopPrefix: String
    val homeConnectingAutoStopSuffix: String
    val homeConnectingAutoStopOff: String
    val homeChannelBusyTitle: String
    val homeChannelBusyBody: String
    val homeChannelBusyOpenStreetCross: String
    val homeChannelBusyOpenAppSettings: String
    val homeMirroringKbPrefix: String
    val homeMirroringKbSuffix: String
    val homeStaticHoldLabel: String
    val homeStaticHoldSub: String
    val homeBroadcasting: String
    val homeBroadcastingHint: String
    val homeDisconnected: String
    val homeBeforeYouRide: String
    val homeGuideExpandHint: String
    val homeGuideStep1: String
    val homeGuideStep2: String
    val homeGuideStep3: String
    val homeGuideStep4: String
    val homeGuideStep5: String
    val homeStartPrefix: String
    val homeStopPrefix: String
    val homeCockpitLabel: String
    val homeMirrorScreenLabel: String
    val homeVirtualDisplayLabel: String
    val homeSetupVdInSettings: String
    val homePreviewButton: String
    val homeLiveViewButton: String
    val homeConnectedBadge: String
    val homeConnectedPocketTitle: String
    val homeConnectedPocketSub: String
    val homeConnectedScreenLabel: String
    val homeConnectedModeMenu: String
    val homeConnectedModeSpotify: String
    val homeConnectedModeLiveMap: String
    val homeConnectedControlsHint: String
    val homeDashSelectAppError: String
    val homeDashUnavailableAppError: String
    val homeFuelCardTitle: String
    val homeFuelRemainingPrefix: String
    val homeFuelRemainingSuffix: String
    val homeFuelRiddenPrefix: String
    val homeFuelOfTankPrefix: String
    val homeFuelUncalibratedHint: String
    val homeFuelFullTankBtn: String
    val homeFuelNearbyGasBtn: String
    val homeFuelSearchingGas: String
    val homeFuelNoGasFound: String
    val homeFuelNeedLocation: String
    val homeFuelOpenRouteBtn: String
    val homeFuelStationFallbackName: String
    val homeFuelResetDoneHint: String

    // ---- HomeScreen XMAX Dash Readiness Checklist & Restricted Settings Dialog ----
    val xmaxChecklistTitle: String
    val xmaxNotifTitle: String
    val xmaxNotifGrantedSub: String
    val xmaxNotifMissingSub: String
    val xmaxLiveMapTitle: String
    val xmaxLiveMapReadySub: String
    val xmaxLiveMapRebootSub: String
    val xmaxLiveMapMissingSub: String
    val xmaxBadgeOk: String
    val xmaxActionEnable: String
    val xmaxActionSetup: String
    val xmaxActionRepair: String
    val restrictedDialogTitle: String
    val restrictedDialogBody: String
    val restrictedDialogTipTitle: String
    val restrictedDialogTipBody: String
    val restrictedDialogOpenNotifBtn: String
    val restrictedDialogOpenAppInfoBtn: String
    val restrictedDialogCloseBtn: String

    // ---- XmaxPreviewScreen ----
    val previewBackCd: String
    val previewTitleLive: String
    val previewTitleLocal: String
    val previewSafeZoneToggle: String
    val previewHandlebarTitle: String
    val previewHandlebarHelp: String
    val previewBtnUp: String
    val previewBtnDown: String
    val previewBtnSelect: String
    val previewBtnMenu53: String
    val previewBtnMenu54: String
    val previewHeroSimTitle: String
    val previewSpotifyStateLabel: String
    val previewChipIdle: String
    val previewChipPlaying: String
    val previewChipPaused: String
    val previewTbtLabel: String
    val previewChipNavOff: String
    val previewChipRight350: String
    val previewChipRoundabout: String
    val previewBatterySpeedLabel: String
    val previewChipReal: String
    val previewChipLiveMapReady: String
    val previewSilentSpeedPrefix: String
    val previewSilentSpeedSuffix: String
    val previewWeatherLabel: String
    val previewChipWeatherOff: String
    val previewChipWeatherDry: String
    val previewChipWeatherRain: String
    val previewCopilotLabel: String
    val previewChipAfterSunset: String
    val previewChipSunset45: String
    val previewChipBreak90: String
    val previewFuelLabel: String
    val previewChipFuelLow: String
    val previewChipFuelRoute: String
    val previewChipFuelStation: String

    // ---- DashOnboarding (Wireless Debugging for Live Map) ----
    val dashOnboardCloseCd: String
    val dashOnboardWifiBannerTitle: String
    val dashOnboardWifiBannerBody: String
    val dashOnboardDevStepTitle: String
    val dashOnboardDevStepSub: String
    val dashOnboardDevOpenAboutBtn: String
    val dashOnboardDevAlreadyOnBtn: String
    val dashOnboardDevGuideSamsung: String
    val dashOnboardDevGuideXiaomi: String
    val dashOnboardDevGuideMotorola: String
    val dashOnboardDevGuideGeneric: String
    val dashOnboardQuickTitle: String
    val dashOnboardQuickSub: String
    val dashOnboardQuickOpenBtn: String
    val dashOnboardQuickWaitingTitle: String
    val dashOnboardQuickWaitingBody: String
    val dashOnboardQuickFallbackLink: String
    val dashOnboardQuickAuthFailedHint: String
    val dashOnboardStep0Title: String
    val dashOnboardStep0Sub: String
    val dashOnboardGetStarted: String
    val dashOnboardMaybeLater: String
    val dashOnboardStep1Title: String
    val dashOnboardStep1Sub: String
    val dashOnboardOpenSettings: String
    val dashOnboardBack: String
    val dashOnboardStep2Title: String
    val dashOnboardStep2Sub: String
    val dashOnboardStep2TipTitle: String
    val dashOnboardStep2TipBody: String
    val dashOnboardStep2ShowManualBtn: String
    val dashOnboardStep2HideManualBtn: String
    val dashOnboardPortReadyTitle: String
    val dashOnboardPortWaitingTitle: String
    val dashOnboardNext: String
    val dashOnboardPair: String
    val dashOnboardOpenSettingsAgain: String
    val dashOnboardCodeLabel: String
    val dashOnboardStep3Title: String
    val dashOnboardStep3Sub: String
    val dashOnboardDone: String
    val dashOnboardPairing: String
    val dashOnboardConnected: String
    val dashOnboardPairFailed: String

    // ---- ADB Pairing Notification & Setup Status ----
    val adbNotifChannelName: String
    val adbNotifHeadsUpChannelName: String
    val adbNotifTitle: String
    val adbNotifPromptInitial: String
    val adbNotifWaitingDialog: String
    val adbNotifDialogClosedHint: String
    val adbNotifEnterCodeAction: String
    val adbNotifEnterCodeLabel: String
    val adbNotifOpenAppAction: String
    val adbNotifPortFoundPrefix: String
    val adbNotifPortFoundSuffix: String
    val adbNotifPortHeadsUpTitle: String
    val adbNotifPortHeadsUpBody: String
    val adbNotifPairingOnPortPrefix: String
    val adbNotifConnectedTapReturn: String
    val adbNotifPairFailedRetry: String
    val adbNotifInvalidCode: String
    val adbNotifPortMissing: String
    val adbNotifAllowNotifHint: String
    val adbNotifReconnectWaiting: String
    val adbNotifReconnectFound: String
    val adbNotifReconnectSuccessTitle: String
    val adbNotifReconnectSuccessBody: String
    val adbNotifReconnectFailed: String
    val adbSetupPreparingOffline: String
    val adbSetupReadyOffline: String
    val diagShareSubject: String
    val diagShareChooserTitle: String

    // ---- Foreground Service Notification ----
    val notifChannelName: String
    val notifTitle: String
    val notifConnecting: String
    val notifStreamingPrefix: String
    val notifAutoStoppedTitle: String
    val notifAutoStoppedPrefix: String
    val notifAutoStoppedSuffix: String
    val notifBtPromptChannelName: String
    val notifBtPromptTitle: String
    val notifBtPromptBody: String
    val notifBtPromptAction: String

    // ---- Settings & About / Licenses ----
    val settingsTitle: String
    val settingsAppearanceSection: String
    val settingsThemeSystem: String
    val settingsThemeLight: String
    val settingsThemeDark: String
    val settingsLiveMapSection: String
    val settingsLiveMapOn: String
    val settingsLiveMapOff: String
    val settingsLiveMapSub: String
    val settingsLiveMapRerun: String
    val settingsLiveMapDisable: String
    val settingsLiveMapSetup: String
    val settingsLiveMapFootnote: String
    val settingsShortcutsSection: String
    val settingsShortcutsIntro: String
    val settingsShortcutsNavAppLabel: String
    val settingsShortcutsHomeLabel: String
    val settingsShortcutsWorkLabel: String
    val settingsShortcutsAddressPlaceholder: String
    val settingsShortcutsClearCd: String
    val settingsShortcutsUseCurrentLocCd: String
    val settingsShortcutsSearching: String
    val settingsShortcutsSavedHint: String
    val settingsShortcutsLockedNote: String
    val settingsTouringSection: String
    val settingsAutoStopTitle: String
    val settingsAutoStopSub: String
    val settingsAutoStopOff: String
    val settingsBtPromptTitle: String
    val settingsBtPromptSub: String
    val settingsBtPromptTestBtn: String
    val settingsWeatherTitle: String
    val settingsWeatherSub: String
    val settingsWeatherLocHint: String
    val settingsSunsetTitle: String
    val settingsSunsetSub: String
    val settingsBreakTitle: String
    val settingsBreakSub: String
    val settingsBreakOff: String
    val settingsFuelTitle: String
    val settingsFuelSub: String
    val settingsFuelTankRangeTitle: String
    val settingsFuelTankRangeSub: String
    val settingsDiagSection: String
    val settingsShareLogs: String
    val settingsShareLogsSub: String
    val settingsAboutSection: String
    val settingsVersionPrefix: String
    val settingsBikeSubtitle: String
    val settingsLicensesRow: String
    val settingsLicensesRowSub: String
    val licenseDialogTitle: String
    val licenseDialogIntro: String
    val licenseDialogPolyformTitle: String
    val licenseDialogRequiredNotice: String
    val licenseDialogUrlLabel: String
    val licenseDialogThirdPartyTitle: String
    val licenseDialogThirdPartyBody: String
    val licenseDialogSourceLink: String
    val licenseDialogClose: String
}

object AppStrings {
    fun current(language: AppLanguage = detectSystemLanguage()): Strings = when (language) {
        AppLanguage.PT_BR -> StringsPtBr
        AppLanguage.EN -> StringsEn
    }
}

object StringsEn : Strings {
    override val brandName = "XMAX Ride"
    override val brandBadge = "Yamaha XMAX 300 · Bluetooth"

    override val tftBtLive = "ONLINE"
    override val tftBtWait = "WAITING"
    override val tftSim = "SIM"
    override val tftReady = "READY"
    override val tftLiveBadge = "LIVE"
    override val tftNavBadge = "NAV"
    override val tftPlayBadge = "PLAY"
    override val tftNoApp = "NO APP"
    override val tftMediaAccess = "MEDIA ACCESS"
    override val tftOpenBadge = "▲ OPEN"
    override val tftBackBadge = "▼▼"
    override val tftPaused = "PAUSED"
    override val tftPlaying = "PLAYING"
    override val tftNowPlaying = "NOW PLAYING"
    override val tftSpotifyPaused = "SPOTIFY PAUSED"
    override val tftMapsTbt = "MAPS ROUTE"
    override val tftNavigatingPocket = "Navigating · Pocket"
    override val tftNavigating = "Navigating"
    override val tftNotInstalled = "Not installed"
    override val tftInstallOnPhone = "Install on phone"
    override val tftEnableInApp = "Enable in XMAX Ride"
    override val tftEnableAccessShort = "Enable access"
    override val tftNavigationSubtitle = "Live Map"
    override val tftMusicControlsSubtitle = "1-Click Controls"
    override val tftSpotifyPlayingHint = "Spotify · Playing"
    override val tftLauncherControlsHint = "▲ Open · ▼ Next"
    override val tftSpotifyControlsHint = "▲ Open Controls"
    override val tftLiveMapOpeningTitle = "LIVE MAP"
    override val tftLiveMapOpeningSubtitle = "Opening on dash…"
    override val tftLiveMapReadyHint = "▲ Live Map · ▼ Next"
    override val tftLiveMapOffTitle = "LIVE MAP OFF"
    override val tftLiveMapOffSubtitle = "Set up in XMAX Ride"
    override val tftLiveMapReturnHint = "▲ Resume Map"
    override val tftLiveMapTimeoutTitle = "MAP UNAVAILABLE"
    override val tftLiveMapTimeoutSubtitle = "Try again"
    override val tftLiveMapControlsTitle = "STARTING MAP"
    override val tftLiveMapLoadingWait = "Preparing map view…"
    override val tftLiveMapMediaShortcuts = "Music: ▲ Next · ▼ Play/Pause"
    override val roadBarNextTrack = ">> Next track"
    override val roadBarPlaying = "> Playing"
    override val roadBarPaused = "|| Paused · Down=Play"
    override val roadBarPausedPrefix = "|| Paused · "
    override val roadBarBatteryLowPrefix = "! Phone battery "
    override val roadBarPhoneWarmPrefix = "! Phone warm "
    override val roadBarPhoneHotPrefix = "! HEAT ALERT "
    override val roadBarRainAheadPrefix = "! Rain "
    override val roadBarRainSoonPrefix = "! Rain soon · "
    override val roadBarSunsetInPrefix = "! Sunset in "
    override val roadBarArrivalAfterSunset = "! Arrival after sunset"
    override val roadBarBreakPrefix = "Break recommended · "
    override val roadBarFuelRefuelAheadPrefix = "! Refuel ahead · ~"
    override val roadBarFuelRefuelShortPrefix = "! Refuel (~"
    override val roadBarFuelLeftSuffix = "km left"
    override val roadBarFuelLowPrefix = "! Low range · ~"
    override val roadBarFuelLowShortPrefix = "! Low range ~"
    override val roadBarFuelStationPrefix = " · Gas "
    override val tftShortcutGoingHome = "GOING HOME"
    override val tftShortcutGoingWork = "GOING TO WORK"
    override val tftShortcutHomeNotSetTitle = "HOME NOT SET"
    override val tftShortcutWorkNotSetTitle = "WORK NOT SET"
    override val tftShortcutNotSetSubtitle = "Save address in Settings"
    override val tftShortcutDeviceLockedTitle = "PHONE LOCKED"
    override val tftShortcutDeviceLockedSubtitle = "Unlock to start route"
    override val tftRouteStoppedTitle = "ROUTE STOPPED"
    override val tftRouteStoppedSubtitle = "Back to menu"
    override val roadBarGoingHome = "> Going Home"
    override val roadBarGoingWork = "> Going to Work"
    override val roadBarHomeNotSet = "! Home address not set"
    override val roadBarWorkNotSet = "! Work address not set"
    override val roadBarDeviceLocked = "! Phone locked · Unlock to start route"
    override val roadBarRouteStopped = "Route stopped"
    override val roadBarPeekAhead = "-- Route overview"
    override val roadBarLiveMapOff = "! Enable Live Map in app"
    override val roadBarAppMissingPrefix = "! Install "
    override val tftWeatherClear = "Clear"
    override val tftWeatherCloudy = "Cloudy"
    override val tftWeatherFog = "Fog"
    override val tftWeatherRainShort = "Rain"
    override val tftWeatherStorm = "Storm"

    override val spotifyNextTrack = "Next Track"
    override val spotifyPlay = "Play"
    override val spotifyPause = "Pause"
    override val spotifyPlayPause = "Play / Pause"
    override val spotifyPrevTrack = "Prev Track"
    override val spotifyBackToMenu = "Back to Menu"
    override val spotifyNextTrackUpper = "NEXT TRACK"
    override val spotifyPrevTrackUpper = "PREV TRACK"
    override val spotifyPlayPauseSent = "Play/Pause sent"
    override val spotifyNoActivePlayer = "No active player"
    override val spotifyDeckHint = "▲ Next · ▼ Play · ▼▼ Back"

    override val feedbackActionFailed = "Action failed"
    override val feedbackUnlockToOpen = "Unlock to open"
    override val feedbackOpeningOnPhone = "Opening on phone"
    override val feedbackLauncher = "MENU"
    override val nativeGoHome = "Go Home"
    override val nativeGoOffice = "Go Office"
    override val nativeSkipWaypoint = "Skip Waypoint"
    override val nativeStartRoute = "Start Route"

    override val homeTagline = "Touring Cockpit · XMAX 300"
    override val homeSettingsCd = "Settings"
    override val homeUpdateAvailablePrefix = "Update available — "
    override val homeConnecting = "Connecting to XMAX 300…"
    override val homeConnectingAutoStopPrefix = "Waiting for the bike to turn on · stops automatically after "
    override val homeConnectingAutoStopSuffix = " min if parked."
    override val homeConnectingAutoStopOff = "Waiting for the bike to turn on · auto-stop is off."
    override val homeChannelBusyTitle = "XMAX Bluetooth channel busy?"
    override val homeChannelBusyBody = "Another app (such as Garmin StreetCross) may be connected in the background. Tap Force Stop to free the display now — you can still open and use that app normally anytime."
    override val homeChannelBusyOpenStreetCross = "Open Garmin StreetCross"
    override val homeChannelBusyOpenAppSettings = "Open App Settings"
    override val homeMirroringKbPrefix = "connected • "
    override val homeMirroringKbSuffix = " KB per frame"
    override val homeStaticHoldLabel = "Stable · Zero flicker"
    override val homeStaticHoldSub = "Screen synced — sending only on change"
    override val homeBroadcasting = "Broadcasting"
    override val homeBroadcastingHint = "Open Waze or Google Maps — it's on your dash."
    override val homeDisconnected = "Disconnected"
    override val homeBeforeYouRide = "Quick start for the road"
    override val homeGuideExpandHint = "Tap to view quick steps"
    override val homeGuideStep1 = "Turn on your XMAX 300 and open Navigation on the right dash screen."
    override val homeGuideStep2 = "Check the Readiness card above to confirm Media & Live Map show OK."
    override val homeGuideStep3 = "Tap Start Cockpit below and lock your phone in your pocket."
    override val homeGuideStep4 = "Use ▼ Next, ▲ Open, and ▼▼ (double-click Down) to return to the Menu."
    override val homeGuideStep5 = "Use ▼ Next, ▲ Open, and ▼▼ (double-click Down) to return to the Menu."
    override val homeStartPrefix = "Start "
    override val homeStopPrefix = "Stop "
    override val homeCockpitLabel = "Cockpit"
    override val homeMirrorScreenLabel = "Mirror screen"
    override val homeVirtualDisplayLabel = "Virtual Display"
    override val homeSetupVdInSettings = "Set up Virtual Display in Settings"
    override val homePreviewButton = "Dash Simulator"
    override val homeLiveViewButton = "View Live Dash"
    override val homeConnectedBadge = "CONNECTED TO XMAX 300"
    override val homeConnectedPocketTitle = "Cockpit active on dash"
    override val homeConnectedPocketSub = "You can lock your phone and pocket it — everything runs over Bluetooth."
    override val homeConnectedScreenLabel = "Active on dash"
    override val homeConnectedModeMenu = "Main Menu"
    override val homeConnectedModeSpotify = "Spotify Controls"
    override val homeConnectedModeLiveMap = "Live Map"
    override val homeConnectedControlsHint = "Handlebar: ▼ Next · ▲ Open · ▼▼ Menu"
    override val homeDashSelectAppError = "Select an app to display in Settings before starting Virtual Display."
    override val homeDashUnavailableAppError = "The selected app is unavailable. Choose another app in Settings."
    override val homeFuelCardTitle = "Estimated Fuel Range"
    override val homeFuelRemainingPrefix = "~"
    override val homeFuelRemainingSuffix = " km left"
    override val homeFuelRiddenPrefix = "Ridden "
    override val homeFuelOfTankPrefix = " of "
    override val homeFuelUncalibratedHint = "Tap Full tank when you refuel to track estimated range and get route alerts."
    override val homeFuelFullTankBtn = "Full tank"
    override val homeFuelNearbyGasBtn = "Nearby gas"
    override val homeFuelSearchingGas = "Finding nearest gas station…"
    override val homeFuelNoGasFound = "No gas station found nearby right now."
    override val homeFuelNeedLocation = "Allow location access to find nearby gas stations."
    override val homeFuelOpenRouteBtn = "Open route"
    override val homeFuelStationFallbackName = "Gas station"
    override val homeFuelResetDoneHint = "Tank reset!"

    override val xmaxChecklistTitle = "Pre-Ride Readiness"
    override val xmaxNotifTitle = "Media & Navigation (Spotify & Routes)"
    override val xmaxNotifGrantedSub = "Active — screen-off Spotify & turn-by-turn routes ready"
    override val xmaxNotifMissingSub = "Required for Spotify controls, album art & turn-by-turn routes"
    override val xmaxLiveMapTitle = "Live Map on Dash (Maps / Waze)"
    override val xmaxLiveMapReadySub = "Ready — works offline on the road"
    override val xmaxLiveMapRebootSub = "Phone restarted — reconnect in 10s (no code)"
    override val xmaxLiveMapMissingSub = "One-time setup to show Maps / Waze on your dash"
    override val xmaxBadgeOk = "OK"
    override val xmaxActionEnable = "Enable"
    override val xmaxActionSetup = "Set up"
    override val xmaxActionRepair = "Reconnect"
    override val restrictedDialogTitle = "Enable Notification Access"
    override val restrictedDialogBody = "Allow \"XMAX Ride Media\" in Notification Access so Spotify controls, album art, and turn-by-turn guidance work with your phone screen off."
    override val restrictedDialogTipTitle = "Android 13–16: Toggle grayed out?"
    override val restrictedDialogTipBody = "If \"XMAX Ride Media\" shows \"Restricted setting\": tap \"Open App Info\" below → tap the ⋮ menu (top-right) → \"Allow restricted settings\", then return and open Notification Access."
    override val restrictedDialogOpenNotifBtn = "Open Notification Access"
    override val restrictedDialogOpenAppInfoBtn = "Open App Info (Restricted setting)"
    override val restrictedDialogCloseBtn = "Close"

    override val previewBackCd = "Back"
    override val previewTitleLive = "XMAX Ride Live"
    override val previewTitleLocal = "XMAX Ride Simulator"
    override val previewSafeZoneToggle = "Show Yamaha ▲/▼ & svc=3 native bottom bar"
    override val previewHandlebarTitle = "Handlebar Simulator"
    override val previewHandlebarHelp = "Menu: ▼ Next, ▲ Open. Spotify: ▲ Next, ▼ Play/Pause, ▼▼ Back. Live Map: ▲ Next, ▲▲ Peek Ahead, ▼ Play/Pause, ▼▼ Menu."
    override val previewBtnUp = "▲ Up (51)"
    override val previewBtnDown = "▼ Down (52)"
    override val previewBtnSelect = "Stop (49)"
    override val previewBtnMenu53 = "Home (53)"
    override val previewBtnMenu54 = "Work (54)"
    override val previewHeroSimTitle = "Hero & Telemetry Simulator"
    override val previewSpotifyStateLabel = "Spotify Hero state"
    override val previewChipIdle = "Idle"
    override val previewChipPlaying = "Playing"
    override val previewChipPaused = "Paused"
    override val previewTbtLabel = "Google Maps route directions & bottom bar"
    override val previewChipNavOff = "Nav Off"
    override val previewChipRight350 = "Right 350m"
    override val previewChipRoundabout = "Roundabout"
    override val previewBatterySpeedLabel = "Phone battery, Live Map & silent bike speed"
    override val previewChipReal = "Real"
    override val previewChipLiveMapReady = "Live Map"
    override val previewSilentSpeedPrefix = "Silent bike speed in memory: "
    override val previewSilentSpeedSuffix = " (hidden on right screen — bike left LCD already shows speed)."
    override val previewWeatherLabel = "Rain-ahead alert simulator (15 km)"
    override val previewChipWeatherOff = "No weather"
    override val previewChipWeatherDry = "24°C Clear"
    override val previewChipWeatherRain = "Rain 15km"
    override val previewCopilotLabel = "Touring Co-Pilot (sunset & break)"
    override val previewChipAfterSunset = "ETA dusk"
    override val previewChipSunset45 = "Sunset 45m"
    override val previewChipBreak90 = "Break 1h30"
    override val previewFuelLabel = "Fuel range alerts (bottom bar)"
    override val previewChipFuelLow = "Low ~55km"
    override val previewChipFuelRoute = "Refuel route"
    override val previewChipFuelStation = "With gas 4km"

    override val dashOnboardCloseCd = "Close setup"
    override val dashOnboardWifiBannerTitle = "Connect to Wi-Fi for 30 seconds"
    override val dashOnboardWifiBannerBody = "Android requires Wi-Fi only while turning on Wireless debugging. As soon as it finishes, you can turn off Wi-Fi and ride 100% offline."
    override val dashOnboardDevStepTitle = "Unlock hidden phone menu"
    override val dashOnboardDevStepSub = "One-time Android step so XMAX Ride can project Google Maps and Waze with your screen locked. Return here as soon as you see \"You are now a developer\" — we advance automatically."
    override val dashOnboardDevOpenAboutBtn = "Open About Phone"
    override val dashOnboardDevAlreadyOnBtn = "I already enabled it"
    override val dashOnboardDevGuideSamsung = "Samsung (One UI):\n1. Tap \"Open About Phone\" below.\n2. Tap \"Software information\".\n3. Tap \"Build number\" 7 times and confirm your PIN."
    override val dashOnboardDevGuideXiaomi = "Xiaomi / Redmi / POCO (HyperOS / MIUI):\n1. Tap \"Open About Phone\" below.\n2. Tap \"OS version\" (or \"MIUI version\") 7 times.\n3. Return here right after."
    override val dashOnboardDevGuideMotorola = "Motorola:\n1. Tap \"Open About Phone\" below.\n2. Scroll down and tap \"Build number\" 7 times.\n3. Confirm your PIN and return here."
    override val dashOnboardDevGuideGeneric = "Android:\n1. Tap \"Open About Phone\" below.\n2. Tap \"Build number\" (or Software info → Build number) 7 times.\n3. Confirm your PIN and return here."
    override val dashOnboardQuickTitle = "Reconnect in 10 seconds"
    override val dashOnboardQuickSub = "Your phone is already paired! No 6-digit code needed — just open Settings, switch \"Wireless debugging\" ON, and XMAX Ride reconnects automatically in the background."
    override val dashOnboardQuickOpenBtn = "Open Wireless debugging"
    override val dashOnboardQuickWaitingTitle = "Waiting for Wireless debugging switch…"
    override val dashOnboardQuickWaitingBody = "Flip \"Wireless debugging\" ON in Settings (on Wi-Fi). You will see a confirmation banner at the top as soon as it reconnects."
    override val dashOnboardQuickFallbackLink = "Didn't connect? Pair with 6-digit code"
    override val dashOnboardQuickAuthFailedHint = "Authorization not recognized. Tap below to pair once with a 6-digit code."
    override val dashOnboardStep0Title = "Live Map on your dash"
    override val dashOnboardStep0Sub = "Project Google Maps or Waze directly onto the XMAX 300 dash with your phone locked in your pocket. No bike needed — set up once on Wi-Fi, then ride 100% offline."
    override val dashOnboardGetStarted = "Get started"
    override val dashOnboardMaybeLater = "Maybe later"
    override val dashOnboardStep1Title = "Turn on Wireless debugging"
    override val dashOnboardStep1Sub = "Tap below to jump straight to Wireless debugging. Switch it ON, then tap \"Pair device with pairing code\" — a banner will drop at the top of your screen so you can type the 6 digits right there."
    override val dashOnboardOpenSettings = "Open Wireless debugging"
    override val dashOnboardBack = "Back"
    override val dashOnboardStep2Title = "Type the 6-digit code"
    override val dashOnboardStep2Sub = "Keep the 6-digit code open in Settings and type it in the banner that drops at the top of the screen — no app switching or split screen needed."
    override val dashOnboardStep2TipTitle = "How it works (zero split screen)"
    override val dashOnboardStep2TipBody = "1. In Wireless debugging, tap \"Pair device with pairing code\".\n2. A banner pops down at the top of your screen.\n3. Tap \"Enter code\" on the banner and type the 6 digits you see right below."
    override val dashOnboardStep2ShowManualBtn = "Enter code manually here (Split Screen fallback)"
    override val dashOnboardStep2HideManualBtn = "Hide manual input"
    override val dashOnboardPortReadyTitle = "Code detected — use the top banner!"
    override val dashOnboardPortWaitingTitle = "Waiting for the 6-digit code dialog"
    override val dashOnboardNext = "Next"
    override val dashOnboardPair = "Pair"
    override val dashOnboardOpenSettingsAgain = "Open Wireless debugging again"
    override val dashOnboardCodeLabel = "6-digit code (or port and code)"
    override val dashOnboardStep3Title = "You're all set"
    override val dashOnboardStep3Sub = "Start XMAX Ride Cockpit and select Google Maps or Waze on the handlebar to open the live map — lock your phone anytime and the map stays on the dash. You can turn off Wi-Fi now."
    override val dashOnboardDone = "Done"
    override val dashOnboardPairing = "Connecting…"
    override val dashOnboardConnected = "✅ Connected"
    override val dashOnboardPairFailed = "Could not connect — check the code and try again"

    override val adbNotifChannelName = "XMAX Ride setup status"
    override val adbNotifHeadsUpChannelName = "XMAX Ride pairing alerts"
    override val adbNotifTitle = "XMAX Ride · Live Map setup"
    override val adbNotifPromptInitial = "Open \"Pair device with pairing code\" — a banner will pop up here."
    override val adbNotifWaitingDialog = "Waiting for you to tap \"Pair device with pairing code\"…"
    override val adbNotifDialogClosedHint = "The code window closed, so Android expired the code. Tap \"Open Wireless debugging again\" and reply in the top banner."
    override val adbNotifEnterCodeAction = "Enter code"
    override val adbNotifEnterCodeLabel = "Type the 6-digit code"
    override val adbNotifOpenAppAction = "Return to XMAX Ride"
    override val adbNotifPortFoundPrefix = "Ready (port "
    override val adbNotifPortFoundSuffix = ") — tap \"Enter code\" above."
    override val adbNotifPortHeadsUpTitle = "✅ Code ready! Tap \"Enter code\""
    override val adbNotifPortHeadsUpBody = "Type the 6 digits shown below without leaving Settings."
    override val adbNotifPairingOnPortPrefix = "Connecting (port "
    override val adbNotifConnectedTapReturn = "Live Map ready! You can turn off Wi-Fi and ride."
    override val adbNotifPairFailedRetry = "Code didn't match. Reopen the 6-digit dialog and try again."
    override val adbNotifInvalidCode = "Enter the 6-digit code shown on the screen."
    override val adbNotifPortMissing = "Code window wasn't detected. Reopen it or reply: port code"
    override val adbNotifAllowNotifHint = "Allow notifications so the code banner can appear over Settings."
    override val adbNotifReconnectWaiting = "Turn ON \"Wireless debugging\" — XMAX Ride will reconnect automatically."
    override val adbNotifReconnectFound = "Wireless debugging detected — reconnecting automatically…"
    override val adbNotifReconnectSuccessTitle = "✅ XMAX Ride reconnected!"
    override val adbNotifReconnectSuccessBody = "Ready for offline rides — you can turn off Wi-Fi now."
    override val adbNotifReconnectFailed = "Couldn't auto-reconnect. Tap to pair once with a 6-digit code."
    override val adbSetupPreparingOffline = "Preparing Live Map for offline rides…"
    override val adbSetupReadyOffline = "Ready! Works offline until the phone restarts."
    override val diagShareSubject = "XMAX Ride diagnostic logs"
    override val diagShareChooserTitle = "Share XMAX Ride logs"

    override val notifChannelName = "XMAX Ride"
    override val notifTitle = "XMAX Ride · XMAX 300"
    override val notifConnecting = "Connecting to XMAX 300…"
    override val notifStreamingPrefix = "Cockpit active · "
    override val notifAutoStoppedTitle = "XMAX Ride paused to save battery"
    override val notifAutoStoppedPrefix = "Stopped automatically after "
    override val notifAutoStoppedSuffix = " min without the XMAX 300."
    override val notifBtPromptChannelName = "XMAX 300 connection prompt"
    override val notifBtPromptTitle = "Yamaha XMAX 300 connected"
    override val notifBtPromptBody = "Tap to launch the XMAX Ride Cockpit."
    override val notifBtPromptAction = "Start Cockpit"

    override val settingsTitle = "Settings"
    override val settingsAppearanceSection = "Appearance"
    override val settingsThemeSystem = "System"
    override val settingsThemeLight = "Light"
    override val settingsThemeDark = "Dark"
    override val settingsLiveMapSection = "Live Map (Google Maps & Waze)"
    override val settingsLiveMapOn = "Ready"
    override val settingsLiveMapOff = "Not configured"
    override val settingsLiveMapSub = "Shows Google Maps or Waze on the XMAX 300 dash with your phone locked."
    override val settingsLiveMapRerun = "Re-pair Wireless Debugging (after phone restart)"
    override val settingsLiveMapDisable = "Disable"
    override val settingsLiveMapSetup = "Set up"
    override val settingsLiveMapFootnote = "Wi-Fi is only needed once during pairing. On the road, Live Map runs completely offline until the phone restarts."
    override val settingsShortcutsSection = "Handlebar Shortcuts"
    override val settingsShortcutsIntro = "Hold the handlebar Select button to choose Go Home, Go to Work, or Stop Navigation — routes launch right on your dash without taking your phone out. Inside the live map, double-click ▲▲ to peek ahead (maps recenter automatically)."
    override val settingsShortcutsNavAppLabel = "Preferred navigation app"
    override val settingsShortcutsHomeLabel = "Home address"
    override val settingsShortcutsWorkLabel = "Work address"
    override val settingsShortcutsAddressPlaceholder = "Street, number, city, ZIP, or lat, lon"
    override val settingsShortcutsClearCd = "Clear address"
    override val settingsShortcutsUseCurrentLocCd = "Use current location"
    override val settingsShortcutsSearching = "Searching addresses…"
    override val settingsShortcutsSavedHint = "Saved automatically — ready to use on the bike right away."
    override val settingsShortcutsLockedNote = "For security, Google Maps and Waze require the phone to be unlocked when starting Home or Work routes — once started, you can lock and pocket your phone."
    override val settingsTouringSection = "Touring & Autonomy"
    override val settingsAutoStopTitle = "Auto-stop after parking"
    override val settingsAutoStopSub = "Stops the Cockpit automatically if the XMAX 300 stays off, saving phone battery."
    override val settingsAutoStopOff = "Off"
    override val settingsBtPromptTitle = "1-tap prompt when turning on the bike"
    override val settingsBtPromptSub = "When you turn on the XMAX 300, a quick shortcut appears on your phone so you can start the Cockpit in 1 tap — no hunting for the app before putting on gloves."
    override val settingsBtPromptTestBtn = "Test alert now"
    override val settingsWeatherTitle = "Rain-ahead alerts"
    override val settingsWeatherSub = "Checks the forecast 15 km ahead along your route and flashes a brief alert on the dash bottom bar only when rain is expected."
    override val settingsWeatherLocHint = "Needs location permission to check weather along your route."
    override val settingsSunsetTitle = "Sunset alert"
    override val settingsSunsetSub = "Warns once on the dash bottom bar 45 min before dusk or if your Google Maps arrival passes sunset — works even without cell signal."
    override val settingsBreakTitle = "Break reminder"
    override val settingsBreakSub = "Shows one gentle reminder on the bottom bar after continuous riding. Resets automatically after a 10-min stop."
    override val settingsBreakOff = "Off"
    override val settingsFuelTitle = "Fuel range assistant"
    override val settingsFuelSub = "Estimates remaining range after tapping Full tank and shows a brief alert on the dash bottom bar if range gets low or shorter than your Google Maps route."
    override val settingsFuelTankRangeTitle = "Estimated full-tank range"
    override val settingsFuelTankRangeSub = "Typical Yamaha XMAX 300 touring range is around 330 km per full tank."
    override val settingsDiagSection = "Diagnostics"
    override val settingsShareLogs = "Share diagnostic logs"
    override val settingsShareLogsSub = "Exports technical log bundle (.zip) for troubleshooting"
    override val settingsAboutSection = "About & Licenses"
    override val settingsVersionPrefix = "Version "
    override val settingsBikeSubtitle = "Exclusive touring cockpit for Yamaha XMAX 300"
    override val settingsLicensesRow = "Open-source license & notices"
    override val settingsLicensesRowSub = "PolyForm Noncommercial 1.0.0 · Pillion & third parties"
    override val licenseDialogTitle = "Licenses & Attribution"
    override val licenseDialogIntro = "XMAX Ride is a personal, non-commercial derivative work built on top of the open-source Pillion Bluetooth transport."
    override val licenseDialogPolyformTitle = "PolyForm Noncommercial License 1.0.0"
    override val licenseDialogRequiredNotice = "Required Notice: Copyright 2026 the Pillion authors"
    override val licenseDialogUrlLabel = "View PolyForm 1.0.0 license"
    override val licenseDialogThirdPartyTitle = "Third-Party Components"
    override val licenseDialogThirdPartyBody = "Includes open-source libraries: libadb-android (Apache-2.0), Conscrypt (Apache-2.0), Bouncy Castle bcpkix (MIT), SPAKE2 (LGPL-3.0-only), and sdl_android / bson_java_port (BSD-3-Clause). Weather data by Open-Meteo.com (CC BY 4.0). Address search & nearby gas stations by Photon / OpenStreetMap (ODbL)."
    override val licenseDialogSourceLink = "Upstream Pillion source code"
    override val licenseDialogClose = "Close"
}

object StringsPtBr : Strings {
    override val brandName = "XMAX Ride"
    override val brandBadge = "Yamaha XMAX 300 · Bluetooth"

    override val tftBtLive = "ATIVO"
    override val tftBtWait = "AGUARD."
    override val tftSim = "SIM"
    override val tftReady = "PRONTO"
    override val tftLiveBadge = "AO VIVO"
    override val tftNavBadge = "ROTA"
    override val tftPlayBadge = "PLAY"
    override val tftNoApp = "SEM APP"
    override val tftMediaAccess = "ACESSO MÍDIA"
    override val tftOpenBadge = "▲ ABRIR"
    override val tftBackBadge = "▼▼"
    override val tftPaused = "PAUSADO"
    override val tftPlaying = "TOCANDO"
    override val tftNowPlaying = "TOCANDO AGORA"
    override val tftSpotifyPaused = "SPOTIFY PAUSADO"
    override val tftMapsTbt = "ROTA MAPS"
    override val tftNavigatingPocket = "Navegando · Bolso"
    override val tftNavigating = "Navegando"
    override val tftNotInstalled = "Não instalado"
    override val tftInstallOnPhone = "Instale no celular"
    override val tftEnableInApp = "Ative no XMAX Ride"
    override val tftEnableAccessShort = "Ativar acesso"
    override val tftNavigationSubtitle = "Mapa Real"
    override val tftMusicControlsSubtitle = "Controle 1-Clique"
    override val tftSpotifyPlayingHint = "Spotify · Tocando"
    override val tftLauncherControlsHint = "▲ Abrir · ▼ Próximo"
    override val tftSpotifyControlsHint = "▲ Abrir Controles"
    override val tftLiveMapOpeningTitle = "MAPA REAL"
    override val tftLiveMapOpeningSubtitle = "Abrindo no painel…"
    override val tftLiveMapReadyHint = "▲ Mapa · ▼ Próximo"
    override val tftLiveMapOffTitle = "MAPA REAL OFF"
    override val tftLiveMapOffSubtitle = "Configure no XMAX Ride"
    override val tftLiveMapReturnHint = "▲ Voltar ao Mapa"
    override val tftLiveMapTimeoutTitle = "MAPA INDISPONÍVEL"
    override val tftLiveMapTimeoutSubtitle = "Tente novamente"
    override val tftLiveMapControlsTitle = "ABRINDO MAPA"
    override val tftLiveMapLoadingWait = "Preparando visualização…"
    override val tftLiveMapMediaShortcuts = "Música: ▲ Próx · ▼ Play/Pausa"
    override val roadBarNextTrack = ">> Próxima faixa"
    override val roadBarPlaying = "> Tocando"
    override val roadBarPaused = "|| Pausado · Baixo=Play"
    override val roadBarPausedPrefix = "|| Pausado · "
    override val roadBarBatteryLowPrefix = "! Bateria celular "
    override val roadBarPhoneWarmPrefix = "! Celular quente "
    override val roadBarPhoneHotPrefix = "! ALERTA CALOR "
    override val roadBarRainAheadPrefix = "! Chuva "
    override val roadBarRainSoonPrefix = "! Chuva em breve · "
    override val roadBarSunsetInPrefix = "! Por do sol em "
    override val roadBarArrivalAfterSunset = "! Chegada apos por do sol"
    override val roadBarBreakPrefix = "Pausa recomendada · "
    override val roadBarFuelRefuelAheadPrefix = "! Abastecer antes · ~"
    override val roadBarFuelRefuelShortPrefix = "! Abastecer (~"
    override val roadBarFuelLeftSuffix = "km rest."
    override val roadBarFuelLowPrefix = "! Autonomia baixa · ~"
    override val roadBarFuelLowShortPrefix = "! Autonomia ~"
    override val roadBarFuelStationPrefix = " · Posto "
    override val tftShortcutGoingHome = "INDO PARA CASA"
    override val tftShortcutGoingWork = "INDO AO TRABALHO"
    override val tftShortcutHomeNotSetTitle = "CASA NÃO SALVA"
    override val tftShortcutWorkNotSetTitle = "TRABALHO NÃO SALVO"
    override val tftShortcutNotSetSubtitle = "Salve o endereço em Ajustes"
    override val tftShortcutDeviceLockedTitle = "CELULAR BLOQUEADO"
    override val tftShortcutDeviceLockedSubtitle = "Desbloqueie p/ iniciar rota"
    override val tftRouteStoppedTitle = "ROTA ENCERRADA"
    override val tftRouteStoppedSubtitle = "Voltando ao menu"
    override val roadBarGoingHome = "> Indo para Casa"
    override val roadBarGoingWork = "> Indo ao Trabalho"
    override val roadBarHomeNotSet = "! Casa nao configurada"
    override val roadBarWorkNotSet = "! Trabalho nao configurado"
    override val roadBarDeviceLocked = "! Celular bloqueado · Desbloqueie p/ rota"
    override val roadBarRouteStopped = "Rota encerrada"
    override val roadBarPeekAhead = "-- Espiando rota"
    override val roadBarLiveMapOff = "! Ative Mapa Real no app"
    override val roadBarAppMissingPrefix = "! Instale "
    override val tftWeatherClear = "Limpo"
    override val tftWeatherCloudy = "Nublado"
    override val tftWeatherFog = "Neblina"
    override val tftWeatherRainShort = "Chuva"
    override val tftWeatherStorm = "Tempestade"

    override val spotifyNextTrack = "Próxima Faixa"
    override val spotifyPlay = "Play"
    override val spotifyPause = "Pausar"
    override val spotifyPlayPause = "Play / Pausar"
    override val spotifyPrevTrack = "Faixa Anterior"
    override val spotifyBackToMenu = "Voltar ao Menu"
    override val spotifyNextTrackUpper = "PRÓXIMA FAIXA"
    override val spotifyPrevTrackUpper = "FAIXA ANTERIOR"
    override val spotifyPlayPauseSent = "Play/Pause enviado"
    override val spotifyNoActivePlayer = "Nenhum player ativo"
    override val spotifyDeckHint = "▲ Próx · ▼ Play · ▼▼ Voltar"

    override val feedbackActionFailed = "Falha na ação"
    override val feedbackUnlockToOpen = "Desbloqueie p/ abrir"
    override val feedbackOpeningOnPhone = "Abrindo no celular"
    override val feedbackLauncher = "MENU"
    override val nativeGoHome = "Ir para Casa"
    override val nativeGoOffice = "Ir p/ Trabalho"
    override val nativeSkipWaypoint = "Pular Ponto"
    override val nativeStartRoute = "Iniciar Rota"

    override val homeTagline = "Cockpit de Viagem · XMAX 300"
    override val homeSettingsCd = "Configurações"
    override val homeUpdateAvailablePrefix = "Atualização disponível — "
    override val homeConnecting = "Conectando à XMAX 300…"
    override val homeConnectingAutoStopPrefix = "Aguardando a moto ligar · encerra sozinho em até "
    override val homeConnectingAutoStopSuffix = " min se ficar parada."
    override val homeConnectingAutoStopOff = "Aguardando a moto ligar · desligamento automático desativado."
    override val homeChannelBusyTitle = "Canal Bluetooth da XMAX ocupado?"
    override val homeChannelBusyBody = "Outro app (como o Garmin StreetCross) pode estar conectado em segundo plano. Toque em Forçar parada para liberar o painel agora — você continua podendo abrir e usar esse app normalmente quando quiser."
    override val homeChannelBusyOpenStreetCross = "Abrir Garmin StreetCross"
    override val homeChannelBusyOpenAppSettings = "Abrir Configurações de Apps"
    override val homeMirroringKbPrefix = "conectado • "
    override val homeMirroringKbSuffix = " KB por quadro"
    override val homeStaticHoldLabel = "Estável · Sem piscadas"
    override val homeStaticHoldSub = "Tela sincronizada — enviando apenas mudanças"
    override val homeBroadcasting = "Transmitindo"
    override val homeBroadcastingHint = "Abra o Waze ou Google Maps — já está no painel."
    override val homeDisconnected = "Desconectado"
    override val homeBeforeYouRide = "Guia rápido de viagem"
    override val homeGuideExpandHint = "Toque para ver o passo a passo"
    override val homeGuideStep1 = "Ligue a XMAX 300 e abra o modo Navegação no painel direito da moto."
    override val homeGuideStep2 = "Confira no Checklist acima se Mídia e Mapa Real estão com selo OK."
    override val homeGuideStep3 = "Toque em Iniciar Cockpit abaixo e guarde o celular bloqueado no bolso."
    override val homeGuideStep4 = "Use ▼ Próximo, ▲ Abrir e ▼▼ (2 cliques em Baixo) para voltar ao Menu."
    override val homeGuideStep5 = "Use ▼ Próximo, ▲ Abrir e ▼▼ (2 cliques em Baixo) para voltar ao Menu."
    override val homeStartPrefix = "Iniciar "
    override val homeStopPrefix = "Parar "
    override val homeCockpitLabel = "Cockpit"
    override val homeMirrorScreenLabel = "Espelhar tela"
    override val homeVirtualDisplayLabel = "Virtual Display"
    override val homeSetupVdInSettings = "Configure o Virtual Display em Configurações"
    override val homePreviewButton = "Simulador do Painel"
    override val homeLiveViewButton = "Ver Painel Ao Vivo"
    override val homeConnectedBadge = "CONECTADO À XMAX 300"
    override val homeConnectedPocketTitle = "Cockpit ativo no painel"
    override val homeConnectedPocketSub = "Pode bloquear a tela e guardar o celular no bolso — tudo segue via Bluetooth."
    override val homeConnectedScreenLabel = "Ativo no painel"
    override val homeConnectedModeMenu = "Menu Principal"
    override val homeConnectedModeSpotify = "Controles Spotify"
    override val homeConnectedModeLiveMap = "Mapa Real"
    override val homeConnectedControlsHint = "Punho: ▼ Próximo · ▲ Abrir · ▼▼ Menu"
    override val homeDashSelectAppError = "Escolha um app em Configurações antes de iniciar o Virtual Display."
    override val homeDashUnavailableAppError = "O app selecionado não está disponível. Escolha outro em Configurações."
    override val homeFuelCardTitle = "Autonomia de Combustível"
    override val homeFuelRemainingPrefix = "~"
    override val homeFuelRemainingSuffix = " km restantes"
    override val homeFuelRiddenPrefix = "Rodados "
    override val homeFuelOfTankPrefix = " de "
    override val homeFuelUncalibratedHint = "Toque em Tanque cheio ao abastecer para acompanhar sua autonomia e receber avisos na rota."
    override val homeFuelFullTankBtn = "Tanque cheio"
    override val homeFuelNearbyGasBtn = "Posto próximo"
    override val homeFuelSearchingGas = "Buscando posto próximo…"
    override val homeFuelNoGasFound = "Nenhum posto encontrado por perto agora."
    override val homeFuelNeedLocation = "Permita a localização para encontrar postos próximos."
    override val homeFuelOpenRouteBtn = "Ir no mapa"
    override val homeFuelStationFallbackName = "Posto de combustível"
    override val homeFuelResetDoneHint = "Tanque zerado!"

    override val xmaxChecklistTitle = "Checklist de Viagem"
    override val xmaxNotifTitle = "Mídia e Navegação (Spotify e Rotas)"
    override val xmaxNotifGrantedSub = "Ativo — Spotify, capa do álbum e direções na tela prontos"
    override val xmaxNotifMissingSub = "Necessário para Spotify, capa do álbum e direções na tela"
    override val xmaxLiveMapTitle = "Mapa Real no Painel (Maps / Waze)"
    override val xmaxLiveMapReadySub = "Pronto — funciona sem Wi-Fi na estrada"
    override val xmaxLiveMapRebootSub = "Celular reiniciou — reative em 10s (sem código)"
    override val xmaxLiveMapMissingSub = "Ativação única para exibir Maps / Waze no painel"
    override val xmaxBadgeOk = "OK"
    override val xmaxActionEnable = "Ativar"
    override val xmaxActionSetup = "Configurar"
    override val xmaxActionRepair = "Reativar"
    override val restrictedDialogTitle = "Ativar Acesso a Notificações"
    override val restrictedDialogBody = "Ative \"XMAX Ride Media\" no Acesso a Notificações para que os comandos do Spotify, a capa do álbum e a navegação passo a passo funcionem com a tela apagada."
    override val restrictedDialogTipTitle = "Android 13–16: Botão cinza / bloqueado?"
    override val restrictedDialogTipBody = "Se aparecer \"Configuração restrita\": toque primeiro em \"Abrir Info do App\" abaixo → menu ⋮ (canto superior direito) → \"Permitir configurações restritas\", e depois volte para abrir o Acesso a Notificações."
    override val restrictedDialogOpenNotifBtn = "Abrir Acesso a Notificações"
    override val restrictedDialogOpenAppInfoBtn = "Abrir Info do App (Config. restrita)"
    override val restrictedDialogCloseBtn = "Fechar"

    override val previewBackCd = "Voltar"
    override val previewTitleLive = "XMAX Ride Ao Vivo"
    override val previewTitleLocal = "Simulador XMAX Ride"
    override val previewSafeZoneToggle = "Mostrar setas ▲/▼ e barra nativa svc=3 da Yamaha"
    override val previewHandlebarTitle = "Simulador de Punho"
    override val previewHandlebarHelp = "Menu: ▼ Próximo, ▲ Abrir. Spotify: ▲ Próx., ▼ Play/Pausa, ▼▼ Voltar. Mapa Real: ▲ Próx., ▲▲ Espiar, ▼ Play/Pausa, ▼▼ Menu."
    override val previewBtnUp = "▲ Cima (51)"
    override val previewBtnDown = "▼ Baixo (52)"
    override val previewBtnSelect = "Parar (49)"
    override val previewBtnMenu53 = "Casa (53)"
    override val previewBtnMenu54 = "Trabalho (54)"
    override val previewHeroSimTitle = "Simulador de Hero e Telemetria"
    override val previewSpotifyStateLabel = "Estado do Spotify no Hero"
    override val previewChipIdle = "Inativo"
    override val previewChipPlaying = "Tocando"
    override val previewChipPaused = "Pausado"
    override val previewTbtLabel = "Direções do Google Maps e barra inferior"
    override val previewChipNavOff = "Sem rota"
    override val previewChipRight350 = "Direita 350m"
    override val previewChipRoundabout = "Rotatória"
    override val previewBatterySpeedLabel = "Bateria, Mapa Real e velocidade da moto"
    override val previewChipReal = "Real"
    override val previewChipLiveMapReady = "Mapa Real"
    override val previewSilentSpeedPrefix = "Velocidade da moto em memória: "
    override val previewSilentSpeedSuffix = " (oculta no painel direito — o LCD esquerdo da moto já mostra)."
    override val previewWeatherLabel = "Simulador de alerta de chuva à frente (15 km)"
    override val previewChipWeatherOff = "Sem clima"
    override val previewChipWeatherDry = "24°C Limpo"
    override val previewChipWeatherRain = "Chuva 15km"
    override val previewCopilotLabel = "Copiloto de Viagem (pôr do sol e pausa)"
    override val previewChipAfterSunset = "Chegada noite"
    override val previewChipSunset45 = "Pôr sol 45m"
    override val previewChipBreak90 = "Pausa 1h30"
    override val previewFuelLabel = "Alertas de combustível (barra inferior)"
    override val previewChipFuelLow = "Baixa ~55km"
    override val previewChipFuelRoute = "Rota maior"
    override val previewChipFuelStation = "Com posto 4km"

    override val dashOnboardCloseCd = "Fechar configuração"
    override val dashOnboardWifiBannerTitle = "Conecte-se ao Wi-Fi por 30 segundos"
    override val dashOnboardWifiBannerBody = "O Android exige Wi-Fi apenas para ligar a Depuração sem fio. Assim que concluir, pode desligar o Wi-Fi — na rua funciona 100% offline."
    override val dashOnboardDevStepTitle = "Liberar menu oculto do celular"
    override val dashOnboardDevStepSub = "Passo único do Android para projetar Google Maps e Waze com a tela apagada. Volte para cá assim que aparecer \"Você agora é um desenvolvedor\" — avançamos sozinhos."
    override val dashOnboardDevOpenAboutBtn = "Abrir Sobre o telefone"
    override val dashOnboardDevAlreadyOnBtn = "Já ativei"
    override val dashOnboardDevGuideSamsung = "Samsung (One UI):\n1. Toque em \"Abrir Sobre o telefone\" abaixo.\n2. Toque em \"Informações do software\".\n3. Toque 7× em \"Número de compilação\" e digite seu PIN."
    override val dashOnboardDevGuideXiaomi = "Xiaomi / Redmi / POCO (HyperOS / MIUI):\n1. Toque em \"Abrir Sobre o telefone\" abaixo.\n2. Toque 7× em \"Versão do HyperOS\" (ou \"Versão do MIUI\").\n3. Volte para o XMAX Ride em seguida."
    override val dashOnboardDevGuideMotorola = "Motorola:\n1. Toque em \"Abrir Sobre o telefone\" abaixo.\n2. Role até o fim e toque 7× em \"Número da versão\".\n3. Digite seu PIN e volte para cá."
    override val dashOnboardDevGuideGeneric = "Android:\n1. Toque em \"Abrir Sobre o telefone\" abaixo.\n2. Toque 7× em \"Número da versão\" (ou Info. do software → Número de compilação).\n3. Confirme seu PIN e volte para cá."
    override val dashOnboardQuickTitle = "Reativar em 10 segundos"
    override val dashOnboardQuickSub = "Seu celular já está pareado! Não precisa digitar código de 6 dígitos — basta abrir as Configurações, ligar a chave \"Depuração sem fio\" e o XMAX Ride reconecta sozinho."
    override val dashOnboardQuickOpenBtn = "Abrir Depuração sem fio"
    override val dashOnboardQuickWaitingTitle = "Aguardando ligar Depuração sem fio…"
    override val dashOnboardQuickWaitingBody = "Ligue a chave \"Depuração sem fio\" nas Configurações (no Wi-Fi). Um banner no topo avisará assim que reconectar."
    override val dashOnboardQuickFallbackLink = "Não conectou? Parear com código de 6 dígitos"
    override val dashOnboardQuickAuthFailedHint = "Autorização não reconhecida. Toque abaixo para parear novamente com o código de 6 dígitos."
    override val dashOnboardStep0Title = "Mapa Real no painel"
    override val dashOnboardStep0Sub = "Projete o Google Maps ou Waze direto no painel da XMAX 300 com o celular bloqueado no bolso. Não precisa estar na moto — configure 1 vez no Wi-Fi e rode 100% offline na estrada."
    override val dashOnboardGetStarted = "Começar"
    override val dashOnboardMaybeLater = "Agora não"
    override val dashOnboardStep1Title = "Ligue a Depuração sem fio"
    override val dashOnboardStep1Sub = "Toque abaixo para ir direto à opção. Ligue a chave \"Depuração sem fio\" e toque em \"Parear dispositivo com código\" — um banner vai descer no topo da tela para você digitar os 6 dígitos ali mesmo."
    override val dashOnboardOpenSettings = "Abrir Depuração sem fio"
    override val dashOnboardBack = "Voltar"
    override val dashOnboardStep2Title = "Digite o código de 6 dígitos"
    override val dashOnboardStep2Sub = "Deixe os 6 dígitos abertos nas Configurações e digite direto no banner que aparece no topo da tela — sem trocar de app nem dividir tela."
    override val dashOnboardStep2TipTitle = "Como fazer (sem tela dividida)"
    override val dashOnboardStep2TipBody = "1. Em Depuração sem fio, toque em \"Parear dispositivo com código\".\n2. Um banner vai descer no topo da tela.\n3. Toque em \"Digitar código\" no banner e informe os 6 dígitos que aparecem logo abaixo."
    override val dashOnboardStep2ShowManualBtn = "Digitar código manualmente aqui (plano B / Tela Dividida)"
    override val dashOnboardStep2HideManualBtn = "Ocultar campo manual"
    override val dashOnboardPortReadyTitle = "Código detectado — use o banner no topo!"
    override val dashOnboardPortWaitingTitle = "Aguardando a janela do código de 6 dígitos"
    override val dashOnboardNext = "Avançar"
    override val dashOnboardPair = "Parear"
    override val dashOnboardOpenSettingsAgain = "Abrir Depuração sem fio de novo"
    override val dashOnboardCodeLabel = "Código de 6 dígitos (ou porta e código)"
    override val dashOnboardStep3Title = "Tudo pronto"
    override val dashOnboardStep3Sub = "Inicie o Cockpit no XMAX Ride e escolha Google Maps ou Waze pelo punho para abrir o mapa real — pode bloquear o celular no bolso e desligar o Wi-Fi agora."
    override val dashOnboardDone = "Concluir"
    override val dashOnboardPairing = "Conectando…"
    override val dashOnboardConnected = "✅ Conectado"
    override val dashOnboardPairFailed = "Não foi possível conectar — confira o código e tente de novo"

    override val adbNotifChannelName = "Status de configuração XMAX Ride"
    override val adbNotifHeadsUpChannelName = "Alertas de pareamento XMAX Ride"
    override val adbNotifTitle = "XMAX Ride · Mapa Real"
    override val adbNotifPromptInitial = "Toque em \"Parear dispositivo com código\" — o banner aparecerá aqui."
    override val adbNotifWaitingDialog = "Aguardando você tocar em \"Parear dispositivo com código\"…"
    override val adbNotifDialogClosedHint = "A janela do código foi fechada e o Android expirou o código. Toque em \"Abrir Depuração sem fio de novo\" e responda pelo banner no topo."
    override val adbNotifEnterCodeAction = "Digitar código"
    override val adbNotifEnterCodeLabel = "Digite o código de 6 dígitos"
    override val adbNotifOpenAppAction = "Voltar ao XMAX Ride"
    override val adbNotifPortFoundPrefix = "Pronto (porta "
    override val adbNotifPortFoundSuffix = ") — toque em \"Digitar código\" acima."
    override val adbNotifPortHeadsUpTitle = "✅ Código pronto! Toque em \"Digitar código\""
    override val adbNotifPortHeadsUpBody = "Digite os 6 dígitos que aparecem abaixo sem sair das Configurações."
    override val adbNotifPairingOnPortPrefix = "Conectando (porta "
    override val adbNotifConnectedTapReturn = "Mapa Real pronto! Pode desligar o Wi-Fi e pilotar."
    override val adbNotifPairFailedRetry = "Código não conferiu. Reabra a janela dos 6 dígitos e tente novamente."
    override val adbNotifInvalidCode = "Digite o código de 6 dígitos mostrado na tela."
    override val adbNotifPortMissing = "Janela do código não detectada. Reabra ou responda: porta código"
    override val adbNotifAllowNotifHint = "Permita notificações para o banner do código aparecer sobre as Configurações."
    override val adbNotifReconnectWaiting = "Ligue a chave \"Depuração sem fio\" — o XMAX Ride reconecta sozinho."
    override val adbNotifReconnectFound = "Depuração sem fio detectada — reconectando automaticamente…"
    override val adbNotifReconnectSuccessTitle = "✅ XMAX Ride reconectado!"
    override val adbNotifReconnectSuccessBody = "Pronto para rodar sem Wi-Fi — pode desligar o Wi-Fi agora."
    override val adbNotifReconnectFailed = "Não foi possível reconectar sozinho. Toque para parear com código de 6 dígitos."
    override val adbSetupPreparingOffline = "Preparando Mapa Real para uso offline na estrada…"
    override val adbSetupReadyOffline = "Pronto! Funciona sem Wi-Fi até reiniciar o celular."
    override val diagShareSubject = "Logs de diagnóstico XMAX Ride"
    override val diagShareChooserTitle = "Compartilhar logs do XMAX Ride"

    override val notifChannelName = "XMAX Ride"
    override val notifTitle = "XMAX Ride · XMAX 300"
    override val notifConnecting = "Conectando à XMAX 300…"
    override val notifStreamingPrefix = "Cockpit ativo · "
    override val notifAutoStoppedTitle = "XMAX Ride encerrado para poupar bateria"
    override val notifAutoStoppedPrefix = "Desligado automaticamente após "
    override val notifAutoStoppedSuffix = " min sem a XMAX 300."
    override val notifBtPromptChannelName = "Aviso de conexão da XMAX 300"
    override val notifBtPromptTitle = "Yamaha XMAX 300 conectada"
    override val notifBtPromptBody = "Toque para iniciar o Cockpit XMAX Ride."
    override val notifBtPromptAction = "Iniciar Cockpit"

    override val settingsTitle = "Configurações"
    override val settingsAppearanceSection = "Aparência"
    override val settingsThemeSystem = "Sistema"
    override val settingsThemeLight = "Claro"
    override val settingsThemeDark = "Escuro"
    override val settingsLiveMapSection = "Mapa Real (Google Maps e Waze)"
    override val settingsLiveMapOn = "Pronto"
    override val settingsLiveMapOff = "Não configurado"
    override val settingsLiveMapSub = "Exibe o Google Maps ou Waze no painel da XMAX 300 com o celular bloqueado."
    override val settingsLiveMapRerun = "Refazer pareamento sem fio (após reiniciar o celular)"
    override val settingsLiveMapDisable = "Desativar"
    override val settingsLiveMapSetup = "Configurar"
    override val settingsLiveMapFootnote = "O Wi-Fi só é necessário uma vez no pareamento. Na estrada, o Mapa Real roda 100% offline até o celular reiniciar."
    override val settingsShortcutsSection = "Atalhos do Guidão"
    override val settingsShortcutsIntro = "Segure o botão Select no guidão para escolher Ir para casa, Ir para o trabalho ou Parar navegação — a rota abre direto no painel sem tirar o celular do bolso. Com o mapa aberto, dê 2 cliques rápidos em ▲▲ para espiar à frente (o mapa volta sozinho depois)."
    override val settingsShortcutsNavAppLabel = "App de navegação preferido"
    override val settingsShortcutsHomeLabel = "Endereço de Casa"
    override val settingsShortcutsWorkLabel = "Endereço do Trabalho"
    override val settingsShortcutsAddressPlaceholder = "Rua, número, cidade, CEP ou lat, lon"
    override val settingsShortcutsClearCd = "Limpar endereço"
    override val settingsShortcutsUseCurrentLocCd = "Usar localização atual"
    override val settingsShortcutsSearching = "Buscando endereços…"
    override val settingsShortcutsSavedHint = "Salvo automaticamente — já fica pronto para usar na moto."
    override val settingsShortcutsLockedNote = "Por segurança do Google Maps e Waze, os atalhos Casa e Trabalho exigem o celular desbloqueado ao iniciar a rota — depois você pode trancar e guardar no bolso."
    override val settingsTouringSection = "Viagem e Autonomia"
    override val settingsAutoStopTitle = "Desligar sozinho após estacionar"
    override val settingsAutoStopSub = "Encerra o Cockpit automaticamente se a XMAX 300 ficar desligada, economizando a bateria do celular."
    override val settingsAutoStopOff = "Deslig."
    override val settingsBtPromptTitle = "Aviso 1-toque ao ligar a moto"
    override val settingsBtPromptSub = "Ao girar a chave da XMAX 300, aparece um atalho discreto na tela do celular para iniciar o Cockpit com 1 toque — sem precisar procurar o app antes de vestir as luvas."
    override val settingsBtPromptTestBtn = "Testar aviso agora"
    override val settingsWeatherTitle = "Aviso de chuva no caminho"
    override val settingsWeatherSub = "Verifica a previsão 15 km à frente no seu trajeto e mostra um aviso rápido na barra inferior do painel só quando houver chance de chuva."
    override val settingsWeatherLocHint = "Precisa de permissão de localização para consultar o clima no trajeto."
    override val settingsSunsetTitle = "Alerta de pôr do sol"
    override val settingsSunsetSub = "Avisa 1 vez na barra inferior do painel 45 min antes de anoitecer ou quando a chegada no Google Maps passar do pôr do sol — funciona mesmo sem sinal."
    override val settingsBreakTitle = "Lembrete de pausa"
    override val settingsBreakSub = "Mostra 1 aviso discreto na barra inferior após pilotar sem parar. Zera sozinho após uma parada de 10 min."
    override val settingsBreakOff = "Deslig."
    override val settingsFuelTitle = "Assistente de combustível"
    override val settingsFuelSub = "Estima a autonomia restante após tocar em Tanque cheio e mostra um aviso rápido na barra inferior do painel se o alcance ficar baixo ou menor que a rota no Google Maps."
    override val settingsFuelTankRangeTitle = "Autonomia estimada do tanque"
    override val settingsFuelTankRangeSub = "Na Yamaha XMAX 300, um tanque cheio rende em média cerca de 330 km."
    override val settingsDiagSection = "Diagnóstico"
    override val settingsShareLogs = "Exportar logs de diagnóstico"
    override val settingsShareLogsSub = "Exporta o registro técnico (.zip) para suporte e diagnóstico"
    override val settingsAboutSection = "Sobre e Licenças"
    override val settingsVersionPrefix = "Versão "
    override val settingsBikeSubtitle = "Cockpit exclusivo de viagem para Yamaha XMAX 300"
    override val settingsLicensesRow = "Licença open-source e avisos"
    override val settingsLicensesRowSub = "PolyForm Noncommercial 1.0.0 · Pillion e terceiros"
    override val licenseDialogTitle = "Licenças e Atribuição"
    override val licenseDialogIntro = "O XMAX Ride é um trabalho derivado pessoal e não comercial construído sobre a camada Bluetooth open-source do projeto Pillion."
    override val licenseDialogPolyformTitle = "PolyForm Noncommercial License 1.0.0"
    override val licenseDialogRequiredNotice = "Required Notice: Copyright 2026 the Pillion authors"
    override val licenseDialogUrlLabel = "Ver licença PolyForm 1.0.0 completa"
    override val licenseDialogThirdPartyTitle = "Componentes de Terceiros"
    override val licenseDialogThirdPartyBody = "Inclui bibliotecas open-source: libadb-android (Apache-2.0), Conscrypt (Apache-2.0), Bouncy Castle bcpkix (MIT), SPAKE2 (LGPL-3.0-only) e sdl_android / bson_java_port (BSD-3-Clause). Dados meteorológicos por Open-Meteo.com (CC BY 4.0). Busca de endereços e postos próximos por Photon / OpenStreetMap (ODbL)."
    override val licenseDialogSourceLink = "Código-fonte upstream (Pillion)"
    override val licenseDialogClose = "Fechar"
}
