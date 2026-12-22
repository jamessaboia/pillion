package app.pillion.server

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import app.pillion.core.DashMargins
import app.pillion.core.DashMarginColor
import app.pillion.core.DashDpi
import app.pillion.core.DashCaptureGeometry
import app.pillion.core.DashFrameGate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import android.view.Surface
import app.pillion.core.xmax.XmaxShortcutNavUri
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest

/**
 * Privileged helper for the dedicated-dash feature, run as the **shell uid** via `app_process`
 * (spawned through Pillion's in-app ADB bootstrap). Because it runs as shell it can create a
 * **trusted** virtual display — the one thing a normal app uid cannot do — launch a real app onto
 * it, capture it, and stream it back to the app, so the dash keeps rendering with the phone screen
 * off.
 *
 * Pipeline: trusted VirtualDisplay -> ImageReader -> JPEG -> `[4-byte big-endian length][bytes]`
 * frames served over a **loopback TCP socket** ([PORT]). The app connects to `127.0.0.1:PORT` and
 * reads frames locally. We use loopback TCP rather than:
 *   - a unix LocalSocket: SELinux forbids untrusted_app -> shell (`avc: denied { connectto } ...
 *     tclass=unix_stream_socket`); TCP isn't subject to that domain rule.
 *   - the ADB exec stdout stream: that dies with the ADB/Wi-Fi connection, but there is no Wi-Fi on
 *     a moving bike. Loopback is always up, so once spawned (detached, via `nohup`) the helper keeps
 *     serving frames with no network at all.
 *
 * Status/diagnostics go to **logcat** (tag [TAG]).
 *
 * Launch detached so it outlives the spawning ADB connection:
 *   CLASSPATH=<base.apk> nohup app_process / app.pillion.server.DashServer \
 *     <virtual-w> <virtual-h> <dpi> <quality> <output-w> <output-h> <component> &
 */
object DashServer {

    private const val TAG = "PillionDash"
    const val PORT = 28115 // loopback frame port (app connects to 127.0.0.1:PORT)
    /** Env var carrying the per-spawn secret every client must present (see [authenticate]). */
    const val TOKEN_ENV = "PILLION_DASH_TOKEN"
    private const val AUTH_TIMEOUT_MS = 2_000

    // Any app can connect to a loopback port, so only a client that knows this secret may read frames
    // or send commands. Null only when launched by hand without the env var (dev/testing).
    @Volatile private var authToken: String? = null

    // Public flags exist on DisplayManager; the trusted/own-group/always-unlocked ones are @hide,
    // so use their raw bit values (matched exactly to scrcpy's NewDisplayCapture on Android 14+).
    private const val FLAG_PUBLIC = 1 shl 0
    private const val FLAG_PRESENTATION = 1 shl 1
    private const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
    private const val FLAG_SUPPORTS_TOUCH = 1 shl 6
    private const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
    private const val FLAG_TRUSTED = 1 shl 10
    private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
    private const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
    private const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
    private const val FLAG_OWN_FOCUS = 1 shl 14
    // Only honoured for displays owned by a VirtualDevice; Android 14 logs and ignores it otherwise.
    // OWN_DISPLAY_GROUP is what gives the dash its own power group (and is required for
    // ALWAYS_UNLOCKED), but on 14 that group can fall asleep and never wake — see [ensureDashDisplayOn].
    private const val FLAG_DEVICE_DISPLAY_GROUP = 1 shl 15

    private const val FLAGS = FLAG_PUBLIC or FLAG_PRESENTATION or FLAG_OWN_CONTENT_ONLY or
        FLAG_SUPPORTS_TOUCH or FLAG_ROTATES_WITH_CONTENT or
        // The dedicated VD should not request Android status/navigation bars.
        FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or
        FLAG_ALWAYS_UNLOCKED or FLAG_TOUCH_FEEDBACK_DISABLED or
        FLAG_OWN_FOCUS or FLAG_DEVICE_DISPLAY_GROUP

    private const val MIN_INTERVAL_MS = 50L // cap capture/encode to ~20fps; the app paces sends
    private const val COLD_START_POLL_ATTEMPTS = 8
    private const val COLD_START_POLL_MS = 150L

    private var virtualWidth = 480
    private var virtualHeight = 240
    private var preferredVirtualWidth = 480
    private var virtualDpi = 160
    private var display: VirtualDisplay? = null
    private var captureReader: ImageReader? = null
    private var captureHandler: Handler? = null
    @Volatile private var sizeConfigured = false
    @Volatile private var pendingDisplayRebuild = false
    // Read on the capture/encode thread, written from the control channel (SIZE) — must be volatile.
    @Volatile private var outputWidth = 480
    @Volatile private var outputHeight = 240
    private var margins = DashMargins()
    private var marginColor = DashMarginColor.Black
    private var quality = 40
    private var lastEncodeMs = 0L
    private var lastEncodeErrorLogMs = 0L
    private var encodeWindowStartMs = 0L
    private var encodeFrames = 0
    private var encodeBytes = 0L
    private var encodeMsTotal = 0L
    private var encodeMsMax = 0L

    @Volatile private var latestJpeg: ByteArray? = null
    @Volatile private var latestSeq = 0L
    @Volatile private var detachedSeq = 0L
    @Volatile private var promotedAtMs = 0L
    @Volatile private var hadNonEmptyFrame = false
    @Volatile private var consecutiveEmptyFrames = 0

    // Battery: encode only while a foreground app is promoted (phone locked). Idle otherwise.
    @Volatile private var capturing = false
    @Volatile private var displayId = -1
    @Volatile private var lastComponent: String? = null
    @Volatile private var keepAlive: Thread? = null
    @Volatile private var panelOffRetry: Thread? = null

    private var displayManager: DisplayManager? = null
    // Guards display/displayId/captureReader swaps (recreate, resize) across threads.
    private val displayLock = Any()
    private val zoomLock = Any()
    @Volatile private var lastZoomOutAtMs = 0L
    @Volatile private var mapsRecenterTimer: Thread? = null
    @Volatile private var mapsRecenterSeq = 0L
    @Volatile private var dashWakeLock: IBinder? = null
    // DisplayPowerController's view of the dash display. On Android 14 a virtual display's
    // DisplayInfo.state only says whether a surface is attached; power OFF arrives as onPaused().
    @Volatile private var displayCallback: DashDisplayCallback? = null
    private var powerHandler: Handler? = null
    private val recoveryPending = AtomicBoolean(false)

    private const val KEEP_ALIVE_MS = 3000L // poke the dash display group well under its ~10s idle timeout
    private const val DETACH_GRACE_MS = 5000L // allow cold-start apps (Waze GL) to register their task before detach checks
    private const val APP_SWITCH_SETTLE_MS = 150L
    private const val PIP_EXIT_TIMEOUT_MS = 500L
    private const val PIP_EXIT_POLL_MS = 50L
    private const val WINDOWING_MODE_FULLSCREEN = 1
    private const val WINDOWING_MODE_PINNED = 2
    private const val WINDOWING_MODE_FREEFORM = 5
    /** Matches XmaxHybridScreenSource empty-black threshold; transient 1-2 frame GL swaps stay below this. */
    private const val TRANSIENT_EMPTY_FRAME_MAX_BYTES = 1800
    private const val MAX_TRANSIENT_EMPTY_FRAMES = 2
    private val PANEL_OFF_RETRY_DELAYS_MS = longArrayOf(700L, 1500L)
    private const val DISPLAY_ON_WAIT_MS = 800L
    private const val ZOOM_OUT_COOLDOWN_MS = 400L
    private const val ZOOM_OUT_STEPS = 12
    private const val ZOOM_OUT_STEP_DELAY_MS = 18L
    private const val ZOOM_OUT_SETTLE_MS = 30L
    /**
     * Pixel-verified on Samsung S23 (`946x414 @ 160 dpi`) for Google Maps navigation mode:
     * hits the `"Recentralizar"` / `"Recenter"` pill cleanly in both PT-BR and EN while sitting
     * over blank map background when already in 3D Follow Mode.
     */
    private const val MAPS_RECENTER_DELAY_MS = 8_000L
    private const val MAPS_RECENTER_X_FRACTION = 0.535f
    private const val MAPS_RECENTER_Y_FRACTION = 0.855f
    private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
    private val STOP_NAV_ALLOWED_PACKAGES = setOf("com.google.android.apps.maps", "com.waze")

    // A screen wake lock bound to the dash display keeps only the dash's power group awake. Android 14
    // has no wakeUpWithDisplayId, so ACQUIRE_CAUSES_WAKEUP is the only per-group wake — and shell
    // lacks TURN_SCREEN_ON there, so it may be refused; [recreateDisplay] covers that case.
    @Suppress("DEPRECATION")
    private const val DASH_WAKE_LOCK_FLAGS =
        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP

    @JvmStatic
    fun main(args: Array<String>) {
        if (Looper.myLooper() == null) Looper.prepareMainLooper()
        authToken = System.getenv(TOKEN_ENV)?.takeIf { it.isNotEmpty() }
        if (authToken == null) Log.w(TAG, "no $TOKEN_ENV set: accepting unauthenticated clients")

        virtualWidth = args.getOrNull(0)?.toIntOrNull() ?: 480
        virtualHeight = args.getOrNull(1)?.toIntOrNull() ?: 240
        preferredVirtualWidth = virtualWidth
        val dpi = args.getOrNull(2)?.toIntOrNull() ?: 160
        virtualDpi = dpi
        quality = args.getOrNull(3)?.toIntOrNull() ?: 40
        val outputArg = args.getOrNull(4)?.toIntOrNull()
        outputWidth = outputArg ?: 480
        outputHeight = args.getOrNull(5)?.toIntOrNull()?.takeIf { outputArg != null } ?: 240
        val launchComponent = args.getOrNull(if (outputArg == null) 4 else 6)
        // launchComponent example: com.waze/com.waze.FreeMapAppActivity

        try {
            val context = ShellContext(systemContext())
            val captureThread = HandlerThread("pillion-capture").apply { start() }
            val handler = Handler(captureThread.looper)
            captureHandler = handler

            val reader = ImageReader.newInstance(virtualWidth, virtualHeight, PixelFormat.RGBA_8888, 2)
            reader.setOnImageAvailableListener({ ir -> onImage(ir) }, handler)
            captureReader = reader

            val display = createTrustedVirtualDisplay(
                context,
                "pillion-dash",
                virtualWidth,
                virtualHeight,
                dpi,
                reader.surface,
            )
            this.display = display
            displayId = display.display.displayId
            Log.i(
                TAG,
                "trusted display created id=$displayId virtual=${virtualWidth}x$virtualHeight " +
                    "output=${outputWidth}x$outputHeight dpi=$dpi",
            )
            powerHandler = Handler(HandlerThread("pillion-power").apply { start() }.looper)
            displayManager?.registerDisplayListener(dashDisplayListener, Handler(Looper.getMainLooper()))
            // Do NOT call sleepDashGroup("idle at start") here: on Android 16 / Samsung One UI,
            // goToSleepWithDisplayId() briefly blanks phone Display 0 when tapping "Start Cockpit"
            // and leaves the VirtualDisplay asleep before SIZE/PROMOTE. Keep it naturally idle
            // without a wake lock until PROMOTE arrives.

            // The display starts empty (idle, no encoding). The app sends PROMOTE on screen-off and
            // DEMOTE on unlock over the socket. An optional arg promotes immediately (dev/testing).
            if (launchComponent != null) promoteApp(launchComponent)
            startTcpServer()
            Log.i(TAG, "ready, serving frames on 127.0.0.1:$PORT")
        } catch (t: Throwable) {
            Log.e(TAG, "fatal", t)
            return
        }
        Looper.loop()
    }

