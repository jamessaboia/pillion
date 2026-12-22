package app.pillion.core

import app.pillion.protocol.PDT_POINTER
import app.pillion.protocol.PDT_VALUE
import app.pillion.protocol.ServiceType

/**
 * Configures the state advertised to the Yamaha/Garmin cluster in the post-auth setup burst
 * and in runtime [ServiceType.APP_START_CONTENT_UPDATE_REQUEST] refreshes.
 */
data class DashSetupProfile(
    val navActive: Boolean,
    val homeAvailable: Boolean,
    val officeAvailable: Boolean,
    val initialZoomLevel: Int = DEFAULT_INITIAL_ZOOM_LEVEL,
    val initialRoadName: String = "",
) {
    companion object {
        const val DEFAULT_INITIAL_ZOOM_LEVEL = 12
        const val UPSTREAM_INITIAL_ZOOM_LEVEL = 7
        const val MIN_INTERIOR_ZOOM_LEVEL = 8
        const val MAX_INTERIOR_ZOOM_LEVEL = 18

        /** Upstream Pillion baseline (inactive nav/home/office, zoom=7). */
        val UPSTREAM_DEFAULT = DashSetupProfile(
            navActive = false,
            homeAvailable = false,
            officeAvailable = false,
            initialZoomLevel = UPSTREAM_INITIAL_ZOOM_LEVEL,
        )

        /**
         * XMAX 300 probe profile: advertises active nav/home/office and a centered zoom level
         * to test repeatable zoom (51/52) and Select-menu commands (49/50/53/54).
         */
        val XMAX_PROBE = DashSetupProfile(
            navActive = true,
            homeAvailable = true,
            officeAvailable = true,
            initialZoomLevel = DEFAULT_INITIAL_ZOOM_LEVEL,
        )
    }
}

/** A phone -> dash NaviLite control frame queued for serialized RFCOMM transmission. */
data class OutboundControlFrame(
    val serviceType: Int,
    val payloadDataType: Int,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OutboundControlFrame) return false
        return serviceType == other.serviceType &&
            payloadDataType == other.payloadDataType &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = serviceType
        result = 31 * result + payloadDataType
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/**
 * Pure protocol state machine translating inbound NaviLite dashboard requests into outbound
 * control updates (zoom acknowledgements and content-start state refreshes).
 *
 * Single responsibility: decide which control frames to emit; owns no transport or coroutines.
 */
