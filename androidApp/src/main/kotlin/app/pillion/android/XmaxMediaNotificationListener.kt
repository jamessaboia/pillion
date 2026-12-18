package app.pillion.android

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.pillion.core.Logger
import app.pillion.core.xmax.PKG_GOOGLE_MAPS
import app.pillion.core.xmax.PKG_WAZE
import app.pillion.core.xmax.RawNavNotification
import app.pillion.core.xmax.XmaxNavGuidance
import app.pillion.core.xmax.XmaxNavParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local [NotificationListenerService] powering two screen-off XMAX Dash capabilities under a single
 * Android Notification Access grant:
 * 1. Allows [XmaxMediaSessionBridge] to bind [android.media.session.MediaSessionManager] for live
 *    Spotify metadata and Play/Pause/Next/Previous control.
 * 2. Listens to ongoing Google Maps (`com.google.android.apps.maps`) navigation notifications and
 *    publishes parsed Turn-by-Turn guidance via [activeNavigation] for the TFT Hero Card & `svc=3` bar.
 */
class XmaxMediaNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        val current = runCatching { activeNotifications.orEmpty().toList() }.getOrDefault(emptyList())
        synchronized(navLock) {
            navEntries.clear()
            for (sbn in current) {
                if (sbn.packageName in NAV_PACKAGES) {
                    val parsed = parseNavNotification(sbn)
                    if (parsed != null) navEntries[sbn.key] = parsed
                }
            }
            publishLatestLocked()
        }
    }

    override fun onListenerDisconnected() {
        synchronized(navLock) {
            navEntries.clear()
            publishLatestLocked()
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName !in NAV_PACKAGES) return
        val parsed = parseNavNotification(sbn)
        synchronized(navLock) {
            if (parsed != null) {
                navEntries[sbn.key] = parsed
            } else {
                navEntries.remove(sbn.key)
            }
            publishLatestLocked()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName !in NAV_PACKAGES) return
        synchronized(navLock) {
            if (navEntries.remove(sbn.key) != null) {
                publishLatestLocked()
            }
        }
    }

    private fun parseNavNotification(sbn: StatusBarNotification): XmaxNavGuidance? {
        val notification = sbn.notification ?: return null
        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val infoText = extras?.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()
        val isOngoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val category = notification.category

        val initialRaw = RawNavNotification(
            title = title,
            text = text,
            subText = subText,
            bigText = bigText,
            infoText = infoText,
            isOngoing = isOngoing,
            category = category,
        )
        var parsed = XmaxNavParser.parse(initialRaw)

        var remoteTexts: List<String> = emptyList()
        if (parsed == null && (isOngoing || category == Notification.CATEGORY_NAVIGATION)) {
            remoteTexts = extractRemoteViewsTexts(notification)
            if (remoteTexts.isNotEmpty()) {
                parsed = XmaxNavParser.parse(initialRaw.copy(remoteTexts = remoteTexts))
            }
        }

        val diagSig = "cat=${category ?: "-"} ongoing=$isOngoing " +
            "title=${abbreviate(title)} text=${abbreviate(text)} sub=${abbreviate(subText)} " +
            "remote=${remoteTexts.size} parsed=${parsed != null}"
        if (diagSig != lastNavDiagSig) {
            lastNavDiagSig = diagSig
            Logger.d("xmax-dash: nav-notif $diagSig")
        }
        return parsed
    }

    @Suppress("DEPRECATION")
    private fun extractRemoteViewsTexts(notification: Notification): List<String> {
        val views = notification.bigContentView ?: notification.contentView ?: return emptyList()
        return runCatching {
            val pkgCtx = createPackageContext(PKG_GOOGLE_MAPS, Context.CONTEXT_IGNORE_SECURITY)
            val container = FrameLayout(pkgCtx)
            val inflated = views.apply(pkgCtx, container)
            val collected = mutableListOf<String>()
            collectTexts(inflated, collected)
            collected.distinct()
        }.getOrDefault(emptyList())
    }

    private fun collectTexts(view: View, out: MutableList<String>) {
        if (view is TextView) {
            val t = view.text?.toString()?.trim().orEmpty()
            if (t.isNotBlank()) out.add(t)
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTexts(view.getChildAt(i), out)
            }
        }
    }

    private fun abbreviate(raw: String?): String {
        val cleaned = raw.orEmpty().replace('\n', ' ').trim()
        return if (cleaned.length <= 42) cleaned else cleaned.take(41) + "…"
    }

    companion object {
        private val NAV_PACKAGES = setOf(PKG_GOOGLE_MAPS, PKG_WAZE)
        private val navLock = Any()
        private val navEntries = LinkedHashMap<String, XmaxNavGuidance>()
        @Volatile private var lastNavDiagSig: String? = null

        private val _activeNavigation = MutableStateFlow<XmaxNavGuidance?>(null)
        /** Live Google Maps Turn-by-Turn state observed by CaptureService & MainActivity preview. */
        val activeNavigation: StateFlow<XmaxNavGuidance?> = _activeNavigation.asStateFlow()

        private fun publishLatestLocked() {
            val latest = navEntries.values.lastOrNull()
            if (_activeNavigation.value != latest) {
                _activeNavigation.value = latest
                if (latest == null) {
                    Logger.d("xmax-dash: nav cleared")
                } else {
                    Logger.d(
                        "xmax-dash: nav active dist=${latest.distance} icon=${latest.maneuver.name} " +
                            "road=${latest.roadName} eta=${latest.eta}",
                    )
                }
            }
        }
    }
}
