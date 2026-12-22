package app.pillion

import app.pillion.core.ByteChannel
import app.pillion.core.DashControlResponder
import app.pillion.core.DashSetupProfile
import app.pillion.core.FrameReader
import app.pillion.core.Handshake
import app.pillion.core.MirrorEngine
import app.pillion.core.MirrorState
import app.pillion.core.NaviFrameView
import app.pillion.core.ScreenSource
import app.pillion.core.nowMs
import app.pillion.core.sleepMs
import app.pillion.protocol.Crc32Mpeg2
import app.pillion.protocol.FRAME_TYPE_PHONE
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.PDT_POINTER
import app.pillion.protocol.PDT_VALUE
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
import kotlinx.coroutines.flow.MutableStateFlow

private val ZOOM_EXPECTED_TAIL = byteArrayOf(
    0x19, 0x06, 0x00, 0x30, 0x2e, 0x32, 0x20, 0x6d, 0x69,
)

private fun assertValidWireFrame(bytes: ByteArray) {
    assertTrue(bytes.size >= NaviLiteCodec.HEADER_SIZE + NaviLiteCodec.CRC_SIZE, "frame too short: ${bytes.size}")
    assertTrue(NaviLiteCodec.hasMagicAt(bytes, 0), "missing nAl@ magic")
    assertEquals(bytes.size, NaviLiteCodec.frameLengthAt(bytes, 0), "wire length mismatch")
    val header = bytes.copyOfRange(0, NaviLiteCodec.HEADER_SIZE)
    val payload = NaviLiteCodec.payloadAt(bytes, 0)
    val expectedCrc = Crc32Mpeg2.compute(header + payload)
    val actualCrc = (bytes[12].toInt() and 0xff) or
        ((bytes[13].toInt() and 0xff) shl 8) or
        ((bytes[14].toInt() and 0xff) shl 16) or
        ((bytes[15].toInt() and 0xff) shl 24)
    assertEquals(expectedCrc, actualCrc, "CRC-32/MPEG-2 mismatch")
}

private fun awaitReplyCondition(maxMs: Long = 5000, condition: () -> Boolean): Boolean {
    val deadline = nowMs() + maxMs
    while (!condition() && nowMs() < deadline) sleepMs(10)
    return condition()
}

private class RecordingChannel(
    private val initialInbound: ByteArray,
    private val onImageSent: ((seq: Int, enqueue: (ByteArray) -> Unit) -> Unit)? = null,
    private val writeDelayMs: Long = 0L,
) : ByteChannel {
    private val queued = Channel<ByteArray>(Channel.UNLIMITED)
    private val writtenChannel = Channel<ByteArray>(Channel.UNLIMITED)
    private var current = initialInbound
    private var offset = 0

    @Volatile var closed = false
    @Volatile var imagesWritten = 0
    @Volatile var totalWrites = 0
    @Volatile private var activeWriters = 0
    @Volatile var concurrentWriteDetected = false

    override fun open() {
        closed = false
    }

    override fun write(bytes: ByteArray) {
        val writers = ++activeWriters
        if (writers > 1) concurrentWriteDetected = true
        try {
            if (writeDelayMs > 0L) sleepMs(writeDelayMs)
            val copy = bytes.copyOf()
            writtenChannel.trySend(copy)
            totalWrites++
            if (copy.size >= NaviLiteCodec.HEADER_SIZE + NaviLiteCodec.CRC_SIZE &&
                NaviLiteCodec.hasMagicAt(copy, 0) &&
                NaviLiteCodec.serviceTypeAt(copy, 0) == ServiceType.IMAGE
            ) {
                imagesWritten++
                val payload = NaviLiteCodec.payloadAt(copy, 0)
                if (payload.size >= 3) {
                    val seq = (payload[1].toInt() and 0xff) or ((payload[2].toInt() and 0xff) shl 8)
                    onImageSent?.invoke(seq) { extra -> queued.trySend(extra) }
                }
            }
        } finally {
            activeWriters--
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

    fun drainWritten(): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        while (true) {
            val next = writtenChannel.tryReceive().getOrNull() ?: break
            out += next
        }
        return out
    }
}

private class StaticHandshakeChannel(private val inbound: ByteArray) : ByteChannel {
    private var pos = 0
    val written = mutableListOf<ByteArray>()
    override fun open() {}
    override fun close() {}
    override fun write(bytes: ByteArray) { written += bytes.copyOf() }
    override fun read(buffer: ByteArray): Int {
        if (pos >= inbound.size) return -1
        val n = minOf(buffer.size, inbound.size - pos)
        inbound.copyInto(buffer, 0, pos, pos + n)
        pos += n
        return n
    }
}

private class SilentTestScreen : ScreenSource {
    override fun start() {}
    override fun latestFrame(): ByteArray? = null
    override fun stop() {}
}

private class RepeatingTestScreen : ScreenSource {
    private val frame = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0x01, 0x02, 0xff.toByte(), 0xd9.toByte())
    override fun start() {}
    override fun latestFrame(): ByteArray = frame
    override fun stop() {}
}

