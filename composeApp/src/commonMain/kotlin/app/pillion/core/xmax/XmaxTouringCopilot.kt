package app.pillion.core.xmax

import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * Local sunset metadata for the current calendar day, sourced from Open-Meteo `daily=sunset`
 * with a zero-network NOAA astronomical equation fallback.
 */
data class XmaxSunsetInfo(
    /** Minutes since local midnight (`0..1439`), e.g. `1125` = `18:45`. */
    val minutesOfDay: Int,
    /** Normalized 24-hour local clock label, e.g. `"18:45"`. */
    val timeText: String,
    /** Calendar day key (e.g. `year * 1000 + dayOfYear`) used to re-arm 1-shot daily warnings. */
    val dayKey: Int,
    /** True when computed locally via the offline solar math fallback rather than Open-Meteo. */
    val isOfflineEstimate: Boolean = false,
)

/** One-shot pre-sunset alert emitted to Yamaha's native `svc=3` bottom bar. */
sealed class XmaxSunsetAlert {
    /** Active Google Maps ETA passes today's sunset while currently riding in daylight. */
    data class ArrivalAfterSunset(val sunsetTimeText: String) : XmaxSunsetAlert()

    /** Riding within [minutesUntilSunset] (≤ 45 min) of today's sunset. */
    data class ApproachingSunset(val minutesUntilSunset: Int) : XmaxSunsetAlert()
}

/**
 * Zero-cost Touring Co-Pilot pure KMP engine (SPEC-15):
 * - Offline NOAA solar sunset calculation + Open-Meteo `daily=sunset` ISO parser
 * - Google Maps ETA vs. sunset comparison (including post-midnight arrival rollover)
 * - 1-shot Garmin zūmo XT2-style pre-sunset alert policy
 * - Silent continuous-riding break reminder driven strictly by XMAX wheel speed (`svc=65 > 0`)
 */
object XmaxTouringCopilot {

    const val PRE_SUNSET_LEAD_MINUTES = 45
    const val DEFAULT_BREAK_INTERVAL_MINUTES = 90
    val VALID_BREAK_INTERVAL_OPTIONS_MINUTES: List<Int> = listOf(60, 90, 120, 0)

    /** Maximum elapsed delta credited per `svc=65` speed frame so disconnects never inflate riding time. */
    const val MAX_SPEED_SAMPLE_GAP_MS = 10_000L

    /** Stationary / ignition-off rest duration (`10 min`) that automatically resets the break timer. */
    const val BREAK_RESET_STOP_MS = 10L * 60L * 1000L

    private const val MINUTES_PER_DAY = 24 * 60
    private const val SUNSET_ZENITH_DEG = 90.833
    private val ISO_TIME_REGEX = Regex("""T(\d{2}):(\d{2})""")

    fun sanitizeBreakIntervalMinutes(minutes: Int): Int =
        if (minutes in VALID_BREAK_INTERVAL_OPTIONS_MINUTES) minutes else DEFAULT_BREAK_INTERVAL_MINUTES

