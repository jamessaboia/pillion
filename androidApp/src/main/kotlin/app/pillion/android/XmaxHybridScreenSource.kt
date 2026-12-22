package app.pillion.android

import android.os.SystemClock
import app.pillion.core.Logger
import app.pillion.core.ScreenSource
import app.pillion.core.xmax.XmaxDashController
import app.pillion.core.xmax.XmaxDeckMode

/**
 * Hybrid [ScreenSource] for `CastMode.XMAX_DASH` combining:
 * - [dashUi] (`XmaxDashScreenSource`): always-available in-process Coolwalk cockpit (Menu,
 *   Spotify direct controls deck, Maps TBT Hero, and Live Map transition card).
 * - [liveMap] (`DashStreamScreenSource`): optional real Google Maps / Waze UI streamed from
 *   `DashServer` over loopback TCP (`127.0.0.1:28115`) framed inside XMAX `DashMargins(50, 46)`.
 *
 * The active view is driven directly by `controller.state.value.deckMode`:
 * - `LAUNCHER` / `SPOTIFY_DECK`: returns `dashUi.latestFrame()` immediately without demoting
 *   or waking a locked phone.
 * - `LIVE_MAP`: returns `liveMap.latestFrame()` once a fresh size-validated frame has arrived
 *   after promotion. If the promoted map app is force-closed or vanishes on the phone (producing
 *   a solid-black `≤ 1.8 KB` frame for `≥ 1.5 s` after initial startup grace), automatically
 *   returns to `LAUNCHER` just like Apple CarPlay / Android Auto instead of sitting on a black TFT.
 */
