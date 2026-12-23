package app.pillion.core.xmax

import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** High-level weather condition bucket mapped from WMO weather codes (Open-Meteo). */
enum class XmaxWeatherCondition {
    CLEAR,
    CLOUDY,
    FOG,
    RAIN,
    STORM,
}

/** WGS84 coordinate pair used for local and 15 km projected rain-ahead weather queries. */
data class XmaxGeoPoint(
    val latitude: Double,
    val longitude: Double,
)

/**
 * Latest ambient + rain-ahead weather snapshot (sourced from free non-commercial Open-Meteo).
 * Displayed subtly in the idle Launcher Hero Card and used for proactive `svc=3` rain alerts.
 */
data class XmaxWeatherSnapshot(
    val temperatureC: Int,
    val condition: XmaxWeatherCondition,
    val localRainProbPct: Int,
    val localRainMmPerH: Double,
    val aheadRainProbPct: Int? = null,
    val aheadRainMmPerH: Double? = null,
    val aheadDistanceKm: Int = DEFAULT_WEATHER_AHEAD_KM,
    val sunsetMinutesOfDay: Int? = null,
    val sunsetTimeText: String? = null,
    val fetchedAtMs: Long = 0L,
)

/** Actionable rain warning evaluated from [XmaxWeatherSnapshot] for `svc=3` & Launcher badge. */
data class XmaxRainAlert(
    val isAhead: Boolean,
    val distanceKm: Int,
    val probabilityPct: Int,
    val precipitationMm: Double,
)

const val DEFAULT_WEATHER_AHEAD_KM = 15
const val WEATHER_RAIN_PROB_THRESHOLD_PCT = 50
const val WEATHER_RAIN_MM_THRESHOLD = 0.3
private const val EARTH_RADIUS_KM = 6371.0

/** Maps Open-Meteo WMO weather interpretation codes to a glanceable rider bucket. */
fun wmoCodeToWeatherCondition(code: Int): XmaxWeatherCondition = when (code) {
    0, 1 -> XmaxWeatherCondition.CLEAR
    2, 3 -> XmaxWeatherCondition.CLOUDY
    45, 48 -> XmaxWeatherCondition.FOG
    95, 96, 99 -> XmaxWeatherCondition.STORM
    in 51..86 -> XmaxWeatherCondition.RAIN
    else -> XmaxWeatherCondition.CLOUDY
}

/**
 * Projects a destination point [distanceKm] ahead along [bearingDeg] (clockwise from true North)
 * using the spherical Earth destination formula.
 */
fun projectPointAhead(
    latitudeDeg: Double,
    longitudeDeg: Double,
    bearingDeg: Double,
    distanceKm: Double = DEFAULT_WEATHER_AHEAD_KM.toDouble(),
): XmaxGeoPoint {
    val lat1 = latitudeDeg * PI / 180.0
    val lon1 = longitudeDeg * PI / 180.0
    val brng = bearingDeg * PI / 180.0
    val angDist = distanceKm / EARTH_RADIUS_KM

    val sinLat1 = sin(lat1)
    val cosLat1 = cos(lat1)
    val sinDist = sin(angDist)
    val cosDist = cos(angDist)

    val lat2 = asin((sinLat1 * cosDist + cosLat1 * sinDist * cos(brng)).coerceIn(-1.0, 1.0))
    val lon2 = lon1 + atan2(sin(brng) * sinDist * cosLat1, cosDist - sinLat1 * sin(lat2))

    val lat2Deg = lat2 * 180.0 / PI
    val rawLon2Deg = lon2 * 180.0 / PI
    val normLon2Deg = ((rawLon2Deg + 540.0) % 360.0) - 180.0
    return XmaxGeoPoint(latitude = lat2Deg, longitude = normLon2Deg)
}

/** Great-circle distance in kilometers between two coordinates (Haversine). */
fun distanceKmBetween(a: XmaxGeoPoint, b: XmaxGeoPoint): Double {
    val dLat = (b.latitude - a.latitude) * PI / 180.0
    val dLon = (b.longitude - a.longitude) * PI / 180.0
    val lat1 = a.latitude * PI / 180.0
    val lat2 = b.latitude * PI / 180.0
    val sinHalfLat = sin(dLat / 2.0)
    val sinHalfLon = sin(dLon / 2.0)
    val h = sinHalfLat * sinHalfLat + cos(lat1) * cos(lat2) * sinHalfLon * sinHalfLon
    return 2.0 * EARTH_RADIUS_KM * asin(sqrt(h.coerceIn(0.0, 1.0)))
}

/**
 * Evaluates whether [snapshot] warrants a proactive rain alert.
 * Returns null in dry weather so Yamaha's `svc=3` bottom bar stays clean.
 */
