package app.pillion.core

import app.pillion.protocol.FRAME_TYPE_PHONE
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.PDT_POINTER
import app.pillion.protocol.ServiceType
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Orchestrates a mirroring session: connect -> handshake -> stream screen frames -> report state.
 * Depends only on [ByteChannel] and [ScreenSource] (DIP) — knows nothing about RFCOMM, EASession,
 * MediaProjection or ReplayKit, so the same engine drives both platforms.
 */
class MirrorEngine(
    private val channel: ByteChannel,
    private val screen: ScreenSource,
    private val maxFps: Int = 15,
    private val imageType: Int = 3, // NAVIGATION_EXPANDED
    // VD can start before the bike is powered on; MediaProjection keeps fail-fast semantics.
    private val retryInitialConnection: Boolean = false,
    private val onInboundFrame: (NaviFrameView) -> Unit = {},
    private val setupProfile: DashSetupProfile = DashSetupProfile.XMAX_PROBE,
    private val roadNameFlow: StateFlow<String>? = null,
    private val deduplicateStaticFrames: Boolean = false,
    private val staticFrameKeepaliveMs: Long = 0L,
    private val minInterFrameGapMs: Long = 0L,
    private val reconnectDelayProvider: (disconnectedMs: Long) -> Long = { RECONNECT_DELAY_MS },
) {
    private val _state = MutableStateFlow<MirrorState>(MirrorState.Idle)
    val state: StateFlow<MirrorState> = _state.asStateFlow()
    private val _channelBusyHint = MutableStateFlow(false)
    /** True when repeated fast (<800ms) RFCOMM connect rejections suggest another app holds the SPP slot. */
    val channelBusyHint: StateFlow<Boolean> = _channelBusyHint.asStateFlow()

    private val minIntervalMs: Long = if (maxFps in 1..59) 1000L / maxFps else 0L
    private var job: Job? = null
    @Volatile private var running = false
    @Volatile private var lastFrameKb = 0
    @Volatile private var contentStreamingAllowed = true
    @Volatile private var forceResendFrame = false
    private var seq = 1

    fun start(scope: CoroutineScope) {
        if (job != null) return
        running = true
        _channelBusyHint.value = false
        _state.value = MirrorState.Connecting
        job = scope.launch(Dispatchers.Default) {
            try {
                // Start capture FIRST: a MediaProjection token goes stale if the virtual display
                // isn't created promptly, so we must not defer it behind the Bluetooth handshake.
                Logger.d("session: starting screen capture")
                screen.start()
                // Reconnect loop: the dash can drop the Bluetooth link on its own (e.g. some dashes
                // terminate it when the phone locks — HCI peer-terminated), which breaks the RFCOMM
                // write mid-stream. Rather than failing the whole session, re-open + re-handshake and
                // resume, so a drop is a brief reconnect instead of a dead session. Only stop() ends it.
                var connectedOnce = false
                var initialFailures = 0
                var consecutiveFastRejects = 0
                var disconnectedSinceMs = nowMs()
                while (running) {
                    var openingTransport = false
                    var connectStartedAt = 0L
                    try {
                        _state.value = MirrorState.Connecting
                        if (!running) break
                        Logger.d("session: connecting transport")
                        openingTransport = true
                        connectStartedAt = nowMs()
                        channel.open()
                        openingTransport = false
                        consecutiveFastRejects = 0
                        _channelBusyHint.value = false
                        // Stop may arrive while a blocking RFCOMM connect is in progress.
                        // Never start a handshake on a transport opened after shutdown.
                        if (!running) break
                        val reader = FrameReader(channel)
                        Logger.d("session: handshake")
                        val dashSize = performHandshakeWithTimeout(reader)
                        if (!running) break
                        Logger.d("session: dash size ${dashSize.width}x${dashSize.height}")
                        screen.resizeOutput(dashSize.width, dashSize.height)
                        if (!connectedOnce && initialFailures > 0) {
                            Logger.d("session: CCU connected after $initialFailures initial failure(s)")
                        }
                        connectedOnce = true
                        disconnectedSinceMs = 0L
                        seq = 1 // fresh sequence per (re)connect, matching a new session
                        Logger.d("session: streaming")
                        streamLoop(reader)
                    } catch (t: Throwable) {
                        if (!running) break
                        if (!connectedOnce && !retryInitialConnection) {
                            throw t // normal mirror: first failure remains fatal
                        }
                        val now = nowMs()
                        if (disconnectedSinceMs == 0L) disconnectedSinceMs = now
                        val disconnectedMs = (now - disconnectedSinceMs).coerceAtLeast(0L)
                        val delayMs = reconnectDelayProvider(disconnectedMs).coerceAtLeast(100L)
                        if (openingTransport) {
                            val elapsedMs = now - connectStartedAt
                            if (elapsedMs < FAST_REJECT_THRESHOLD_MS) {
                                consecutiveFastRejects++
                                if (consecutiveFastRejects >= FAST_REJECT_HINT_COUNT && !_channelBusyHint.value) {
                                    Logger.d(
                                        "session: $consecutiveFastRejects fast RFCOMM rejections (<${FAST_REJECT_THRESHOLD_MS}ms); channel may be busy",
                                    )
                                    _channelBusyHint.value = true
                                }
                            } else {
                                consecutiveFastRejects = 0
                                _channelBusyHint.value = false
                            }
                        }
                        if (!connectedOnce) {
                            initialFailures++
                            // An unpowered bike is expected in VD mode. Log the transition once,
                            // then only occasional milestones rather than every failed dial.
                            if (initialFailures == 1 || initialFailures % 10 == 0) {
                                Logger.d("session: waiting for CCU (initial attempt $initialFailures failed: ${t::class.simpleName}; next in ${delayMs}ms)")
                            }
                        } else {
                            Logger.e("session dropped; reconnecting in ${delayMs}ms", t)
                        }
                        runCatching { channel.close() }
                        // Stop must end a pending initial-connect wait without a long join.
                        var remaining = delayMs
                        while (running && remaining > 0) {
                            val step = minOf(100L, remaining)
                            sleepMs(step)
                            remaining -= step
                        }
                    }
                }
            } catch (t: Throwable) {
                Logger.e("session failed", t)
                if (running) _state.value = MirrorState.Error(t.message ?: "connection lost")
            } finally {
                running = false
                _channelBusyHint.value = false
                runCatching { screen.stop() }
                runCatching { channel.close() }
            }
        }
    }

    /**
     * FrameReader uses blocking socket reads, so a coroutine timeout cannot interrupt
     * a missing ESN_UPDATE / SEC_DATA response. Close RFCOMM from an independent timer:
     * this unblocks read(), allowing the existing reconnect loop to retry authentication.
     */
    private suspend fun performHandshakeWithTimeout(reader: FrameReader): DashSize = coroutineScope {
        val watchdog = launch(Dispatchers.Default) {
            delay(HANDSHAKE_TIMEOUT_MS)
            if (running) {
                Logger.e("session: HANDSHAKE_TIMEOUT after ${HANDSHAKE_TIMEOUT_MS}ms; reconnecting")
                runCatching { channel.close() }
            }
        }
        try {
            Handshake(
                channel = channel,
                reader = reader,
                setupProfile = setupProfile,
                onSkippedFrame = onInboundFrame,
            ).perform()
        } finally {
            watchdog.cancel()
        }
    }

    fun stop() {
        running = false
        _channelBusyHint.value = false
        runCatching { channel.close() } // unblocks the blocking reader
        job = null
        _state.value = MirrorState.Idle
    }

    private sealed interface OutboundCommand {
        data class Send(val frame: OutboundControlFrame) : OutboundCommand
        data object ForceImageRefresh : OutboundCommand
    }

    private class StreamHealth {
        @Volatile var receiverEnded = false
        @Volatile var receiverFailure: Throwable? = null
        @Volatile var writerEnded = false
        @Volatile var writerFailure: Throwable? = null
    }

    private suspend fun streamLoop(reader: FrameReader) = coroutineScope {
        // FrameReader.next() is blocking I/O: a coroutine timeout around it would not interrupt
        // the read. Keep a single dedicated reader and let the sender time out on its channel.
        val incomingFrames = Channel<NaviFrameView>(Channel.BUFFERED)
        val outboundCommands = Channel<OutboundCommand>(
            capacity = CONTROL_QUEUE_CAPACITY,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        // Guards atomic per-frame writes on RFCOMM so priority control replies (e.g. svc=14 ZOOM)
        // flush immediately during an in-flight IMAGE_ACK without ever interleaving frame bytes.
        val writeMutex = Mutex()
        val health = StreamHealth()

        fun checkTransportAlive() {
            if (running && (health.receiverEnded || health.writerEnded)) {
                throw (health.receiverFailure ?: health.writerFailure ?: IllegalStateException("RFCOMM stream closed"))
            }
        }

        val responder = DashControlResponder(
            profile = setupProfile,
            roadNameProvider = { roadNameFlow?.value ?: setupProfile.initialRoadName },
        )
        contentStreamingAllowed = true
        forceResendFrame = false

        val controlWriter = launch(ioDispatcher) {
            try {
                for (cmd in outboundCommands) {
                    if (!running) break
                    when (cmd) {
                        is OutboundCommand.Send -> sendControlFrame(cmd.frame, writeMutex)
                        OutboundCommand.ForceImageRefresh -> forceResendFrame = true
                    }
                }
            } catch (t: Throwable) {
                if (running) {
                    health.writerFailure = t
                    runCatching { channel.close() }
                }
            } finally {
                health.writerEnded = true
            }
        }

        val roadNameCollector = roadNameFlow?.let { flow ->
            launch(Dispatchers.Default) {
                var lastSent = setupProfile.initialRoadName
                flow.collect { next ->
                    if (!running) return@collect
                    if (next != lastSent) {
                        lastSent = next
                        outboundCommands.trySend(
                            OutboundCommand.Send(
                                OutboundControlFrame(
                                    serviceType = ServiceType.ROAD,
                                    payloadDataType = PDT_POINTER,
                                    payload = DashControlResponder.roadNamePayload(next),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        val receiver = launch(ioDispatcher) {
            try {
                while (running && isActive) {
                    val frame = reader.next()
                    if (frame.serviceType == ServiceType.IMAGE_ACK) {
                        incomingFrames.send(frame)
                    } else {
                        Logger.d("dash-in: ${formatInboundFrame(frame)}")
                        var resumeImageRefresh = false
                        if (deduplicateStaticFrames) {
                            when (frame.serviceType) {
                                ServiceType.APP_STOP_CONTENT_UPDATE_REQUEST -> {
                                    val contentType = frame.payload.firstOrNull()?.toInt()?.and(0xff)
                                        ?: DashControlResponder.CONTENT_TYPE_NAVI_IMAGE
                                    if (contentType == DashControlResponder.CONTENT_TYPE_NAVI_IMAGE) {
                                        contentStreamingAllowed = false
                                        Logger.d("session: image stream paused by dash (svc=56)")
                                    }
                                }
                                ServiceType.APP_START_CONTENT_UPDATE_REQUEST -> {
                                    val contentType = frame.payload.firstOrNull()?.toInt()?.and(0xff)
                                        ?: DashControlResponder.CONTENT_TYPE_NAVI_IMAGE
                                    if (contentType == DashControlResponder.CONTENT_TYPE_NAVI_IMAGE) {
                                        contentStreamingAllowed = true
                                        resumeImageRefresh = true
                                        Logger.d("session: image stream resumed by dash (svc=55) -> forcing frame refresh")
                                    }
                                }
                            }
                        }
                        runCatching { responder.onInboundFrame(frame) }
                            .onSuccess { replies ->
                                for (reply in replies) {
                                    outboundCommands.trySend(OutboundCommand.Send(reply))
                                }
                            }
                            .onFailure { Logger.e("dash-in: responder failed for svc=${frame.serviceType}", it) }
                        if (resumeImageRefresh) {
                            // Ordered behind control replies so NAV_STATUS/GPS/APP_SETTING/ZOOM/ROAD
                            // always finish writing to RFCOMM before the refreshed JPEG sends.
                            outboundCommands.trySend(OutboundCommand.ForceImageRefresh)
                        }
                        runCatching { onInboundFrame(frame) }
                            .onFailure { Logger.e("dash-in: observer failed for svc=${frame.serviceType}", it) }
                    }
                }
            } catch (t: Throwable) {
                if (running) {
                    health.receiverFailure = t
                    incomingFrames.close(t)
                }
            } finally {
                health.receiverEnded = true
                incomingFrames.close()
                outboundCommands.close()
            }
        }
        try {
        // Stop-and-wait: send the freshest frame, then block on its IMAGE_ACK before sending the
        // next, so exactly one frame is ever on the link. A sliding window (sending N+1 before N's
        // ACK returns) buffered a frame ahead and added a whole round-trip of latency on slower
        // dashes — visible as constant lag regardless of fps — which isn't worth the peak throughput.
        var lastSend = 0L
        var lastAckAt = 0L
        var lastSentFrame: ByteArray? = null
        var hasPublishedStreaming = false
        var waitedForFrame = false
        var acks = 0
        var skippedStatic = 0
        var pausedTicks = 0
        var windowStart = nowMs()
        var lastStaticLogAt = windowStart
        var ackMsTotal = 0L
        var ackMsMax = 0L
        var frameKbMin = Int.MAX_VALUE
        var frameKbMax = 0
        var consecutiveTimeouts = 0
        while (running) {
            checkTransportAlive()
            if (deduplicateStaticFrames && !contentStreamingAllowed) {
                pausedTicks++
                delay(SILENT_SCREEN_POLL_MS)
                continue
            }
            val jpeg = screen.latestFrame()
            if (jpeg == null) {
                if (!waitedForFrame) {
                    Logger.d("session: waiting for first screen frame")
                    waitedForFrame = true
                }
                delay(SILENT_SCREEN_POLL_MS)
                continue
            }
            val forced = forceResendFrame
            if (deduplicateStaticFrames && !forced) {
                val prev = lastSentFrame
                val sameAsLast = prev != null && (jpeg === prev || (jpeg.size == prev.size && jpeg.contentEquals(prev)))
                val keepaliveDue = staticFrameKeepaliveMs > 0L && (nowMs() - lastSend) >= staticFrameKeepaliveMs
                if (sameAsLast && !keepaliveDue) {
                    skippedStatic++
                    val now = nowMs()
                    if (now - lastStaticLogAt >= STATIC_TELEMETRY_INTERVAL_MS) {
                        Logger.d("session: static hold (sent=$acks skippedStatic=$skippedStatic paused=$pausedTicks lastKb=$lastFrameKb)")
                        if (hasPublishedStreaming && acks == 0) {
                            _state.value = MirrorState.Streaming(0.0, lastFrameKb)
                        }
                        acks = 0
                        skippedStatic = 0
                        pausedTicks = 0
                        ackMsTotal = 0L
                        ackMsMax = 0L
                        frameKbMin = Int.MAX_VALUE
                        frameKbMax = 0
                        windowStart = now
                        lastStaticLogAt = now
                    }
                    delay(SILENT_SCREEN_POLL_MS)
                    continue
                }
            }
            if (!forced) {
                val now = nowMs()
                val intervalWait = if (minIntervalMs > 0L && lastSend > 0L) minIntervalMs - (now - lastSend) else 0L
                val postAckWait = if (minInterFrameGapMs > 0L && lastAckAt > 0L) minInterFrameGapMs - (now - lastAckAt) else 0L
                val wait = maxOf(intervalWait, postAckWait)
                if (wait > 0L) {
                    val deadline = now + wait
                    while (running && !forceResendFrame) {
                        checkTransportAlive()
                        val remaining = deadline - nowMs()
                        if (remaining <= 0L) break
                        delay(minOf(remaining, SILENT_SCREEN_POLL_MS))
                    }
                    if (!running) break
                    checkTransportAlive()
                }
            }
            if (deduplicateStaticFrames && !contentStreamingAllowed) {
                pausedTicks++
                continue
            }
            forceResendFrame = false
            val sentAt = nowMs()
            lastSend = sentAt
            val sentSeq = seq and 0xffff
            sendImage(jpeg, writeMutex)
            lastFrameKb = jpeg.size / 1024
            if (lastFrameKb < frameKbMin) frameKbMin = lastFrameKb
            if (lastFrameKb > frameKbMax) frameKbMax = lastFrameKb
            if (seq == 2) Logger.d("session: first image sent (${jpeg.size} bytes)")
            // Match only this image's ACK. A late or malformed ACK must not unblock a later image,
            // and unrelated messages must not restart the 2-second deadline.
            val acknowledged = awaitImageAck(incomingFrames, sentSeq, ACK_TIMEOUT_MS) { ignored ->
                Logger.d("session: ignoring IMAGE_ACK expected=$sentSeq actual=${ignored ?: "malformed"}")
            }
            if (!running) break
            if (!acknowledged) {
                lastSentFrame = null
                consecutiveTimeouts++
                if (consecutiveTimeouts == 1 || consecutiveTimeouts % 10 == 0) {
                    Logger.e("session: IMAGE_ACK_TIMEOUT seq=$sentSeq after ${ACK_TIMEOUT_MS}ms (consecutive=$consecutiveTimeouts)")
                }
                continue // Send the freshest image without reopening a healthy RFCOMM link.
            }
            lastSentFrame = jpeg
            if (consecutiveTimeouts > 0) {
                Logger.d("session: IMAGE_ACK recovered seq=$sentSeq after $consecutiveTimeouts timeout(s)")
                consecutiveTimeouts = 0
            }
            val ackAt = nowMs()
            lastAckAt = ackAt
            val ackMs = ackAt - sentAt
            ackMsTotal += ackMs
            if (ackMs > ackMsMax) ackMsMax = ackMs
            acks++
            if (!hasPublishedStreaming) {
                hasPublishedStreaming = true
                _state.value = MirrorState.Streaming(1.0, lastFrameKb)
            }
            val elapsed = ackAt - windowStart
            if (elapsed >= 1000) {
                val avgAckMs = if (acks > 0) ackMsTotal / acks else 0L
                val kbRange = if (frameKbMin != Int.MAX_VALUE && frameKbMin != frameKbMax) {
                    " (min=$frameKbMin max=$frameKbMax)"
                } else {
                    ""
                }
                val extra = if (deduplicateStaticFrames && (skippedStatic > 0 || pausedTicks > 0)) {
                    ", skippedStatic=$skippedStatic, paused=$pausedTicks"
                } else {
                    ""
                }
                Logger.d("session: $acks fps, $lastFrameKb KB/frame$kbRange, ack ${avgAckMs}ms avg/${ackMsMax}ms max$extra")
                _state.value = MirrorState.Streaming(acks * 1000.0 / elapsed, lastFrameKb)
                acks = 0
                skippedStatic = 0
                pausedTicks = 0
                ackMsTotal = 0L
                ackMsMax = 0L
                frameKbMin = Int.MAX_VALUE
                frameKbMax = 0
                windowStart = ackAt
                lastStaticLogAt = windowStart
            }
        }
        } finally {
            // Closing the transport is essential: cancelling a coroutine alone cannot unblock
            // a socket InputStream.read() on all Android Bluetooth implementations.
            runCatching { channel.close() }
            roadNameCollector?.cancel()
            receiver.cancel()
            controlWriter.cancel()
            incomingFrames.cancel()
            outboundCommands.cancel()
        }
    }

    private suspend fun sendControlFrame(frame: OutboundControlFrame, writeMutex: Mutex) {
        val logView = NaviFrameView(
            serviceType = frame.serviceType,
            payload = frame.payload,
            frameType = FRAME_TYPE_PHONE,
            payloadDataType = frame.payloadDataType,
        )
        Logger.d("dash-out: ${formatInboundFrame(logView)}")
        val wire = NaviLiteCodec.build(FRAME_TYPE_PHONE, frame.serviceType, frame.payloadDataType, frame.payload)
        writeMutex.withLock {
            channel.write(wire)
        }
    }

    private suspend fun sendImage(jpeg: ByteArray, writeMutex: Mutex) {
        val payload = ByteArray(3 + jpeg.size)
        payload[0] = imageType.toByte()
        payload[1] = (seq and 0xff).toByte()
        payload[2] = ((seq ushr 8) and 0xff).toByte()
        jpeg.copyInto(payload, 3)
        seq++
        val wire = NaviLiteCodec.build(FRAME_TYPE_PHONE, ServiceType.IMAGE, PDT_POINTER, payload)
        writeMutex.withLock {
            channel.write(wire)
        }
    }

    private companion object {
        /** Wait between a dropped link and a reconnect attempt (the dash needs a moment to settle). */
        const val RECONNECT_DELAY_MS = 1500L
        const val HANDSHAKE_TIMEOUT_MS = 5000L
        const val ACK_TIMEOUT_MS = 2000L
        const val SILENT_SCREEN_POLL_MS = 15L
        const val STATIC_TELEMETRY_INTERVAL_MS = 5000L
        const val CONTROL_QUEUE_CAPACITY = 64
        /** Bike-off BT page timeout is ~3-6 s; instant <800 ms rejects indicate SPP channel contention. */
        const val FAST_REJECT_THRESHOLD_MS = 800L
        const val FAST_REJECT_HINT_COUNT = 3
    }
}

/** Returns only for the expected IMAGE_ACK or its deadline; closed transports propagate to reconnect. */
internal suspend fun awaitImageAck(
    incomingFrames: ReceiveChannel<NaviFrameView>,
    expectedSeq: Int,
    timeoutMs: Long,
    onIgnoredAck: (Int?) -> Unit = {},
): Boolean = withTimeoutOrNull(timeoutMs) {
    var matched = false
    while (!matched) {
        val incoming = incomingFrames.receiveCatching().getOrThrow()
        if (incoming.serviceType == ServiceType.IMAGE_ACK) {
            val actual = imageAckSequence(incoming.payload)
            if (actual == expectedSeq) matched = true else onIgnoredAck(actual)
        }
    }
    matched
} == true

/** IMAGE_ACK echoes the JPEG's 16-bit little-endian sequence number. */
internal fun imageAckSequence(payload: ByteArray): Int? =
    if (payload.size >= 2) (payload[0].toInt() and 0xff) or ((payload[1].toInt() and 0xff) shl 8)
    else null