class DashControlResponderTest {

    private val esnFrame = NaviLiteCodec.build(6, ServiceType.ESN_UPDATE, 0, ByteArray(0))
    private val secDataFrame = NaviLiteCodec.build(6, ServiceType.SEC_DATA, 1, ByteArray(16) { (it + 1).toByte() })

    @Test
    fun zoom_in_and_zoom_out_emit_distinct_interior_levels_with_verified_wire_tail() {
        val responder = DashControlResponder(DashSetupProfile.XMAX_PROBE)
        assertEquals(12, responder.currentZoomLevel)

        var previous = responder.currentZoomLevel
        val zoomInLevels = mutableListOf<Int>()
        repeat(10) {
            val replies = responder.onInboundFrame(NaviFrameView(ServiceType.APP_MAP_ZOOM_IN_REQUEST, ByteArray(0), 1, 0))
            assertEquals(1, replies.size)
            val reply = replies.single()
            assertEquals(ServiceType.ZOOM, reply.serviceType)
            assertEquals(PDT_POINTER, reply.payloadDataType)
            assertEquals(10, reply.payload.size)
            val level = reply.payload[0].toInt() and 0xff
            assertTrue(level in DashSetupProfile.MIN_INTERIOR_ZOOM_LEVEL..DashSetupProfile.MAX_INTERIOR_ZOOM_LEVEL,
                "zoom level $level out of safe interior range")
            assertTrue(level != previous, "consecutive zoom level must change (was $previous)")
            assertContentEquals(ZOOM_EXPECTED_TAIL, reply.payload.copyOfRange(1, 10))
            zoomInLevels += level
            previous = level
        }
        assertEquals(listOf(13, 14, 15, 16, 17, 18, 12, 13, 14, 15), zoomInLevels)

        val responderDown = DashControlResponder(DashSetupProfile.XMAX_PROBE)
        previous = responderDown.currentZoomLevel
        val zoomOutLevels = mutableListOf<Int>()
        repeat(8) {
            val replies = responderDown.onInboundFrame(NaviFrameView(ServiceType.APP_MAP_ZOOM_OUT_REQUEST, ByteArray(0), 1, 0))
            assertEquals(1, replies.size)
            val level = replies.single().payload[0].toInt() and 0xff
            assertTrue(level in DashSetupProfile.MIN_INTERIOR_ZOOM_LEVEL..DashSetupProfile.MAX_INTERIOR_ZOOM_LEVEL)
            assertTrue(level != previous)
            zoomOutLevels += level
            previous = level
        }
        assertEquals(listOf(11, 10, 9, 8, 12, 11, 10, 9), zoomOutLevels)
    }

