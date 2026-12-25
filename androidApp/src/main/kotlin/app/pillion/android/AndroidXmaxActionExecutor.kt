package app.pillion.android

import android.app.KeyguardManager
import android.content.Context
import app.pillion.core.Logger
import app.pillion.core.SettingsStore
import app.pillion.core.i18n.AppStrings
import app.pillion.core.xmax.PKG_GOOGLE_MAPS
import app.pillion.core.xmax.PKG_WAZE
import app.pillion.core.xmax.XmaxActionExecutor
import app.pillion.core.xmax.XmaxActionOutcome
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxDeckMode
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.XmaxShortcutDestination
import app.pillion.core.xmax.XmaxShortcutNavApp
import app.pillion.core.xmax.XmaxShortcutNavUri
import app.pillion.core.xmax.XmaxShortcutOutcome
import app.pillion.core.xmax.XmaxSpotifyAction
import app.pillion.core.xmax.XmaxStopRouteOutcome
import app.pillion.core.xmax.defaultStopRouteOutcome
import app.pillion.core.xmax.defaultZoomOutLiveMapOutcome

/**
 * Android implementation of [XmaxActionExecutor]:
 * - **Spotify:** executes screen-off-safe Play/Pause and Next/Prev directly via [XmaxMediaSessionBridge].
 * - **Google Maps / Waze:** promotes the real app onto the `DashServer` `VirtualDisplay` via
 *   [onPromoteLiveMap] when wired in a live session (working both unlocked and locked in pocket),
 *   or returns a clean localized warning when Live Map is unavailable.
 * - **Select Shortcuts (`svc=53`/`54`/`49`) & `▲▲` Peek Ahead:** launches Home/Work deep links
 *   directly onto the `VirtualDisplay`, stops active routes cleanly, and triggers temporary zoom out.
 */
