package app.pillion

import app.pillion.core.ByteChannel
import app.pillion.core.MirrorEngine
import app.pillion.core.MirrorState
import app.pillion.core.ScreenSource
import app.pillion.core.nowMs
import app.pillion.core.sleepMs
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.PDT_VALUE
import app.pillion.protocol.ServiceType
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel

private class FailingChannel : ByteChannel {
    @Volatile var attempts = 0
    override fun open(): Unit {
        attempts++
        throw RuntimeException("bike off")
    }
    override fun write(bytes: ByteArray) {}
    override fun read(buffer: ByteArray): Int = -1
    override fun close() {}
}

private class NoScreen : ScreenSource {
    override fun start() {}
    override fun latestFrame(): ByteArray? = null
    override fun stop() {}
}



/** Feeds the normal handshake, then holds the connection open without receiving any image. */
private class LiveButSilentChannel : ByteChannel {
    private val inbound =
        NaviLiteCodec.build(6, ServiceType.ESN_UPDATE, 0, byteArrayOf()) +
        NaviLiteCodec.build(6, ServiceType.SEC_DATA, 1, ByteArray(16) { (it + 1).toByte() })
    private var offset = 0

    @Volatile var opened = false
    @Volatile var closed = false
    @Volatile var openCount = 0

    override fun open() {
        opened = true
        openCount++
    }

    override fun write(bytes: ByteArray) {}

    override fun read(buffer: ByteArray): Int {
        if (closed) return -1
        if (offset < inbound.size) {
            val size = minOf(buffer.size, inbound.size - offset)
            inbound.copyInto(buffer, 0, offset, offset + size)
            offset += size
            return size
        }
        while (!closed) sleepMs(10)
        return -1
    }

    override fun close() {
        closed = true
    }
}

private class SilentScreen : ScreenSource {
    @Volatile var polls = 0
    @Volatile var released = false

    override fun start() {}
    override fun latestFrame(): ByteArray? {
        polls++
        return null
    }
    override fun stop() { released = true }
}

private class DelayedOpenChannel : ByteChannel {
    @Volatile var enteringOpen = false
    @Volatile var allowOpenToFinish = false
    @Volatile var closeCount = 0
    @Volatile var readCount = 0

    override fun open() {
        enteringOpen = true
        while (!allowOpenToFinish) sleepMs(10)
    }
    override fun write(bytes: ByteArray) {}
    override fun read(buffer: ByteArray): Int {
        readCount++
        return -1
    }
    override fun close() { closeCount++ }
}

private fun awaitMirrorCondition(maxMs: Long = 5000, condition: () -> Boolean): Boolean {
    val deadline = nowMs() + maxMs
    while (!condition() && nowMs() < deadline) sleepMs(10)
    return condition()
}

/** The CCU is initially off, then powers on and completes an ordinary handshake. */
private class BikePowersOnChannel(private val failuresBeforeSuccess: Int) : ByteChannel {
    private val connectedChannel = LiveButSilentChannel()
    @Volatile var openCount = 0
    @Volatile private var connected = false

    override fun open() {
        openCount++
        if (openCount <= failuresBeforeSuccess) throw RuntimeException("bike still off")
        connectedChannel.open()
        connected = true
    }

    override fun write(bytes: ByteArray) = connectedChannel.write(bytes)
    override fun read(buffer: ByteArray): Int = connectedChannel.read(buffer)
    override fun close() {
        if (connected) connectedChannel.close()
    }
}

/** First connection receives ESN_UPDATE but never SEC_DATA; the retry authenticates. */
private class StalledHandshakeThenRecoveredChannel : ByteChannel {
    private val esn = NaviLiteCodec.build(6, ServiceType.ESN_UPDATE, 0, byteArrayOf())
    private val auth = esn +
        NaviLiteCodec.build(6, ServiceType.SEC_DATA, 1, ByteArray(16) { (it + 1).toByte() })
    @Volatile var openCount = 0
    @Volatile var closeCount = 0
    private var offset = 0
    @Volatile private var connectionClosed = true

    override fun open() {
        openCount++
        offset = 0
        connectionClosed = false
    }

    override fun write(bytes: ByteArray) {}

