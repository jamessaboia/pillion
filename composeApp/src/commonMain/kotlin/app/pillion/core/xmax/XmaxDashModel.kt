package app.pillion.core.xmax

import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings

/** Canonical launcher apps supported by XMAX Dash. */
enum class XmaxAppId {
    GOOGLE_MAPS,
    WAZE,
    SPOTIFY,
}

/** Active presentation mode of the XMAX Dash cockpit. */
enum class XmaxDeckMode {
    LAUNCHER,
    SPOTIFY_DECK,
    LIVE_MAP,
}

/** Media transport actions supported by the 1-click Spotify Controls Deck. */
enum class XmaxSpotifyAction {
    NEXT,
    TOGGLE_PLAY_PAUSE,
    PREVIOUS,
    BACK,
}

/** High-contrast geometric vector maneuver arrows rendered in the TBT Hero Card. */
enum class XmaxManeuverIcon {
    STRAIGHT,
    TURN_LEFT,
    TURN_RIGHT,
    SLIGHT_LEFT,
    SLIGHT_RIGHT,
    SHARP_LEFT,
    SHARP_RIGHT,
    UTURN,
    ROUNDABOUT,
    EXIT,
    ARRIVE,
    GENERIC,
}

/** Parsed active turn-by-turn navigation state (from Google Maps notification). */
data class XmaxNavGuidance(
    val distance: String,
    val instruction: String,
    val roadName: String = "",
    val eta: String = "",
    val maneuver: XmaxManeuverIcon = XmaxManeuverIcon.GENERIC,
    /** Remaining trip distance extracted from Google Maps ETA line (e.g. `"168 km"`, `"14,2 km"`). */
    val remainingDistanceText: String? = null,
    /** Numeric remaining trip distance in kilometers (for sunset/fuel touring logic). */
    val remainingDistanceKm: Double? = null,
    /** Normalized 24-hour predicted arrival time (e.g. `"16:40"`, `"18:45"`). */
    val arrivalTimeText: String? = null,
    /** Predicted arrival time as minutes since local midnight (`0..1439`). */
    val arrivalMinutesOfDay: Int? = null,
    /** Parsed remaining trip duration in minutes (e.g. `135` for `"2 h 15 min"`). */
    val remainingDurationMinutes: Int? = null,
)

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

/** Vehicle speed telemetry reported silently by the Yamaha XMAX CCU (`svc=65`). */
data class XmaxSpeedReading(
    val value: Int,
    val unit: SpeedUnit,
)

/** Phone battery telemetry shown in the XMAX Dash left status header (plus optional thermal sensor in tenths of °C). */
data class XmaxPhoneBattery(
    val percent: Int,
    val isCharging: Boolean = false,
    val temperatureTenthsC: Int? = null,
)

/** Live media playback metadata (Spotify-first) rendered in the left Hero Card. */
data class XmaxNowPlaying(
    val title: String,
    val artist: String = "",
    val isPlaying: Boolean = false,
    val packageName: String = PKG_SPOTIFY,
    val albumArtBytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is XmaxNowPlaying) return false
        return title == other.title &&
            artist == other.artist &&
            isPlaying == other.isPlaying &&
            packageName == other.packageName &&
            (albumArtBytes === other.albumArtBytes ||
                (albumArtBytes != null && other.albumArtBytes != null && albumArtBytes.contentEquals(other.albumArtBytes)))
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + artist.hashCode()
        result = 31 * result + isPlaying.hashCode()
        result = 31 * result + packageName.hashCode()
        result = 31 * result + (albumArtBytes?.contentHashCode() ?: 0)
        return result
    }
}

/** Visual tone for the high-contrast full-card Hero takeover feedback on the XMAX TFT. */
enum class XmaxFeedbackKind {
    CONFIRMED,
    WARNING,
    DIAGNOSTIC,
}

/** Transient full-card Hero takeover shown when an action or native cluster command triggers. */
data class XmaxActionFeedback(
    val title: String,
    val subtitle: String,
    val kind: XmaxFeedbackKind,
    val expiresAtMs: Long,
)

/** Platform-agnostic result returned by [XmaxActionExecutor] on item confirmation. */
sealed class XmaxActionOutcome {
    data class Success(val title: String, val subtitle: String) : XmaxActionOutcome()
    data class Warning(val title: String, val subtitle: String) : XmaxActionOutcome()
}

/** Platform-agnostic result returned when triggering Home / Work Select shortcuts (`svc=53`/`54`). */
sealed class XmaxShortcutOutcome {
    data class Started(
        val appId: XmaxAppId,
        val title: String,
        val subtitle: String,
        val roadBarFlash: String,
    ) : XmaxShortcutOutcome()