class AndroidXmaxActionExecutor(
    context: Context,
    private val mediaBridge: XmaxMediaSessionBridge,
    private val settingsStore: SettingsStore? = null,
    private val onPromoteLiveMap: ((component: String) -> Boolean)? = null,
    private val onNavigateLiveMap: ((component: String, uri: String) -> Boolean)? = null,
    private val onStopActiveRoute: ((targetPackage: String?) -> Boolean)? = null,
    private val onZoomOutLiveMap: (() -> Boolean)? = null,
    private val isDeviceLocked: () -> Boolean = { defaultIsDeviceLocked(context) },
) : XmaxActionExecutor {

    private val appContext = context.applicationContext

    override fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome {
        return when (item.id) {
            XmaxAppId.SPOTIFY -> mediaBridge.togglePlayPause()
            XmaxAppId.GOOGLE_MAPS,
            XmaxAppId.WAZE -> promoteLiveMap(item)
        }
    }

    override fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome {
        val strings = AppStrings.current()
        return when (action) {
            XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> mediaBridge.togglePlayPause()
            XmaxSpotifyAction.NEXT -> mediaBridge.skipToNext()
            XmaxSpotifyAction.PREVIOUS -> mediaBridge.skipToPrevious()
            XmaxSpotifyAction.BACK -> XmaxActionOutcome.Success(strings.feedbackLauncher, "")
        }
    }

    override fun navigateToShortcut(
        destination: XmaxShortcutDestination,
        state: XmaxDashState,
    ): XmaxShortcutOutcome {
        val strings = AppStrings.current()
        val rawAddress = when (destination) {
            XmaxShortcutDestination.HOME -> settingsStore?.homeAddress().orEmpty()
            XmaxShortcutDestination.WORK -> settingsStore?.workAddress().orEmpty()
        }
        val rawCoords = when (destination) {
            XmaxShortcutDestination.HOME -> settingsStore?.homeCoordinates().orEmpty()
            XmaxShortcutDestination.WORK -> settingsStore?.workCoordinates().orEmpty()
        }
        val preferredApp = settingsStore?.shortcutNavApp() ?: XmaxShortcutNavApp.GOOGLE_MAPS
        val uri = XmaxShortcutNavUri.buildUri(rawAddress, rawCoords, preferredApp)
        val kindTag = if (XmaxShortcutNavUri.parseCoordinates(rawCoords) != null ||
            XmaxShortcutNavUri.parseCoordinates(rawAddress) != null
        ) {
            "coords"
        } else {
            "text"
        }
        if (uri == null) {
            Logger.d("xmax-dash: shortcut ${destination.name} address not configured")
            return when (destination) {
                XmaxShortcutDestination.HOME -> XmaxShortcutOutcome.Warning(
                    title = strings.tftShortcutHomeNotSetTitle,
                    subtitle = strings.tftShortcutNotSetSubtitle,
                    roadBarFlash = strings.roadBarHomeNotSet,
                )
                XmaxShortcutDestination.WORK -> XmaxShortcutOutcome.Warning(
                    title = strings.tftShortcutWorkNotSetTitle,
                    subtitle = strings.tftShortcutNotSetSubtitle,
                    roadBarFlash = strings.roadBarWorkNotSet,
                )
            }
        }

        val component = runCatching {
            appContext.packageManager.getLaunchIntentForPackage(preferredApp.packageName)?.component?.flattenToString()
        }.getOrNull()
        if (component.isNullOrBlank()) {
            Logger.d("xmax-dash: shortcut ${destination.name} app not installed pkg=${preferredApp.packageName}")
            return XmaxShortcutOutcome.Warning(
                title = strings.tftNoApp,
                subtitle = preferredApp.displayName,
                roadBarFlash = "${strings.roadBarAppMissingPrefix}${preferredApp.displayName}",
            )
        }

        val goingTitle = when (destination) {
            XmaxShortcutDestination.HOME -> strings.tftShortcutGoingHome
            XmaxShortcutDestination.WORK -> strings.tftShortcutGoingWork
        }
        val goingRoadBar = when (destination) {
            XmaxShortcutDestination.HOME -> strings.roadBarGoingHome
            XmaxShortcutDestination.WORK -> strings.roadBarGoingWork
        }

        val launcher = onNavigateLiveMap
            ?: return XmaxShortcutOutcome.Started(
                appId = preferredApp.appId,
                title = goingTitle,
                subtitle = preferredApp.displayName,
                roadBarFlash = goingRoadBar,
            )

        // Both Google Maps and Waze intentionally decline external turn-by-turn deep links while
        // the device is securely locked (KeyguardManager.isDeviceLocked == true). Surface a clear
        // warning on the TFT instead of landing silently on an idle map.
        if (isDeviceLocked()) {
            Logger.d("xmax-dash: shortcut ${destination.name} blocked while deviceLocked=true")
            return XmaxShortcutOutcome.Warning(
                title = strings.tftShortcutDeviceLockedTitle,
                subtitle = strings.tftShortcutDeviceLockedSubtitle,
                roadBarFlash = strings.roadBarDeviceLocked,
            )
        }

        val ok = runCatching { launcher(component, uri) }.getOrElse { err ->
            Logger.e("xmax-dash: shortcut navigate failed for $component", err)
            false
        }
        return if (ok) {
            Logger.d("xmax-dash: shortcut ${destination.name} launched via $component kind=$kindTag")
            XmaxShortcutOutcome.Started(
                appId = preferredApp.appId,
                title = goingTitle,
                subtitle = preferredApp.displayName,
                roadBarFlash = goingRoadBar,
            )
        } else {
            XmaxShortcutOutcome.Warning(
                title = strings.tftLiveMapOffTitle,
                subtitle = strings.tftLiveMapOffSubtitle,
                roadBarFlash = strings.roadBarLiveMapOff,
            )
        }
    }

    override fun stopActiveRoute(state: XmaxDashState): XmaxStopRouteOutcome {
        val strings = AppStrings.current()
        val stopper = onStopActiveRoute ?: return defaultStopRouteOutcome(state, strings)
        val targetPkg = when (state.activeLiveMapApp) {
            XmaxAppId.GOOGLE_MAPS -> PKG_GOOGLE_MAPS
            XmaxAppId.WAZE -> PKG_WAZE
            else -> XmaxMediaNotificationListener.activeNavAppPackage.value
                ?: if (state.navGuidance != null) PKG_GOOGLE_MAPS else null
        }
        val stopped = runCatching { stopper(targetPkg) }.getOrElse { err ->
            Logger.e("xmax-dash: stopActiveRoute failed pkg=$targetPkg", err)
            false
        }
        val hadActiveSession = stopped ||
            state.deckMode == XmaxDeckMode.LIVE_MAP ||
            state.activeLiveMapApp != null ||
            state.navGuidance != null
        return if (hadActiveSession) {
            XmaxStopRouteOutcome.Stopped(
                title = strings.tftRouteStoppedTitle,
                subtitle = strings.tftRouteStoppedSubtitle,
                roadBarFlash = strings.roadBarRouteStopped,
            )
        } else {
            XmaxStopRouteOutcome.NoActiveRoute
        }
    }

    override fun zoomOutLiveMap(state: XmaxDashState): XmaxActionOutcome {
        val strings = AppStrings.current()
        val zoomer = onZoomOutLiveMap ?: return defaultZoomOutLiveMapOutcome(strings)
        val ok = runCatching { zoomer() }.getOrElse { err ->
            Logger.e("xmax-dash: zoomOutLiveMap failed", err)
            false
        }
        return if (ok) {
            XmaxActionOutcome.Success(strings.roadBarPeekAhead, "")
        } else {
            XmaxActionOutcome.Warning(strings.tftLiveMapOffTitle, strings.tftLiveMapOffSubtitle)
        }
    }

    private fun promoteLiveMap(item: XmaxMenuItem): XmaxActionOutcome {
        val strings = AppStrings.current()
        val promoter = onPromoteLiveMap
            ?: return XmaxActionOutcome.Success(
                title = item.label.uppercase(),
                subtitle = strings.tftLiveMapOpeningSubtitle,
            )

        val component = runCatching {
            appContext.packageManager.getLaunchIntentForPackage(item.packageName)?.component?.flattenToString()
        }.getOrNull()

        if (component.isNullOrBlank()) {
            Logger.d("xmax-dash: no launch component pkg=${item.packageName}")
            return XmaxActionOutcome.Warning(
                title = strings.tftNoApp,
                subtitle = item.label,
            )
        }

        val ok = runCatching { promoter(component) }.getOrElse { err ->
            Logger.e("xmax-dash: live map promote failed for $component", err)
            false
        }
        return if (ok) {
            Logger.d("xmax-dash: live map promoted component=$component")
            XmaxActionOutcome.Success(
                title = item.label.uppercase(),
                subtitle = strings.tftLiveMapOpeningSubtitle,
            )
        } else {
            XmaxActionOutcome.Warning(
                title = strings.tftLiveMapOffTitle,
                subtitle = strings.tftLiveMapOffSubtitle,
            )
        }
    }

    private companion object {
        fun defaultIsDeviceLocked(context: Context): Boolean = runCatching {
            val km = context.applicationContext.getSystemService(KeyguardManager::class.java)
            km?.isDeviceLocked == true
        }.getOrDefault(false)
    }
}