    override fun read(buffer: ByteArray): Int {
        val inbound = if (openCount == 1) esn else auth
        if (connectionClosed) return -1
        if (offset < inbound.size) {
            val n = minOf(buffer.size, inbound.size - offset)
            inbound.copyInto(buffer, 0, offset, offset + n)
            offset += n
            return n
        }
        while (!connectionClosed) sleepMs(10)
        return -1
    }

    override fun close() {
        closeCount++
        connectionClosed = true
    }
}

class MirrorEngineTest {
    @Test
    fun vd_stalled_sec_data_times_out_then_reauthenticates_on_a_fresh_connection() {
        val job = Job()
        val channel = StalledHandshakeThenRecoveredChannel()
        val screen = SilentScreen()
        val engine = MirrorEngine(channel, screen, retryInitialConnection = true)
        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitMirrorCondition(9500) { screen.polls > 2 },
                "VD failed to recover from stalled SEC_DATA handshake")
            assertEquals(2, channel.openCount, "expected one stalled handshake then a retry")
            assertTrue(channel.closeCount > 0, "timeout must close the blocking RFCOMM read")
            assertFalse(engine.state.value is MirrorState.Error)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun initial_connect_failure_ends_in_error_instead_of_reconnecting_forever() {
        val job = Job()
        val engine = MirrorEngine(FailingChannel(), NoScreen())
        engine.start(CoroutineScope(job))
        val deadline = nowMs() + 5000
        while (engine.state.value !is MirrorState.Error && nowMs() < deadline) sleepMs(20)
        job.cancel()
        assertTrue(engine.state.value is MirrorState.Error, "state was ${engine.state.value}")
    }

    @Test
    fun vd_waits_through_initial_failures_then_streams_when_bike_powers_on() {
        val job = Job()
        val channel = BikePowersOnChannel(failuresBeforeSuccess = 2)
        val screen = SilentScreen()
        val engine = MirrorEngine(channel, screen, retryInitialConnection = true)
        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitMirrorCondition(7000) { screen.polls > 2 },
                "VD never reached streaming after CCU powered on")
            assertEquals(3, channel.openCount, "expected two initial failures then a connection")
            assertFalse(engine.state.value is MirrorState.Error)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun vd_stop_while_waiting_for_ccu_prevents_any_further_attempts() {
        val job = Job()
        val channel = FailingChannel()
        val screen = SilentScreen()
        val engine = MirrorEngine(channel, screen, retryInitialConnection = true)
        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitMirrorCondition { channel.attempts > 0 }, "first connect did not run")
            assertFalse(engine.state.value is MirrorState.Error)
            engine.stop()
            assertTrue(awaitMirrorCondition { screen.released }, "source not released by Stop")
            val countAtStop = channel.attempts
            sleepMs(1700)
            assertEquals(countAtStop, channel.attempts, "stopped VD attempted to reconnect")
            assertEquals(MirrorState.Idle, engine.state.value)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun missing_frames_without_projection_revocation_does_not_end_transport() {
        val sessionJob = Job()
        val channel = LiveButSilentChannel()
        val screen = SilentScreen()
        val engine = MirrorEngine(channel, screen)
        try {
            engine.start(CoroutineScope(sessionJob))
            assertTrue(awaitMirrorCondition { screen.polls > 2 }, "handshake did not reach frame polling")
            val before = screen.polls
            sleepMs(120) // more empty frames, but no Android projection onStop
            assertTrue(screen.polls > before, "screen was no longer being polled")
            assertFalse(channel.closed, "frame silence must not close an otherwise live projection")
            assertFalse(screen.released)
            assertFalse(engine.state.value is MirrorState.Error)

            // Simulate the terminal Android MediaProjection callback: the service
            // calls engine.stop() immediately and then stops itself.
            engine.stop()
            assertTrue(awaitMirrorCondition { screen.released }, "capture source was not released")
            assertTrue(channel.closed, "RFCOMM was not closed")
            val opensAtStop = channel.openCount
            sleepMs(1700) // longer than the engine's reconnect delay
            assertEquals(opensAtStop, channel.openCount, "revoked projection must not reconnect")
        } finally {
            engine.stop()
            sessionJob.cancel()
        }
    }

