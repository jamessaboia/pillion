package app.pillion.android

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import app.pillion.core.Logger
import app.pillion.core.xmax.XmaxActionExecutor
import app.pillion.core.xmax.XmaxActionOutcome
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.XmaxSpotifyAction

/**
 * Android implementation of [XmaxActionExecutor]:
 * - **Spotify:** executes screen-off-safe Play/Pause directly via [XmaxMediaSessionBridge].
 * - **Google Maps / Waze:** opens the app on the phone when unlocked; when locked/screen-off
 *   (where Android 16 blocks background activity launches), returns a clear amber Hero warning
 *   without disturbing the active Bluetooth stream.
 */
class AndroidXmaxActionExecutor(
    context: Context,
    private val mediaBridge: XmaxMediaSessionBridge,
) : XmaxActionExecutor {

    private val appContext = context.applicationContext

    override fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome {
        return when (item.id) {
            XmaxAppId.SPOTIFY -> mediaBridge.togglePlayPause()
            XmaxAppId.GOOGLE_MAPS,
            XmaxAppId.WAZE -> launchAppIfUnlocked(item)
        }
    }

    override fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome {
        return when (action) {
            XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> mediaBridge.togglePlayPause()
            XmaxSpotifyAction.NEXT -> mediaBridge.skipToNext()
            XmaxSpotifyAction.PREVIOUS -> mediaBridge.skipToPrevious()
            XmaxSpotifyAction.BACK -> XmaxActionOutcome.Success("LAUNCHER", "")
        }
    }

    private fun launchAppIfUnlocked(item: XmaxMenuItem): XmaxActionOutcome {
        if (isPhoneLockedOrAsleep()) {
            Logger.d("xmax-dash: launch deferred (phone locked) pkg=${item.packageName}")
            return XmaxActionOutcome.Warning(
                title = item.label.uppercase(),
                subtitle = "Unlock to open",
            )
        }

        val launchIntent = runCatching {
            appContext.packageManager.getLaunchIntentForPackage(item.packageName)
        }.getOrNull()

        if (launchIntent == null) {
            Logger.d("xmax-dash: no launch intent pkg=${item.packageName}")
            return XmaxActionOutcome.Warning(
                title = "NO APP",
                subtitle = item.label,
            )
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            appContext.startActivity(launchIntent)
            Logger.d("xmax-dash: launched pkg=${item.packageName}")
            XmaxActionOutcome.Success(
                title = item.label.uppercase(),
                subtitle = "Opening on phone",
            )
        }.getOrElse { err ->
            Logger.e("xmax-dash: failed to launch pkg=${item.packageName}", err)
            XmaxActionOutcome.Warning(
                title = item.label.uppercase(),
                subtitle = "Unlock to open",
            )
        }
    }

    private fun isPhoneLockedOrAsleep(): Boolean {
        val km = appContext.getSystemService(KeyguardManager::class.java)
        val pm = appContext.getSystemService(PowerManager::class.java)
        val locked = km?.isKeyguardLocked == true || km?.isDeviceLocked == true
        val asleep = pm?.isInteractive == false
        return locked || asleep
    }
}
