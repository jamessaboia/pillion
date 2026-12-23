package app.pillion.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import app.pillion.core.Logger
import app.pillion.core.i18n.AppStrings
import app.pillion.core.xmax.XmaxGasStation
import app.pillion.core.xmax.XmaxGasStationLookup
import app.pillion.core.xmax.XmaxGasStationLookupResult
import app.pillion.core.xmax.XmaxGeoPoint
import app.pillion.core.xmax.XmaxShortcutNavApp
import app.pillion.core.xmax.XmaxShortcutNavUri
import app.pillion.core.xmax.distanceKmBetween
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Zero-cost ($0, no API key) OpenStreetMap Overpass API client for finding nearby gas stations
 * (`amenity=fuel`). Respects public Overpass fair-use limits:
 * - Never polls continuously in the background.
 * - Caches manual Phone Home taps for `60 s / 500 m`.
 * - Enforces a `10 min / 3 km` cooldown for automatic low-fuel `svc=3` enrichment.
 * - Falls back automatically to a secondary public Overpass mirror if primary rate-limits or times out.
 */
object XmaxOverpassClient {

    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_TIMEOUT_MS = 8_000
    private const val MAX_LOCATION_AGE_MS = 30L * 60L * 1000L
    private const val MANUAL_CACHE_TTL_MS = 60_000L
    private const val MANUAL_CACHE_RADIUS_KM = 0.5
    private const val AUTO_ALERT_COOLDOWN_MS = 10L * 60L * 1000L
    private const val AUTO_ALERT_MOVE_KM = 3.0

