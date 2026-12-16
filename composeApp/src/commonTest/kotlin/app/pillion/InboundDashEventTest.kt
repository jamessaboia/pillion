package app.pillion

import app.pillion.core.ByteChannel
import app.pillion.core.FrameReader
import app.pillion.core.Handshake
import app.pillion.core.MirrorEngine
import app.pillion.core.MirrorState
import app.pillion.core.NaviFrameView
import app.pillion.core.ScreenSource
import app.pillion.core.formatInboundFrame
import app.pillion.core.nowMs
import app.pillion.core.sleepMs
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.ServiceType
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel

private class Counter {
    @Volatile var value = 0
}

private fun awaitCondition(maxMs: Long = 5000, condition: () -> Boolean): Boolean {
    val deadline = nowMs() + maxMs
    while (!condition() && nowMs() < deadline) sleepMs(10)
    return condition()
}

private fun drainChannel(channel: Channel<NaviFrameView>): List<NaviFrameView> {
    val out = mutableListOf<NaviFrameView>()
    while (true) {
        val next = channel.tryReceive().getOrNull() ?: break
        out += next
    }
    return out
}

private class ScriptedInboundChannel(
    private val initialInbound: ByteArray,
    private val onImageSent: ((seq: Int, enqueue: (ByteArray) -> Unit) -> Unit)? = null,
) : ByteChannel {
    private val queued = Channel<ByteArray>(Channel.UNLIMITED)
    private var current = initialInbound
    private var offset = 0

    @Volatile var closed = false
    @Volatile var imagesWritten = 0

    override fun open() {
        closed = false
    }

    override fun write(bytes: ByteArray) {
        if (bytes.size >= NaviLiteCodec.HEADER_SIZE + NaviLiteCodec.CRC_SIZE &&
            NaviLiteCodec.hasMagicAt(bytes, 0) &&
            NaviLiteCodec.serviceTypeAt(bytes, 0) == ServiceType.IMAGE
        ) {
            imagesWritten++
            val payload = NaviLiteCodec.payloadAt(bytes, 0)
            if (payload.size >= 3) {
                val seq = (payload[1].toInt() and 0xff) or ((payload[2].toInt() and 0xff) shl 8)
                onImageSent?.invoke(seq) { extra -> queued.trySend(extra) }
            }
        }
    }

    override fun read(buffer: ByteArray): Int {
        while (!closed) {
            if (offset < current.size) {
                val n = minOf(buffer.size, current.size - offset)
                current.copyInto(buffer, 0, offset, offset + n)
                offset += n
                return n
            }
            val next = queued.tryReceive().getOrNull()
            if (next != null) {
                current = next
                offset = 0
            } else {
                sleepMs(5)
            }
        }
        return -1
    }

    override fun close() {
        closed = true
    }
}

private class NullFrameScreen : ScreenSource {
    override fun start() {}
    override fun latestFrame(): ByteArray? = null
    override fun stop() {}
}

private class RepeatingFrameScreen : ScreenSource {
    private val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x01, 0x02)
    override fun start() {}
    override fun latestFrame(): ByteArray = jpeg
    override fun stop() {}
}

class InboundDashEventTest {
    private val esnFrame = NaviLiteCodec.build(6, ServiceType.ESN_UPDATE, 1, "ESN123".encodeToByteArray())
    private val secDataFrame = NaviLiteCodec.build(6, ServiceType.SEC_DATA, 1, ByteArray(16) { (it + 1).toByte() })

    @Test
    fun frame_reader_populates_frame_type_and_payload_data_type() {
        val raw = NaviLiteCodec.build(
            frameType = 7,
            serviceType = ServiceType.MCU_VEHICLE_SPEED_UPDATE,
            payloadDataType = 1,
            payload = byteArrayOf(0x01, 0x2c, 0x00),
        )
        val channel = ScriptedInboundChannel(raw)
        val frame = FrameReader(channel).next()
        assertEquals(ServiceType.MCU_VEHICLE_SPEED_UPDATE, frame.serviceType)
        assertEquals(7, frame.frameType)
        assertEquals(1, frame.payloadDataType)
        assertContentEquals(byteArrayOf(0x01, 0x2c, 0x00), frame.payload)
    }

    @Test
    fun format_inbound_frame_handles_empty_short_and_truncated_payloads() {
        val emptyZoomIn = NaviFrameView(
            serviceType = ServiceType.APP_MAP_ZOOM_IN_REQUEST,
            payload = ByteArray(0),
            frameType = 6,
            payloadDataType = 0,
        )
        assertEquals(
            "svc=51(APP_MAP_ZOOM_IN_REQUEST) ft=6 pdt=0 len=0 hex=",
            formatInboundFrame(emptyZoomIn),
        )

        val speed = NaviFrameView(
            serviceType = ServiceType.MCU_VEHICLE_SPEED_UPDATE,
            payload = byteArrayOf(0x01, 0x2c, 0x00),
            frameType = 6,
            payloadDataType = 0,
        )
        assertEquals(
            "svc=65(MCU_VEHICLE_SPEED_UPDATE) ft=6 pdt=0 len=3 hex=01 2c 00",
            formatInboundFrame(speed),
        )

        val oversized = NaviFrameView(
            serviceType = 99,
            payload = ByteArray(70) { it.toByte() },
            frameType = 6,
            payloadDataType = 1,
        )
        val formatted = formatInboundFrame(oversized)
        assertTrue(formatted.startsWith("svc=99(UNKNOWN) ft=6 pdt=1 len=70 hex=00 01 "))
        assertTrue(formatted.endsWith(" 3f ... (+6 bytes)"), "unexpected format: $formatted")
    }

