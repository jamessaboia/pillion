package app.pillion.android

import android.content.Context
import app.pillion.core.Logger
import app.pillion.core.i18n.AppStrings
import app.pillion.core.xmax.XmaxActionExecutor
import app.pillion.core.xmax.XmaxActionOutcome
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.XmaxSpotifyAction

/**
 * Android implementation of [XmaxActionExecutor]:
 * - **Spotify:** executes screen-off-safe Play/Pause and Next/Prev directly via [XmaxMediaSessionBridge].
 * - **Google Maps / Waze:** promotes the real app onto the `DashServer` `VirtualDisplay` via
 *   [onPromoteLiveMap] when wired in a live session (working both unlocked and locked in pocket),
 *   or returns a clean localized warning when Live Map is unavailable.
 */
class AndroidXmaxActionExecutor(
    context: Context,
    private val mediaBridge: XmaxMediaSessionBridge,
    private val onPromoteLiveMap: ((component: String) -> Boolean)? = null,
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
}