    @Test
    fun content_start_refreshes_nav_gps_setting_zoom_and_ignores_non_image_or_other_services() {
        val probeResponder = DashControlResponder(DashSetupProfile.XMAX_PROBE)
        probeResponder.onInboundFrame(NaviFrameView(ServiceType.APP_MAP_ZOOM_OUT_REQUEST, ByteArray(0), 1, 0)) // -> 11

        val replies = probeResponder.onInboundFrame(
            NaviFrameView(ServiceType.APP_START_CONTENT_UPDATE_REQUEST, byteArrayOf(0x01, 0x00), 1, 0),
        )
        assertEquals(
            listOf(ServiceType.NAV_STATUS, ServiceType.GPS, ServiceType.APP_SETTING, ServiceType.ZOOM),
            replies.map { it.serviceType },
        )
        assertEquals(listOf(PDT_VALUE, PDT_VALUE, PDT_VALUE, PDT_POINTER), replies.map { it.payloadDataType })
        assertContentEquals(byteArrayOf(1, 0), replies[0].payload)
        assertContentEquals(byteArrayOf(1, 0), replies[1].payload)
        assertContentEquals(byteArrayOf(1, 0), replies[2].payload)
        assertEquals(11, replies[3].payload[0].toInt() and 0xff)

        // Empty payload fallback also refreshes navigation image state
        assertEquals(4, probeResponder.onInboundFrame(
            NaviFrameView(ServiceType.APP_START_CONTENT_UPDATE_REQUEST, ByteArray(0), 1, 0),
        ).size)

        // TBT-only content type (0x02) must emit no frames
        assertTrue(probeResponder.onInboundFrame(
            NaviFrameView(ServiceType.APP_START_CONTENT_UPDATE_REQUEST, byteArrayOf(0x02, 0x00), 1, 0),
        ).isEmpty())

        // Go Home (53) & Go Office (54) acknowledge route calculation complete (svc=15 = 100%) + NAV_STATUS=1
        for (svc in listOf(
            ServiceType.APP_GO_HOME_REQUEST,
            ServiceType.APP_GO_OFFICE_REQUEST,
        )) {
            val shortcutReplies = probeResponder.onInboundFrame(NaviFrameView(svc, byteArrayOf(1, 0), 1, 0))
            assertEquals(2, shortcutReplies.size)
            assertEquals(ServiceType.ROUTE_CALC_PROGRESS, shortcutReplies[0].serviceType)
            assertContentEquals(byteArrayOf(100), shortcutReplies[0].payload)
            assertEquals(ServiceType.NAV_STATUS, shortcutReplies[1].serviceType)
            assertContentEquals(byteArrayOf(1, 0), shortcutReplies[1].payload)
        }

        // Unhandled commands / telemetry emit no frames
        for (svc in listOf(
            ServiceType.APP_STOP_ROUTE_REQUEST,
            ServiceType.APP_SKIP_NEXT_WAYPOINT_REQUEST,
            ServiceType.APP_STOP_CONTENT_UPDATE_REQUEST,
            ServiceType.MCU_VEHICLE_SPEED_UPDATE,
        )) {
            assertTrue(probeResponder.onInboundFrame(NaviFrameView(svc, ByteArray(0), 1, 0)).isEmpty())
        }

        // UPSTREAM_DEFAULT emits NAV_STATUS=00 00
        val upstreamResponder = DashControlResponder(DashSetupProfile.UPSTREAM_DEFAULT)
        val upstreamReplies = upstreamResponder.onInboundFrame(
            NaviFrameView(ServiceType.APP_START_CONTENT_UPDATE_REQUEST, byteArrayOf(0x01, 0x00), 1, 0),
        )
        assertContentEquals(byteArrayOf(0, 0), upstreamReplies[0].payload)
        assertEquals(7, upstreamReplies[3].payload[0].toInt() and 0xff)
    }

    @Test
    fun handshake_setup_burst_matches_profile_and_keeps_14_valid_frames() {
        val probeChannel = StaticHandshakeChannel(esnFrame + secDataFrame)
        Handshake(probeChannel, FrameReader(probeChannel), setupProfile = DashSetupProfile.XMAX_PROBE).perform()
        assertEquals(14, probeChannel.written.size)
        probeChannel.written.forEach(::assertValidWireFrame)

        val probeBySvc = probeChannel.written.drop(3).associate {
            NaviLiteCodec.serviceTypeAt(it, 0) to NaviLiteCodec.payloadAt(it, 0)
        }
        assertContentEquals(byteArrayOf(1, 0), probeBySvc[ServiceType.NAV_STATUS])
        assertContentEquals(byteArrayOf(1, 0), probeBySvc[ServiceType.HOME])
        assertContentEquals(byteArrayOf(1, 0), probeBySvc[ServiceType.OFFICE])
        assertEquals(12, probeBySvc.getValue(ServiceType.ZOOM)[0].toInt() and 0xff)

        val upstreamChannel = StaticHandshakeChannel(esnFrame + secDataFrame)
        Handshake(upstreamChannel, FrameReader(upstreamChannel), setupProfile = DashSetupProfile.UPSTREAM_DEFAULT).perform()
        assertEquals(14, upstreamChannel.written.size)
        upstreamChannel.written.forEach(::assertValidWireFrame)

        val upstreamBySvc = upstreamChannel.written.drop(3).associate {
            NaviLiteCodec.serviceTypeAt(it, 0) to NaviLiteCodec.payloadAt(it, 0)
        }
        assertContentEquals(byteArrayOf(0, 0), upstreamBySvc[ServiceType.NAV_STATUS])
        assertContentEquals(byteArrayOf(0, 0), upstreamBySvc[ServiceType.HOME])
        assertContentEquals(byteArrayOf(0, 0), upstreamBySvc[ServiceType.OFFICE])
        assertEquals(7, upstreamBySvc.getValue(ServiceType.ZOOM)[0].toInt() and 0xff)
    }

