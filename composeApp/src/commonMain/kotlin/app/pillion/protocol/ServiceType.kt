package app.pillion.protocol

/** NaviLite frameType for messages the phone sends to the bike (observed on the wire). */
internal const val FRAME_TYPE_PHONE: Int = 6

/** NaviLite payloadDataType values. */
internal const val PDT_VALUE: Int = 0
internal const val PDT_POINTER: Int = 1

/** NaviLite service-type identifiers (the message catalogue we use). */
internal object ServiceType {
    // handshake
    const val ESN_UPDATE = 66
    const val ESN_ACK = 81
    const val AUTH_REQUEST = 33
    const val AUTH_ACK = 82
    const val SEC_DATA = 83
    const val SEC_DATA_ACK = 84
    // image channel
    const val IMAGE = 0
    const val IMAGE_ACK = 80
    // post-auth setup burst
    const val NAV_STATUS = 2
    const val DAY_NIGHT = 31
    const val HOME = 10
    const val OFFICE = 11
    const val GPS = 13
    const val APP_SETTING = 12
    const val ZOOM = 14
    const val ROUTE_CALC_PROGRESS = 15
    const val ROAD = 3
    const val SPEED_LIMIT = 17
    // dash -> phone commands & telemetry (docs/PROTOCOL.md)
    const val APP_START_ROUTE_REQUEST = 48
    const val APP_STOP_ROUTE_REQUEST = 49
    const val APP_SKIP_NEXT_WAYPOINT_REQUEST = 50
    const val APP_MAP_ZOOM_IN_REQUEST = 51
    const val APP_MAP_ZOOM_OUT_REQUEST = 52
    const val APP_GO_HOME_REQUEST = 53
    const val APP_GO_OFFICE_REQUEST = 54
    const val APP_START_CONTENT_UPDATE_REQUEST = 55
    const val APP_STOP_CONTENT_UPDATE_REQUEST = 56
    const val MCU_VEHICLE_SPEED_UPDATE = 65
    const val MCU_SYSINFO_UPDATE = 69
    const val MCU_DIALOG_USER_SELECT_UPDATE = 70

    fun nameOf(serviceType: Int): String = when (serviceType) {
        IMAGE -> "IMAGE"
        NAV_STATUS -> "NAV_STATUS"
        ROAD -> "ROAD"
        HOME -> "HOME"
        OFFICE -> "OFFICE"
        APP_SETTING -> "APP_SETTING"
        GPS -> "GPS"
        ZOOM -> "ZOOM"
        ROUTE_CALC_PROGRESS -> "ROUTE_CALC_PROGRESS"
        SPEED_LIMIT -> "SPEED_LIMIT"
        DAY_NIGHT -> "DAY_NIGHT"
        AUTH_REQUEST -> "AUTH_REQUEST"
        APP_START_ROUTE_REQUEST -> "APP_START_ROUTE_REQUEST"
        APP_STOP_ROUTE_REQUEST -> "APP_STOP_ROUTE_REQUEST"
        APP_SKIP_NEXT_WAYPOINT_REQUEST -> "APP_SKIP_NEXT_WAYPOINT_REQUEST"
        APP_MAP_ZOOM_IN_REQUEST -> "APP_MAP_ZOOM_IN_REQUEST"
        APP_MAP_ZOOM_OUT_REQUEST -> "APP_MAP_ZOOM_OUT_REQUEST"
        APP_GO_HOME_REQUEST -> "APP_GO_HOME_REQUEST"
        APP_GO_OFFICE_REQUEST -> "APP_GO_OFFICE_REQUEST"
        APP_START_CONTENT_UPDATE_REQUEST -> "APP_START_CONTENT_UPDATE_REQUEST"
        APP_STOP_CONTENT_UPDATE_REQUEST -> "APP_STOP_CONTENT_UPDATE_REQUEST"
        MCU_VEHICLE_SPEED_UPDATE -> "MCU_VEHICLE_SPEED_UPDATE"
        ESN_UPDATE -> "ESN_UPDATE"
        MCU_SYSINFO_UPDATE -> "MCU_SYSINFO_UPDATE"
        MCU_DIALOG_USER_SELECT_UPDATE -> "MCU_DIALOG_USER_SELECT_UPDATE"
        IMAGE_ACK -> "IMAGE_ACK"
        ESN_ACK -> "ESN_ACK"
        AUTH_ACK -> "AUTH_ACK"
        SEC_DATA -> "SEC_DATA"
        SEC_DATA_ACK -> "SEC_DATA_ACK"
        else -> "UNKNOWN"
    }
}
