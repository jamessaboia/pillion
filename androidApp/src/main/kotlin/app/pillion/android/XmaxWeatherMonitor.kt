package app.pillion.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import app.pillion.core.xmax.DEFAULT_WEATHER_AHEAD_KM
import app.pillion.core.xmax.XmaxGeoPoint
import app.pillion.core.xmax.XmaxSunsetInfo
import app.pillion.core.xmax.XmaxTouringCopilot
import app.pillion.core.xmax.XmaxWeatherSnapshot
import app.pillion.core.xmax.buildOpenMeteoUrl
import app.pillion.core.xmax.distanceKmBetween
import app.pillion.core.xmax.projectPointAhead
import app.pillion.core.xmax.wmoCodeToWeatherCondition
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight, zero-cost weather & rain-ahead monitor powered by Open-Meteo (free non-commercial
 * tier, no API key, CC-BY 4.0). Piggybacks on passive/last-known device location (already active
 * during Google Maps / Waze navigation) so GPS battery overhead is virtually zero.
 */
class XmaxWeatherMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val speedKmhProvider: () -> Int? = { null },
    private val weatherEnabledProvider: () -> Boolean = { true },
    private val sunsetEnabledProvider: () -> Boolean = { true },
    private val onWeatherUpdated: (XmaxWeatherSnapshot) -> Unit,
    private val onSunsetUpdated: (XmaxSunsetInfo) -> Unit = {},
) {
    private var job: Job? = null
    private var lastFetchAtMs: Long = 0L
    private var lastFetchPoint: XmaxGeoPoint? = null
    private var lastSeenLocation: Location? = null
    private var lastPublishedSunset: XmaxSunsetInfo? = null

    fun start() {
        if (job != null) return
        job = scope.launch(Dispatchers.IO) {
            // Brief settle delay so Bluetooth handshake gets clean CPU/radio priority on launch.
            delay(INITIAL_DELAY_MS)
            while (isActive) {
                runCatching { pollOnce() }
                    .onFailure { Log.d(TAG, "weather: poll skipped (${it.message})") }
                delay(CHECK_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun pollOnce() {
        val weatherEnabled = weatherEnabledProvider()
        val sunsetEnabled = sunsetEnabledProvider()
        if (!weatherEnabled && !sunsetEnabled) return
        if (!hasLocationPermission()) return
        val loc = bestLastKnownLocation() ?: return
        val now = System.currentTimeMillis()
        val currentPoint = XmaxGeoPoint(loc.latitude, loc.longitude)
        val (dayKey, _) = currentLocalDayAndMinutes(now)

        if (!weatherEnabled) {
            lastSeenLocation = loc
            publishOfflineSunsetIfNeeded(currentPoint, now, dayKey)
            return
        }

        val prevPoint = lastFetchPoint
        val elapsedMs = now - lastFetchAtMs
        val movedKm = if (prevPoint != null) distanceKmBetween(prevPoint, currentPoint) else Double.MAX_VALUE
        val dueByTime = lastFetchAtMs == 0L || elapsedMs >= REFRESH_INTERVAL_MS
        val dueByDistance = elapsedMs >= MIN_DISTANCE_REFRESH_MS && movedKm >= REFRESH_DISTANCE_KM
        if (!dueByTime && !dueByDistance) {
            lastSeenLocation = loc
            if (sunsetEnabled) publishOfflineSunsetIfNeeded(currentPoint, now, dayKey)
            return
        }

        val bearing = resolveBearingDeg(loc, lastSeenLocation)
        val speedKmh = resolveSpeedKmh(loc)
        lastSeenLocation = loc

        val aheadPoint = if (bearing != null && speedKmh >= MIN_MOVING_SPEED_KMH) {
            projectPointAhead(
                latitudeDeg = currentPoint.latitude,
                longitudeDeg = currentPoint.longitude,
                bearingDeg = bearing,
                distanceKm = DEFAULT_WEATHER_AHEAD_KM.toDouble(),
            )
        } else {
            null
        }

        val url = buildOpenMeteoUrl(currentPoint, aheadPoint)
        val body = runCatching { httpGet(url) }.getOrNull()
        val snapshot = body?.let {
            parseOpenMeteoResponse(
                jsonText = it,
                hasAhead = aheadPoint != null,
                fetchedAtMs = now,
            )
        }
        if (snapshot == null) {
            if (sunsetEnabled) publishOfflineSunsetIfNeeded(currentPoint, now, dayKey)
            return
        }

        lastFetchAtMs = now
        lastFetchPoint = currentPoint
        Log.d(
            TAG,
            "weather: ${snapshot.temperatureC}C ${snapshot.condition.name} " +
                "localRain=${snapshot.localRainProbPct}%/${snapshot.localRainMmPerH}mm " +
                "ahead=${snapshot.aheadRainProbPct?.let { "${it}%" } ?: "n/a"} " +
                "sunset=${snapshot.sunsetTimeText ?: "n/a"}",
        )
        onWeatherUpdated(snapshot)

        if (sunsetEnabled) {
            val apiSunsetMinutes = snapshot.sunsetMinutesOfDay
            if (apiSunsetMinutes != null) {
                val info = XmaxSunsetInfo(
                    minutesOfDay = apiSunsetMinutes,
                    timeText = snapshot.sunsetTimeText ?: XmaxTouringCopilot.formatMinutesOfDay(apiSunsetMinutes),
                    dayKey = dayKey,
                    isOfflineEstimate = false,
                )
                if (lastPublishedSunset != info) {
                    lastPublishedSunset = info
                    onSunsetUpdated(info)
                }
            } else {
                publishOfflineSunsetIfNeeded(currentPoint, now, dayKey)
            }
        }
    }

    private fun publishOfflineSunsetIfNeeded(point: XmaxGeoPoint, nowMs: Long, dayKey: Int) {
        val prev = lastPublishedSunset
        if (prev != null && prev.dayKey == dayKey) return
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        val utcOffsetMin = TimeZone.getDefault().getOffset(nowMs) / 60_000
        val sunsetMin = XmaxTouringCopilot.computeOfflineSunsetMinutesOfDay(
            latitudeDeg = point.latitude,
            longitudeDeg = point.longitude,
            dayOfYear = dayOfYear,
            utcOffsetMinutes = utcOffsetMin,
        ) ?: return
        val info = XmaxSunsetInfo(
            minutesOfDay = sunsetMin,
            timeText = XmaxTouringCopilot.formatMinutesOfDay(sunsetMin),
            dayKey = dayKey,
            isOfflineEstimate = true,
        )
        lastPublishedSunset = info
        Log.d(TAG, "weather: offline solar sunset=${info.timeText}")
        onSunsetUpdated(info)
    }

    private fun hasLocationPermission(): Boolean {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    private fun bestLastKnownLocation(): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        val now = System.currentTimeMillis()
        var best: Location? = null
        for (provider in providers) {
            val candidate = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (now - candidate.time > MAX_LOCATION_AGE_MS) continue
            if (best == null || candidate.time > best.time) {
                best = candidate
            }
        }
        return best
    }

    private fun resolveSpeedKmh(loc: Location): Int {
        val gpsKmh = if (loc.hasSpeed() && loc.speed >= 0f) (loc.speed * 3.6f).roundToInt() else 0
        val bikeKmh = speedKmhProvider() ?: 0
        return maxOf(gpsKmh, bikeKmh)
    }

    private fun resolveBearingDeg(current: Location, previous: Location?): Double? {
        if (current.hasBearing() && current.bearing >= 0f && (current.hasSpeed() && current.speed >= 3f)) {
            return current.bearing.toDouble()
        }
        if (previous != null) {
            val dKm = distanceKmBetween(
                XmaxGeoPoint(previous.latitude, previous.longitude),
                XmaxGeoPoint(current.latitude, current.longitude),
            )
            if (dKm >= 0.25) {
                return computeBearingDeg(
                    previous.latitude,
                    previous.longitude,
                    current.latitude,
                    current.longitude,
                )
            }
        }
        return null
    }

    private fun httpGet(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as? HttpURLConnection) ?: return null
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = HTTP_TIMEOUT_MS
            conn.readTimeout = HTTP_TIMEOUT_MS
            conn.setRequestProperty("User-Agent", "XMAX-Ride/1.0 (Personal non-commercial motorcycle cockpit)")
            if (conn.responseCode !in 200..299) {
                Log.d(TAG, "weather: Open-Meteo HTTP ${conn.responseCode}")
                return null
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val TAG = "Pillion"
        private const val INITIAL_DELAY_MS = 4_000L
        private const val CHECK_INTERVAL_MS = 60_000L
        private const val REFRESH_INTERVAL_MS = 12L * 60L * 1000L
        private const val MIN_DISTANCE_REFRESH_MS = 5L * 60L * 1000L
        private const val REFRESH_DISTANCE_KM = 5.0
        private const val MIN_MOVING_SPEED_KMH = 30
        private const val MAX_LOCATION_AGE_MS = 30L * 60L * 1000L
        private const val HTTP_TIMEOUT_MS = 8_000

        /** Returns `(dayKey, minutesOfDay)` in the device's local timezone for Touring Co-Pilot checks. */
        fun currentLocalDayAndMinutes(nowMs: Long = System.currentTimeMillis()): Pair<Int, Int> {
            val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
            val dayKey = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
            val minutesOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            return dayKey to minutesOfDay
        }

        /**
         * Parses an Open-Meteo response JSON — either a single JSONObject (1 coordinate)
         * or a 2-element JSONArray (`[currentLocation, ahead15kmLocation]`).
         */
        internal fun parseOpenMeteoResponse(
            jsonText: String,
            hasAhead: Boolean,
            fetchedAtMs: Long,
        ): XmaxWeatherSnapshot? {
            val trimmed = jsonText.trim()
            if (trimmed.isEmpty()) return null

            val (localObj, aheadObj) = if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                if (arr.length() == 0) return null
                val first = arr.optJSONObject(0) ?: return null
                val second = if (hasAhead && arr.length() >= 2) arr.optJSONObject(1) else null
                first to second
            } else {
                JSONObject(trimmed) to null
            }

            val currentObj = localObj.optJSONObject("current") ?: return null
            val tempDouble = currentObj.optDouble("temperature_2m", Double.NaN)
            if (tempDouble.isNaN()) return null
            val wmoCode = currentObj.optInt("weather_code", 0)

            val (localProb, localMm) = extractHourlyRainPeak(localObj.optJSONObject("hourly"))
            val aheadRain = aheadObj?.let { extractHourlyRainPeak(it.optJSONObject("hourly")) }

            val sunsetIso = localObj.optJSONObject("daily")
                ?.optJSONArray("sunset")
                ?.optString(0)
                ?.takeIf { it.isNotBlank() }
            val sunsetMinutes = XmaxTouringCopilot.parseIsoLocalTimeMinutes(sunsetIso)
            val sunsetText = sunsetMinutes?.let(XmaxTouringCopilot::formatMinutesOfDay)

            return XmaxWeatherSnapshot(
                temperatureC = tempDouble.roundToInt(),
                condition = wmoCodeToWeatherCondition(wmoCode),
                localRainProbPct = localProb,
                localRainMmPerH = localMm,
                aheadRainProbPct = aheadRain?.first,
                aheadRainMmPerH = aheadRain?.second,
                aheadDistanceKm = DEFAULT_WEATHER_AHEAD_KM,
                sunsetMinutesOfDay = sunsetMinutes,
                sunsetTimeText = sunsetText,
                fetchedAtMs = fetchedAtMs,
            )
        }

        private fun extractHourlyRainPeak(hourly: JSONObject?): Pair<Int, Double> {
            if (hourly == null) return 0 to 0.0
            val probs = hourly.optJSONArray("precipitation_probability")
            val precs = hourly.optJSONArray("precipitation")
            var maxProb = 0
            var maxMm = 0.0
            if (probs != null) {
                for (i in 0 until probs.length()) {
                    if (!probs.isNull(i)) {
                        val p = probs.optInt(i, 0).coerceIn(0, 100)
                        if (p > maxProb) maxProb = p
                    }
                }
            }
            if (precs != null) {
                for (i in 0 until precs.length()) {
                    if (!precs.isNull(i)) {
                        val mm = precs.optDouble(i, 0.0).coerceAtLeast(0.0)
                        if (mm > maxMm) maxMm = mm
                    }
                }
            }
            return maxProb to maxMm
        }

        private fun computeBearingDeg(lat1Deg: Double, lon1Deg: Double, lat2Deg: Double, lon2Deg: Double): Double {
            val lat1 = lat1Deg * PI / 180.0
            val lat2 = lat2Deg * PI / 180.0
            val dLon = (lon2Deg - lon1Deg) * PI / 180.0
            val y = sin(dLon) * cos(lat2)
            val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
            return ((atan2(y, x) * 180.0 / PI) + 360.0) % 360.0
        }
    }
}