    @Test
    fun mirror_engine_sends_valid_control_replies_while_screen_is_silent() {
        val zoomOut = NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_OUT_REQUEST, 0, ByteArray(0))
        val zoomIn = NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_IN_REQUEST, 0, ByteArray(0))
        val startContent = NaviLiteCodec.build(1, ServiceType.APP_START_CONTENT_UPDATE_REQUEST, 0, byteArrayOf(0x01, 0x00))
        val channel = RecordingChannel(esnFrame + secDataFrame + zoomOut + zoomIn + startContent)
        val job = Job()
        val engine = MirrorEngine(channel, SilentTestScreen())

        try {
            engine.start(CoroutineScope(job))
            // 14 handshake frames + 1 zoomOut reply + 1 zoomIn reply + 4 content-start replies = 20 frames
            assertTrue(awaitReplyCondition { channel.totalWrites >= 20 },
                "expected 20 total writes, got ${channel.totalWrites}")
            val written = channel.drainWritten()
            assertEquals(20, written.size)
            written.forEach(::assertValidWireFrame)

            val runtimeFrames = written.drop(14)
            assertEquals(
                listOf(
                    ServiceType.ZOOM,
                    ServiceType.ZOOM,
                    ServiceType.NAV_STATUS,
                    ServiceType.GPS,
                    ServiceType.APP_SETTING,
                    ServiceType.ZOOM,
                ),
                runtimeFrames.map { NaviLiteCodec.serviceTypeAt(it, 0) },
            )
            assertTrue(runtimeFrames.all { NaviLiteCodec.frameTypeAt(it, 0) == FRAME_TYPE_PHONE })
            assertEquals(11, NaviLiteCodec.payloadAt(runtimeFrames[0], 0)[0].toInt() and 0xff)
            assertEquals(12, NaviLiteCodec.payloadAt(runtimeFrames[1], 0)[0].toInt() and 0xff)
            assertEquals(12, NaviLiteCodec.payloadAt(runtimeFrames[5], 0)[0].toInt() and 0xff)
            assertFalse(channel.concurrentWriteDetected)
            assertEquals(0, channel.imagesWritten)
            assertFalse(engine.state.value is MirrorState.Error)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun mirror_engine_serializes_control_replies_during_jpeg_streaming_and_isolates_observer_crash() {
        val channel = RecordingChannel(
            initialInbound = esnFrame + secDataFrame,
            writeDelayMs = 5L,
            onImageSent = { seq, enqueue ->
                val ackPayload = byteArrayOf((seq and 0xff).toByte(), ((seq ushr 8) and 0xff).toByte())
                val ack = NaviLiteCodec.build(6, ServiceType.IMAGE_ACK, 0, ackPayload)
                when (seq) {
                    1 -> enqueue(NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_IN_REQUEST, 0, ByteArray(0)) + ack)
                    2 -> enqueue(NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_OUT_REQUEST, 0, ByteArray(0)) + ack)
                    3 -> enqueue(NaviLiteCodec.build(1, ServiceType.APP_START_CONTENT_UPDATE_REQUEST, 0, byteArrayOf(0x01, 0x00)) + ack)
                    else -> enqueue(ack)
                }
            },
        )
        val job = Job()
        var observerCalls = 0
        val engine = MirrorEngine(
            channel = channel,
            screen = RepeatingTestScreen(),
            maxFps = 30,
            onInboundFrame = {
                observerCalls++
                if (observerCalls == 1) error("simulated observer crash")
            },
        )

        try {
            engine.start(CoroutineScope(job))
            assertTrue(
                awaitReplyCondition { channel.imagesWritten >= 5 && channel.totalWrites >= 14 + 5 + 6 },
                "timed out waiting for interleaved images and replies: images=${channel.imagesWritten} total=${channel.totalWrites}",
            )
            val written = channel.drainWritten()
            written.forEach(::assertValidWireFrame)

            val runtimeControl = written.drop(14).filter { NaviLiteCodec.serviceTypeAt(it, 0) != ServiceType.IMAGE }
            assertEquals(
                listOf(
                    ServiceType.ZOOM,
                    ServiceType.ZOOM,
                    ServiceType.NAV_STATUS,
                    ServiceType.GPS,
                    ServiceType.APP_SETTING,
                    ServiceType.ZOOM,
                ),
                runtimeControl.map { NaviLiteCodec.serviceTypeAt(it, 0) },
            )
            assertEquals(13, NaviLiteCodec.payloadAt(runtimeControl[0], 0)[0].toInt() and 0xff)
            assertEquals(12, NaviLiteCodec.payloadAt(runtimeControl[1], 0)[0].toInt() and 0xff)
            assertEquals(12, NaviLiteCodec.payloadAt(runtimeControl[5], 0)[0].toInt() and 0xff)
            assertFalse(channel.concurrentWriteDetected, "concurrent ByteChannel.write() detected")
            assertFalse(engine.state.value is MirrorState.Error)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun road_name_payload_sanitizes_emojis_controls_and_truncates_utf8_safely_within_64_bytes() {
        assertEquals(0, DashControlResponder.roadNamePayload("").size)
        assertEquals(0, DashControlResponder.roadNamePayload("   \n\t ").size)

        val cleaned = DashControlResponder.roadNamePayload("🎵  350 m\n· Av. São João  ").decodeToString()
        assertEquals("350 m · Av. São João", cleaned)

        // Multi-byte Portuguese string longer than 64 UTF-8 bytes must truncate cleanly on char boundary.
        val longPt = "Av. São Sebastião da Conceição das Flores — Saída 42 em direção à Rodovia Presidente Dutra"
        val encoded = DashControlResponder.roadNamePayload(longPt)
        assertTrue(encoded.size <= DashControlResponder.MAX_ROAD_NAME_BYTES, "got ${encoded.size} bytes")
        assertTrue(encoded.isNotEmpty())
        val decoded = encoded.decodeToString()
        assertFalse(decoded.contains('\uFFFD'), "must not split multi-byte UTF-8 character: $decoded")
        assertTrue(longPt.startsWith(decoded))
    }

    @Test
    fun setup_burst_and_content_start_refresh_emit_custom_road_name_when_configured() {
        val profile = DashSetupProfile.XMAX_PROBE.copy(initialRoadName = "XMAX Dash")
        val burst = DashControlResponder.setupBurst(profile)
        val roadFrame = burst.first { it.serviceType == ServiceType.ROAD }
        assertEquals("XMAX Dash", roadFrame.payload.decodeToString())

        var currentRoad = "350 m · Av. Paulista"
        val responder = DashControlResponder(profile = profile, roadNameProvider = { currentRoad })
        val refresh = responder.onInboundFrame(
            NaviFrameView(ServiceType.APP_START_CONTENT_UPDATE_REQUEST, byteArrayOf(0x01, 0x00), 1, 0),
        )
        assertEquals(
            listOf(ServiceType.NAV_STATUS, ServiceType.GPS, ServiceType.APP_SETTING, ServiceType.ZOOM, ServiceType.ROAD),
            refresh.map { it.serviceType },
        )
        assertEquals("350 m · Av. Paulista", refresh.last().payload.decodeToString())

        currentRoad = "Blinding Lights - The Weeknd"
        val refresh2 = responder.onInboundFrame(
            NaviFrameView(ServiceType.APP_START_CONTENT_UPDATE_REQUEST, byteArrayOf(0x01, 0x00), 1, 0),
        )
        assertEquals("Blinding Lights - The Weeknd", refresh2.last().payload.decodeToString())
    }

    @Test
    fun mirror_engine_streams_dynamic_road_name_updates_without_breaking_single_writer() {
        val roadFlow = MutableStateFlow("XMAX Dash")
        val channel = RecordingChannel(esnFrame + secDataFrame)
        val job = Job()
        val engine = MirrorEngine(
            channel = channel,
            screen = SilentTestScreen(),
            setupProfile = DashSetupProfile.XMAX_PROBE.copy(initialRoadName = "XMAX Dash"),
            roadNameFlow = roadFlow,
        )
        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitReplyCondition { channel.totalWrites >= 14 }, "handshake did not complete")

            roadFlow.value = "Blinding Lights - The Weeknd"
            assertTrue(awaitReplyCondition { channel.totalWrites >= 15 }, "first road update not written")

            roadFlow.value = "350 m · Av. Paulista"
            assertTrue(awaitReplyCondition { channel.totalWrites >= 16 }, "second road update not written")

            val written = channel.drainWritten()
            written.forEach(::assertValidWireFrame)
            val roadFrames = written.filter { NaviLiteCodec.serviceTypeAt(it, 0) == ServiceType.ROAD }
            assertEquals(
                listOf("XMAX Dash", "Blinding Lights - The Weeknd", "350 m · Av. Paulista"),
                roadFrames.map { NaviLiteCodec.payloadAt(it, 0).decodeToString() },
            )
            assertFalse(channel.concurrentWriteDetected)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun mirror_engine_flushes_zoom_reply_immediately_while_awaiting_image_ack() {
        val zoomOutFrame = NaviLiteCodec.build(1, ServiceType.APP_MAP_ZOOM_OUT_REQUEST, PDT_VALUE, byteArrayOf())
        val channel = RecordingChannel(
            initialInbound = esnFrame + secDataFrame,
            onImageSent = { seq, enqueue ->
                // Hold IMAGE_ACK back intentionally; inject svc=52 while awaitImageAck() is blocked.
                if (seq == 1) enqueue(zoomOutFrame)
            },
        )
        val job = Job()
        val engine = MirrorEngine(
            channel = channel,
            screen = RepeatingTestScreen(),
            setupProfile = DashSetupProfile.XMAX_PROBE,
        )
        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitReplyCondition(3000) { channel.imagesWritten >= 1 }, "first image never sent")
            // Handshake (14) + Image #1 (1) + immediate svc=14 ZOOM reply (1) = 16 writes BEFORE any IMAGE_ACK!
            assertTrue(
                awaitReplyCondition(600) { channel.totalWrites >= 16 },
                "svc=14 ZOOM reply blocked behind in-flight IMAGE_ACK (writes=${channel.totalWrites})",
            )
            val written = channel.drainWritten()
            written.forEach(::assertValidWireFrame)
            val zoomFrames = written.filter { NaviLiteCodec.serviceTypeAt(it, 0) == ServiceType.ZOOM }
            // 1 from handshake + 1 immediate reply while awaiting IMAGE_ACK
            assertEquals(2, zoomFrames.size)
            assertEquals(11, NaviLiteCodec.payloadAt(zoomFrames.last(), 0)[0].toInt() and 0xff)
            assertFalse(channel.concurrentWriteDetected)
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun mirror_engine_reconnects_after_svc56_pause_and_rfcomm_disconnect() {
        val pauseFrame = NaviLiteCodec.build(
            1,
            ServiceType.APP_STOP_CONTENT_UPDATE_REQUEST,
            PDT_VALUE,
            byteArrayOf(0x01, 0x00),
        )
        val channel = object : ByteChannel {
            private val queued = Channel<ByteArray>(Channel.UNLIMITED)
            private var current = ByteArray(0)
            private var offset = 0
            @Volatile var openCount = 0
            @Volatile var disconnected = false
            @Volatile var sentPause = false

            override fun open() {
                openCount++
                disconnected = false
                current = esnFrame + secDataFrame
                offset = 0
            }

            override fun write(bytes: ByteArray) {
                if (bytes.size >= NaviLiteCodec.HEADER_SIZE + NaviLiteCodec.CRC_SIZE &&
                    NaviLiteCodec.hasMagicAt(bytes, 0) &&
                    NaviLiteCodec.serviceTypeAt(bytes, 0) == ServiceType.IMAGE
                ) {
                    val payload = NaviLiteCodec.payloadAt(bytes, 0)
                    val seq = (payload[1].toInt() and 0xff) or ((payload[2].toInt() and 0xff) shl 8)
                    val ack = NaviLiteCodec.build(
                        6,
                        ServiceType.IMAGE_ACK,
                        PDT_VALUE,
                        byteArrayOf((seq and 0xff).toByte(), ((seq ushr 8) and 0xff).toByte()),
                    )
                    queued.trySend(ack)
                    if (!sentPause && openCount == 1) {
                        sentPause = true
                        queued.trySend(pauseFrame)
                    }
                }
            }

            override fun read(buffer: ByteArray): Int {
                while (!disconnected) {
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
                disconnected = true
            }
        }
        val job = Job()
        val engine = MirrorEngine(
            channel = channel,
            screen = RepeatingTestScreen(),
            deduplicateStaticFrames = true,
            staticFrameKeepaliveMs = 500L,
            retryInitialConnection = true,
        )
        try {
            engine.start(CoroutineScope(job))
            assertTrue(
                awaitReplyCondition(5000) { engine.state.value is MirrorState.Streaming && channel.sentPause },
                "session did not reach Streaming + svc=56 pause",
            )
            // Allow svc=56 to be processed by receiver before simulating ACL_DISCONNECTED.
            sleepMs(80)
            channel.disconnected = true
            // Engine must exit paused streamLoop and reconnect automatically (openCount >= 2).
            assertTrue(
                awaitReplyCondition(5000) { channel.openCount >= 2 },
                "engine stayed stuck after svc=56 + disconnect (openCount=${channel.openCount}, state=${engine.state.value})",
            )
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun mirror_engine_enforces_min_inter_frame_gap_after_image_ack() {
        var frameCounter = 0
        val changingScreen = object : ScreenSource {
            override fun start() {}
            override fun latestFrame(): ByteArray {
                frameCounter++
                return byteArrayOf(0xff.toByte(), 0xd8.toByte(), (frameCounter and 0xff).toByte(), 0xff.toByte(), 0xd9.toByte())
            }
            override fun stop() {}
        }
        val sendTimes = mutableListOf<Long>()
        val channel = RecordingChannel(
            initialInbound = esnFrame + secDataFrame,
            onImageSent = { seq, enqueue ->
                sendTimes += nowMs()
                enqueue(
                    NaviLiteCodec.build(
                        6,
                        ServiceType.IMAGE_ACK,
                        PDT_VALUE,
                        byteArrayOf((seq and 0xff).toByte(), ((seq ushr 8) and 0xff).toByte()),
                    ),
                )
            },
        )
        val job = Job()
        val engine = MirrorEngine(
            channel = channel,
            screen = changingScreen,
            maxFps = 30,
            minInterFrameGapMs = 120L,
        )
        try {
            engine.start(CoroutineScope(job))
            assertTrue(awaitReplyCondition(3000) { channel.imagesWritten >= 3 }, "did not send 3 images")
            val spanMs = sendTimes[2] - sendTimes[0]
            assertTrue(spanMs >= 210L, "expected >=210ms across 3 frames with 120ms post-ACK gap, got ${spanMs}ms")
        } finally {
            engine.stop()
            job.cancel()
        }
    }

    @Test
    fun mirror_engine_raises_channel_busy_hint_after_fast_rejections_and_clears_on_connect() {
        val channel = object : ByteChannel {
            @Volatile var attempts = 0
            @Volatile var closed = false
            private var offset = 0
            private val inbound = esnFrame + secDataFrame

            override fun open() {
                attempts++
                if (attempts <= 3) throw RuntimeException("RFCOMM channel=1 rejected fast")
                closed = false
                offset = 0
            }

            override fun write(bytes: ByteArray) {}

            override fun read(buffer: ByteArray): Int {
                while (!closed) {
                    if (offset < inbound.size) {
                        val n = minOf(buffer.size, inbound.size - offset)
                        inbound.copyInto(buffer, 0, offset, offset + n)
                        offset += n
                        return n
                    }
                    sleepMs(10)
                }
                return -1
            }

            override fun close() {
                closed = true
            }
        }
        val job = Job()
        val engine = MirrorEngine(
            channel = channel,
            screen = SilentTestScreen(),
            retryInitialConnection = true,
        )
        try {
            engine.start(CoroutineScope(job))
            assertTrue(
                awaitReplyCondition(6000) { engine.channelBusyHint.value },
                "channelBusyHint did not trigger after 3 fast rejections (attempts=${channel.attempts})",
            )
            assertTrue(
                awaitReplyCondition(4000) { channel.attempts >= 4 && !engine.channelBusyHint.value },
                "channelBusyHint did not clear after successful connect",
            )
        } finally {
            engine.stop()
            job.cancel()
        }
    }
}