class DashControlResponder(
    private val profile: DashSetupProfile = DashSetupProfile.XMAX_PROBE,
    private val roadNameProvider: () -> String = { profile.initialRoadName },
) {
    var currentZoomLevel: Int = profile.initialZoomLevel
        private set

    fun onInboundFrame(frame: NaviFrameView): List<OutboundControlFrame> = when (frame.serviceType) {
        ServiceType.APP_MAP_ZOOM_IN_REQUEST -> {
            currentZoomLevel = nextZoomInLevel(currentZoomLevel)
            listOf(OutboundControlFrame(ServiceType.ZOOM, PDT_POINTER, zoomPayload(currentZoomLevel)))
        }
        ServiceType.APP_MAP_ZOOM_OUT_REQUEST -> {
            currentZoomLevel = nextZoomOutLevel(currentZoomLevel)
            listOf(OutboundControlFrame(ServiceType.ZOOM, PDT_POINTER, zoomPayload(currentZoomLevel)))
        }
        ServiceType.APP_GO_HOME_REQUEST,
        ServiceType.APP_GO_OFFICE_REQUEST -> listOf(
            OutboundControlFrame(ServiceType.ROUTE_CALC_PROGRESS, PDT_VALUE, byteArrayOf(100)),
            OutboundControlFrame(ServiceType.NAV_STATUS, PDT_VALUE, boolStatusPayload(true)),
        )
        ServiceType.APP_START_CONTENT_UPDATE_REQUEST -> {
            val contentType = frame.payload.firstOrNull()?.toInt()?.and(0xff) ?: CONTENT_TYPE_NAVI_IMAGE
            if (contentType == CONTENT_TYPE_NAVI_IMAGE) {
                buildList {
                    add(OutboundControlFrame(ServiceType.NAV_STATUS, PDT_VALUE, boolStatusPayload(profile.navActive)))
                    add(OutboundControlFrame(ServiceType.GPS, PDT_VALUE, boolStatusPayload(true)))
                    add(OutboundControlFrame(ServiceType.APP_SETTING, PDT_VALUE, boolStatusPayload(true)))
                    add(OutboundControlFrame(ServiceType.ZOOM, PDT_POINTER, zoomPayload(currentZoomLevel)))
                    val roadBytes = roadNamePayload(roadNameProvider())
                    if (roadBytes.isNotEmpty()) {
                        add(OutboundControlFrame(ServiceType.ROAD, PDT_POINTER, roadBytes))
                    }
                }
            } else {
                emptyList()
            }
        }
        else -> emptyList()
    }

    companion object {
        const val CONTENT_TYPE_NAVI_IMAGE = 1
        const val MAX_ROAD_NAME_BYTES = 64

        private val ZOOM_TAIL = byteArrayOf(
            0x19, // max level (25) observed in verified SETUP_BURST
            0x06, 0x00, // prefix/length bytes observed in verified SETUP_BURST
            0x30, 0x2e, 0x32, 0x20, 0x6d, 0x69, // ASCII "0.2 mi"
        )

        private val SPEED_LIMIT_NONE_PAYLOAD = byteArrayOf(0, 0, 0, 0, 0x03, 0x6d, 0x70, 0x68)

        fun boolStatusPayload(enabled: Boolean): ByteArray =
            if (enabled) byteArrayOf(1, 0) else byteArrayOf(0, 0)

        /**
         * Encodes a `CUR_ROAD_NAME_UPDATE (svc=3)` payload: raw UTF-8 bytes without length prefix,
         * sanitized against control chars and non-BMP emojis, truncated safely on UTF-8 character
         * boundaries to at most [maxBytes] (64 bytes per `docs/PROTOCOL.md`).
         */
        fun roadNamePayload(text: String, maxBytes: Int = MAX_ROAD_NAME_BYTES): ByteArray {
            if (text.isBlank() || maxBytes <= 0) return ByteArray(0)
            val cleaned = buildString(text.length) {
                var prevSpace = true
                for (ch in text) {
                    if (ch.isSurrogate()) continue
                    if (ch < ' ' || ch == '\u007f') {
                        if (!prevSpace) {
                            append(' ')
                            prevSpace = true
                        }
                        continue
                    }
                    if (ch == ' ') {
                        if (!prevSpace) {
                            append(' ')
                            prevSpace = true
                        }
                    } else {
                        append(ch)
                        prevSpace = false
                    }
                }
            }.trim()
            if (cleaned.isEmpty()) return ByteArray(0)

            val fullBytes = cleaned.encodeToByteArray()
            if (fullBytes.size <= maxBytes) return fullBytes

            val truncated = StringBuilder(cleaned.length)
            var usedBytes = 0
            for (ch in cleaned) {
                val charBytes = when {
                    ch.code <= 0x7F -> 1
                    ch.code <= 0x7FF -> 2
                    else -> 3
                }
                if (usedBytes + charBytes > maxBytes) break
                truncated.append(ch)
                usedBytes += charBytes
            }
            return truncated.toString().trimEnd().encodeToByteArray()
        }

        /**
         * Builds a 10-byte `MAP_ZOOM_LEVEL_UPDATE` payload matching the wire format accepted by
         * `006-B3952-03`, changing only byte 0 (`level`).
         */
        fun zoomPayload(level: Int): ByteArray {
            val out = ByteArray(1 + ZOOM_TAIL.size)
            out[0] = (level and 0xff).toByte()
            ZOOM_TAIL.copyInto(out, 1)
            return out
        }

        /** Post-auth 11-frame setup burst parameterized by [profile]. */
        fun setupBurst(profile: DashSetupProfile = DashSetupProfile.XMAX_PROBE): List<OutboundControlFrame> = listOf(
            OutboundControlFrame(ServiceType.NAV_STATUS, PDT_VALUE, boolStatusPayload(profile.navActive)),
            OutboundControlFrame(ServiceType.DAY_NIGHT, PDT_VALUE, boolStatusPayload(true)),
            OutboundControlFrame(ServiceType.HOME, PDT_VALUE, boolStatusPayload(profile.homeAvailable)),
            OutboundControlFrame(ServiceType.OFFICE, PDT_VALUE, boolStatusPayload(profile.officeAvailable)),
            OutboundControlFrame(ServiceType.GPS, PDT_VALUE, boolStatusPayload(true)),
            OutboundControlFrame(ServiceType.APP_SETTING, PDT_VALUE, boolStatusPayload(false)),
            OutboundControlFrame(ServiceType.ZOOM, PDT_POINTER, zoomPayload(profile.initialZoomLevel)),
            OutboundControlFrame(ServiceType.ROAD, PDT_POINTER, roadNamePayload(profile.initialRoadName)),
            OutboundControlFrame(ServiceType.SPEED_LIMIT, PDT_POINTER, SPEED_LIMIT_NONE_PAYLOAD.copyOf()),
            OutboundControlFrame(ServiceType.GPS, PDT_VALUE, boolStatusPayload(true)),
            OutboundControlFrame(ServiceType.APP_SETTING, PDT_VALUE, boolStatusPayload(true)),
        )

        private fun nextZoomInLevel(current: Int): Int =
            if (current < DashSetupProfile.MAX_INTERIOR_ZOOM_LEVEL) {
                maxOf(current + 1, DashSetupProfile.MIN_INTERIOR_ZOOM_LEVEL)
            } else {
                DashSetupProfile.DEFAULT_INITIAL_ZOOM_LEVEL
            }

        private fun nextZoomOutLevel(current: Int): Int =
            if (current > DashSetupProfile.MIN_INTERIOR_ZOOM_LEVEL) {
                minOf(current - 1, DashSetupProfile.MAX_INTERIOR_ZOOM_LEVEL)
            } else {
                DashSetupProfile.DEFAULT_INITIAL_ZOOM_LEVEL
            }
    }
}