    data class Warning(
        val title: String,
        val subtitle: String,
        val roadBarFlash: String,
    ) : XmaxShortcutOutcome()
}

/** Platform-agnostic result returned when handling Yamaha's long-press Select Stop Route (`svc=49`). */
sealed class XmaxStopRouteOutcome {
    data class Stopped(
        val title: String,
        val subtitle: String,
        val roadBarFlash: String,
    ) : XmaxStopRouteOutcome()

    data object NoActiveRoute : XmaxStopRouteOutcome()
}

/** Seam isolating platform side-effects (Spotify transport, Live Map promotion, shortcuts) from [XmaxDashController]. */
fun interface XmaxActionExecutor {
    fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome

    fun executeSpotifyAction(action: XmaxSpotifyAction, state: XmaxDashState): XmaxActionOutcome =
        defaultSpotifyActionOutcome(action, state)

    fun navigateToShortcut(destination: XmaxShortcutDestination, state: XmaxDashState): XmaxShortcutOutcome =
        defaultShortcutOutcome(destination)

    fun stopActiveRoute(state: XmaxDashState): XmaxStopRouteOutcome =
        defaultStopRouteOutcome(state)

    fun zoomOutLiveMap(state: XmaxDashState): XmaxActionOutcome =
        defaultZoomOutLiveMapOutcome()
}

/** Immutable state snapshot rendered by XmaxDashRenderer, XmaxHybridScreenSource, and XmaxPreviewScreen. */
data class XmaxDashState(
    val items: List<XmaxMenuItem> = defaultXmaxMenuItems(),
    val selectedIndex: Int = 0,
    val deckMode: XmaxDeckMode = XmaxDeckMode.LAUNCHER,
    val activeLiveMapApp: XmaxAppId? = null,
    val liveMapReady: Boolean = false,
    val speed: XmaxSpeedReading? = null,
    val battery: XmaxPhoneBattery? = null,
    val weather: XmaxWeatherSnapshot? = null,
    val sunset: XmaxSunsetInfo? = null,
    val etaAfterSunset: Boolean = false,
    val nowPlaying: XmaxNowPlaying? = null,
    val navGuidance: XmaxNavGuidance? = null,
    val mediaAccessGranted: Boolean = false,
    val linkConnected: Boolean = false,
    val isPreview: Boolean = false,
    val activeFeedback: XmaxActionFeedback? = null,
    val version: Long = 0L,
) {
    val selectedItem: XmaxMenuItem?
        get() = items.getOrNull(selectedIndex)
}

const val PKG_GOOGLE_MAPS = "com.google.android.apps.maps"
const val PKG_WAZE = "com.waze"
const val PKG_SPOTIFY = "com.spotify.music"
const val DEFAULT_XMAX_ROAD_BAR_TEXT = "XMAX Ride"

private const val MAX_PLAUSIBLE_SPEED = 350

/** Builds the default launcher items using the set of installed package names on the phone. */
fun defaultXmaxMenuItems(
    installedPackages: Set<String> = emptySet(),
    strings: Strings = AppStrings.current(),
): List<XmaxMenuItem> = listOf(
    XmaxMenuItem(
        id = XmaxAppId.GOOGLE_MAPS,
        label = "Google Maps",
        subtitle = strings.tftNavigationSubtitle,
        packageName = PKG_GOOGLE_MAPS,
        installed = PKG_GOOGLE_MAPS in installedPackages,
    ),
    XmaxMenuItem(
        id = XmaxAppId.WAZE,
        label = "Waze",
        subtitle = strings.tftNavigationSubtitle,
        packageName = PKG_WAZE,
        installed = PKG_WAZE in installedPackages,
    ),
    XmaxMenuItem(
        id = XmaxAppId.SPOTIFY,
        label = "Spotify",
        subtitle = strings.tftMusicControlsSubtitle,
        packageName = PKG_SPOTIFY,
        installed = PKG_SPOTIFY in installedPackages,
    ),
)