fun evaluateRainAlert(snapshot: XmaxWeatherSnapshot): XmaxRainAlert? {
    val localProb = snapshot.localRainProbPct.coerceIn(0, 100)
    val localMm = snapshot.localRainMmPerH.coerceAtLeast(0.0)
    val localWetNow = snapshot.condition == XmaxWeatherCondition.RAIN ||
        snapshot.condition == XmaxWeatherCondition.STORM
    val localRain = localWetNow ||
        localProb >= WEATHER_RAIN_PROB_THRESHOLD_PCT ||
        localMm >= WEATHER_RAIN_MM_THRESHOLD

    val aheadProb = snapshot.aheadRainProbPct?.coerceIn(0, 100)
    val aheadMm = snapshot.aheadRainMmPerH?.coerceAtLeast(0.0)
    val aheadRain = (aheadProb != null && aheadProb >= WEATHER_RAIN_PROB_THRESHOLD_PCT) ||
        (aheadMm != null && aheadMm >= WEATHER_RAIN_MM_THRESHOLD)

    if (!localRain && !aheadRain) return null

    // Prioritize the 15 km ahead warning whenever rain is ahead and not already stronger locally.
    if (aheadRain && (!localRain || (aheadProb ?: 0) > localProb)) {
        val displayProb = (aheadProb ?: WEATHER_RAIN_PROB_THRESHOLD_PCT)
            .coerceAtLeast(WEATHER_RAIN_PROB_THRESHOLD_PCT)
        return XmaxRainAlert(
            isAhead = true,
            distanceKm = snapshot.aheadDistanceKm.coerceAtLeast(1),
            probabilityPct = displayProb,
            precipitationMm = aheadMm ?: 0.0,
        )
    }

    val displayProb = when {
        localProb >= WEATHER_RAIN_PROB_THRESHOLD_PCT -> localProb
        localWetNow -> 100
        else -> WEATHER_RAIN_PROB_THRESHOLD_PCT
    }
    return XmaxRainAlert(
        isAhead = false,
        distanceKm = 0,
        probabilityPct = displayProb,
        precipitationMm = localMm,
    )
}

/**
 * Formats an ASCII-safe, concise rain warning for Yamaha's native bottom bar (`svc=3`, ≤ 64 UTF-8 B).
 * Examples: `"! Chuva 15km · 75%"`, `"! Chuva em breve · 65%"`, `"! Rain 15km · 75%"`.
 */
fun formatXmaxRainBarText(
    alert: XmaxRainAlert,
    strings: Strings = AppStrings.current(),
): String = if (alert.isAhead) {
    "${strings.roadBarRainAheadPrefix}${alert.distanceKm}km · ${alert.probabilityPct}%"
} else {
    "${strings.roadBarRainSoonPrefix}${alert.probabilityPct}%"
}

/**
 * Formats the compact rain-only alert pill rendered inside the idle Launcher Hero Card (`480×234`).
 * Uses clean text without ASCII `"!"` because [XmaxDashRenderer] draws a crisp vector raindrop icon
 * next to it. Returns null in dry weather to avoid duplicating Yamaha XMAX 300's native ambient
 * temperature/status bar.
 * Examples: `"Chuva 15km · 75%"`, `"Chuva · 65%"`, `"Rain 15km · 75%"`.
 */
fun formatXmaxWeatherPillText(
    snapshot: XmaxWeatherSnapshot,
    strings: Strings = AppStrings.current(),
): String? {
    val alert = evaluateRainAlert(snapshot) ?: return null
    return if (alert.isAhead) {
        "${strings.tftWeatherRainShort} ${alert.distanceKm}km · ${alert.probabilityPct}%"
    } else {
        "${strings.tftWeatherRainShort} · ${alert.probabilityPct}%"
    }
}

/**
 * True only when the TFT-visible rain alert state actually changed (ignoring dry temperature/
 * timestamp drift), preserving static-frame deduplication (`1500 ms` keepalive).
 */
fun hasMeaningfulWeatherDisplayChange(
    previous: XmaxWeatherSnapshot?,
    next: XmaxWeatherSnapshot?,
): Boolean = previous?.let(::evaluateRainAlert) != next?.let(::evaluateRainAlert)

/**
 * Builds the zero-cost Open-Meteo Forecast API URL (no API key required, CC-BY 4.0 non-commercial).
 * Combines current and optional 15 km ahead coordinates into a single lightweight HTTP GET.
 */
fun buildOpenMeteoUrl(
    current: XmaxGeoPoint,
    ahead: XmaxGeoPoint? = null,
): String {
    fun fmt(v: Double): String {
        val scaled = (v * 10_000.0).roundToInt()
        val sign = if (scaled < 0) "-" else ""
        val abs = kotlin.math.abs(scaled)
        val whole = abs / 10_000
        val frac = (abs % 10_000).toString().padStart(4, '0')
        return "$sign$whole.$frac"
    }
    val lats = if (ahead != null) "${fmt(current.latitude)},${fmt(ahead.latitude)}" else fmt(current.latitude)
    val lons = if (ahead != null) "${fmt(current.longitude)},${fmt(ahead.longitude)}" else fmt(current.longitude)
    return "https://api.open-meteo.com/v1/forecast" +
        "?latitude=$lats&longitude=$lons" +
        "&current=temperature_2m,weather_code" +
        "&hourly=precipitation_probability,precipitation" +
        "&daily=sunset&forecast_days=1" +
        "&forecast_hours=2&timezone=auto"
}