    /**
     * Encode the newest frame to JPEG (throttled) while promoted. When idle ([capturing]=false) we
     * drain frames without encoding, so an unlocked phone (mirroring instead) costs no extra battery.
     */
    private fun onImage(reader: ImageReader) {
        if (reader !== captureReader) return
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (!capturing || !sizeConfigured) return
            val now = System.currentTimeMillis()
            if (now - lastEncodeMs < MIN_INTERVAL_MS) return
            lastEncodeMs = now
            val encodeStart = System.currentTimeMillis()
            val jpeg = toJpeg(image)
            val encodeMs = System.currentTimeMillis() - encodeStart
            if (jpeg.size <= TRANSIENT_EMPTY_FRAME_MAX_BYTES) {
                if (hadNonEmptyFrame && consecutiveEmptyFrames < MAX_TRANSIENT_EMPTY_FRAMES) {
                    consecutiveEmptyFrames++
                    if (consecutiveEmptyFrames == 1) {
                        Log.d(TAG, "encode: suppressed transient dark frame (${jpeg.size} B)")
                    }
                    return
                }
                consecutiveEmptyFrames++
            } else {
                if (!hadNonEmptyFrame) {
                    Log.i(TAG, "encode: first frame ready (${jpeg.size} B, ${encodeMs} ms)")
                }
                hadNonEmptyFrame = true
                consecutiveEmptyFrames = 0
            }
            latestJpeg = jpeg
            latestSeq++
            logEncodeStats(jpeg.size, encodeMs)
        } catch (t: Throwable) {
            val errNow = System.currentTimeMillis()
            if (errNow - lastEncodeErrorLogMs >= 2000L) {
                lastEncodeErrorLogMs = errNow
                Log.w(TAG, "encode: frame dropped (${t.javaClass.simpleName}: ${t.message})")
            }
        } finally {
            image.close()
        }
    }

    // Held in a field so the listening socket is never GC-finalized while the helper lives.
    @Volatile private var serverSocket: ServerSocket? = null

    /** Serve `[4-byte length][JPEG]` frames over loopback TCP — works with no network (no Wi-Fi). */
    private fun startTcpServer() {
        val server = ServerSocket(PORT, 4, InetAddress.getByName("127.0.0.1"))
        serverSocket = server
        Thread {
            // Keep accepting forever, one thread per client. The phone (esp. MIUI) can tear down the
            // app's loopback socket on screen-off; the app then reconnects, so we must stay ready to
            // accept the new connection rather than blocking inside a single client's serve loop.
            while (true) {
                val client = runCatching { server.accept() }.getOrNull()
                if (client == null) { Thread.sleep(50); continue }
                Thread { serveClient(client) }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = false; start() }
    }

    private fun serveClient(client: Socket) {
        val input = runCatching { authenticate(client) }.getOrNull()
        if (input == null) {
            runCatching { client.close() }
            return
        }
        // Reverse channel: the app sends "PROMOTE <component>" on screen-off and "DEMOTE" on unlock.
        try {
            client.tcpNoDelay = true
            val out = DataOutputStream(BufferedOutputStream(client.getOutputStream()))
            val writeLock = Any()
            // Each new client must receive SIZE_READY before any cached JPEG.
            // In particular, a reconnect may inherit a frame from an older TCP session.
            val sizeReadyForClient = AtomicBoolean(false)
            Thread { readCommands(client, input, out, writeLock, sizeReadyForClient) }.apply { isDaemon = true; start() }
            var sentSeq = -1L
            var sentDetachedSeq = detachedSeq
            while (!client.isClosed) {
                val detachSeq = detachedSeq
                if (sizeReadyForClient.get() && detachSeq != sentDetachedSeq) {
                    synchronized(writeLock) {
                        if (sizeReadyForClient.get() && detachSeq != sentDetachedSeq) {
                            out.writeInt(DashFrameGate.APP_DETACHED_MARKER)
                            out.flush()
                            sentDetachedSeq = detachSeq
                        }
                    }
                    continue
                }
                val seq = latestSeq
                val frame = latestJpeg
                if (sizeReadyForClient.get() && frame != null && seq != sentSeq) {
                    synchronized(writeLock) {
                        // The first frame on this TCP connection must follow SIZE_READY.
                        if (sizeReadyForClient.get() && frame === latestJpeg && sizeConfigured) {
                            out.writeInt(frame.size)
                            out.write(frame)
                            out.flush()
                            sentSeq = seq
                        }
                    }
                } else {
                    Thread.sleep(10)
                }
            }
        } catch (e: Throwable) {
            Log.i(TAG, "client disconnected: ${e.message}")
        } finally {
            runCatching { client.close() }
        }
    }

    /**
     * The client's first line must be `AUTH <token>`; on success we reply `OK\n` before any frame and
     * hand back the reader (it may already hold buffered commands). Anything else is dropped unread.
     */
    // ponytail: bearer token over loopback. A process squatting PORT before the helper binds could
    // capture it; upgrade to an HMAC challenge-response if that ever matters.
    private fun authenticate(client: Socket): BufferedReader? {
        client.soTimeout = AUTH_TIMEOUT_MS
        val input = client.getInputStream().bufferedReader()
        val line = input.readLine()?.trim() ?: return null
        val expected = authToken
        if (expected != null) {
            val given = if (line.startsWith("AUTH ")) line.removePrefix("AUTH ").trim() else ""
            if (!MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())) {
                Log.w(TAG, "rejected client without a valid token")
                return null
            }
        }
        client.soTimeout = 0
        client.getOutputStream().apply { write("OK\n".toByteArray()); flush() }
        return input
    }

    private fun readCommands(client: Socket, input: BufferedReader, out: DataOutputStream, writeLock: Any, sizeReadyForClient: AtomicBoolean) {
        try {
            while (true) {
                val line = input.readLine()?.trim() ?: break
                when {
                    line.startsWith("PROMOTE ") -> {
                        val arg = line.removePrefix("PROMOTE ").trim()
                        val parts = arg.split(' ').filter { it.isNotBlank() }
                        val component = parts.getOrNull(0).orEmpty()
                        val keepPanel = parts.getOrNull(1) == "KEEP_PANEL"
                        promoteApp(component, blankMainPanel = !keepPanel)
                    }
                    line.startsWith("NAVIGATE ") -> {
                        val arg = line.removePrefix("NAVIGATE ").trim()
                        val parts = arg.split(' ').filter { it.isNotBlank() }
                        val component = parts.getOrNull(0).orEmpty()
                        val uri = parts.getOrNull(1).orEmpty()
                        val keepPanel = parts.getOrNull(2) == "KEEP_PANEL"
                        navigateApp(component, uri, blankMainPanel = !keepPanel)
                    }
                    line.startsWith("STOP_NAV ") -> {
                        val pkg = line.removePrefix("STOP_NAV ").trim()
                        stopNavApp(pkg)
                    }
                    line == "ZOOM_OUT" -> zoomOutOnVirtualDisplay()
                    line == "PANEL_OFF" -> blankMainPanelWhilePromoted()
                    line == "DEMOTE" -> demoteApp()
                    line.startsWith("SIZE ") -> {
                        sizeReadyForClient.set(false)
                        val ready = resizeOutput(line.removePrefix("SIZE ").trim())
                        if (ready != null) {
                            synchronized(writeLock) {
                                out.writeInt(DashFrameGate.SIZE_READY_MARKER)
                                out.writeInt(ready.revision)
                                out.writeInt(ready.width)
                                out.writeInt(ready.height)
                                out.flush()
                                // Let the writer replay the helper's cached JPEG if unchanged,
                                // or wait for a new frame if the VD was rebuilt.
                                sizeReadyForClient.set(true)
                            }
                        }
                    }
                    line == "QUIT" -> shutdown()
                }
            }
        } catch (_: Throwable) {
            // fall through to close
        } finally {
            // Closing wakes the writer loop (it checks isClosed) so a broken client's thread ends
            // instead of sleeping forever.
            runCatching { client.close() }
        }
    }

    /**
     * Apply CCU geometry to the existing VD and ImageReader. The task stays on the
     * same displayId. Reply SIZE_READY only after capture-thread reconfiguration ends.
     */
    private fun resizeOutput(arg: String): SizeReady? {
        val parts = arg.split(' ')
        val w = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val h = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val revision = parts.getOrNull(2)?.toIntOrNull() ?: return null
        val requestedDpi = parts.getOrNull(3)?.toIntOrNull() ?: virtualDpi
        val left = parts.getOrNull(4)?.toIntOrNull() ?: 0
        val bottom = parts.getOrNull(5)?.toIntOrNull() ?: 0
        val requestedColor = DashMarginColor.fromName(parts.getOrNull(6))
        val requestedVirtualWidth = parts.getOrNull(7)?.toIntOrNull()?.coerceIn(480, 1920) ?: preferredVirtualWidth
        val requestedQuality = parts.getOrNull(8)?.toIntOrNull()?.coerceIn(25, 85) ?: quality
        val requestedMargins = DashMargins.clamped(left, bottom)
        if (w !in 1..4096 || h !in 1..4096 ||
            w <= requestedMargins.left || h <= requestedMargins.bottom || revision <= 0 ||
            requestedDpi !in DashDpi.MIN..DashDpi.MAX || requestedDpi % DashDpi.STEP != 0) return null
        val size = DashCaptureGeometry.forMargins(requestedVirtualWidth, w, h, requestedMargins)
        val handler = captureHandler ?: return null
        val completion = CountDownLatch(1)
        var successful = false
        val posted = handler.post {
            synchronized(displayLock) { try {
                // An app-side TCP reconnect does not imply a restarted helper/VD.
                // Keep its last valid JPEG if every rendering parameter still matches.
                val reuse = sizeConfigured && !pendingDisplayRebuild &&
                    display != null && captureReader != null &&
                    capturing && latestJpeg != null &&
                    virtualWidth == size.width && virtualHeight == size.height &&
                    outputWidth == w && outputHeight == h &&
                    virtualDpi == requestedDpi && margins == requestedMargins &&
                    marginColor == requestedColor && quality == requestedQuality
                if (reuse) {
                    successful = true
                    Log.i(TAG, "VD SIZE_REUSE revision=$revision output=${w}x$h; cached JPEG retained")
                    return@post
                }
                sizeConfigured = false
                latestJpeg = null
                val geometryChanged = size.width != virtualWidth || size.height != virtualHeight || requestedDpi != virtualDpi
                if (!isDisplayOn()) {
                    // Android 16 / One UI BLASTBufferQueue can stall if vd.resize()/setSurface()
                    // runs on a sleeping VirtualDisplay; save the new geometry now and let
                    // ensureDashDisplayOn("promote") build a fresh awake VirtualDisplay + ImageReader.
                    virtualWidth = size.width
                    virtualHeight = size.height
                    virtualDpi = requestedDpi
                    if (geometryChanged) pendingDisplayRebuild = true
                } else if (size.width != virtualWidth || size.height != virtualHeight) {
                    val vd = display ?: error("virtual display missing")
                    val newReader = ImageReader.newInstance(
                        size.width, size.height, PixelFormat.RGBA_8888, 2,
                    )
                    try {
                        newReader.setOnImageAvailableListener({ ir -> onImage(ir) }, handler)
                        vd.resize(size.width, size.height, requestedDpi)
                        vd.setSurface(newReader.surface)
                    } catch (t: Throwable) {
                        newReader.close()
                        throw t
                    }
                    val previous = captureReader
                    captureReader = newReader
                    virtualWidth = size.width
                    virtualHeight = size.height
                    virtualDpi = requestedDpi
                    pendingDisplayRebuild = false
                    previous?.close()
                } else if (requestedDpi != virtualDpi) {
                    (display ?: error("virtual display missing")).resize(size.width, size.height, requestedDpi)
                    virtualDpi = requestedDpi
                    pendingDisplayRebuild = false
                }
                margins = requestedMargins
                marginColor = requestedColor
                quality = requestedQuality
                outputWidth = w
                outputHeight = h
                latestJpeg = null
                sizeConfigured = true
                successful = true
                Log.i(TAG, "VD SIZE_READY revision=$revision virtual=${size.width}x${size.height} output=${w}x$h dpi=$virtualDpi quality=$quality margins=${margins.left},${margins.bottom} color=${marginColor.name} deferredRebuild=$pendingDisplayRebuild")
            } catch (t: Throwable) {
                Log.e(TAG, "VD resize failed; frame output held", t)
            } finally {
                completion.countDown()
            } }
        }
        if (!posted || !completion.await(5, TimeUnit.SECONDS) || !successful) return null
        return SizeReady(revision, w, h)
    }

    private data class SizeReady(val revision: Int, val width: Int, val height: Int)

    /** Move the target app onto the dash display and start encoding. */
    private fun promoteApp(component: String, blankMainPanel: Boolean = true) {
        if (displayId < 0 || component.isEmpty()) return
        cancelPendingMapsRecenter()
        ensureDashDisplayOn("promote") // may replace the display, so relocate after it

        val prev = lastComponent
        val prevPkg = prev?.substringBefore('/')
        val nextPkg = component.substringBefore('/')
        val switchingPackage = prev != null && prevPkg != null && prevPkg != nextPkg
        if (switchingPackage) {
            // Single-app VirtualDisplay invariant: return the previous navigation task to Display 0
            // before promoting a different app so Maps and Waze never stack inside the same VD.
            latestJpeg = null
            val prevTask = runCatching { taskAndDisplayForPackage(prevPkg) }.getOrNull()
            if (prevTask != null && prevTask.second == displayId) {
                Log.i(TAG, "promote: returning previous $prevPkg (task ${prevTask.first}) from display $displayId -> 0 before $nextPkg")
                relocateApp(prev, Display.DEFAULT_DISPLAY)
                runCatching { Thread.sleep(APP_SWITCH_SETTLE_MS) }
            }
        }

        relocateApp(component, displayId)
        lastComponent = component
        promotedAtMs = android.os.SystemClock.uptimeMillis()
        hadNonEmptyFrame = false
        consecutiveEmptyFrames = 0
        capturing = true
        if (!switchingPackage && latestJpeg != null) {
            // Re-promoting a static app already on the VD: bump latestSeq so serveClient re-emits
            // the current frame and satisfies XmaxHybridScreenSource's fresh-frame gate immediately.
            latestSeq++
        }
        startHeartbeat() // keep the device interactive so the dash group renders
        if (blankMainPanel) {
            setMainDisplayPower(false) // turn the phone's own panel off (it stays awake → dash keeps rendering)
            startPanelOffRetries()
        } else {
            stopPanelOffRetries()
        }
        Log.i(TAG, "promoted $component to display $displayId (blankMainPanel=$blankMainPanel, switched=$switchingPackage)")
    }

    /**
     * Launch a validated turn-by-turn navigation deep link ([uri]) directly onto the trusted
     * VirtualDisplay (works even when the phone is locked in the rider's pocket).
     * Never fires a trailing launcher `MAIN` intent that could cancel the route deep link.
     */
    private fun navigateApp(component: String, uri: String, blankMainPanel: Boolean = true) {
        if (displayId < 0 || component.isEmpty() || !XmaxShortcutNavUri.isSafeNavigationUri(uri)) {
            Log.w(TAG, "navigate: rejected invalid command component=$component")
            return
        }
        cancelPendingMapsRecenter()
        ensureDashDisplayOn("navigate")

        val prev = lastComponent
        val prevPkg = prev?.substringBefore('/')
        val nextPkg = component.substringBefore('/')
        val switchingPackage = prev != null && prevPkg != null && prevPkg != nextPkg
        if (switchingPackage) {
            latestJpeg = null
            val prevTask = runCatching { taskAndDisplayForPackage(prevPkg) }.getOrNull()
            if (prevTask != null && prevTask.second == displayId) {
                Log.i(TAG, "navigate: returning previous $prevPkg (task ${prevTask.first}) from display $displayId -> 0 before $nextPkg")
                relocateApp(prev, Display.DEFAULT_DISPLAY)
                runCatching { Thread.sleep(250L) }
            }
        }

        // Pre-exit PiP / move existing task to VD before delivering the VIEW deep link.
        var existing = runCatching { taskInfoForPackage(nextPkg) }.getOrNull()
        if (existing != null) {
            if (existing.windowingMode == WINDOWING_MODE_PINNED || existing.windowingMode == WINDOWING_MODE_FREEFORM) {
                existing = exitPipBeforeMove(component, nextPkg, existing) ?: existing
            }
            if (existing.displayId != displayId) {
                exec("am", "display", "move-stack", existing.taskId.toString(), displayId.toString())
                runCatching { Thread.sleep(APP_SWITCH_SETTLE_MS) }
            }
        }

        // Direct argv exec (no /bin/sh interpolation): immune to shell metacharacters.
        // For Google Maps, target the explicit MapsActivity component with CLEAR_TOP so Android 16's
        // locked Keyguard on Display 0 doesn't swallow the trampoline google.navigation: intent.
        val isGoogleMaps = nextPkg == "com.google.android.apps.maps"
        var navRc = if (isGoogleMaps) {
            exec(
                "am", "start",
                "--display", displayId.toString(),
                "--windowingMode", WINDOWING_MODE_FULLSCREEN.toString(),
                "-a", "android.intent.action.VIEW",
                "-d", uri,
                "-n", component,
                "-f", "0x14000000", // FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TOP
            )
        } else {
            exec(
                "am", "start",
                "--display", displayId.toString(),
                "--windowingMode", WINDOWING_MODE_FULLSCREEN.toString(),
                "-a", "android.intent.action.VIEW",
                "-d", uri,
                "-p", nextPkg,
                "-f", "0x10000000", // FLAG_ACTIVITY_NEW_TASK
            )
        }
        if (isGoogleMaps && navRc != 0) {
            navRc = exec(
                "am", "start",
                "--display", displayId.toString(),
                "--windowingMode", WINDOWING_MODE_FULLSCREEN.toString(),
                "-a", "android.intent.action.VIEW",
                "-d", uri,
                "-p", nextPkg,
                "-f", "0x14000000",
            )
        }

        var landed: TaskWindowInfo? = null
        val pollAttempts = if (existing == null) COLD_START_POLL_ATTEMPTS else 3
        repeat(pollAttempts) {
            runCatching { Thread.sleep(COLD_START_POLL_MS) }
            landed = runCatching { taskInfoForPackage(nextPkg) }.getOrNull()
            if (landed?.displayId == displayId) return@repeat
        }
        val task = landed
        if (task != null) {
            if (task.displayId != displayId) {
                val moveRc = exec("am", "display", "move-stack", task.taskId.toString(), displayId.toString())
                Log.i(TAG, "navigate: task ${task.taskId} ($nextPkg) landed on display ${task.displayId} -> moved to $displayId (rc=$moveRc)")
            }
            val settled = runCatching { taskInfoForPackage(nextPkg) }.getOrNull() ?: task
            enforceFullscreenBoundsOnly(settled.taskId, displayId, settled)
        }

        lastComponent = component
        promotedAtMs = android.os.SystemClock.uptimeMillis()
        hadNonEmptyFrame = false
        consecutiveEmptyFrames = 0
        latestJpeg = null
        capturing = true
        startHeartbeat()
        if (blankMainPanel) {
            setMainDisplayPower(false)
            startPanelOffRetries()
        } else {
            stopPanelOffRetries()
        }
        Log.i(
            TAG,
            "navigate: launched $nextPkg on display $displayId (rc=$navRc, blankMainPanel=$blankMainPanel, " +
                "landedTask=${task?.taskId}, landedDisplay=${task?.displayId})",
        )
    }

    /**
     * Allowlisted fallback stop for an active navigation app (`com.google.android.apps.maps` or
     * `com.waze`) when no clean notification "Exit navigation" action is available.
     */
    private fun stopNavApp(pkg: String) {
        if (pkg !in STOP_NAV_ALLOWED_PACKAGES) {
            Log.w(TAG, "stop-nav: rejected package $pkg")
            return
        }
        cancelPendingMapsRecenter()
        if (lastComponent?.substringBefore('/') == pkg) {
            capturing = false
            hadNonEmptyFrame = false
            consecutiveEmptyFrames = 0
            lastComponent = null
            latestJpeg = null
            stopPanelOffRetries()
            stopHeartbeat()
            releaseDashWakeLock()
        }
        val rc = runCatching { exec("am", "force-stop", pkg) }.getOrDefault(-1)
        Log.i(TAG, "stop-nav: force-stopped $pkg (rc=$rc)")
    }

    /**
     * Injects a smooth 2-finger pinch-in (Zoom Out / "peek ahead") exclusively onto the trusted
     * VirtualDisplay (`displayId`) so Google Maps / Waze zooms out cleanly without touching phone
     * Display 0, letting the nav app auto-recenter seconds later.
     */
    private fun zoomOutOnVirtualDisplay() {
        val targetDisplayId = displayId
        if (!capturing || targetDisplayId <= Display.DEFAULT_DISPLAY) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastZoomOutAtMs < ZOOM_OUT_COOLDOWN_MS) return
        lastZoomOutAtMs = now
        val w = virtualWidth.toFloat()
        val h = virtualHeight.toFloat()
        val isGoogleMaps = lastComponent?.substringBefore('/') == "com.google.android.apps.maps"
        Thread({
            synchronized(zoomLock) {
                injectPinchZoomOut(targetDisplayId, w, h)
            }
            if (isGoogleMaps) {
                scheduleMapsAutoRecenter(targetDisplayId, w, h)
            }
        }, "pillion-zoom-out").apply { isDaemon = true; start() }
    }

    /**
     * Google Maps stays in free-browse mode after a pinch zoom even while riding (unlike Waze,
     * which auto-recenters natively). Schedule a single pixel-verified tap on `"Recentralizar"`
     * after [MAPS_RECENTER_DELAY_MS] (resetting on repeated `▲▲` taps and cancelled on exit).
     */
    private fun scheduleMapsAutoRecenter(targetDisplayId: Int, w: Float, h: Float) {
        cancelPendingMapsRecenter()
        val seq = ++mapsRecenterSeq
        val timer = Thread({
            try {
                Thread.sleep(MAPS_RECENTER_DELAY_MS)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (seq != mapsRecenterSeq) return@Thread
            if (!capturing || displayId != targetDisplayId) return@Thread
            if (lastComponent?.substringBefore('/') != "com.google.android.apps.maps") return@Thread
            synchronized(zoomLock) {
                if (seq != mapsRecenterSeq || !capturing || displayId != targetDisplayId) return@synchronized
                injectTap(targetDisplayId, w * MAPS_RECENTER_X_FRACTION, h * MAPS_RECENTER_Y_FRACTION)
            }
        }, "pillion-maps-recenter").apply { isDaemon = true }
        mapsRecenterTimer = timer
        timer.start()
    }

    private fun cancelPendingMapsRecenter() {
        mapsRecenterSeq++
        mapsRecenterTimer?.interrupt()
        mapsRecenterTimer = null
    }

    private fun injectTap(targetDisplayId: Int, x: Float, y: Float) {
        val input = inputService
        val inject = injectInputEventMethod
        val setDisplay = setEventDisplayIdMethod
        if (input == null || inject == null || setDisplay == null) {
            Log.w(TAG, "recenter: IInputManager/setDisplayId unavailable")
            return
        }
        val prop = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coord = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1.0f
            size = 1.0f
        }
        val props = arrayOf(prop)
        val coords = arrayOf(coord)

        fun send(downTime: Long, eventTime: Long, action: Int) {
            val ev = MotionEvent.obtain(
                downTime, eventTime, action, 1, props, coords,
                0, 0, 1.0f, 1.0f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            try {
                setDisplay.invoke(ev, targetDisplayId)
                inject.invoke(input, ev, INJECT_INPUT_EVENT_MODE_ASYNC)
            } finally {
                ev.recycle()
            }
        }

        runCatching {
            val downTime = android.os.SystemClock.uptimeMillis()
            send(downTime, downTime, MotionEvent.ACTION_DOWN)
            Thread.sleep(24L)
            send(downTime, downTime + 24L, MotionEvent.ACTION_UP)
            Log.i(TAG, "recenter: tapped Google Maps Recentralizar on display $targetDisplayId at (${x.toInt()}, ${y.toInt()})")
        }.onFailure { err ->
            Log.w(TAG, "recenter: tap injection failed: ${reason(err)}")
        }
    }

    private fun injectPinchZoomOut(targetDisplayId: Int, w: Float, h: Float) {
        val input = inputService
        val inject = injectInputEventMethod
        val setDisplay = setEventDisplayIdMethod
        if (input == null || inject == null || setDisplay == null) {
            Log.w(TAG, "zoom-out: IInputManager/setDisplayId unavailable")
            return
        }
        if (!capturing || displayId != targetDisplayId) return

        val cx = w * 0.50f
        val cy = h * 0.52f
        val dxStart = w * 0.24f
        val dyStart = h * 0.14f
        val dxEnd = w * 0.06f
        val dyEnd = h * 0.035f

        val prop0 = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val prop1 = MotionEvent.PointerProperties().apply {
            id = 1
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val props1 = arrayOf(prop0)
        val props2 = arrayOf(prop0, prop1)

        fun coords(x: Float, y: Float) = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1.0f
            size = 1.0f
        }

        fun sendEvent(
            downTime: Long,
            eventTime: Long,
            action: Int,
            props: Array<MotionEvent.PointerProperties>,
            pointerCoords: Array<MotionEvent.PointerCoords>,
        ) {
            val ev = MotionEvent.obtain(
                downTime,
                eventTime,
                action,
                props.size,
                props,
                pointerCoords,
                0,
                0,
                1.0f,
                1.0f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
            try {
                setDisplay.invoke(ev, targetDisplayId)
                inject.invoke(input, ev, INJECT_INPUT_EVENT_MODE_ASYNC)
            } finally {
                ev.recycle()
            }
        }

        runCatching {
            val downTime = android.os.SystemClock.uptimeMillis()
            val start0 = coords(cx - dxStart, cy - dyStart)
            val start1 = coords(cx + dxStart, cy + dyStart)
            sendEvent(downTime, downTime, MotionEvent.ACTION_DOWN, props1, arrayOf(start0))
            sendEvent(
                downTime,
                downTime + 8L,
                MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                props2,
                arrayOf(start0, start1),
            )

            for (step in 1..ZOOM_OUT_STEPS) {
                Thread.sleep(ZOOM_OUT_STEP_DELAY_MS)
                val linear = step.toFloat() / ZOOM_OUT_STEPS.toFloat()
                // Ease-out curve for crisp, natural zoom without harsh fling velocity at lift.
                val eased = 1f - (1f - linear) * (1f - linear)
                val dx = dxStart + (dxEnd - dxStart) * eased
                val dy = dyStart + (dyEnd - dyStart) * eased
                val now = android.os.SystemClock.uptimeMillis()
                sendEvent(
                    downTime,
                    now,
                    MotionEvent.ACTION_MOVE,
                    props2,
                    arrayOf(coords(cx - dx, cy - dy), coords(cx + dx, cy + dy)),
                )
            }

            // Brief settle pause before lifting fingers prevents unwanted map fling inertia.
            Thread.sleep(ZOOM_OUT_SETTLE_MS)
            val end0 = coords(cx - dxEnd, cy - dyEnd)
            val end1 = coords(cx + dxEnd, cy + dyEnd)
            val upTime = android.os.SystemClock.uptimeMillis()
            sendEvent(
                downTime,
                upTime,
                MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                props2,
                arrayOf(end0, end1),
            )
            sendEvent(downTime, upTime + 8L, MotionEvent.ACTION_UP, props1, arrayOf(end0))
            Log.i(TAG, "zoom-out: injected 2-finger pinch on display $targetDisplayId (${w.toInt()}x${h.toInt()})")
        }.onFailure { err ->
            Log.w(TAG, "zoom-out: pinch injection failed: ${reason(err)}")
        }
    }

    /** Enforces fullscreen windowing mode & VD bounds without re-firing a launcher MAIN intent. */
    private fun enforceFullscreenBoundsOnly(
        taskId: Int,
        target: Int,
        info: TaskWindowInfo?,
    ) {
        val wmRc = runCatching {
            exec("am", "task", "set-windowing-mode", taskId.toString(), WINDOWING_MODE_FULLSCREEN.toString())
        }.getOrDefault(-1)
        val needsBoundsReset = info == null ||
            info.windowingMode != WINDOWING_MODE_FULLSCREEN ||
            info.bounds == null ||
            info.bounds.left != 0 ||
            info.bounds.top != 0 ||
            info.bounds.width() != virtualWidth ||
            info.bounds.height() != virtualHeight
        var clearRc = false
        var resizeRc = -1
        if (needsBoundsReset) {
            clearRc = clearTaskOverrideBounds(taskId)
            resizeRc = runCatching {
                exec(
                    "am", "task", "resize", taskId.toString(),
                    "0", "0", virtualWidth.toString(), virtualHeight.toString(),
                )
            }.getOrDefault(-1)
        }
        Log.i(
            TAG,
            "navigate: enforceFullscreenBoundsOnly task=$taskId display=$target wmRc=$wmRc " +
                "needsBoundsReset=$needsBoundsReset clearBounds=$clearRc resizeRc=$resizeRc",
        )
    }

    private val inputService: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "input")
            val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
            stub.methods.first { it.name == "asInterface" }.invoke(null, binder)
        }.onFailure { Log.w(TAG, "zoom-out: no IInputManager: ${reason(it)}") }.getOrNull()
    }

    private val injectInputEventMethod: java.lang.reflect.Method? by lazy {
        inputService?.javaClass?.methods?.firstOrNull {
            it.name == "injectInputEvent" &&
                it.parameterTypes.size == 2 &&
                it.parameterTypes[0] == InputEvent::class.java &&
                it.parameterTypes[1] == Int::class.javaPrimitiveType
        }
    }

    private val setEventDisplayIdMethod: java.lang.reflect.Method? by lazy {
        runCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
        }.onFailure { Log.w(TAG, "zoom-out: InputEvent.setDisplayId unavailable: ${reason(it)}") }.getOrNull()
    }

    /** Turn off the phone's physical panel when the user locks the phone during a KEEP_PANEL session. */
    private fun blankMainPanelWhilePromoted() {
        if (!capturing || displayId < 0) return
        ensureDashDisplayOn("panel_off")
        startHeartbeat()
        setMainDisplayPower(false)
        startPanelOffRetries()
        Log.i(TAG, "blanked main display panel while keeping display $displayId active")
    }

    /**
     * Put [component] on [target], **moving its existing task** rather than re-launching it.
     * `am start --display` only relocates apps that allow a fresh instance; a singleTask/singleInstance
     * app already running on display 0 (e.g. Google Maps mid-navigation) just gets refocused on display
     * 0, so the dash display stays empty (black) while the app flashes on the phone on unlock — exactly
     * the reported bug. Moving the root task (the `am display move-stack` primitive) relocates it
     * regardless of launch mode. Fall back to a fresh launch only when the app isn't running yet.
     *
     * Android 14–16 / One UI PiP guard: when Google Maps has an active route and the user unlocks
     * the phone, Android minimizes Maps into a pinned Picture-in-Picture (`WINDOWING_MODE_PINNED = 2`)
     * task with miniature bottom-right bounds. Moving a pinned task directly onto the VirtualDisplay
     * transfers its PiP crop/bounds into the VD. Always exit PiP first (expanding to fullscreen while
     * preserving the active route), re-query the fullscreen task ID, move it to the VD, and enforce
     * fullscreen windowing mode + bounds.
     */
    private fun relocateApp(component: String, target: Int) {
        val pkg = component.substringBefore('/')
        var current = runCatching { taskInfoForPackage(pkg) }
            .onFailure { Log.w(TAG, "relocate: task lookup failed for $pkg: ${reason(it)}") }
            .getOrNull()
        if (current != null) {
            Log.i(
                TAG,
                "relocate: before task=${current.taskId} ($pkg) display=${current.displayId} " +
                    "wm=${current.windowingMode} bounds=${current.bounds} -> target=$target",
            )
            if (target > Display.DEFAULT_DISPLAY &&
                (current.windowingMode == WINDOWING_MODE_PINNED || current.windowingMode == WINDOWING_MODE_FREEFORM)
            ) {
                current = exitPipBeforeMove(component, pkg, current) ?: current
            }
            val taskId = current.taskId
            val fromDisplay = current.displayId
            if (fromDisplay == target) {
                if (target > Display.DEFAULT_DISPLAY) {
                    enforceFullscreenOnVirtualDisplay(taskId, component, target, current)
                } else {
                    Log.i(TAG, "relocate: task $taskId ($pkg) already on display $target")
                }
                return
            }
            val rc = exec("am", "display", "move-stack", taskId.toString(), target.toString())
            if (target > Display.DEFAULT_DISPLAY) {
                val movedInfo = runCatching { taskInfoForPackage(pkg) }.getOrNull()
                enforceFullscreenOnVirtualDisplay(movedInfo?.taskId ?: taskId, component, target, movedInfo)
            }
            // Re-query where the task actually ended up: move-stack returns rc=0 even when a
            // singleInstance task refuses to move, so the landed display is the source of truth.
            val landed = runCatching { taskInfoForPackage(pkg) }.getOrNull()
            Log.i(
                TAG,
                "relocate: after task=$taskId ($pkg) display $fromDisplay -> $target (rc=$rc, " +
                    "landedDisplay=${landed?.displayId}, wm=${landed?.windowingMode}, bounds=${landed?.bounds})",
            )
        } else {
            val startRc = exec(
                "am", "start", "--display", target.toString(),
                "--windowingMode", WINDOWING_MODE_FULLSCREEN.toString(),
                "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-n", component,
            )
            // On Android 16 / One UI, cold-starting Google Maps or Waze via `am start --display`
            // can occasionally land on Display 0 (via a trampoline/singleTask launch) or start in a
            // non-fullscreen windowing mode. Poll briefly for the new task and relocate/fullscreen it
            // onto the target VirtualDisplay if needed.
            var launched: TaskWindowInfo? = null
            if (target > Display.DEFAULT_DISPLAY) {
                repeat(COLD_START_POLL_ATTEMPTS) {
                    runCatching { Thread.sleep(COLD_START_POLL_MS) }
                    launched = runCatching { taskInfoForPackage(pkg) }.getOrNull()
                    if (launched != null) return@repeat
                }
                if (launched == null) {
                    // Fallback: launch via launcher intent for the package in case activity alias changed.
                    exec("monkey", "-p", pkg, "-c", "android.intent.category.LAUNCHER", "1")
                    repeat(COLD_START_POLL_ATTEMPTS) {
                        runCatching { Thread.sleep(COLD_START_POLL_MS) }
                        launched = runCatching { taskInfoForPackage(pkg) }.getOrNull()
                        if (launched != null) return@repeat
                    }
                }
                val task = launched
                if (task != null) {
                    if (task.displayId != target) {
                        val moveRc = exec("am", "display", "move-stack", task.taskId.toString(), target.toString())
                        Log.i(TAG, "relocate: cold-start task ${task.taskId} ($pkg) landed on display ${task.displayId} -> moved to $target (rc=$moveRc)")
                    }
                    val settled = runCatching { taskInfoForPackage(pkg) }.getOrNull() ?: task
                    enforceFullscreenOnVirtualDisplay(settled.taskId, component, target, settled)
                }
            }
            Log.i(
                TAG,
                "relocate: cold-started $component on display $target (rc=$startRc, " +
                    "landedTask=${launched?.taskId}, landedDisplay=${launched?.displayId})",
            )
        }
    }

    private data class TaskWindowInfo(
        val taskId: Int,
        val displayId: Int,
        val windowingMode: Int,
        val bounds: Rect?,
    )

    /**
     * Expands a pinned (PiP) or freeform task back to fullscreen on its current display before
     * moving it to the VirtualDisplay so Android 16's Shell PiP TaskOrganizer releases the pinned
     * bounds cleanly without interrupting an active Google Maps navigation session.
     */
    private fun exitPipBeforeMove(
        component: String,
        pkg: String,
        pipTask: TaskWindowInfo,
    ): TaskWindowInfo? {
        Log.i(
            TAG,
            "relocate: exiting non-fullscreen wm=${pipTask.windowingMode} bounds=${pipTask.bounds} " +
                "for $pkg (task ${pipTask.taskId} on display ${pipTask.displayId}) before move",
        )
        // 1) Mirror launcher-tap intent (MAIN + RESET_TASK_IF_NEEDED + fullscreen windowingMode):
        //    this is the canonical path Google Maps / Android 14-16 Shell PiP handles to expand
        //    active navigation out of PiP without losing the route.
        val expandRc = runCatching {
            exec(
                "am", "start",
                "--display", pipTask.displayId.toString(),
                "--windowingMode", WINDOWING_MODE_FULLSCREEN.toString(),
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                "-f", "0x10200000", // FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                "-n", component,
            )
        }.getOrDefault(-1)

        var updated = awaitPipExit(pkg, PIP_EXIT_TIMEOUT_MS / 2)
        if (updated != null && (updated.windowingMode == WINDOWING_MODE_PINNED || updated.windowingMode == WINDOWING_MODE_FREEFORM)) {
            // 2) Fallback: explicitly request fullscreen windowing mode + clear override bounds + reorder to front.
            runCatching { exec("am", "task", "set-windowing-mode", updated.taskId.toString(), WINDOWING_MODE_FULLSCREEN.toString()) }
            clearTaskOverrideBounds(updated.taskId)
            runCatching {
                exec(
                    "am", "start",
                    "--display", updated.displayId.toString(),
                    "--windowingMode", WINDOWING_MODE_FULLSCREEN.toString(),
                    "-f", "0x10020000", // FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_REORDER_TO_FRONT
                    "-n", component,
                )
            }
            updated = awaitPipExit(pkg, PIP_EXIT_TIMEOUT_MS / 2)
        }
        Log.i(
            TAG,
            "relocate: pre-move PiP exit result (expandRc=$expandRc) -> " +
                "task=${updated?.taskId} display=${updated?.displayId} wm=${updated?.windowingMode} bounds=${updated?.bounds}",
        )
        return updated
    }

    private fun awaitPipExit(pkg: String, timeoutMs: Long): TaskWindowInfo? {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        var latest: TaskWindowInfo? = null
        while (true) {
            latest = runCatching { taskInfoForPackage(pkg) }.getOrNull()
            if (latest == null ||
                (latest.windowingMode != WINDOWING_MODE_PINNED && latest.windowingMode != WINDOWING_MODE_FREEFORM)
            ) {
                return latest
            }
            if (android.os.SystemClock.uptimeMillis() >= deadline) return latest
            runCatching { Thread.sleep(PIP_EXIT_POLL_MS) }
        }
    }

    /**
     * Forces fullscreen windowing mode and VirtualDisplay bounds after moving (or when re-promoting
     * an already-present task) so no residual PiP/freeform override bounds crop the rendered map.
     */
    private fun enforceFullscreenOnVirtualDisplay(
        taskId: Int,
        component: String,
        target: Int,
        info: TaskWindowInfo?,
    ) {
        val wmRc = runCatching {
            exec("am", "task", "set-windowing-mode", taskId.toString(), WINDOWING_MODE_FULLSCREEN.toString())
        }.getOrDefault(-1)

        val needsBoundsReset = info == null ||
            info.windowingMode != WINDOWING_MODE_FULLSCREEN ||
            info.bounds == null ||
            info.bounds.left != 0 ||
            info.bounds.top != 0 ||
            info.bounds.width() != virtualWidth ||
            info.bounds.height() != virtualHeight
        var clearRc = false
        var resizeRc = -1
        if (needsBoundsReset) {
            clearRc = clearTaskOverrideBounds(taskId)
            resizeRc = runCatching {
                exec(
                    "am", "task", "resize", taskId.toString(),
                    "0", "0", virtualWidth.toString(), virtualHeight.toString(),
                )
            }.getOrDefault(-1)
        }

        val frontRc = runCatching {
            exec(
                "am", "start",
                "--display", target.toString(),
                "--windowingMode", WINDOWING_MODE_FULLSCREEN.toString(),
                "-f", "0x10020000", // FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_REORDER_TO_FRONT
                "-n", component,
            )
        }.getOrDefault(-1)
        Log.i(
            TAG,
            "relocate: enforceFullscreen task=$taskId display=$target wmRc=$wmRc " +
                "needsBoundsReset=$needsBoundsReset clearBounds=$clearRc resizeRc=$resizeRc frontRc=$frontRc",
        )
    }

    /** Clears residual PiP/freeform override bounds via IActivityTaskManager.resizeTask(taskId, null, 0). */
    private fun clearTaskOverrideBounds(taskId: Int): Boolean = runCatching {
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
        val resize = atm.javaClass.methods.firstOrNull {
            it.name == "resizeTask" && it.parameterTypes.size == 3 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                it.parameterTypes[1] == Rect::class.java &&
                it.parameterTypes[2] == Int::class.javaPrimitiveType
        } ?: return false
        resize.invoke(atm, taskId, null, 0)
        true
    }.onFailure {
        Log.w(TAG, "relocate: clearTaskOverrideBounds failed for task $taskId: ${reason(it)}")
    }.getOrDefault(false)

    /** (rootTaskId, displayId) of [pkg]'s current task, or null if it isn't running. */
    private fun taskAndDisplayForPackage(pkg: String): Pair<Int, Int>? =
        taskInfoForPackage(pkg)?.let { it.taskId to it.displayId }

    /** Inspects root task ID, display, windowing mode (e.g. PiP=2), and bounds for [pkg]. */
    private fun taskInfoForPackage(pkg: String): TaskWindowInfo? {
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
        val infos = atm.javaClass.getMethod("getAllRootTaskInfos").invoke(atm) as List<*>
        for (info in infos) {
            info ?: continue
            val cls = info.javaClass
            val top = runCatching { cls.getField("topActivity").get(info) as? ComponentName }.getOrNull()
            val base = runCatching { cls.getField("baseActivity").get(info) as? ComponentName }.getOrNull()
            if (top?.packageName == pkg || base?.packageName == pkg) {
                val taskId = cls.getField("taskId").getInt(info)
                val dispId = cls.getField("displayId").getInt(info)
                val (wm, bounds) = extractWindowingAndBounds(info)
                return TaskWindowInfo(taskId = taskId, displayId = dispId, windowingMode = wm, bounds = bounds)
            }
        }
        return null
    }

    private fun extractWindowingAndBounds(rootTaskInfo: Any): Pair<Int, Rect?> {
        var wm = 0
        var bounds: Rect? = null
        runCatching {
            val config = rootTaskInfo.javaClass.getField("configuration").get(rootTaskInfo)
            if (config != null) {
                val winCfg = config.javaClass.getField("windowConfiguration").get(config)
                if (winCfg != null) {
                    wm = (winCfg.javaClass.getMethod("getWindowingMode").invoke(winCfg) as? Int) ?: 0
                    val b = winCfg.javaClass.getMethod("getBounds").invoke(winCfg) as? Rect
                    if (b != null) bounds = Rect(b)
                }
            }
        }
        if (bounds == null) {
            runCatching {
                val b = rootTaskInfo.javaClass.getField("bounds").get(rootTaskInfo) as? Rect
                if (b != null) bounds = Rect(b)
            }
        }
        return wm to bounds
    }

    /**
     * Keep the dash display's own display group from going idle while promoted. An
     * OWN_DISPLAY_GROUP/ALWAYS_UNLOCKED virtual display still powers OFF ~10s after the phone screen
     * turns off unless something keeps poking it — exactly scrcpy's `--keep-active`. We call
     * IPowerManager.userActivity(displayId, …) every few seconds, which resets *that group's* sleep
     * timer without waking the main screen, so the dash keeps rendering with the phone locked.
     */
    private fun startHeartbeat() {
        if (keepAlive != null) return
        val pm = powerService
        val m = userActivity
        if (pm == null || m == null) {
            Log.w(TAG, "keep-alive: userActivity unavailable — dash will black out ~10s after lock")
            return
        }
        keepAlive = Thread {
            Log.i(TAG, "keep-alive: started for display $displayId")
            while (capturing && displayId >= 0) {
                runCatching { m.invoke(pm, displayId, android.os.SystemClock.uptimeMillis(), 0, 0) }
                    .onFailure { Log.w(TAG, "keep-alive: userActivity failed: ${it.message}") }
                // Backstop for a missed DisplayListener callback.
                if (!isDisplayOn()) requestRecovery("keep-alive")
                // Detect if the user pulled the promoted map app back to Display 0 (unlocked phone)
                // or closed it so the TFT returns cleanly to LAUNCHER instead of freezing a stale frame.
                val activeComp = lastComponent
                val elapsedSincePromote = android.os.SystemClock.uptimeMillis() - promotedAtMs
                if (capturing && activeComp != null && elapsedSincePromote >= DETACH_GRACE_MS &&
                    !recoveryPending.get() && isDisplayOn()
                ) {
                    val pkg = activeComp.substringBefore('/')
                    val taskLookup = runCatching { taskAndDisplayForPackage(pkg) }
                    if (taskLookup.isSuccess) {
                        val currentDisplay = taskLookup.getOrNull()?.second
                        if (currentDisplay != displayId) {
                            Log.i(TAG, "keep-alive: $pkg left display $displayId (now on=$currentDisplay); signaling APP_DETACHED")
                            capturing = false
                            lastComponent = null
                            latestJpeg = null
                            detachedSeq++
                            break
                        }
                    }
                }
                try { Thread.sleep(KEEP_ALIVE_MS) } catch (_: InterruptedException) { break }
            }
            Log.i(TAG, "keep-alive: stopped")
        }.apply { isDaemon = true; start() }
    }

    private fun stopHeartbeat() {
        keepAlive?.interrupt()
        keepAlive = null
    }

    private fun isPoweredOff(state: Int) =
        state == Display.STATE_OFF || state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND

    private fun isDisplayOn(): Boolean {
        if (displayCallback?.paused == true) return false
        val state = runCatching { display?.display?.state }.getOrNull() ?: return false
        return !isPoweredOff(state)
    }

    /** One per VirtualDisplay, so late callbacks from a replaced display can't touch the current one. */
    private class DashDisplayCallback : VirtualDisplay.Callback() {
        @Volatile var paused = false

        override fun onPaused() {
            paused = true
            if (this !== displayCallback) return
            Log.w(TAG, "power: display $displayId paused (powered OFF)")
            if (capturing) requestRecovery("display paused")
        }

        override fun onResumed() {
            paused = false
            if (this === displayCallback) Log.i(TAG, "power: display $displayId resumed")
        }
    }

    private fun awaitDisplayOn(timeoutMs: Long): Boolean {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            if (isDisplayOn()) return true
            Thread.sleep(50)
        }
        return isDisplayOn()
    }

    private val dashDisplayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id != displayId || !capturing) return
            val state = runCatching { display?.display?.state }.getOrNull() ?: return
            if (isPoweredOff(state)) {
                Log.w(TAG, "power: display $id went to state $state while promoted")
                requestRecovery("display listener")
            }
        }
    }

    /** Run [ensureDashDisplayOn] off the main looper (it blocks and execs `am`), coalescing requests. */
    private fun requestRecovery(reason: String) {
        val handler = powerHandler ?: return
        if (!recoveryPending.compareAndSet(false, true)) return
        handler.post {
            try {
                if (capturing) ensureDashDisplayOn(reason)
            } finally {
                recoveryPending.set(false)
            }
        }
    }

    /**
     * Make sure the dash display is powered ON and pinned awake. Android 14 gives the
     * OWN_DISPLAY_GROUP display its own power group: once that group's idle timeout passes (the phone
     * was in use unlocked, so nothing poked it) it dozes, `DisplayPowerController` turns the display
     * OFF, and nothing on 14 can wake it again — `wakeUp()` only wakes the default group and
     * `userActivity()` is ignored for a sleeping group. A newly created display group always starts
     * awake, so when waking fails we replace the display.
     */
    private fun ensureDashDisplayOn(reason: String): Boolean = synchronized(displayLock) {
        if (displayId < 0) return false
        if (pendingDisplayRebuild) {
            Log.i(TAG, "power: rebuilding display $displayId for deferred geometry ${virtualWidth}x$virtualHeight ($reason)")
            pendingDisplayRebuild = false
            val rebuilt = recreateDisplay()
            if (!rebuilt) pendingDisplayRebuild = true
            return rebuilt
        }
        if (isDisplayOn()) {
            holdDashAwake()
            return true
        }
        holdDashAwake(rearm = true) // ACQUIRE_CAUSES_WAKEUP only fires on acquire
        wakeDisplay(displayId)
        if (awaitDisplayOn(DISPLAY_ON_WAIT_MS)) {
            Log.i(TAG, "power: display $displayId woke ($reason)")
            return true
        }
        val state = runCatching { display?.display?.state }.getOrNull()
        Log.w(TAG, "power: display $displayId stuck in state $state ($reason); recreating")
        recreateDisplay()
    }

    /**
     * Swap in a fresh trusted display backed by a **brand-new ImageReader** (never recycling a
     * detached Surface across VirtualDisplays, which can stall BufferQueue delivery on Android 16).
     * The promoted task is moved before the old display is released — releasing first would bounce
     * it onto the phone screen.
     */
    private fun recreateDisplay(): Boolean {
        val dm = displayManager ?: return false
        val old = display ?: return false
        val oldReader = captureReader
        val handler = captureHandler ?: return false
        releaseDashWakeLock()
        val newReader = runCatching {
            ImageReader.newInstance(virtualWidth, virtualHeight, PixelFormat.RGBA_8888, 2).apply {
                setOnImageAvailableListener({ ir -> onImage(ir) }, handler)
            }
        }.getOrElse {
            Log.e(TAG, "power: failed to allocate fresh ImageReader (${virtualWidth}x$virtualHeight)", it)
            return false
        }
        val fresh = runCatching {
            createDashDisplay(dm, "pillion-dash", virtualWidth, virtualHeight, virtualDpi, newReader.surface)
        }.getOrElse {
            Log.e(TAG, "power: recreate failed; keeping display $displayId", it)
            runCatching { newReader.close() }
            return false
        }
        val oldId = displayId
        captureReader = newReader
        display = fresh
        displayId = fresh.display.displayId
        latestJpeg = null
        holdDashAwake()
        val component = lastComponent
        if (capturing && component != null) relocateApp(component, displayId)
        runCatching { old.surface = null }
        runCatching { old.release() }
        runCatching { oldReader?.close() }
        val on = awaitDisplayOn(DISPLAY_ON_WAIT_MS)
        Log.i(TAG, "power: display $oldId replaced by $displayId with fresh ImageReader (${virtualWidth}x$virtualHeight, on=$on)")
        return on
    }

    /**
     * Hold a screen wake lock bound to the dash display. It keeps the dash's power group from idling
     * out while promoted without touching the phone's own group, and with [rearm] re-acquires it so
     * ACQUIRE_CAUSES_WAKEUP gets another chance to wake a dozing group.
     */
    private fun holdDashAwake(rearm: Boolean = false) {
        if (dashWakeLock != null && !rearm) return
        releaseDashWakeLock()
        val pm = powerService ?: return
        val acquire = acquireWakeLock ?: run {
            Log.w(TAG, "power: no display-bound acquireWakeLock")
            return
        }
        val token = Binder()
        val id = displayId
        val args = Array<Any?>(acquire.parameterTypes.size) { i ->
            when (i) {
                0 -> token
                1 -> DASH_WAKE_LOCK_FLAGS
                2 -> "pillion:dash"
                3 -> SHELL_PACKAGE
                6 -> id
                else -> null
            }
        }
        runCatching { acquire.invoke(pm, *args) }
            .onSuccess {
                dashWakeLock = token
                Log.i(TAG, "power: screen wake lock held on display $id")
            }
            .onFailure { Log.w(TAG, "power: acquireWakeLock failed: ${reason(it)}") }
    }

    /**
     * Put the dash's power group to sleep while it is idle. A new group starts awake and the
     * keep-alive leaves it awake after DEMOTE; if the phone is locked meanwhile, only the phone's
     * group dozes, and when the dash group later times out Android 14 never finishes the
     * Awake→Dozing transition (it waits for a doze wake lock that never comes), so SCREEN_OFF
     * — and with it PROMOTE — is held back until the next wake-up.
     */
    private fun sleepDashGroup(reason: String) {
        val pm = powerService ?: return
        val m = goToSleepWithDisplayId ?: return
        val id = displayId
        if (id < 0) return
        runCatching { m.invoke(pm, id, android.os.SystemClock.uptimeMillis(), GO_TO_SLEEP_REASON_APPLICATION, GO_TO_SLEEP_FLAG_NO_DOZE) }
            .onSuccess { Log.i(TAG, "power: display $id group put to sleep ($reason)") }
            .onFailure { Log.w(TAG, "power: goToSleepWithDisplayId failed: ${reason(it)}") }
    }

    private fun awaitMainDisplayOn(timeoutMs: Long): Boolean {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val state = runCatching { displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.state }.getOrNull()
            if (state == Display.STATE_ON) return true
            if (android.os.SystemClock.uptimeMillis() >= deadline) return false
            Thread.sleep(50)
        }
    }

    private val goToSleepWithDisplayId: java.lang.reflect.Method? by lazy {
        powerService?.javaClass?.methods?.firstOrNull {
            it.name == "goToSleepWithDisplayId" && it.parameterTypes.size == 4
        }
    }

    private fun releaseDashWakeLock() {
        val token = dashWakeLock ?: return
        dashWakeLock = null
        val pm = powerService ?: return
        runCatching { releaseWakeLock?.invoke(pm, token, 0) }
            .onFailure { Log.w(TAG, "power: releaseWakeLock failed: ${reason(it)}") }
    }

    /** acquireWakeLock(IBinder, int flags, String tag, String pkg, WorkSource, String historyTag,
     *  int displayId[, IWakeLockCallback]) — API 31+; older shapes have no displayId. */
    private val acquireWakeLock: java.lang.reflect.Method? by lazy {
        powerService?.javaClass?.methods?.firstOrNull {
            it.name == "acquireWakeLock" && it.parameterTypes.size >= 7 &&
                it.parameterTypes[0] == IBinder::class.java &&
                it.parameterTypes[6] == Int::class.javaPrimitiveType
        }
    }

    private val releaseWakeLock: java.lang.reflect.Method? by lazy {
        powerService?.javaClass?.methods?.firstOrNull {
            it.name == "releaseWakeLock" && it.parameterTypes.size == 2 &&
                it.parameterTypes[0] == IBinder::class.java
        }
    }

    /**
     * On Android 16, wakeUpWithDisplayId() may still be finishing its normal display-on transition
     * when the first panel-off request runs, so PowerManager can turn display 0 back on a few hundred
     * milliseconds later. Retry after the wake settles; the virtual display keeps rendering.
     */
    private fun startPanelOffRetries() {
        panelOffRetry?.interrupt()
        val retry = Thread {
            var elapsed = 0L
            for (delay in PANEL_OFF_RETRY_DELAYS_MS) {
                try {
                    val sleepMs = delay - elapsed
                    if (sleepMs > 0) Thread.sleep(sleepMs)
                } catch (_: InterruptedException) {
                    break
                }
                elapsed = delay
                if (!capturing) break
                Log.i(TAG, "panel: retrying main display OFF after ${delay}ms")
                setMainDisplayPower(false)
            }
            if (panelOffRetry === Thread.currentThread()) panelOffRetry = null
        }.apply { isDaemon = true }
        panelOffRetry = retry
        retry.start()
    }

    private fun stopPanelOffRetries() {
        panelOffRetry?.interrupt()
        panelOffRetry = null
    }

    /** Wake the dash display group from sleep/doze. userActivity only resets the idle timer; it
     *  cannot wake a sleeping group, so Android 14+ needs wakeUpWithDisplayId() here. */
    private fun wakeDisplay(displayId: Int) {
        val pm = powerService ?: return
        val perDisplay = pm.javaClass.methods.firstOrNull {
            it.name == "wakeUpWithDisplayId" && it.parameterTypes.any { t -> t == Int::class.javaPrimitiveType }
        }
        // Plain wakeUp() only wakes the phone's own group (lighting its panel), never the dash's.
        if (perDisplay == null && displayId != 0) return
        val m = perDisplay ?: pm.javaClass.methods.firstOrNull { it.name == "wakeUp" } ?: run {
            Log.w(TAG, "wake: no wakeUp method"); return
        }
        runCatching {
            m.invoke(pm, *wakeArgs(m, displayId))
            Log.i(TAG, "wake: requested ${m.name} for display $displayId")
        }.onFailure { Log.w(TAG, "wake: wakeUp failed: ${reason(it)}") }
    }

    private fun wakeArgs(method: java.lang.reflect.Method, displayId: Int): Array<Any?> {
        val strings = mutableListOf("pillion-dash", SHELL_PACKAGE)
        val last = method.parameterTypes.lastIndex
        return method.parameterTypes.mapIndexed { i, t ->
            when {
                t == Long::class.javaPrimitiveType -> android.os.SystemClock.uptimeMillis()
                t == Int::class.javaPrimitiveType ->
                    if (method.name == "wakeUpWithDisplayId" && i == last) displayId else 0
                t == String::class.java -> strings.removeFirstOrNull() ?: SHELL_PACKAGE
                else -> null
            }
        }.toTypedArray()
    }

    /** IPowerManager binder, for the per-display userActivity heartbeat (shell uid holds DEVICE_POWER). */
    private val powerService: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "power")
            val stub = Class.forName("android.os.IPowerManager\$Stub")
            stub.methods.first { it.name == "asInterface" }.invoke(null, binder)
        }.onFailure { Log.w(TAG, "keep-alive: no IPowerManager: ${it.message}") }.getOrNull()
    }

    /** API 31+ overload: userActivity(int displayId, long time, int event, int flags). */
    private val userActivity: java.lang.reflect.Method? by lazy {
        powerService?.javaClass?.methods?.firstOrNull {
            it.name == "userActivity" && it.parameterTypes.size == 4 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                it.parameterTypes[1] == Long::class.javaPrimitiveType
        }
    }

    private const val GO_TO_SLEEP_REASON_APPLICATION = 0
    private const val GO_TO_SLEEP_FLAG_NO_DOZE = 1 shl 0

    private const val POWER_MODE_OFF = 0
    private const val POWER_MODE_NORMAL = 2
    private const val DISPLAY_STATE_OFF = 1
    private const val DISPLAY_STATE_ON = 2

    /**
     * Blank (or restore) the PHONE's main panel without sleeping the device — scrcpy's `--turn-screen-off`.
     * The dash needs the device to stay interactive (so its display group keeps rendering, kept alive by
     * [startHeartbeat]); pressing POWER would truly sleep the device and kill the dash. So instead we
     * turn just display 0's panel off at the SurfaceFlinger level: the phone looks off, the system stays
     * awake, and the dash keeps rendering. Restored on demote/shutdown.
     */
    private fun setMainDisplayPower(on: Boolean) {
        // Try the real panel-off APIs only. Brightness-0 dimming was removed because it doesn't truly
        // turn the screen off. On some builds these hidden APIs are unavailable or rejected; when that
        // happens there is no app-only way to force a real panel-off state.
        // Primary: SurfaceControl.setDisplayPowerMode(token, mode) — actually blanks the panel at the
        // SurfaceFlinger level while the system stays awake (scrcpy's --turn-screen-off).
        val token = mainDisplayToken()
        if (token != null) {
            val ok = runCatching {
                val sc = Class.forName("android.view.SurfaceControl")
                sc.getMethod("setDisplayPowerMode", android.os.IBinder::class.java, Int::class.javaPrimitiveType)
                    .invoke(null, token, if (on) POWER_MODE_NORMAL else POWER_MODE_OFF)
            }.onFailure { Log.w(TAG, "panel: setDisplayPowerMode: ${reason(it)}") }.isSuccess
            if (ok) { Log.i(TAG, "panel: main display ${if (on) "ON" else "OFF"} (setDisplayPowerMode)"); return }
        }
        // Fallback: IDisplayManager.requestDisplayPower (Android 15+) — may be a no-op on some builds.
        val dm = displayManagerService
        val req = dm?.javaClass?.methods?.firstOrNull {
            it.name == "requestDisplayPower" && it.parameterTypes.size == 2 &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType
        }
        if (dm != null && req != null) {
            runCatching {
                val arg = if (req.parameterTypes[1] == Boolean::class.javaPrimitiveType) {
                    on
                } else if (on) {
                    DISPLAY_STATE_ON
                } else {
                    DISPLAY_STATE_OFF
                }
                req.invoke(dm, 0, arg) as? Boolean
            }.onSuccess { accepted ->
                if (accepted == false) {
                    Log.w(TAG, "panel: requestDisplayPower returned false for ${if (on) "ON" else "OFF"}")
                } else {
                    Log.i(TAG, "panel: main display ${if (on) "ON" else "OFF"} (requestDisplayPower)")
                }
            }
                .onFailure { Log.w(TAG, "panel: requestDisplayPower: ${reason(it)}") }
        } else {
            Log.w(TAG, "panel: no way to set main display power")
        }
    }

    /**
     * com.android.server.display.DisplayControl, loaded + linked so its **native** getPhysicalDisplay*
     * methods resolve from a bare app_process. Android 14+ moved those methods here from SurfaceControl.
     *
     * The naive approach — `Class.forName(...)` on the boot/app classloader + `System.loadLibrary` —
     * fails with UnsatisfiedLinkError: RegisterNatives binds the JNI methods to whichever classloader
     * loaded the *library*, which isn't the one that loaded DisplayControl. scrcpy's fix, replicated
     * here: load DisplayControl through a classloader built from $SYSTEMSERVERCLASSPATH, then load the
     * library via the private `Runtime.loadLibrary0(Class, String)` passing that same class — so the
     * natives register against it. Computed once, then reused for every panel-power call.
     */
    private val displayControlClass: Class<*>? by lazy {
        runCatching {
            val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
            val createClassLoader = factory.getDeclaredMethod(
                "createClassLoader",
                String::class.java, String::class.java, String::class.java, ClassLoader::class.java,
                Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java,
            )
            val systemServerClasspath = System.getenv("SYSTEMSERVERCLASSPATH")
                ?: error("SYSTEMSERVERCLASSPATH unset")
            val loader = createClassLoader.invoke(
                null, systemServerClasspath, null, null, ClassLoader.getSystemClassLoader(), 0, true, null,
            ) as ClassLoader
            val dc = loader.loadClass("com.android.server.display.DisplayControl")
            linkAndroidServers(dc)
            Log.i(TAG, "panel: DisplayControl linked via SYSTEMSERVERCLASSPATH classloader")
            dc
        }.onFailure { Log.w(TAG, "panel: DisplayControl init failed: ${reason(it)}") }.getOrNull()
    }

    /**
     * Load libandroid_servers and register its natives against [dc]'s classloader. lint flags
     * `loadLibrary0` as a blocked non-SDK API for normal apps, but the helper runs as the **shell uid**
     * (app_process), which is exempt from the hidden-API blacklist — same as scrcpy — so the reflection
     * succeeds at runtime. Hence the suppression.
     */
    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "PrivateApi")
    private fun linkAndroidServers(dc: Class<*>) {
        val rt = Runtime.getRuntime()
        // loadLibrary0(Class, String) on API 34+; fall back to (ClassLoader, String) on older shapes.
        val linked = runCatching {
            Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
                .apply { isAccessible = true }
                .invoke(rt, dc, "android_servers")
        }.recoverCatching {
            Runtime::class.java.getDeclaredMethod("loadLibrary0", ClassLoader::class.java, String::class.java)
                .apply { isAccessible = true }
                .invoke(rt, dc.classLoader, "android_servers")
        }
        check(linked.isSuccess) { "loadLibrary0 failed: ${reason(linked.exceptionOrNull()!!)}" }
    }

    /** IDisplayManager binder, for requestDisplayPower (Android 15+). */
    private val displayManagerService: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "display")
            val stub = Class.forName("android.hardware.display.IDisplayManager\$Stub")
            stub.methods.first { it.name == "asInterface" }.invoke(null, binder)
        }.onFailure { Log.w(TAG, "panel: no IDisplayManager: ${reason(it)}") }.getOrNull()
    }

    /**
     * The main physical display's SurfaceControl token. On Android 14+ the getPhysicalDisplay* methods
     * moved off SurfaceControl into com.android.server.display.DisplayControl (in SYSTEMSERVERCLASSPATH,
     * not our boot classpath), so load that with a dedicated classloader; fall back to SurfaceControl on
     * older builds.
     */
    private fun mainDisplayToken(): android.os.IBinder? {
        val sc = Class.forName("android.view.SurfaceControl")
        // 1) SurfaceControl.getInternalDisplayToken() — simplest, API 29+.
        runCatching {
            return sc.getMethod("getInternalDisplayToken").invoke(null) as android.os.IBinder
        }.onFailure { Log.w(TAG, "panel: getInternalDisplayToken: ${reason(it)}") }
        // 2) SurfaceControl.getPhysicalDisplayIds/Token — pre-14 and some 14+.
        runCatching {
            val ids = sc.getMethod("getPhysicalDisplayIds").invoke(null) as LongArray
            val getToken = sc.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
            return getToken.invoke(null, ids.first()) as android.os.IBinder
        }.onFailure { Log.w(TAG, "panel: SurfaceControl physical token: ${reason(it)}") }
        // 3) Android 14+: methods moved to com.android.server.display.DisplayControl, whose native
        // getPhysicalDisplay* methods only resolve when the class + libandroid_servers are loaded
        // together via the SYSTEMSERVERCLASSPATH classloader (see [displayControlClass]).
        runCatching {
            val dc = displayControlClass ?: error("DisplayControl unavailable")
            val ids = dc.getMethod("getPhysicalDisplayIds").apply { isAccessible = true }
                .invoke(null) as LongArray
            val getToken = dc.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
            return getToken.invoke(null, ids.first()) as android.os.IBinder
        }.onFailure { Log.w(TAG, "panel: DisplayControl token: ${reason(it)}") }
        return null
    }

    /** Unwrap reflection wrappers so the real cause shows in logcat. */
    private fun reason(t: Throwable): String {
        val c = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t.cause ?: t
        return "${c.javaClass.simpleName}: ${c.message}"
    }

    /** Release the trusted display and exit. Process death drops the display token, so System.exit
     *  is enough; the app sends QUIT over loopback when the session ends (the helper is detached and
     *  would otherwise outlive the app). */
    private fun shutdown() {
        Log.i(TAG, "shutdown requested; releasing display and exiting (capturing=$capturing, lastComponent=$lastComponent)")
        cancelPendingMapsRecenter()
        if (capturing || lastComponent != null) {
            runCatching { demoteApp() }
        } else {
            // Nothing was promoted: exit cleanly without calling wakePhoneViaKeyEvent() or
            // sleepDashGroup(), which otherwise briefly blanks Display 0 on Android 16 / One UI.
            stopPanelOffRetries()
            stopHeartbeat()
            releaseDashWakeLock()
        }
        System.exit(0)
    }

    /** Move the app back to the phone and stop encoding (phone unlocked). */
    private fun demoteApp() {
        cancelPendingMapsRecenter()
        capturing = false
        hadNonEmptyFrame = false
        consecutiveEmptyFrames = 0
        stopPanelOffRetries()
        stopHeartbeat()
        latestJpeg = null
        val component = lastComponent
        lastComponent = null
        component?.let {
            // Avoid relaunching an absent app during a power-button return.
            if (runCatching { taskAndDisplayForPackage(it.substringBefore('/')) }.getOrNull() != null) {
                relocateApp(it, 0)
            } else {
                Log.i(TAG, "demote: task absent; skip app launch")
            }
        }
        // v40: system wake is required. Direct SurfaceFlinger panel ON can leave the
        // power-group state and physical panel out of sync after pressing POWER.
        wakePhoneViaKeyEvent()
        // Trial: restore the physical panel after waking Android to avoid black-but-interactive state.
        setMainDisplayPower(true)
        // Only after the phone's own group is awake: dropping it first can flip the device
        // non-interactive, and the app would read that SCREEN_OFF as a fresh lock and re-promote.
        releaseDashWakeLock()
        // Same ordering constraint: only once the phone's own panel is on.
        if (awaitMainDisplayOn(2_000)) sleepDashGroup("demoted")
        else Log.w(TAG, "power: main display not ON after demote; leaving dash group awake")
        Log.i(TAG, "demoted to phone; requested system wake and panel ON")
    }

    private fun wakePhoneViaKeyEvent() {
        val rc = exec("input", "keyevent", "224") // KEYCODE_WAKEUP
        if (rc == 0) {
            Log.i(TAG, "wake: KEYCODE_WAKEUP injected")
        } else {
            Log.w(TAG, "wake: KEYCODE_WAKEUP failed rc=$rc; fallback to panel restore")
            wakeDisplay(0)
            setMainDisplayPower(true)
        }
    }

    private fun toJpeg(image: Image): ByteArray {
        val imgW = image.width
        val imgH = image.height
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * imgW
        val paddedWidth = imgW + if (pixelStride > 0 && rowPadding > 0) rowPadding / pixelStride else 0
        val padded = Bitmap.createBitmap(
            paddedWidth,
            imgH,
            Bitmap.Config.ARGB_8888,
        )
        padded.copyPixelsFromBuffer(plane.buffer)
        val bitmap = if (paddedWidth == imgW) {
            padded
        } else {
            Bitmap.createBitmap(padded, 0, 0, imgW, imgH)
        }
        val usableWidth = outputWidth - margins.left
        val usableHeight = outputHeight - margins.bottom
        val scaled = if (bitmap.width == usableWidth && bitmap.height == usableHeight) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, usableWidth, usableHeight, true)
        }
        val output = if (margins.left == 0 && margins.bottom == 0) {
            scaled
        } else {
            Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888).also { target ->
                val canvas = Canvas(target)
                canvas.drawColor(marginColor.argb)
                canvas.drawBitmap(scaled, margins.left.toFloat(), 0f, null)
            }
        }
        val out = ByteArrayOutputStream()
        output.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (output !== scaled) output.recycle()
        if (scaled !== bitmap) scaled.recycle()
        if (bitmap !== padded) bitmap.recycle()
        padded.recycle()
        return out.toByteArray()
    }

    private fun logEncodeStats(bytes: Int, encodeMs: Long) {
        val now = System.currentTimeMillis()
        if (encodeWindowStartMs == 0L) encodeWindowStartMs = now
        encodeFrames++
        encodeBytes += bytes.toLong()
        encodeMsTotal += encodeMs
        if (encodeMs > encodeMsMax) encodeMsMax = encodeMs
        val elapsed = now - encodeWindowStartMs
        if (elapsed >= 1000L) {
            val avgKb = if (encodeFrames > 0) encodeBytes / encodeFrames / 1024 else 0L
            val avgEncodeMs = if (encodeFrames > 0) encodeMsTotal / encodeFrames else 0L
            Log.i(
                TAG,
                "encode: $encodeFrames frames, $avgKb KB/frame, " +
                    "$avgEncodeMs ms avg/${encodeMsMax} ms max",
            )
            encodeWindowStartMs = now
            encodeFrames = 0
            encodeBytes = 0L
            encodeMsTotal = 0L
            encodeMsMax = 0L
        }
    }

    /** A system Context with no Application — the only way to get one in a bare app_process. */
    private fun systemContext(): Context {
        val activityThread = Class.forName("android.app.ActivityThread")
        val systemMain = activityThread.getMethod("systemMain").invoke(null)
        return activityThread.getMethod("getSystemContext").invoke(systemMain) as Context
    }

    /**
     * Create a trusted virtual display. The public [createVirtualDisplay] only accepts a flags int on
     * a [DisplayManager] instance built with a Context (its constructor is @hide), so we build one via
     * reflection — exactly what scrcpy does. The system grants the trusted/public flags because our
     * process runs as the shell uid (presented by [ShellContext]).
     */
    private fun createTrustedVirtualDisplay(
        context: Context, name: String, width: Int, height: Int, dpi: Int, surface: Surface,
    ): VirtualDisplay {
        val dmClass = android.hardware.display.DisplayManager::class.java
        val ctor = dmClass.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }
        val dm = ctor.newInstance(context)
        displayManager = dm
        return createDashDisplay(dm, name, width, height, dpi, surface)
    }

    private fun createDashDisplay(
        dm: android.hardware.display.DisplayManager, name: String, width: Int, height: Int, dpi: Int, surface: Surface,
    ): VirtualDisplay {
        // Installed before creation: the first onPaused/onResumed can arrive before we return.
        val previous = displayCallback
        val callback = DashDisplayCallback()
        displayCallback = callback
        return try {
            dm.createVirtualDisplay(name, width, height, dpi, surface, FLAGS, callback, Handler(Looper.getMainLooper()))
        } catch (t: Throwable) {
            displayCallback = previous
            throw t
        }
    }

    private fun exec(vararg command: String): Int {
        val process = Runtime.getRuntime().exec(command)
        process.inputStream.bufferedReader().readText()
        process.errorStream.bufferedReader().readText()
        return process.waitFor()
    }

    private const val SHELL_UID = 2000
    private const val SHELL_PACKAGE = "com.android.shell"

    /** Reports the shell identity so framework ownership checks pass. Mirrors scrcpy's FakeContext. */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL_PACKAGE
        override fun getOpPackageName(): String = SHELL_PACKAGE

        @TargetApi(31)
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(SHELL_UID).setPackageName(SHELL_PACKAGE).build()
    }
}