class XmaxHybridScreenSource(
    private val controller: XmaxDashController,
    private val dashUi: XmaxDashScreenSource,
    private val liveMap: DashStreamScreenSource?,
) : ScreenSource {

    private val lock = Any()
    private var promotedComponent: String? = null
    private var promoteStartSeq: Long = 0L
    private var promotedAtMs: Long = 0L
    private var hasDeliveredFreshFrame: Boolean = false
    private var emptyBlackSinceMs: Long? = null

    override fun start() {
        dashUi.start()
        liveMap?.setOnAppDetachedListener(::onLiveMapAppDetached)
        liveMap?.start()
    }

    private fun onLiveMapAppDetached() {
        val shouldNotify = synchronized(lock) {
            promotedComponent = null
            promotedAtMs = 0L
            hasDeliveredFreshFrame = false
            emptyBlackSinceMs = null
            controller.state.value.deckMode == XmaxDeckMode.LIVE_MAP ||
                controller.state.value.activeLiveMapApp != null
        }
        if (shouldNotify) {
            Logger.d("xmax-dash: helper reported APP_DETACHED -> returning to LAUNCHER")
            controller.onLiveMapClosed()
        }
    }

    override fun resizeOutput(width: Int, height: Int) {
        dashUi.resizeOutput(width, height)
        liveMap?.resizeOutput(width, height)
    }

    /**
     * Always re-sends `PROMOTE` to `DashServer` so that if the user opened Google Maps / Waze on
     * display 0 (which pulls the singleTask activity off the virtual display and leaves a 1 KB
     * black frame), it is reliably moved back onto the virtual display and gated on a fresh frame.
     */
    fun promoteLiveMap(component: String, keepPanel: Boolean): Boolean {
        val stream = liveMap ?: return false
        synchronized(lock) {
            promotedComponent = component
            promoteStartSeq = stream.receivedFrameSequence()
            promotedAtMs = SystemClock.elapsedRealtime()
            hasDeliveredFreshFrame = false
            emptyBlackSinceMs = null
            stream.promote(component, keepPanel = keepPanel)
            return true
        }
    }

    /**
     * Launches a navigation deep link ([uri]) directly onto `DashServer`'s `VirtualDisplay`
     * (used by hands-free long-press Select Home/Work shortcuts) and gates display on a fresh frame.
     */
    fun navigateLiveMap(component: String, uri: String, keepPanel: Boolean): Boolean {
        val stream = liveMap ?: return false
        synchronized(lock) {
            promotedComponent = component
            promoteStartSeq = stream.receivedFrameSequence()
            promotedAtMs = SystemClock.elapsedRealtime()
            hasDeliveredFreshFrame = false
            emptyBlackSinceMs = null
            stream.navigate(component, uri, keepPanel = keepPanel)
            return true
        }
    }

    /** Stops an active navigation app (`com.google.android.apps.maps` or `com.waze`) via `DashServer`. */
    fun stopLiveMapNavigation(packageName: String): Boolean {
        val stream = liveMap ?: return false
        synchronized(lock) {
            if (promotedComponent?.substringBefore('/') == packageName) {
                promotedComponent = null
                promotedAtMs = 0L
                hasDeliveredFreshFrame = false
                emptyBlackSinceMs = null
            }
            stream.stopNavigation(packageName)
            return true
        }
    }

    /** Sends a one-shot 2-finger pinch Zoom Out ("peek ahead") to the active VirtualDisplay. */
    fun zoomOutLiveMap(): Boolean {
        val stream = liveMap ?: return false
        synchronized(lock) {
            if (promotedComponent == null) return false
            stream.zoomOut()
            return true
        }
    }

    /** Returns the last promoted component name, if any. */
    fun currentPromotedComponent(): String? = synchronized(lock) { promotedComponent }

    /** Returns the promoted app to phone display 0 and clears state. */
    fun demoteLiveMap() {
        val stream = liveMap ?: return
        synchronized(lock) {
            if (promotedComponent == null) return
            promotedComponent = null
            hasDeliveredFreshFrame = false
            emptyBlackSinceMs = null
            stream.demote()
        }
    }

    fun hasPromotedMap(): Boolean = synchronized(lock) { promotedComponent != null }

    override fun latestFrame(): ByteArray {
        val snapshot = controller.snapshot()
        if (snapshot.deckMode != XmaxDeckMode.LIVE_MAP || liveMap == null) {
            synchronized(lock) { emptyBlackSinceMs = null }
            return dashUi.latestFrame()
        }

        var autoClosed = false
        var startTimedOut = false
        val mapFrame = synchronized(lock) {
            val candidate = liveMap.latestFrame()
            val now = SystemClock.elapsedRealtime()
            if (candidate != null && (hasDeliveredFreshFrame || liveMap.receivedFrameSequence() > promoteStartSeq)) {
                hasDeliveredFreshFrame = true
                val pastStartupGrace = (now - promotedAtMs) >= STARTUP_GRACE_MS
                if (pastStartupGrace && candidate.size <= EMPTY_BLACK_FRAME_MAX_BYTES) {
                    val since = emptyBlackSinceMs ?: now.also { emptyBlackSinceMs = it }
                    if (now - since >= EMPTY_BLACK_RETURN_MS) {
                        Logger.d("xmax-dash: empty live-map frame (${candidate.size} B) persisted ${now - since}ms -> auto-returning to menu")
                        promotedComponent = null
                        promotedAtMs = 0L
                        hasDeliveredFreshFrame = false
                        emptyBlackSinceMs = null
                        autoClosed = true
                        null
                    } else {
                        candidate
                    }
                } else {
                    emptyBlackSinceMs = null
                    candidate
                }
            } else {
                if (!hasDeliveredFreshFrame && promotedAtMs > 0L && (now - promotedAtMs) >= STARTUP_TIMEOUT_MS) {
                    Logger.d("xmax-dash: live-map startup timeout after ${now - promotedAtMs}ms -> aborting to LAUNCHER")
                    promotedComponent = null
                    promotedAtMs = 0L
                    hasDeliveredFreshFrame = false
                    emptyBlackSinceMs = null
                    startTimedOut = true
                }
                null
            }
        }

        if (autoClosed) {
            controller.onLiveMapClosed()
            return dashUi.latestFrame()
        }
        if (startTimedOut) {
            controller.onLiveMapStartTimeout()
            return dashUi.latestFrame()
        }
        return mapFrame ?: dashUi.latestFrame()
    }

    override fun stop() {
        synchronized(lock) {
            promotedComponent = null
            promotedAtMs = 0L
            hasDeliveredFreshFrame = false
            emptyBlackSinceMs = null
        }
        liveMap?.setOnAppDetachedListener(null)
        dashUi.stop()
        liveMap?.stop()
    }

    private companion object {
        /** Solid-black 480x234 JPEG from an empty VirtualDisplay is ~1.0–1.3 KB; real maps are 5–14 KB. */
        const val EMPTY_BLACK_FRAME_MAX_BYTES = 1800
        /** Ignore transient black/loading frames during the first 6 s after promoting (covers Maps/Waze GL cold-start). */
        const val STARTUP_GRACE_MS = 6000L
        /** Auto-abort LIVE_MAP back to LAUNCHER if zero fresh frames arrive within 11 s after promotion (covers cold-start). */
        const val STARTUP_TIMEOUT_MS = 11_000L
        /** Auto-return to LAUNCHER if the empty black frame persists for 1.5 s. */
        const val EMPTY_BLACK_RETURN_MS = 1500L
    }
}
