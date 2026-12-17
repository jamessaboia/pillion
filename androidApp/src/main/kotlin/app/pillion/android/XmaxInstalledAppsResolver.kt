package app.pillion.android

import android.content.Context
import app.pillion.core.xmax.PKG_GOOGLE_MAPS
import app.pillion.core.xmax.PKG_SPOTIFY
import app.pillion.core.xmax.PKG_WAZE
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.defaultXmaxMenuItems

/**
 * Resolves which curated XMAX Dash launcher apps (Google Maps, Waze, Spotify) are installed
 * on the Android device. Uses PackageManager queries already declared in AndroidManifest.xml.
 */
object XmaxInstalledAppsResolver {
    private val targetPackages = listOf(PKG_GOOGLE_MAPS, PKG_WAZE, PKG_SPOTIFY)

    fun resolveItems(context: Context): List<XmaxMenuItem> {
        val pm = context.applicationContext.packageManager
        val installed = targetPackages.filterTo(mutableSetOf()) { pkg ->
            runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
        }
        return defaultXmaxMenuItems(installed)
    }
}