    /** Formats minutes since midnight (`0..1439`) as `"HH:mm"`. */
    fun formatMinutesOfDay(minutesOfDay: Int): String {
        val clamped = ((minutesOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val h = clamped / 60
        val m = clamped % 60
        return "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"
    }

    /**
     * Parses the local `"HH:mm"` component from an Open-Meteo `daily.sunset[0]` ISO-8601 string
     * (e.g. `"2026-12-22T18:47"` -> `1127`), returning `null` if malformed.
     */
    fun parseIsoLocalTimeMinutes(isoLocalDateTime: String?): Int? {
        if (isoLocalDateTime.isNullOrBlank()) return null
        val match = ISO_TIME_REGEX.find(isoLocalDateTime) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    /**
     * Computes today's local civil sunset (`zenith = 90.833°`) in minutes since local midnight
     * (`0..1439`) using the standard NOAA solar position equation (accurate within ~1–3 minutes
     * worldwide, zero network calls). Returns `null` for invalid inputs or polar day/night.
     */
    fun computeOfflineSunsetMinutesOfDay(
        latitudeDeg: Double,
        longitudeDeg: Double,
        dayOfYear: Int,
        utcOffsetMinutes: Int,
    ): Int? {
        if (!latitudeDeg.isFinite() || !longitudeDeg.isFinite()) return null
        if (latitudeDeg !in -89.9..89.9 || longitudeDeg !in -180.0..180.0) return null
        if (dayOfYear !in 1..366) return null

        // Evaluate solar declination & equation of time near evening (~18h) for crisp sunset accuracy.
        val gamma = (2.0 * PI / 365.0) * (dayOfYear - 1 + (18.0 - 12.0) / 24.0)
        val eqTime = 229.18 * (
            0.000075 +
                0.001868 * cos(gamma) -
                0.032077 * sin(gamma) -
                0.014615 * cos(2.0 * gamma) -
                0.040849 * sin(2.0 * gamma)
            )
        val decl = 0.006918 -
            0.399912 * cos(gamma) +
            0.070257 * sin(gamma) -
            0.006758 * cos(2.0 * gamma) +
            0.000907 * sin(2.0 * gamma) -
            0.002697 * cos(3.0 * gamma) +
            0.00148 * sin(3.0 * gamma)

        val latRad = latitudeDeg * PI / 180.0
        val zenithRad = SUNSET_ZENITH_DEG * PI / 180.0
        val denom = cos(latRad) * cos(decl)
        if (denom == 0.0) return null
        val cosHa = (cos(zenithRad) / denom) - tan(latRad) * tan(decl)
        if (!cosHa.isFinite() || cosHa < -1.0 || cosHa > 1.0) return null

        val haDeg = acos(cosHa) * 180.0 / PI
        val sunsetUtcMinutes = 720.0 - 4.0 * (longitudeDeg - haDeg) - eqTime
        val localMinutes = (sunsetUtcMinutes + utcOffsetMinutes).roundToInt()
        return ((localMinutes % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
    }

    /**
     * Returns true when [nav]'s estimated arrival time falls after today's [sunset] while the
     * rider is currently riding in daylight ([nowMinutesOfDay] < `sunset.minutesOfDay`).
     * Handles both same-day arrivals and post-midnight rollover (e.g. departing at 17:00 on an
     * 8-hour highway trip arriving at 01:00 next morning).
     */
    fun isArrivalAfterSunset(
        nav: XmaxNavGuidance?,
        sunset: XmaxSunsetInfo?,
        nowMinutesOfDay: Int,
    ): Boolean {
        if (nav == null || sunset == null) return false
        if (nowMinutesOfDay !in 0 until MINUTES_PER_DAY) return false
        if (nowMinutesOfDay >= sunset.minutesOfDay) return false

        val duration = nav.remainingDurationMinutes
        if (duration != null && duration > 0 && nowMinutesOfDay + duration > sunset.minutesOfDay) {
            return true
        }

        val arrival = nav.arrivalMinutesOfDay ?: return false
        if (arrival !in 0 until MINUTES_PER_DAY) return false

        // If arrival clock value is earlier than current time (by > 15 min tolerance), it wraps past midnight.
        val effectiveArrival = if (arrival + 15 < nowMinutesOfDay) {
            arrival + MINUTES_PER_DAY
        } else {
            arrival
        }
        return effectiveArrival > sunset.minutesOfDay
    }

    /** Formats a break interval concisely for Settings and `svc=3` (`60 -> "1h"`, `90 -> "1h30"`, `120 -> "2h"`). */
    fun formatBreakDurationShort(minutes: Int): String {
        val safe = minutes.coerceAtLeast(1)
        val hours = safe / 60
        val rem = safe % 60
        return when {
            hours > 0 && rem > 0 -> "${hours}h${rem.toString().padStart(2, '0')}"
            hours > 0 -> "${hours}h"
            else -> "${rem}min"
        }
    }

    /** Formats a compact, clutter-free Hero Card footer for active Google Maps navigation. */
    fun formatHeroTripSummary(nav: XmaxNavGuidance, fallback: String): String {
        val remDist = nav.remainingDistanceText?.trim().orEmpty()
        val arrival = nav.arrivalTimeText?.trim().orEmpty()
        return when {
            remDist.isNotBlank() && arrival.isNotBlank() -> "$remDist · $arrival"
            remDist.isNotBlank() -> remDist
            arrival.isNotBlank() -> arrival
            nav.eta.isNotBlank() -> nav.eta
            else -> fallback
        }
    }

    /** Formats a concise, ASCII-safe sunset warning for Yamaha's native `svc=3` bottom bar (≤ 64 B). */
    fun formatXmaxSunsetBarText(
        alert: XmaxSunsetAlert,
        strings: Strings = AppStrings.current(),
    ): String = when (alert) {
        is XmaxSunsetAlert.ArrivalAfterSunset -> strings.roadBarArrivalAfterSunset
        is XmaxSunsetAlert.ApproachingSunset -> {
            val mins = alert.minutesUntilSunset.coerceAtLeast(1)
            "${strings.roadBarSunsetInPrefix}${mins}min"
        }
    }

    /** Formats a gentle, ASCII-safe break reminder for Yamaha's native `svc=3` bottom bar (≤ 64 B). */
    fun formatXmaxBreakBarText(
        intervalMinutes: Int,
        strings: Strings = AppStrings.current(),
    ): String = "${strings.roadBarBreakPrefix}${formatBreakDurationShort(intervalMinutes)}"
}

/**
 * Stateful 1-shot pre-sunset & ETA-after-sunset alert tracker.
 * Guarantees zero nagging:
 * - Pre-sunset proximity fires at most once per calendar day (`dayKey`).
 * - Arrival-after-sunset fires at most once per active route (re-arms when route ends or day changes).
 */
class XmaxSunsetAlertTracker {
    private var warnedPreSunsetDayKey: Int? = null
    private var warnedEtaAfterSunsetDayKey: Int? = null
    private var warnedEtaForCurrentRoute: Boolean = false

    fun onNavigationCleared() {
        warnedEtaForCurrentRoute = false
    }

    fun evaluate(
        enabled: Boolean,
        nav: XmaxNavGuidance?,
        sunset: XmaxSunsetInfo?,
        dayKey: Int,
        nowMinutesOfDay: Int,
    ): XmaxSunsetAlert? {
        if (nav == null) {
            warnedEtaForCurrentRoute = false
        }
        if (!enabled || sunset == null) return null
        if (sunset.dayKey != dayKey) return null
        if (nowMinutesOfDay !in 0 until 1440) return null

        // Reset daily markers cleanly on a new calendar day.
        if (warnedEtaAfterSunsetDayKey != null && warnedEtaAfterSunsetDayKey != dayKey) {
            warnedEtaAfterSunsetDayKey = null
            warnedEtaForCurrentRoute = false
        }

        // Priority 1: Active route ETA exceeds today's sunset while currently riding in daylight.
        val etaAfter = XmaxTouringCopilot.isArrivalAfterSunset(nav, sunset, nowMinutesOfDay)
        if (etaAfter && !warnedEtaForCurrentRoute) {
            warnedEtaForCurrentRoute = true
            warnedEtaAfterSunsetDayKey = dayKey
            return XmaxSunsetAlert.ArrivalAfterSunset(sunset.timeText)
        }

        // Priority 2: Approaching sunset within the 45-min lead window (once per day).
        val remainingToSunset = sunset.minutesOfDay - nowMinutesOfDay
        if (remainingToSunset in 1..XmaxTouringCopilot.PRE_SUNSET_LEAD_MINUTES &&
            warnedPreSunsetDayKey != dayKey
        ) {
            warnedPreSunsetDayKey = dayKey
            return XmaxSunsetAlert.ApproachingSunset(remainingToSunset)
        }

        return null
    }
}

/**
 * Silent continuous-riding break reminder driven strictly by XMAX wheel speed (`svc=65 > 0`).
 * Never displays speed on the TFT; fires 1 gentle `svc=3` reminder after the configured continuous
 * riding interval and automatically resets after a ≥ 10-minute stationary/ignition-off rest.
 */
class XmaxBreakReminderTracker(
    private val maxSampleGapMs: Long = XmaxTouringCopilot.MAX_SPEED_SAMPLE_GAP_MS,
    private val resetStopMs: Long = XmaxTouringCopilot.BREAK_RESET_STOP_MS,
) {
    private var accumulatedRidingMs: Long = 0L
    private var lastSampleAtMs: Long? = null
    private var lastMovingAtMs: Long? = null
    private var alertFiredForStretch: Boolean = false

    val currentRidingMs: Long
        get() = accumulatedRidingMs

    fun reset() {
        accumulatedRidingMs = 0L
        lastSampleAtMs = null
        lastMovingAtMs = null
        alertFiredForStretch = false
    }

    /**
     * Feeds a real `svc=65` speed sample at [nowMs] and returns the triggered interval (in minutes)
     * when a 1-shot break reminder should flash on `svc=3`, or `null` otherwise.
     */
    fun onSpeedSample(
        speedValue: Int,
        nowMs: Long,
        intervalMinutes: Int,
    ): Int? {
        val prevMoving = lastMovingAtMs
        if (prevMoving != null && (nowMs - prevMoving) >= resetStopMs) {
            accumulatedRidingMs = 0L
            alertFiredForStretch = false
            lastMovingAtMs = null
        }

        val isMoving = speedValue > 0
        val prevSample = lastSampleAtMs
        lastSampleAtMs = nowMs

        if (!isMoving) {
            return null
        }

        if (prevSample != null && lastMovingAtMs != null) {
            val dt = (nowMs - prevSample).coerceIn(0L, maxSampleGapMs)
            accumulatedRidingMs += dt
        }
        lastMovingAtMs = nowMs

        val sanitizedInterval = XmaxTouringCopilot.sanitizeBreakIntervalMinutes(intervalMinutes)
        if (sanitizedInterval <= 0 || alertFiredForStretch) return null

        val thresholdMs = sanitizedInterval.toLong() * 60_000L
        if (accumulatedRidingMs >= thresholdMs) {
            alertFiredForStretch = true
            return sanitizedInterval
        }
        return null
    }
}
