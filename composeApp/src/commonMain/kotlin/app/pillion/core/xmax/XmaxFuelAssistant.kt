package app.pillion.core.xmax

import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Immutable snapshot of the rider's estimated fuel range for the Phone Home Fuel Card and
 * controller telemetry. Never duplicated permanently on the XMAX 300 right TFT (the bike's
 * left LCD already displays fuel bars + ODO/Trip).
 */
data class XmaxFuelSnapshot(
    val enabled: Boolean = true,
    val calibrated: Boolean = false,
    val tankRangeKm: Int = XmaxFuelAssistant.DEFAULT_TANK_RANGE_KM,
    val riddenKm: Double = 0.0,
    val remainingKm: Double = tankRangeKm.toDouble(),
    val fractionRemaining: Float = 1f,
    val lowRange: Boolean = false,
    val criticalRange: Boolean = false,
) {
    val remainingKmRounded: Int
        get() = remainingKm.roundToInt().coerceAtLeast(0)

    val riddenKmRounded: Int
        get() = riddenKm.roundToInt().coerceAtLeast(0)
}

/** One-shot actionable fuel alert emitted to Yamaha's native `svc=3` bottom bar. */
sealed class XmaxFuelAlert {
    /** Active Google Maps route remaining distance approaches/exceeds estimated tank range. */
    data class RouteExceedsRange(
        val estimatedRemainingKm: Int,
        val remainingRouteKm: Int,
    ) : XmaxFuelAlert()

    /** Standalone estimated remaining range dropped below reserve threshold while riding. */
    data class LowRange(
        val estimatedRemainingKm: Int,
        val critical: Boolean,
    ) : XmaxFuelAlert()
}

/**
 * Pure KMP Garmin zūmo XT2–style software-only Fuel Range Assistant ($0, zero extra hardware):
 * - Configurable Yamaha XMAX 300 tank range (`280 / 300 / 330 / 360 km`, default `330 km`)
 * - 1-tap "Full tank" calibration reset (`lastResetAtMs > 0L` arms alerts — zero day-1 false alarms)
 * - Accumulates distance locally via XMAX wheel speed (`svc=65`, ~0.95 Hz) with passive GPS
 *   fallback only when `svc=65` is absent > 15 s (zero double-counting)
 * - Formats concise, ASCII-safe `svc=3` bottom-bar warnings (`<= 64 B`)
 */
object XmaxFuelAssistant {

    const val DEFAULT_TANK_RANGE_KM = 330
    val VALID_TANK_RANGE_OPTIONS_KM: List<Int> = listOf(280, 300, 330, 360)

    /** Standalone low-fuel reserve threshold (km remaining). */
    const val LOW_FUEL_RESERVE_KM = 60.0

    /** Critical low-fuel reminder threshold (km remaining). */
    const val CRITICAL_FUEL_RESERVE_KM = 30.0

    /** Safety buffer added to Google Maps remaining route km before warning to refuel ahead. */
    const val ROUTE_SAFETY_MARGIN_KM = 40.0

    /** Maximum distance to include an Overpass gas station hint inside a `svc=3` alert. */
    const val MAX_ALERT_STATION_KM = 25.0

    /** Cap `svc=65` sample gap at 10 s so disconnects never create phantom distance. */
    const val MAX_SPEED_SAMPLE_GAP_MS = 10_000L

    /** Only accept passive GPS fallback distance when `svc=65` has been absent longer than this. */
    const val GPS_FALLBACK_SPEED_SILENCE_MS = 15_000L

    /** Minimum GPS step (km) to ignore stationary jitter. */
    const val MIN_GPS_STEP_KM = 0.05

    /** Maximum single passive GPS step (km) accepted to guard against teleport/stale fixes. */
    const val MAX_GPS_STEP_KM = 5.0

    /** Maximum plausible motorcycle implied speed (km/h) for passive GPS fallback filtering. */
    const val MAX_PLAUSIBLE_GPS_KMH = 220.0

    /** Persist ridden meters to storage every >= 250 m delta (or immediately on reset/stop). */
    const val PERSIST_STEP_METERS = 250L

    private const val MPH_TO_KMH = 1.60934

    fun sanitizeTankRangeKm(rangeKm: Int): Int =
        if (rangeKm in VALID_TANK_RANGE_OPTIONS_KM) rangeKm else DEFAULT_TANK_RANGE_KM