    @Test
    fun handshake_delivers_unexpected_frames_without_breaking_auth() {
        val sysInfo = NaviLiteCodec.build(6, ServiceType.MCU_SYSINFO_UPDATE, 1, byteArrayOf(0x41, 0x42))
        val startContent = NaviLiteCodec.build(6, ServiceType.APP_START_CONTENT_UPDATE_REQUEST, 0, byteArrayOf(0x01, 0x00))
        val channel = ScriptedInboundChannel(sysInfo + esnFrame + startContent + secDataFrame)
        val skipped = mutableListOf<NaviFrameView>()

        Handshake(channel, FrameReader(channel)) { skipped += it }.perform()

        assertEquals(
            listOf(ServiceType.MCU_SYSINFO_UPDATE, ServiceType.APP_START_CONTENT_UPDATE_REQUEST),
            skipped.map { it.serviceType },
        )
        assertContentEquals(byteArrayOf(0x41, 0x42), skipped[0].payload)
        assertContentEquals(byteArrayOf(0x01, 0x00), skipped[1].payload)
    }

    @Test
    fun mirror_engine_delivers_inbound_events_while_screen_is_silent() {
        val zoomIn = NaviLiteCodec.build(6, ServiceType.APP_MAP_ZOOM_IN_REQUEST, 0, ByteArray(0))
        val zoomOut = NaviLiteCodec.build(6, ServiceType.APP_MAP_ZOOM_OUT_REQUEST, 0, ByteArray(0))
        val unknown = NaviLiteCodec.build(5, 120, 1, byteArrayOf(0xde.toByte(), 0xad.toByte()))
        val channel = ScriptedInboundChannel(esnFrame + secDataFrame + zoomIn + zoomOut + unknown)
        val received = Channel<NaviFrameView>(Channel.UNLIMITED)
        val count = Counter()
        val job = Job()
        val engine = MirrorEngine(channel, NullFrameScreen(), onInboundFrame = {
            received.trySend(it)
            count.value++
        })

        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitCondition { count.value == 3 }, "expected 3 inbound events, got ${count.value}")
            val events = drainChannel(received)
            assertEquals(listOf(51, 52, 120), events.map { it.serviceType })
            assertEquals(5, events[2].frameType)
            assertEquals(1, events[2].payloadDataType)
            assertContentEquals(byteArrayOf(0xde.toByte(), 0xad.toByte()), events[2].payload)
            assertEquals(0, channel.imagesWritten)
            assertFalse(engine.state.value is MirrorState.Error)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun mirror_engine_interleaves_inbound_events_with_image_ack_and_isolates_observer_errors() {
        val received = Channel<NaviFrameView>(Channel.UNLIMITED)
        val count = Counter()
        val channel = ScriptedInboundChannel(esnFrame + secDataFrame) { seq, enqueue ->
            val ackPayload = byteArrayOf((seq and 0xff).toByte(), ((seq ushr 8) and 0xff).toByte())
            val ack = NaviLiteCodec.build(6, ServiceType.IMAGE_ACK, 0, ackPayload)
            when (seq) {
                1 -> {
                    val zoomIn = NaviLiteCodec.build(6, ServiceType.APP_MAP_ZOOM_IN_REQUEST, 0, ByteArray(0))
                    enqueue(zoomIn + ack)
                }
                2 -> {
                    val zoomOut = NaviLiteCodec.build(6, ServiceType.APP_MAP_ZOOM_OUT_REQUEST, 0, ByteArray(0))
                    enqueue(zoomOut + ack)
                }
                else -> enqueue(ack)
            }
        }
        val job = Job()
        val engine = MirrorEngine(
            channel = channel,
            screen = RepeatingFrameScreen(),
            maxFps = 30,
            onInboundFrame = { frame ->
                received.trySend(frame)
                val n = ++count.value
                if (n == 1) error("simulated observer crash")
            },
        )

        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitCondition { count.value >= 2 && channel.imagesWritten >= 3 },
                "expected 2 inbound events and >=3 images; count=${count.value} images=${channel.imagesWritten}")
            val events = drainChannel(received)
            assertEquals(
                listOf(ServiceType.APP_MAP_ZOOM_IN_REQUEST, ServiceType.APP_MAP_ZOOM_OUT_REQUEST),
                events.take(2).map { it.serviceType },
            )
            assertTrue(events.none { it.serviceType == ServiceType.IMAGE_ACK })
            assertFalse(engine.state.value is MirrorState.Error)
        } finally {
            engine.stop()
            job.cancel()
        }
    }
}