    private val ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )

    private val cacheLock = Any()
    private var cachedAtMs: Long = 0L
    private var cachedOrigin: XmaxGeoPoint? = null
    private var cachedStations: List<XmaxGasStation> = emptyList()
    private var lastAutoQueryAtMs: Long = 0L
    private var lastAutoQueryOrigin: XmaxGeoPoint? = null

    /** Finds nearby gas stations around the device's freshest GPS/network location. */
    suspend fun findNearbyStations(
        context: Context,
        forAutoAlert: Boolean = false,
        fallbackName: String = AppStrings.current().homeFuelStationFallbackName,
    ): XmaxGasStationLookupResult = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        if (!hasLocationPermission(appCtx)) {
            return@withContext XmaxGasStationLookupResult.NoLocationPermission
        }
        val loc = readLastKnownLocation(appCtx)
            ?: return@withContext XmaxGasStationLookupResult.NoLocationFix
        val origin = XmaxGeoPoint(loc.latitude, loc.longitude)
        val now = System.currentTimeMillis()

        // Serve fresh in-memory cache first to minimize public Overpass load.
        val cachedHit = synchronized(cacheLock) {
            val prevOrigin = cachedOrigin
            if (prevOrigin != null && cachedStations.isNotEmpty()) {
                val ageMs = now - cachedAtMs
                val movedKm = distanceKmBetween(prevOrigin, origin)
                val maxAge = if (forAutoAlert) AUTO_ALERT_COOLDOWN_MS else MANUAL_CACHE_TTL_MS
                val maxMove = if (forAutoAlert) AUTO_ALERT_MOVE_KM else MANUAL_CACHE_RADIUS_KM
                if (ageMs in 0..maxAge && movedKm <= maxMove) {
                    recomputeDistances(cachedStations, origin)
                } else {
                    null
                }
            } else {
                null
            }
        }
        if (cachedHit != null) {
            return@withContext XmaxGasStationLookupResult.Found(cachedHit.first(), cachedHit)
        }

        if (forAutoAlert) {
            val blockedByCooldown = synchronized(cacheLock) {
                val prevAt = lastAutoQueryAtMs
                val prevOrigin = lastAutoQueryOrigin
                prevAt > 0L &&
                    (now - prevAt) in 0..AUTO_ALERT_COOLDOWN_MS &&
                    prevOrigin != null &&
                    distanceKmBetween(prevOrigin, origin) < AUTO_ALERT_MOVE_KM
            }
            if (blockedByCooldown) {
                return@withContext XmaxGasStationLookupResult.NotFound
            }
            synchronized(cacheLock) {
                lastAutoQueryAtMs = now
                lastAutoQueryOrigin = origin
            }
        }

        // 1) Fast city radius (5 km); 2) Expand to 20 km on highways/rural stretches if empty.
        val cityResult = queryRadius(origin, XmaxGasStationLookup.CITY_SEARCH_RADIUS_METERS, fallbackName)
        val finalResult = when (cityResult) {
            is RadiusOutcome.Success -> {
                if (cityResult.stations.isNotEmpty()) {
                    cityResult
                } else {
                    queryRadius(origin, XmaxGasStationLookup.HIGHWAY_SEARCH_RADIUS_METERS, fallbackName)
                }
            }
            RadiusOutcome.NetworkFailure -> cityResult
        }

        when (finalResult) {
            is RadiusOutcome.Success -> {
                if (finalResult.stations.isEmpty()) {
                    XmaxGasStationLookupResult.NotFound
                } else {
                    synchronized(cacheLock) {
                        cachedAtMs = now
                        cachedOrigin = origin
                        cachedStations = finalResult.stations
                    }
                    Logger.d(
                        "xmax-dash: overpass found ${finalResult.stations.size} fuel stations " +
                            "(nearest=${finalResult.stations.first().name} @ ${XmaxGasStationLookup.formatDistance(finalResult.stations.first().distanceKm)})",
                    )
                    XmaxGasStationLookupResult.Found(finalResult.stations.first(), finalResult.stations)
                }
            }
            RadiusOutcome.NetworkFailure -> XmaxGasStationLookupResult.NetworkError
        }
    }

    /** Returns the device's freshest passive/last-known coordinate for fuel GPS fallback, or null. */
    fun readPassiveGeoPoint(context: Context): XmaxGeoPoint? {
        val appCtx = context.applicationContext
        if (!hasLocationPermission(appCtx)) return null
        val loc = readLastKnownLocation(appCtx) ?: return null
        return XmaxGeoPoint(loc.latitude, loc.longitude)
    }

    /** Launches Google Maps or Waze (matching the rider's preferred nav app) directly to [station]. */
    fun openStationInNavApp(
        context: Context,
        station: XmaxGasStation,
        preferredApp: XmaxShortcutNavApp,
    ): Boolean {
        val uri = station.buildNavigationUri(preferredApp) ?: return false
        val primaryIntent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            setPackage(preferredApp.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launchedPrimary = runCatching {
            context.startActivity(primaryIntent)
            true
        }.getOrDefault(false)
        if (launchedPrimary) return true

        val encodedName = XmaxShortcutNavUri.encodeUriComponent(station.name)
        val coords = station.toCoordinatesString()
        val geoFallback = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$coords?q=$coords($encodedName)")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(geoFallback)
            true
        }.getOrDefault(false)
    }

    private sealed class RadiusOutcome {
        data class Success(val stations: List<XmaxGasStation>) : RadiusOutcome()
        data object NetworkFailure : RadiusOutcome()
    }

    private fun queryRadius(
        origin: XmaxGeoPoint,
        radiusMeters: Int,
        fallbackName: String,
    ): RadiusOutcome {
        val ql = XmaxGasStationLookup.buildOverpassQuery(
            latitude = origin.latitude,
            longitude = origin.longitude,
            radiusMeters = radiusMeters,
        ) ?: return RadiusOutcome.NetworkFailure

        val encodedPayload = "data=${XmaxShortcutNavUri.encodeUriComponent(ql)}"
        for (endpoint in ENDPOINTS) {
            val body = runCatching { httpPostForm(endpoint, encodedPayload) }.getOrNull()
            if (body != null) {
                val stations = XmaxGasStationLookup.parseOverpassResponse(
                    json = body,
                    originLat = origin.latitude,
                    originLon = origin.longitude,
                    fallbackName = fallbackName,
                )
                return RadiusOutcome.Success(stations)
            }
        }
        return RadiusOutcome.NetworkFailure
    }

    private fun httpPostForm(endpoint: String, formBody: String): String? {
        val conn = (URL(endpoint).openConnection() as? HttpURLConnection) ?: return null
        return try {
            val bytes = formBody.toByteArray(Charsets.UTF_8)
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "XMAX-Ride/1.0 (Personal non-commercial motorcycle cockpit)")
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            if (code !in 200..299) {
                Logger.d("xmax-dash: overpass HTTP $code from $endpoint")
                return null
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun recomputeDistances(
        stations: List<XmaxGasStation>,
        origin: XmaxGeoPoint,
    ): List<XmaxGasStation> = stations
        .map { s -> s.copy(distanceKm = distanceKmBetween(origin, XmaxGeoPoint(s.latitude, s.longitude))) }
        .sortedBy { it.distanceKm }

    private fun hasLocationPermission(context: Context): Boolean {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    private fun readLastKnownLocation(context: Context): Location? {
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
}