    @Test
    fun stop_during_pending_connect_never_starts_handshake_after_connect_returns() {
        val sessionJob = Job()
        val channel = DelayedOpenChannel()
        val screen = SilentScreen()
        val engine = MirrorEngine(channel, screen)
        try {
            engine.start(CoroutineScope(sessionJob))
            assertTrue(awaitMirrorCondition { channel.enteringOpen }, "connect never started")
            engine.stop()
            channel.allowOpenToFinish = true
            assertTrue(awaitMirrorCondition { screen.released }, "source was not released")
            assertEquals(0, channel.readCount, "handshake ran after the projection was revoked")
            assertTrue(channel.closeCount > 0)
        } finally {
            channel.allowOpenToFinish = true
            engine.stop()
            sessionJob.cancel()
        }
    }

    @Test
    fun deduplicate_static_frames_sends_once_gates_on_svc56_and_refreshes_on_svc55() {
        val sessionJob = Job()
        val channel = AckingInteractiveChannel()
        val frameA = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val frameB = byteArrayOf(0x05, 0x06, 0x07, 0x08)
        val frameC = byteArrayOf(0x09, 0x0A, 0x0B, 0x0C)
        val screen = MutableFrameScreen(frameA)
        val engine = MirrorEngine(
            channel = channel,
            screen = screen,
            maxFps = 15,
            deduplicateStaticFrames = true,
        )
        try {
            engine.start(CoroutineScope(sessionJob))
            assertTrue(awaitMirrorCondition { channel.imageCount >= 1 }, "first static frame never sent")
            assertTrue(awaitMirrorCondition { engine.state.value is MirrorState.Streaming }, "did not publish Streaming on first ACK")
            sleepMs(220)
            assertEquals(1, channel.imageCount, "unchanged static frame must not be resent repeatedly")

            // Changing the frame triggers exactly one new send
            screen.current = frameB
            assertTrue(awaitMirrorCondition { channel.imageCount >= 2 }, "changed frame was not sent")
            sleepMs(180)
            assertEquals(2, channel.imageCount, "unchanged second frame must not be resent repeatedly")

            // svc=56 pauses image streaming even when a new frame becomes available
            channel.injectInbound(
                NaviLiteCodec.build(1, ServiceType.APP_STOP_CONTENT_UPDATE_REQUEST, PDT_VALUE, byteArrayOf(1, 0)),
            )
            sleepMs(60)
            screen.current = frameC
            sleepMs(180)
            assertEquals(2, channel.imageCount, "svc=56 must pause image sends while dash menu is open")

            // svc=55 resumes streaming and forces an immediate refresh of the latest frame
            channel.injectInbound(
                NaviLiteCodec.build(1, ServiceType.APP_START_CONTENT_UPDATE_REQUEST, PDT_VALUE, byteArrayOf(1, 0)),
            )
            assertTrue(awaitMirrorCondition { channel.imageCount >= 3 }, "svc=55 did not resume & refresh frame")
            sleepMs(150)
            assertEquals(3, channel.imageCount, "post-resume static frame must settle at 1 send")

            // Another svc=55 with the exact same static frame must still force a repaint
            channel.injectInbound(
                NaviLiteCodec.build(1, ServiceType.APP_START_CONTENT_UPDATE_REQUEST, PDT_VALUE, byteArrayOf(1, 0)),
            )
            assertTrue(awaitMirrorCondition { channel.imageCount >= 4 }, "svc=55 must force repaint of static frame")
        } finally {
            engine.stop()
            sessionJob.cancel()
        }
    }

    @Test
    fun deduplicate_static_frames_with_keepalive_sends_periodic_heartbeat_for_ccu_watchdog() {
        val sessionJob = Job()
        val channel = AckingInteractiveChannel()
        val staticFrame = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val screen = MutableFrameScreen(staticFrame)
        val engine = MirrorEngine(
            channel = channel,
            screen = screen,
            maxFps = 10,
            deduplicateStaticFrames = true,
            staticFrameKeepaliveMs = 120L,
        )
        try {
            engine.start(CoroutineScope(sessionJob))
            assertTrue(awaitMirrorCondition { channel.imageCount >= 3 }, "expected initial frame + periodic keepalives")
            assertTrue(channel.imageCount <= 6, "keepalive must stay throttled (got ${channel.imageCount})")
        } finally {
            engine.stop()
            sessionJob.cancel()
        }
    }