/** Default pure outcome used by simulator/unit tests when no platform media bridge is wired. */
fun defaultSpotifyActionOutcome(
    action: XmaxSpotifyAction,
    state: XmaxDashState,
    strings: Strings = AppStrings.current(),
): XmaxActionOutcome {
    val np = state.nowPlaying
    return when (action) {
        XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> when {
            np == null -> XmaxActionOutcome.Success("SPOTIFY", strings.spotifyPlayPauseSent)
            np.isPlaying -> XmaxActionOutcome.Success(strings.tftPaused, np.title)
            else -> XmaxActionOutcome.Success(strings.tftPlaying, np.title)
        }
        XmaxSpotifyAction.NEXT -> XmaxActionOutcome.Success(strings.spotifyNextTrackUpper, np?.title ?: "Spotify")
        XmaxSpotifyAction.PREVIOUS -> XmaxActionOutcome.Success(strings.spotifyPrevTrackUpper, np?.title ?: "Spotify")
        XmaxSpotifyAction.BACK -> XmaxActionOutcome.Success(strings.feedbackLauncher, "")
    }
}

/** Default pure outcome used by simulator/unit tests when no platform shortcut launcher is wired. */
fun defaultShortcutOutcome(
    destination: XmaxShortcutDestination,
    strings: Strings = AppStrings.current(),
): XmaxShortcutOutcome = when (destination) {
    XmaxShortcutDestination.HOME -> XmaxShortcutOutcome.Started(
        appId = XmaxAppId.GOOGLE_MAPS,
        title = strings.tftShortcutGoingHome,
        subtitle = XmaxShortcutNavApp.GOOGLE_MAPS.displayName,
        roadBarFlash = strings.roadBarGoingHome,
    )
    XmaxShortcutDestination.WORK -> XmaxShortcutOutcome.Started(
        appId = XmaxAppId.GOOGLE_MAPS,
        title = strings.tftShortcutGoingWork,
        subtitle = XmaxShortcutNavApp.GOOGLE_MAPS.displayName,
        roadBarFlash = strings.roadBarGoingWork,
    )
}

/** Default pure outcome used by simulator/unit tests for `svc=49` Stop Route. */
fun defaultStopRouteOutcome(
    state: XmaxDashState,
    strings: Strings = AppStrings.current(),
): XmaxStopRouteOutcome =
    if (state.deckMode == XmaxDeckMode.LIVE_MAP || state.activeLiveMapApp != null || state.navGuidance != null) {
        XmaxStopRouteOutcome.Stopped(
            title = strings.tftRouteStoppedTitle,
            subtitle = strings.tftRouteStoppedSubtitle,
            roadBarFlash = strings.roadBarRouteStopped,
        )
    } else {
        XmaxStopRouteOutcome.NoActiveRoute
    }

/** Default pure outcome used by simulator/unit tests for `▲▲` Live Map peek-ahead zoom out. */
fun defaultZoomOutLiveMapOutcome(
    strings: Strings = AppStrings.current(),
): XmaxActionOutcome = XmaxActionOutcome.Success(strings.roadBarPeekAhead, "")

/**
 * Formats the dynamic string sent to Yamaha's native bottom bar (`CUR_ROAD_NAME_UPDATE svc=3`),
 * replacing the stock `"Estrada"` placeholder by priority:
 * 1. Active Google Maps Turn-by-Turn (`"<distance> · <road/instruction>"`)
 * 2. Spotify currently playing (`"<title> - <artist>"`)
 * 3. Spotify paused with a loaded track (`"|| Pausado · <title>"` / `"|| Paused · <title>"`)
 *    — keeps the bar useful in Waze (which provides no TBT text) and route-free screens
 * 4. Idle fallback (`"XMAX Ride"`)
 */
fun formatXmaxRoadBarText(
    state: XmaxDashState,
    strings: Strings = AppStrings.current(),
): String {
    val nav = state.navGuidance
    if (nav != null) {
        val primary = nav.roadName.trim().ifBlank { nav.instruction.trim() }
        val dist = nav.distance.trim()
        val combined = when {
            dist.isNotBlank() && primary.isNotBlank() -> "$dist · $primary"
            primary.isNotBlank() -> primary
            dist.isNotBlank() -> dist
            else -> ""
        }
        if (combined.isNotBlank()) return combined
    }

    val np = state.nowPlaying
    if (np != null && np.title.isNotBlank()) {
        val title = np.title.trim()
        if (np.isPlaying) {
            val artist = np.artist.trim()
            return if (artist.isNotBlank()) "$title - $artist" else title
        }
        return "${strings.roadBarPausedPrefix}$title"
    }

    return DEFAULT_XMAX_ROAD_BAR_TEXT
}

/** Formats a transient Yamaha CCU ASCII-safe track title reveal (`"> <Title> - <Artist>"`). */
fun formatXmaxTrackFlashText(nowPlaying: XmaxNowPlaying): String {
    val title = nowPlaying.title.trim()
    val artist = nowPlaying.artist.trim()
    return if (artist.isNotBlank()) "> $title - $artist" else "> $title"
}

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
