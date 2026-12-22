package app.pillion.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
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
 * - Autocomplete queries Photon by Komoot (`photon.komoot.io`, OpenStreetMap ODbL) biased near the
 *   phone's last-known GPS fix when permission is granted, degrading silently when offline.
 * - "Use current location" reads the freshest device GPS/network fix and reverse-geocodes it via
 *   Android's built-in [Geocoder] (falling back to exact `lat, lon` coordinates if offline).
 */
object XmaxAddressLookup {

    private const val CONNECT_TIMEOUT_MS = 3_500
    private const val READ_TIMEOUT_MS = 3_500

    suspend fun search(context: Context, query: String): List<XmaxAddressSuggestion> =
        withContext(Dispatchers.IO) {
            val bias = readLastKnownLocation(context.applicationContext)
            val urlStr = XmaxAddressAutocomplete.buildPhotonUrl(
                query = query,
                biasLat = bias?.latitude,
                biasLon = bias?.longitude,
            ) ?: return@withContext emptyList()
            runCatching {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "XMAXRide/0.3 (personal non-commercial)")
                }
                try {
                    if (conn.responseCode !in 200..299) return@withContext emptyList()
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    XmaxAddressAutocomplete.parsePhotonResponse(body)
                } finally {
                    conn.disconnect()
                }
            }.onFailure { err ->
                Logger.d("xmax-dash: address autocomplete skipped (${err.javaClass.simpleName})")
            }.getOrDefault(emptyList())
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
