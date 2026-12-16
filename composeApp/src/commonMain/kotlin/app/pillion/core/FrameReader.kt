package app.pillion.core

import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.ServiceType

/** A frame parsed off the wire. */
data class NaviFrameView(
    val serviceType: Int,
    val payload: ByteArray,
    val frameType: Int = 0,
    val payloadDataType: Int = 0,
)

private const val HEX_CHARS = "0123456789abcdef"

/** Formats an inbound NaviLite frame for single-line diagnostic logging. */
internal fun formatInboundFrame(frame: NaviFrameView, maxPayloadBytes: Int = 64): String {
    val limit = maxPayloadBytes.coerceAtLeast(0)
    val shown = minOf(frame.payload.size, limit)
    val hex = buildString {
        for (i in 0 until shown) {
            if (i > 0) append(' ')
            val b = frame.payload[i].toInt() and 0xff
            append(HEX_CHARS[b ushr 4])
            append(HEX_CHARS[b and 0x0f])
        }
        val remaining = frame.payload.size - shown
        if (remaining > 0) {
            if (shown > 0) append(' ')
            append("... (+")
            append(remaining)
            append(" bytes)")
        }
    }
    return "svc=${frame.serviceType}(${ServiceType.nameOf(frame.serviceType)}) " +
        "ft=${frame.frameType} pdt=${frame.payloadDataType} len=${frame.payload.size} hex=$hex"
}

/**
 * Reads complete NaviLite frames from a [ByteChannel]. Single responsibility: framing/resync.
 * It owns no transport and no protocol semantics beyond locating frame boundaries.
 */
class FrameReader(private val channel: ByteChannel) {
    private var buf = ByteArray(0)
    private val tmp = ByteArray(8192)

    fun next(): NaviFrameView {
        fill(NaviLiteCodec.HEADER_SIZE + NaviLiteCodec.CRC_SIZE)
        while (!NaviLiteCodec.hasMagicAt(buf, 0)) dropOne()
        val len = NaviLiteCodec.frameLengthAt(buf, 0)
        check(len >= NaviLiteCodec.HEADER_SIZE + NaviLiteCodec.CRC_SIZE) { "bad frame length $len" }
        fill(len)
        val view = NaviFrameView(
            serviceType = NaviLiteCodec.serviceTypeAt(buf, 0),
            payload = NaviLiteCodec.payloadAt(buf, 0),
            frameType = NaviLiteCodec.frameTypeAt(buf, 0),
            payloadDataType = NaviLiteCodec.payloadDataTypeAt(buf, 0),
        )
        buf = buf.copyOfRange(len, buf.size)
        return view
    }

    private fun fill(n: Int) {
        while (buf.size < n) {
            val r = channel.read(tmp)
            if (r < 0) error("channel closed")
            if (r > 0) buf += tmp.copyOf(r)
        }
    }

    private fun dropOne() {
        fill(4)
        buf = buf.copyOfRange(1, buf.size)
    }
}