    @Test
    fun static_hold_never_drops_outbound_zoom_control_replies() {
        val sessionJob = Job()
        val channel = AckingInteractiveChannel()
        val staticFrame = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val screen = MutableFrameScreen(staticFrame)
        val engine = MirrorEngine(
            channel = channel,
            screen = screen,
            maxFps = 10,
            deduplicateStaticFrames = true,
            staticFrameKeepaliveMs = 500L,
        )
        try {
            engine.start(CoroutineScope(sessionJob))
            assertTrue(awaitMirrorCondition { channel.imageCount >= 1 }, "initial frame never sent")
            val initialZoomCount = channel.zoomReplyCount

            // Inject 60 zoom requests spaced near SILENT_SCREEN_POLL_MS (15 ms) to stress timeout boundaries.
            val totalPresses = 60
            repeat(totalPresses) { idx ->
                val svc = if (idx % 2 == 0) ServiceType.APP_MAP_ZOOM_IN_REQUEST else ServiceType.APP_MAP_ZOOM_OUT_REQUEST
                channel.injectInbound(NaviLiteCodec.build(1, svc, PDT_VALUE, byteArrayOf()))
                sleepMs(15)
            }

            assertTrue(
                awaitMirrorCondition {
                    channel.zoomReplyCount >= initialZoomCount + totalPresses
                },
                "expected all $totalPresses ZOOM replies without timeout drops (got ${channel.zoomReplyCount - initialZoomCount})",
            )
            assertEquals(initialZoomCount + totalPresses, channel.zoomReplyCount)
        } finally {
            engine.stop()
            sessionJob.cancel()
        }
    }
}

private class MutableFrameScreen(initial: ByteArray) : ScreenSource {
    @Volatile var current: ByteArray = initial
    override fun start() {}
    override fun latestFrame(): ByteArray = current
    override fun stop() {}
}

/** Completes handshake, auto-ACKs every IMAGE frame with matching seq, and accepts injected dash frames. */
private class AckingInteractiveChannel : ByteChannel {
    private val handshake =
        NaviLiteCodec.build(6, ServiceType.ESN_UPDATE, 0, byteArrayOf()) +
            NaviLiteCodec.build(6, ServiceType.SEC_DATA, 1, ByteArray(16) { (it + 1).toByte() })
    private var handshakeOffset = 0
    private val inboundQueue = Channel<ByteArray>(Channel.UNLIMITED)
    @Volatile private var closed = false
    @Volatile var imageCount = 0
    @Volatile var zoomReplyCount = 0

    fun injectInbound(frameBytes: ByteArray) {
        inboundQueue.trySend(frameBytes)
    }

    override fun open() {
        closed = false
        handshakeOffset = 0
    }

    override fun write(bytes: ByteArray) {
        if (bytes.size >= 16) {
            val svc = NaviLiteCodec.serviceTypeAt(bytes, 0)
            if (svc == ServiceType.ZOOM) {
                zoomReplyCount++
            } else if (svc == ServiceType.IMAGE && bytes.size >= 19) {
                val payload = NaviLiteCodec.payloadAt(bytes, 0)
                val seqLo = payload[1]
                val seqHi = payload[2]
                imageCount++
                inboundQueue.trySend(NaviLiteCodec.build(6, ServiceType.IMAGE_ACK, PDT_VALUE, byteArrayOf(seqLo, seqHi)))
            }
        }
    }

    override fun read(buffer: ByteArray): Int {
        if (closed) return -1
        if (handshakeOffset < handshake.size) {
            val n = minOf(buffer.size, handshake.size - handshakeOffset)
            handshake.copyInto(buffer, 0, handshakeOffset, handshakeOffset + n)
            handshakeOffset += n
            return n
        }
        while (!closed) {
            val next = inboundQueue.tryReceive().getOrNull()
            if (next != null) {
                val n = minOf(buffer.size, next.size)
                next.copyInto(buffer, 0, 0, n)
                return n
            }
            sleepMs(5)
        }
        return -1
    }

    override fun close() {
        closed = true
    }
}