    fun snapshot(
        enabled: Boolean,
        tankRangeKm: Int,
        riddenMeters: Long,
        lastResetAtMs: Long,
    ): XmaxFuelSnapshot {
        val safeRange = sanitizeTankRangeKm(tankRangeKm)
        val safeMeters = riddenMeters.coerceAtLeast(0L)
        val calibrated = lastResetAtMs > 0L
        val riddenKm = if (calibrated) safeMeters / 1000.0 else 0.0
        val remainingKm = (safeRange.toDouble() - riddenKm).coerceAtLeast(0.0)
        val fraction = if (safeRange > 0) {
            (remainingKm / safeRange.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        return XmaxFuelSnapshot(
            enabled = enabled,
            calibrated = calibrated,
            tankRangeKm = safeRange,
            riddenKm = riddenKm,
            remainingKm = remainingKm,
            fractionRemaining = fraction,
            lowRange = calibrated && remainingKm <= LOW_FUEL_RESERVE_KM,
            criticalRange = calibrated && remainingKm <= CRITICAL_FUEL_RESERVE_KM,
        )
    }

    /**
     * Formats an ASCII-safe, concise `svc=3` bottom-bar warning (`<= 64` UTF-8 bytes).
     * Optionally appends the nearest Overpass gas station distance when within [MAX_ALERT_STATION_KM].
     */
    fun formatRoadBarAlert(
        alert: XmaxFuelAlert,
        nearestStationKm: Double? = null,
        strings: Strings = AppStrings.current(),
    ): String {
        val stationDist = nearestStationKm
            ?.takeIf { it.isFinite() && it >= 0.0 && it <= MAX_ALERT_STATION_KM }
            ?.let(::formatCompactAlertDistance)

        return when (alert) {
            is XmaxFuelAlert.RouteExceedsRange -> {
                val rem = alert.estimatedRemainingKm.coerceAtLeast(0)
                if (stationDist != null) {
                    "${strings.roadBarFuelRefuelShortPrefix}${rem}km)${strings.roadBarFuelStationPrefix}$stationDist"
                } else {
                    "${strings.roadBarFuelRefuelAheadPrefix}${rem}${strings.roadBarFuelLeftSuffix}"
                }
            }
            is XmaxFuelAlert.LowRange -> {
                val rem = alert.estimatedRemainingKm.coerceAtLeast(0)
                if (stationDist != null) {
                    "${strings.roadBarFuelLowShortPrefix}${rem}km${strings.roadBarFuelStationPrefix}$stationDist"
                } else {
                    "${strings.roadBarFuelLowPrefix}${rem}km"
                }
            }
        }
    }

    private fun formatCompactAlertDistance(distanceKm: Double): String = when {
        distanceKm < 1.0 -> "${(distanceKm * 1000.0).roundToInt().coerceAtLeast(50)}m"
        distanceKm < 10.0 -> {
            val tenths = (distanceKm * 10.0).roundToInt()
            if (tenths % 10 == 0) "${tenths / 10}km" else "${tenths / 10}.${tenths % 10}km"
        }
        else -> "${distanceKm.roundToInt()}km"
    }

    internal fun speedToKmh(value: Int, unit: SpeedUnit): Double = when (unit) {
        SpeedUnit.KMH -> value.coerceAtLeast(0).toDouble()
        SpeedUnit.MPH -> value.coerceAtLeast(0).toDouble() * MPH_TO_KMH
    }
}

/** Result of feeding a speed, GPS, or navigation update into [XmaxFuelTracker]. */
data class XmaxFuelTickResult(
    val alert: XmaxFuelAlert? = null,
    val persistRiddenMeters: Long? = null,
)

/**
 * Stateful pure KMP fuel tracker driven by `svc=65` speed frames, passive GPS fallback, and
 * active Google Maps navigation guidance.
 */
class XmaxFuelTracker(
    initialRiddenMeters: Long = 0L,
    initialLastResetAtMs: Long = 0L,
    private val maxSpeedGapMs: Long = XmaxFuelAssistant.MAX_SPEED_SAMPLE_GAP_MS,
    private val gpsFallbackSilenceMs: Long = XmaxFuelAssistant.GPS_FALLBACK_SPEED_SILENCE_MS,
    private val persistStepMeters: Long = XmaxFuelAssistant.PERSIST_STEP_METERS,
) {
    private var accumulatedMeters: Double = initialRiddenMeters.coerceAtLeast(0L).toDouble()
    private var lastPersistedMeters: Long = initialRiddenMeters.coerceAtLeast(0L)
    private var lastResetAtMs: Long = initialLastResetAtMs.coerceAtLeast(0L)

    private var lastSpeedAtMs: Long? = null
    private var lastSpeedKmh: Double = 0.0

    private var lastGpsPoint: XmaxGeoPoint? = null
    private var lastGpsAtMs: Long? = null

    private var warnedLow60: Boolean = false
    private var warnedCritical30: Boolean = false
    private var warnedRouteForCurrentNav: Boolean = false

    val currentRiddenMeters: Long
        get() = accumulatedMeters.roundToLong().coerceAtLeast(0L)

    val isCalibrated: Boolean
        get() = lastResetAtMs > 0L

    fun snapshot(enabled: Boolean, tankRangeKm: Int): XmaxFuelSnapshot =
        XmaxFuelAssistant.snapshot(
            enabled = enabled,
            tankRangeKm = tankRangeKm,
            riddenMeters = currentRiddenMeters,
            lastResetAtMs = lastResetAtMs,
        )

    /** Synchronizes persisted state (e.g., if the rider tapped "Full tank" from Phone Home). */
    fun syncFromStorage(riddenMeters: Long, lastResetAtMs: Long) {
        val safeMeters = riddenMeters.coerceAtLeast(0L)
        val resetChanged = lastResetAtMs != this.lastResetAtMs
        this.lastResetAtMs = lastResetAtMs.coerceAtLeast(0L)
        if (resetChanged || safeMeters < currentRiddenMeters) {
            accumulatedMeters = safeMeters.toDouble()
            lastPersistedMeters = safeMeters
            lastSpeedAtMs = null
            lastSpeedKmh = 0.0
            lastGpsPoint = null
            lastGpsAtMs = null
            warnedLow60 = false
            warnedCritical30 = false
            warnedRouteForCurrentNav = false
        }
    }

    /** Handles 1-tap "Full tank" reset and re-arms all alerts immediately. */
    fun resetFullTank(nowMs: Long) {
        accumulatedMeters = 0.0
        lastPersistedMeters = 0L
        lastResetAtMs = nowMs.coerceAtLeast(1L)
        lastSpeedAtMs = null
        lastSpeedKmh = 0.0
        lastGpsPoint = null
        lastGpsAtMs = null
        warnedLow60 = false
        warnedCritical30 = false
        warnedRouteForCurrentNav = false
    }

    fun onNavigationCleared() {
        warnedRouteForCurrentNav = false
    }

    /**
     * Integrates one `svc=65 (MCU_VEHICLE_SPEED_UPDATE)` wheel speed sample and evaluates
     * low-range / route-vs-range alerts.
     */
    fun onSpeedSample(
        speedValue: Int,
        unit: SpeedUnit,
        nowMs: Long,
        enabled: Boolean,
        tankRangeKm: Int,
        nav: XmaxNavGuidance?,
    ): XmaxFuelTickResult {
        val speedKmh = XmaxFuelAssistant.speedToKmh(speedValue, unit)
        val prevAt = lastSpeedAtMs
        val prevSpeed = lastSpeedKmh
        lastSpeedAtMs = nowMs
        lastSpeedKmh = speedKmh

        if (!enabled || !isCalibrated) return XmaxFuelTickResult()

        if (prevAt != null && nowMs > prevAt) {
            val dtMs = (nowMs - prevAt).coerceIn(0L, maxSpeedGapMs)
            val avgKmh = (prevSpeed + speedKmh) / 2.0
            if (avgKmh > 0.0 && dtMs > 0L) {
                val deltaMeters = (avgKmh / 3.6) * (dtMs / 1000.0)
                accumulatedMeters += deltaMeters
            }
        }

        val persist = pendingPersistMeters()
        val alert = evaluateAlert(
            enabled = enabled,
            tankRangeKm = tankRangeKm,
            nav = nav,
            isMoving = speedKmh > 0.0,
        )
        return XmaxFuelTickResult(alert = alert, persistRiddenMeters = persist)
    }

    /**
     * Passive GPS fallback distance accumulation used ONLY when `svc=65` has been absent
     * for more than [gpsFallbackSilenceMs] (prevents double-counting while riding on BT).
     */
    fun onGpsSample(
        point: XmaxGeoPoint,
        nowMs: Long,
        enabled: Boolean,
        tankRangeKm: Int,
        nav: XmaxNavGuidance?,
    ): XmaxFuelTickResult {
        val prevPoint = lastGpsPoint
        val prevAt = lastGpsAtMs
        lastGpsPoint = point
        lastGpsAtMs = nowMs

        if (!enabled || !isCalibrated) return XmaxFuelTickResult()
        val recentSpeed = lastSpeedAtMs?.let { (nowMs - it) in 0..gpsFallbackSilenceMs } == true
        if (recentSpeed) return XmaxFuelTickResult()
        if (prevPoint == null || prevAt == null || nowMs <= prevAt) return XmaxFuelTickResult()

        val distKm = distanceKmBetween(prevPoint, point)
        val dtHours = (nowMs - prevAt) / 3_600_000.0
        if (dtHours <= 0.0) return XmaxFuelTickResult()
        val impliedKmh = distKm / dtHours

        if (distKm in XmaxFuelAssistant.MIN_GPS_STEP_KM..XmaxFuelAssistant.MAX_GPS_STEP_KM &&
            impliedKmh <= XmaxFuelAssistant.MAX_PLAUSIBLE_GPS_KMH
        ) {
            accumulatedMeters += distKm * 1000.0
            val persist = pendingPersistMeters()
            val alert = evaluateAlert(
                enabled = enabled,
                tankRangeKm = tankRangeKm,
                nav = nav,
                isMoving = true,
            )
            return XmaxFuelTickResult(alert = alert, persistRiddenMeters = persist)
        }
        return XmaxFuelTickResult()
    }

    /** Evaluates route-vs-fuel alert immediately when Google Maps navigation guidance updates. */
    fun onNavigationUpdated(
        nav: XmaxNavGuidance?,
        enabled: Boolean,
        tankRangeKm: Int,
    ): XmaxFuelAlert? {
        if (nav == null) {
            warnedRouteForCurrentNav = false
            return null
        }
        return evaluateAlert(
            enabled = enabled,
            tankRangeKm = tankRangeKm,
            nav = nav,
            isMoving = false,
        )
    }

    /** Forces persistence of any unpersisted meters (e.g., on session teardown). */
    fun flushRiddenMeters(): Long? {
        val current = currentRiddenMeters
        if (current == lastPersistedMeters) return null
        lastPersistedMeters = current
        return current
    }

    private fun pendingPersistMeters(): Long? {
        val current = currentRiddenMeters
        if (current - lastPersistedMeters < persistStepMeters) return null
        lastPersistedMeters = current
        return current
    }

    private fun evaluateAlert(
        enabled: Boolean,
        tankRangeKm: Int,
        nav: XmaxNavGuidance?,
        isMoving: Boolean,
    ): XmaxFuelAlert? {
        if (!enabled || !isCalibrated) return null
        val snap = snapshot(enabled = true, tankRangeKm = tankRangeKm)
        val remainingKm = snap.remainingKm
        val remainingRounded = snap.remainingKmRounded

        // Priority 1: Active Google Maps route remaining distance exceeds safe tank range.
        val routeKm = nav?.remainingDistanceKm
        if (routeKm != null && routeKm.isFinite() && routeKm > 0.0) {
            val needsRefuelForRoute = remainingKm <= (routeKm + XmaxFuelAssistant.ROUTE_SAFETY_MARGIN_KM)
            if (needsRefuelForRoute && !warnedRouteForCurrentNav) {
                warnedRouteForCurrentNav = true
                return XmaxFuelAlert.RouteExceedsRange(
                    estimatedRemainingKm = remainingRounded,
                    remainingRouteKm = routeKm.roundToInt().coerceAtLeast(1),
                )
            }
        }

        // Priority 2: Standalone low-range warning while riding (once at <= 60 km, once at <= 30 km).
        if (!isMoving) return null
        return when {
            remainingKm <= XmaxFuelAssistant.CRITICAL_FUEL_RESERVE_KM && !warnedCritical30 -> {
                warnedCritical30 = true
                warnedLow60 = true
                XmaxFuelAlert.LowRange(estimatedRemainingKm = remainingRounded, critical = true)
            }
            remainingKm <= XmaxFuelAssistant.LOW_FUEL_RESERVE_KM && !warnedLow60 -> {
                warnedLow60 = true
                XmaxFuelAlert.LowRange(estimatedRemainingKm = remainingRounded, critical = false)
            }
            else -> null
        }
    }
}
