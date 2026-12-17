package app.pillion.core.xmax

/** Canonical launcher apps supported by XMAX Dash. */
enum class XmaxAppId {
    GOOGLE_MAPS,
    WAZE,
    SPOTIFY,
}

/** One selectable tile in the XMAX Dash launcher deck. */
data class XmaxMenuItem(
    val id: XmaxAppId,
    val label: String,
    val subtitle: String,
    val packageName: String,
    val installed: Boolean,
)

/** Speed unit decoded from NaviLite MCU_VEHICLE_SPEED_UPDATE (svc=65). */
enum class SpeedUnit(val label: String) {
    KMH("km/h"),
    MPH("mph"),
}

/** Vehicle speed telemetry reported by the Yamaha XMAX CCU. */
data class XmaxSpeedReading(
    val value: Int,
    val unit: SpeedUnit,
)

/** Visual tone for transient bottom-bar feedback on the XMAX TFT. */
enum class XmaxFeedbackKind {
    CONFIRMED,
    NOT_INSTALLED,
    DIAGNOSTIC,
}

/** Transient confirmation or diagnostic toast rendered on the XMAX TFT. */
data class XmaxActionFeedback(
    val message: String,
    val kind: XmaxFeedbackKind,
    val expiresAtMs: Long,
)

/** Immutable state snapshot rendered by XmaxDashRenderer and XmaxPreviewScreen. */
data class XmaxDashState(
    val items: List<XmaxMenuItem> = defaultXmaxMenuItems(),
    val selectedIndex: Int = 0,
    val speed: XmaxSpeedReading? = null,
    val clockText: String = "--:--",
    val linkConnected: Boolean = false,
    val isPreview: Boolean = false,
    val activeFeedback: XmaxActionFeedback? = null,
    val version: Long = 0L,
    internal val pendingUpAnchor: Int? = null,
    internal val pendingUpAtMs: Long? = null,
) {
    val selectedItem: XmaxMenuItem?
        get() = items.getOrNull(selectedIndex)
}

const val PKG_GOOGLE_MAPS = "com.google.android.apps.maps"
const val PKG_WAZE = "com.waze"
const val PKG_SPOTIFY = "com.spotify.music"

private const val MAX_PLAUSIBLE_SPEED = 350

/** Builds the default launcher items using the set of installed package names on the phone. */
fun defaultXmaxMenuItems(installedPackages: Set<String> = emptySet()): List<XmaxMenuItem> = listOf(
    XmaxMenuItem(
        id = XmaxAppId.GOOGLE_MAPS,
        label = "Google Maps",
        subtitle = "Navigation",
        packageName = PKG_GOOGLE_MAPS,
        installed = PKG_GOOGLE_MAPS in installedPackages,
    ),
    XmaxMenuItem(
        id = XmaxAppId.WAZE,
        label = "Waze",
        subtitle = "Navigation",
        packageName = PKG_WAZE,
        installed = PKG_WAZE in installedPackages,
    ),
    XmaxMenuItem(
        id = XmaxAppId.SPOTIFY,
        label = "Spotify",
        subtitle = "Music",
        packageName = PKG_SPOTIFY,
        installed = PKG_SPOTIFY in installedPackages,
    ),
)

/**
 * Defensive parser for NaviLite `MCU_VEHICLE_SPEED_UPDATE (svc=65)`.
 * Protocol layout (`docs/PROTOCOL.md`): `speedUnit UInt8` (byte 0: `1` = mph, otherwise km/h),
 * `speedValue UInt16 LE` (bytes 1..2). Returns null for truncated or implausible payloads.
 */
fun parseVehicleSpeed(payload: ByteArray): XmaxSpeedReading? {
    if (payload.size < 3) return null
    val unitByte = payload[0].toInt() and 0xff
    val rawSpeed = (payload[1].toInt() and 0xff) or ((payload[2].toInt() and 0xff) shl 8)
    if (rawSpeed !in 0..MAX_PLAUSIBLE_SPEED) return null
    val unit = if (unitByte == 1) SpeedUnit.MPH else SpeedUnit.KMH
    return XmaxSpeedReading(value = rawSpeed, unit = unit)
}

/** Encodes a `MCU_VEHICLE_SPEED_UPDATE (svc=65)` payload for simulation and unit tests. */
fun buildVehicleSpeedPayload(value: Int, unit: SpeedUnit = SpeedUnit.KMH): ByteArray {
    val clamped = value.coerceIn(0, MAX_PLAUSIBLE_SPEED)
    return byteArrayOf(
        if (unit == SpeedUnit.MPH) 1 else 0,
        (clamped and 0xff).toByte(),
        ((clamped ushr 8) and 0xff).toByte(),
    )
}
