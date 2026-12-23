package app.pillion.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import app.pillion.core.Logger
import app.pillion.core.xmax.XmaxAddressAutocomplete
import app.pillion.core.xmax.XmaxAddressSuggestion
import app.pillion.core.xmax.XmaxResolvedPlace
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Zero-cost ($0, no API key) address autocomplete and current-location resolver for Home & Work
 * handlebar shortcuts in Settings:
 * - Primary autocomplete queries Photon by Komoot (`photon.komoot.io`, OpenStreetMap ODbL) biased
 *   near the phone's last-known GPS fix when permission is granted.
 * - Automatic resilient fallback uses Android's built-in [Geocoder.getFromLocationName] whenever
 *   Photon times out, rate-limits, or returns empty — preserving exact `lat,lon` coordinates so
 *   both Google Maps and Waze start turn-by-turn routes cleanly.
 * - "Use current location" reads the freshest device GPS/network fix and reverse-geocodes it via
 *   Android's built-in [Geocoder] (falling back to exact `lat, lon` coordinates if offline).
 */
object XmaxAddressLookup {

    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 5_000
    private const val GEOCODER_BIAS_DEG = 1.5

    suspend fun search(context: Context, query: String): List<XmaxAddressSuggestion> =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val bias = readLastKnownLocation(appCtx)
            val urlStr = XmaxAddressAutocomplete.buildPhotonUrl(
                query = query,
                biasLat = bias?.latitude,
                biasLon = bias?.longitude,
            ) ?: return@withContext emptyList()

            val photonResults = runCatching {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "XMAX-Ride/1.0 (Personal non-commercial motorcycle cockpit)")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        Logger.d("xmax-dash: photon autocomplete HTTP $code -> falling back to Geocoder")
                        emptyList()
                    } else {
                        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        XmaxAddressAutocomplete.parsePhotonResponse(body)
                    }
                } finally {
                    conn.disconnect()
                }
            }.onFailure { err ->
                Logger.d("xmax-dash: photon autocomplete skipped (${err.javaClass.simpleName}) -> falling back to Geocoder")
            }.getOrDefault(emptyList())

            if (photonResults.isNotEmpty()) return@withContext photonResults

            searchViaGeocoder(appCtx, query.trim(), bias)
        }

    private fun searchViaGeocoder(
        context: Context,
        query: String,
        bias: Location?,
    ): List<XmaxAddressSuggestion> {
        if (!Geocoder.isPresent() || query.length < XmaxAddressAutocomplete.MIN_QUERY_LENGTH) {
            return emptyList()
        }
        return runCatching {
            val geocoder = Geocoder(context, Locale.getDefault())
            @Suppress("DEPRECATION")
            val biasedMatches = if (bias != null) {
                val minLat = (bias.latitude - GEOCODER_BIAS_DEG).coerceIn(-90.0, 90.0)
                val maxLat = (bias.latitude + GEOCODER_BIAS_DEG).coerceIn(-90.0, 90.0)
                val minLon = (bias.longitude - GEOCODER_BIAS_DEG).coerceIn(-180.0, 180.0)
                val maxLon = (bias.longitude + GEOCODER_BIAS_DEG).coerceIn(-180.0, 180.0)
                geocoder.getFromLocationName(
                    query,
                    XmaxAddressAutocomplete.DEFAULT_LIMIT,
                    minLat,
                    minLon,
                    maxLat,
                    maxLon,
                ).orEmpty()
            } else {
                emptyList()
            }
            @Suppress("DEPRECATION")
            val matches = biasedMatches.ifEmpty {
                geocoder.getFromLocationName(query, XmaxAddressAutocomplete.DEFAULT_LIMIT).orEmpty()
            }
            val seen = HashSet<String>()
            matches.mapNotNull(::addressToSuggestion).filter { s ->
                seen.add("${s.title.lowercase()}|${s.subtitle.lowercase()}")
            }.take(XmaxAddressAutocomplete.DEFAULT_LIMIT)
        }.onFailure { err ->
            Logger.d("xmax-dash: geocoder autocomplete fallback skipped (${err.javaClass.simpleName})")
        }.getOrDefault(emptyList())
    }

    private fun addressToSuggestion(addr: Address): XmaxAddressSuggestion? {
        val fullLine = addr.getAddressLine(0)?.trim().orEmpty()
        val thoroughfare = addr.thoroughfare?.trim().orEmpty()
        val subThoroughfare = addr.subThoroughfare?.trim().orEmpty()
        val feature = addr.featureName?.trim().orEmpty()
        val subLocality = addr.subLocality?.trim().orEmpty()
        val locality = addr.locality?.trim().orEmpty()
        val adminArea = addr.adminArea?.trim().orEmpty()

        val streetLine = when {
            thoroughfare.isNotBlank() && subThoroughfare.isNotBlank() -> "$thoroughfare, $subThoroughfare"
            thoroughfare.isNotBlank() -> thoroughfare
            else -> ""
        }
        val title = when {
            streetLine.isNotBlank() -> streetLine
            feature.isNotBlank() -> feature
            fullLine.isNotBlank() -> fullLine.substringBefore(',')
            else -> return null
        }
        val subtitleParts = buildList {
            if (subLocality.isNotBlank() && !title.contains(subLocality, ignoreCase = true)) add(subLocality)
            if (locality.isNotBlank() && !title.equals(locality, ignoreCase = true)) add(locality)
            if (adminArea.isNotBlank() && !adminArea.equals(locality, ignoreCase = true)) add(adminArea)
        }
        val subtitle = subtitleParts.joinToString(", ")
        val fullAddress = fullLine.ifBlank {
            listOf(title, subtitle).filter { it.isNotBlank() }.joinToString(", ")
        }
        val lat = if (addr.hasLatitude()) addr.latitude else null
        val lon = if (addr.hasLongitude()) addr.longitude else null
        return XmaxAddressSuggestion(
            title = title,
            subtitle = subtitle,
            fullAddress = fullAddress,
            latitude = lat,
            longitude = lon,
        )
    }

    suspend fun resolveCurrentLocation(context: Context): XmaxResolvedPlace? =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val loc = readLastKnownLocation(appCtx) ?: return@withContext null
            val formattedCoords = XmaxAddressAutocomplete.formatCoordinates(loc.latitude, loc.longitude)
            val canonicalCoords = formattedCoords.replace(" ", "")
            val readableAddress = runCatching {
                if (!Geocoder.isPresent()) return@runCatching formattedCoords
                val geocoder = Geocoder(appCtx, Locale.getDefault())
                @Suppress("DEPRECATION")
                val addresses = geocoder.getFromLocation(loc.latitude, loc.longitude, 1)
                val first = addresses?.firstOrNull() ?: return@runCatching formattedCoords
                val line = first.getAddressLine(0)?.trim().orEmpty()
                line.ifBlank { formattedCoords }
            }.getOrDefault(formattedCoords)
            XmaxResolvedPlace(address = readableAddress, coordinates = canonicalCoords)
        }

    @SuppressLint("MissingPermission")
    private fun readLastKnownLocation(context: Context): Location? {
        val hasFine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = buildList {
            if (hasFine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (hasFine) add(LocationManager.PASSIVE_PROVIDER)
        }
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) best = loc
        }
        return best
    }
}
