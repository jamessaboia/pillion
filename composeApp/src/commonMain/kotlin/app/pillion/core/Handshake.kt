package app.pillion.core

import app.pillion.protocol.Auth
import app.pillion.protocol.FRAME_TYPE_PHONE
import app.pillion.protocol.NaviLiteCodec
import app.pillion.protocol.PDT_POINTER
import app.pillion.protocol.PDT_VALUE
import app.pillion.protocol.ServiceType

/**
 * Runs the NaviLite connection handshake: ESN-ack -> AUTH_REQUEST -> echo-auth -> setup burst.
 * Single responsibility: the handshake sequence. Depends only on the channel/reader abstractions.
 */
class Handshake(
    private val channel: ByteChannel,
    private val reader: FrameReader,
    private val setupProfile: DashSetupProfile = DashSetupProfile.XMAX_PROBE,
    private val onSkippedFrame: (NaviFrameView) -> Unit = {},
) {
    /** @return the dash image size resolved from the CCU part number (see [NaviLiteDisplay]). */
    fun perform(): DashSize {
        Logger.d("handshake: waiting for ESN_UPDATE")
        awaitService(ServiceType.ESN_UPDATE)
        send(ServiceType.ESN_ACK, PDT_VALUE, byteArrayOf(1, 0))
        send(ServiceType.AUTH_REQUEST, PDT_POINTER, AUTH_REQUEST_PAYLOAD)
        Logger.d("handshake: waiting for SEC_DATA")
        val secData = awaitService(ServiceType.SEC_DATA)
        val partNumber = Auth.partNumber(secData.payload)
        Logger.d("handshake: SEC_DATA part=$partNumber")
        send(ServiceType.SEC_DATA_ACK, PDT_POINTER, Auth.secDataAckPayload(secData.payload))
        for (frame in DashControlResponder.setupBurst(setupProfile)) {
            send(frame.serviceType, frame.payloadDataType, frame.payload)
        }
        Logger.d("handshake: setup burst sent, authenticated")
        return NaviLiteDisplay.forCcuPartNumber(partNumber)
    }

    private fun awaitService(serviceType: Int): NaviFrameView {
        var f = reader.next()
        while (f.serviceType != serviceType) {
            Logger.d("dash-in(handshake): ${formatInboundFrame(f)}")
            runCatching { onSkippedFrame(f) }
                .onFailure { Logger.e("dash-in(handshake): observer failed for svc=${f.serviceType}", it) }
            f = reader.next()
        }
        return f
    }

    private fun send(serviceType: Int, payloadDataType: Int, payload: ByteArray) {
        channel.write(NaviLiteCodec.build(FRAME_TYPE_PHONE, serviceType, payloadDataType, payload))
    }

    private companion object {
        // appVersion 1820 (0x071c) + extra
        val AUTH_REQUEST_PAYLOAD = byteArrayOf(0x1c, 0x07, 0, 1, 0, 0, 0, 0)
    }
}
