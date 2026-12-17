package app.pillion.android

import app.pillion.core.ScreenSource
import app.pillion.core.xmax.XmaxDashController

/**
 * Pull-based [ScreenSource] rendering the dedicated XMAX Dash Coolwalk UI directly in-process
 * without MediaProjection or ADB, surviving phone screen lock during a ride.
 *
 * Caches the latest encoded JPEG and only re-renders when state version, active Hero feedback
 * visibility, or output dimensions change.
 */
class XmaxDashScreenSource(
    private val controller: XmaxDashController,
    private val jpegQuality: Int = XmaxDashRenderer.DEFAULT_JPEG_QUALITY,
) : ScreenSource {

    private var width = XmaxDashRenderer.DEFAULT_WIDTH
    private var height = XmaxDashRenderer.DEFAULT_HEIGHT
    private var lastCacheKey: CacheKey? = null
    private var cachedFrame: ByteArray? = null

    private data class CacheKey(
        val version: Long,
        val hasFeedback: Boolean,
        val width: Int,
        val height: Int,
    )

    override fun start() = Unit

    override fun resizeOutput(width: Int, height: Int) {
        synchronized(this) {
            if (width == this.width && height == this.height) return
            this.width = width
            this.height = height
            lastCacheKey = null
            cachedFrame = null
        }
    }

    override fun latestFrame(): ByteArray {
        val snapshot = controller.snapshot()
        synchronized(this) {
            val key = CacheKey(
                version = snapshot.version,
                hasFeedback = snapshot.activeFeedback != null,
                width = width,
                height = height,
            )
            if (cachedFrame == null || lastCacheKey != key) {
                cachedFrame = XmaxDashRenderer.renderJpeg(
                    state = snapshot,
                    width = width,
                    height = height,
                    jpegQuality = jpegQuality,
                )
                lastCacheKey = key
            }
            return cachedFrame!!
        }
    }

    override fun stop() {
        synchronized(this) {
            lastCacheKey = null
            cachedFrame = null
        }
    }
}
