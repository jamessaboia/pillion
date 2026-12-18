package app.pillion.android

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import app.pillion.core.Logger
import app.pillion.core.i18n.AppStrings
import app.pillion.core.xmax.PKG_SPOTIFY
import app.pillion.core.xmax.XmaxActionOutcome
import app.pillion.core.xmax.XmaxNowPlaying

/**
 * Local Android [MediaSessionManager] bridge for live Spotify Now Playing metadata and
 * screen-off-resilient Play/Pause control (no Spotify OAuth/SDK required).
 */
class XmaxMediaSessionBridge(
    context: Context,
    private val onNowPlayingChanged: (XmaxNowPlaying?) -> Unit,
    private val onAccessChanged: (Boolean) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val listenerComponent = ComponentName(appContext, XmaxMediaNotificationListener::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mediaSessionManager: MediaSessionManager? =
        appContext.getSystemService(MediaSessionManager::class.java)

    private val lock = Any()
    private var started = false
    private var activeControllers: List<MediaController> = emptyList()
    private val callbacks = LinkedHashMap<MediaController, MediaController.Callback>()
    private var lastEmitted: XmaxNowPlaying? = null

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        bindControllers(list.orEmpty())
    }

    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
        }
        refresh()
    }

    /** Re-checks Notification Access permission and attaches/re-reads active sessions. */
    fun refresh() {
        val granted = isNotificationAccessGranted(appContext)
        onAccessChanged(granted)
        if (!granted) {
            detachAll()
            emitIfChanged(null)
            return
        }
        val mgr = mediaSessionManager ?: return
        runCatching {
            mgr.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            mgr.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent, mainHandler)
            val current = mgr.getActiveSessions(listenerComponent)
            bindControllers(current)
        }.onFailure { err ->
            Logger.e("xmax-dash: media session attach failed", err)
            onAccessChanged(false)
            detachAll()
            emitIfChanged(null)
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!started) return
            started = false
        }
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
        detachAll()
    }

    /**
     * Toggles Play/Pause on Spotify (or the active media session), working even when the phone
     * screen is locked/off in the rider's pocket.
     */
    fun togglePlayPause(): XmaxActionOutcome {
        val strings = AppStrings.current()
        val granted = isNotificationAccessGranted(appContext)
        onAccessChanged(granted)
        if (!granted) {
            Logger.d("xmax-dash: media toggle blocked (notification access not granted)")
            return XmaxActionOutcome.Warning(
                title = strings.tftMediaAccess,
                subtitle = strings.tftEnableInApp,
            )
        }

        val controller = findTargetController()
        if (controller != null) {
            val playing = isControllerPlaying(controller)
            val title = extractTitle(controller.metadata).ifBlank { "Spotify" }
            val result = runCatching {
                if (playing) controller.transportControls.pause()
                else controller.transportControls.play()
            }
            if (result.isSuccess) {
                Logger.d("xmax-dash: media toggle pkg=${controller.packageName} action=${if (playing) "PAUSE" else "PLAY"}")
                // Optimistically publish the toggled playback state so the Hero card updates smoothly.
                val artist = extractArtist(controller.metadata)
                if (extractTitle(controller.metadata).isNotBlank()) {
                    emitIfChanged(
                        XmaxNowPlaying(
                            title = extractTitle(controller.metadata),
                            artist = artist,
                            isPlaying = !playing,
                            packageName = controller.packageName,
                        ),
                    )
                }
                return if (playing) {
                    XmaxActionOutcome.Success(title = strings.tftPaused, subtitle = title)
                } else {
                    XmaxActionOutcome.Success(title = strings.tftPlaying, subtitle = title)
                }
            }
        }

        // No active MediaSession yet (e.g. Spotify idle) — send a standard media Play/Pause key event.
        val dispatched = dispatchMediaPlayPauseKey()
        Logger.d("xmax-dash: media fallback keyevent dispatched=$dispatched")
        return if (dispatched) {
            XmaxActionOutcome.Success(title = "SPOTIFY", subtitle = strings.spotifyPlayPauseSent)
        } else {
            XmaxActionOutcome.Warning(title = "SPOTIFY", subtitle = strings.spotifyNoActivePlayer)
        }
    }

    /**
     * Skips to the next track on Spotify (or the active media session), working even when the phone
     * screen is locked/off in the rider's pocket.
     */
    fun skipToNext(): XmaxActionOutcome = dispatchTrackTransport(
        actionName = "NEXT",
        successTitle = AppStrings.current().spotifyNextTrackUpper,
        fallbackKeyCode = KeyEvent.KEYCODE_MEDIA_NEXT,
        transportCall = { it.transportControls.skipToNext() },
    )

    /**
     * Skips to the previous track on Spotify (or the active media session), working even when the
     * phone screen is locked/off in the rider's pocket.
     */
    fun skipToPrevious(): XmaxActionOutcome = dispatchTrackTransport(
        actionName = "PREVIOUS",
        successTitle = AppStrings.current().spotifyPrevTrackUpper,
        fallbackKeyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        transportCall = { it.transportControls.skipToPrevious() },
    )

    private fun dispatchTrackTransport(
        actionName: String,
        successTitle: String,
        fallbackKeyCode: Int,
        transportCall: (MediaController) -> Unit,
    ): XmaxActionOutcome {
        val strings = AppStrings.current()
        val granted = isNotificationAccessGranted(appContext)
        onAccessChanged(granted)
        if (!granted) {
            Logger.d("xmax-dash: media $actionName blocked (notification access not granted)")
            return XmaxActionOutcome.Warning(
                title = strings.tftMediaAccess,
                subtitle = strings.tftEnableInApp,
            )
        }

        val controller = findTargetController()
        if (controller != null) {
            val subtitle = extractTitle(controller.metadata).ifBlank { "Spotify" }
            val result = runCatching { transportCall(controller) }
            if (result.isSuccess) {
                Logger.d("xmax-dash: media pkg=${controller.packageName} action=$actionName")
                return XmaxActionOutcome.Success(title = successTitle, subtitle = subtitle)
            }
        }

        val dispatched = dispatchMediaKey(fallbackKeyCode)
        Logger.d("xmax-dash: media fallback keyevent action=$actionName dispatched=$dispatched")
        return if (dispatched) {
            XmaxActionOutcome.Success(title = successTitle, subtitle = "Spotify")
        } else {
            XmaxActionOutcome.Warning(title = "SPOTIFY", subtitle = strings.spotifyNoActivePlayer)
        }
    }

    private fun findTargetController(): MediaController? {
        val fresh = runCatching {
            mediaSessionManager?.getActiveSessions(listenerComponent)
        }.getOrNull()
        if (fresh != null) {
            bindControllers(fresh)
        }
        val snapshot = synchronized(lock) { activeControllers.toList() }
        return selectBestController(snapshot)
    }

    private fun bindControllers(controllers: List<MediaController>) {
        synchronized(lock) {
            callbacks.forEach { (controller, cb) ->
                runCatching { controller.unregisterCallback(cb) }
            }
            callbacks.clear()
            activeControllers = controllers
            controllers.forEach { controller ->
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        recomputeNowPlaying()
                    }

                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        recomputeNowPlaying()
                    }

                    override fun onSessionDestroyed() {
                        recomputeNowPlaying()
                    }
                }
                runCatching {
                    controller.registerCallback(cb, mainHandler)
                    callbacks[controller] = cb
                }
            }
        }
        recomputeNowPlaying()
    }

    private fun detachAll() {
        synchronized(lock) {
            callbacks.forEach { (controller, cb) ->
                runCatching { controller.unregisterCallback(cb) }
            }
            callbacks.clear()
            activeControllers = emptyList()
        }
    }

    private fun recomputeNowPlaying() {
        val snapshot = synchronized(lock) { activeControllers.toList() }
        val chosen = selectBestController(snapshot)
        val next = chosen?.let { toNowPlaying(it) }
        emitIfChanged(next)
    }

    private fun emitIfChanged(next: XmaxNowPlaying?) {
        val changed = synchronized(lock) {
            if (lastEmitted == next) false
            else {
                lastEmitted = next
                true
            }
        }
        if (changed) {
            if (next == null) {
                Logger.d("xmax-dash: media idle")
            } else {
                Logger.d("xmax-dash: media pkg=${next.packageName} playing=${next.isPlaying} title=${next.title}")
            }
            onNowPlayingChanged(next)
        }
    }

    private fun selectBestController(controllers: List<MediaController>): MediaController? {
        if (controllers.isEmpty()) return null
        return controllers.firstOrNull { it.packageName == PKG_SPOTIFY && isControllerPlaying(it) }
            ?: controllers.firstOrNull { isControllerPlaying(it) }
            ?: controllers.firstOrNull { it.packageName == PKG_SPOTIFY }
            ?: controllers.firstOrNull { extractTitle(it.metadata).isNotBlank() }
    }

    private fun toNowPlaying(controller: MediaController): XmaxNowPlaying? {
        val title = extractTitle(controller.metadata)
        if (title.isBlank()) return null
        return XmaxNowPlaying(
            title = title,
            artist = extractArtist(controller.metadata),
            isPlaying = isControllerPlaying(controller),
            packageName = controller.packageName,
        )
    }

    private fun isControllerPlaying(controller: MediaController): Boolean {
        val state = controller.playbackState?.state ?: return false
        return state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
    }

    private fun extractTitle(metadata: MediaMetadata?): String {
        if (metadata == null) return ""
        return metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
    }

    private fun extractArtist(metadata: MediaMetadata?): String {
        if (metadata == null) return ""
        return metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
    }

    private fun dispatchMediaPlayPauseKey(): Boolean =
        dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

    private fun dispatchMediaKey(keyCode: Int): Boolean {
        val audio = appContext.getSystemService(AudioManager::class.java) ?: return false
        return runCatching {
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            true
        }.getOrDefault(false)
    }

    companion object {
        fun isNotificationAccessGranted(context: Context): Boolean {
            val appCtx = context.applicationContext
            val component = ComponentName(appCtx, XmaxMediaNotificationListener::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val nm = appCtx.getSystemService(NotificationManager::class.java)
                if (nm != null) {
                    return runCatching { nm.isNotificationListenerAccessGranted(component) }
                        .getOrDefault(false)
                }
            }
            val enabled = Settings.Secure.getString(appCtx.contentResolver, "enabled_notification_listeners")
                ?: return false
            return enabled.contains(component.flattenToString()) ||
                enabled.contains(component.flattenToShortString())
        }

        fun openNotificationAccessSettings(context: Context) {
            runCatching {
                val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }

        /** Opens Pillion's App Info screen so Android 13–16 users can tap ⋮ → Allow restricted settings. */
        fun openAppInfoSettings(context: Context) {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
        }
    }
}
