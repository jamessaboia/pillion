package app.pillion.core.xmax

import kotlin.math.abs
import kotlin.math.roundToInt

/** One nearby gas station returned by zero-cost OpenStreetMap Overpass API (`amenity=fuel`). */
data class XmaxGasStation(
    val name: String,
    val brand: String = "",
    val latitude: Double,
    val longitude: Double,
    val distanceKm: Double,
) {
    /** Canonical `"lat,lon"` coordinate pair for Google Maps / Waze navigation deep links. */
    fun toCoordinatesString(): String =
        XmaxAddressAutocomplete.formatCoordinates(latitude, longitude).replace(" ", "")

    /** Builds a turn-by-turn navigation deep link for the rider's preferred navigation app. */
    fun buildNavigationUri(app: XmaxShortcutNavApp): String? =
        XmaxShortcutNavUri.buildUri(address = name, coordinates = toCoordinatesString(), app = app)
}

/** Platform-agnostic outcome of a zero-cost OpenStreetMap Overpass gas station lookup. */
sealed class XmaxGasStationLookupResult {
    data class Found(
        val station: XmaxGasStation,
        val allStations: List<XmaxGasStation>,
    ) : XmaxGasStationLookupResult()

    data object NoLocationPermission : XmaxGasStationLookupResult()
    data object NoLocationFix : XmaxGasStationLookupResult()
    data object NotFound : XmaxGasStationLookupResult()
    data object NetworkError : XmaxGasStationLookupResult()
}

/**
 * Pure KMP query builder & JSON parser for free, zero-key nearby gas station lookups via
 * OpenStreetMap Overpass API (ODbL). Reused by both Phone Home 1-tap lookup and automatic
 * low-fuel `svc=3` enrichment (and ready for future native `svc=8/99` list integration).
 */
object XmaxGasStationLookup {

    const val CITY_SEARCH_RADIUS_METERS = 5_000
    const val HIGHWAY_SEARCH_RADIUS_METERS = 20_000
    const val DEFAULT_MAX_RESULTS = 10
    private const val OVERPASS_TIMEOUT_SEC = 8

    /**
     * Builds a compact Overpass QL query searching both point (`node`) and polygon (`way` with
     * `out center`) `amenity=fuel` features around `(latitude, longitude)`.
     */
    fun buildOverpassQuery(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int = CITY_SEARCH_RADIUS_METERS,
        limit: Int = 20,
    ): String? {
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        val clampedRadius = radiusMeters.coerceIn(500, 30_000)
        val clampedLimit = limit.coerceIn(1, 30)
        val lat = formatCoord(latitude)
        val lon = formatCoord(longitude)
        return "[out:json][timeout:$OVERPASS_TIMEOUT_SEC];" +
            "(node[\"amenity\"=\"fuel\"](around:$clampedRadius,$lat,$lon);" +
            "way[\"amenity\"=\"fuel\"](around:$clampedRadius,$lat,$lon););" +
            "out center tags $clampedLimit;"
    }

    /**
     * Parses an Overpass API JSON response (`{"elements":[...]}`) into nearest-first deduplicated
     * [XmaxGasStation] entries with zero external JSON dependencies.
     */
    fun parseOverpassResponse(
        json: String,
        originLat: Double,
        originLon: Double,
        fallbackName: String,
        maxResults: Int = DEFAULT_MAX_RESULTS,
    ): List<XmaxGasStation> {
        if (!originLat.isFinite() || !originLon.isFinite()) return emptyList()
        val elementsIdx = json.indexOf("\"elements\"")
        if (elementsIdx < 0) return emptyList()
        val arrayStart = json.indexOf('[', elementsIdx)
        if (arrayStart < 0) return emptyList()

        val origin = XmaxGeoPoint(originLat, originLon)
        val parsed = mutableListOf<XmaxGasStation>()
        var pos = arrayStart + 1
        while (pos < json.length) {
            val objStart = findNextObjectStart(json, pos) ?: break
            val objEnd = findMatchingBrace(json, objStart) ?: break
            val elemJson = json.substring(objStart, objEnd + 1)
            parseElement(elemJson, origin, fallbackName)?.let { parsed += it }
            pos = objEnd + 1
        }

        if (parsed.isEmpty()) return emptyList()

        // Sort nearest-first and deduplicate overlapping node+way entries at the same station (~80 m),
        // keeping the richest display name when an OSM canopy way and pump node overlap.
        val sorted = parsed.sortedBy { it.distanceKm }
        val unique = mutableListOf<XmaxGasStation>()
        for (candidate in sorted) {
            val dupIndex = unique.indexOfFirst { existing ->
                distanceKmBetween(
                    XmaxGeoPoint(existing.latitude, existing.longitude),
                    XmaxGeoPoint(candidate.latitude, candidate.longitude),
                ) < 0.08
            }
            if (dupIndex < 0) {
                unique += candidate
                if (unique.size >= maxResults) break
            } else {
                val existing = unique[dupIndex]
                val existingFallback = existing.name == fallbackName
                val candidateFallback = candidate.name == fallbackName
                val candidateRicher = (existingFallback && !candidateFallback) ||
                    (!candidateFallback && candidate.name.length > existing.name.length)
                if (candidateRicher) {
                    unique[dupIndex] = existing.copy(
                        name = candidate.name,
                        brand = candidate.brand.ifBlank { existing.brand },
                    )
                }
            }
        }
        return unique
    }

    /** Formats a rider-friendly distance label (`"850 m"`, `"1,8 km"`, `"14 km"`). */
    fun formatDistance(distanceKm: Double, useCommaDecimal: Boolean = true): String {
        if (!distanceKm.isFinite() || distanceKm < 0.0) return "--"
        if (distanceKm < 1.0) {
            val meters = ((distanceKm * 1000.0) / 10.0).roundToInt() * 10
            return "${meters.coerceAtLeast(50)} m"
        }
        if (distanceKm < 10.0) {
            val tenths = (distanceKm * 10.0).roundToInt()
            val whole = tenths / 10
            val frac = tenths % 10
            val sep = if (useCommaDecimal) "," else "."
            return if (frac == 0) "$whole km" else "$whole$sep$frac km"
        }
        return "${distanceKm.roundToInt()} km"
    }

    private fun parseElement(
        elemJson: String,
        origin: XmaxGeoPoint,
        fallbackName: String,
    ): XmaxGasStation? {
        val centerObj = extractChildObject(elemJson, "center")
        val lat = extractJsonDouble(centerObj ?: elemJson, "lat") ?: return null
        val lon = extractJsonDouble(centerObj ?: elemJson, "lon") ?: return null
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return null
        }

        val tagsObj = extractChildObject(elemJson, "tags")
        val rawName = tagsObj?.let { extractJsonString(it, "name") }?.trim().orEmpty()
        val rawBrand = tagsObj?.let { extractJsonString(it, "brand") }?.trim().orEmpty()
        val rawOperator = tagsObj?.let { extractJsonString(it, "operator") }?.trim().orEmpty()

        val displayName = when {
            rawName.isNotBlank() -> rawName
            rawBrand.isNotBlank() -> rawBrand
            rawOperator.isNotBlank() -> rawOperator
            else -> fallbackName
        }

        val distanceKm = distanceKmBetween(origin, XmaxGeoPoint(lat, lon))
        return XmaxGasStation(
            name = displayName,
            brand = rawBrand.ifBlank { rawOperator },
            latitude = lat,
            longitude = lon,
            distanceKm = distanceKm,
        )
    }

    private fun extractChildObject(json: String, key: String): String? {
        val token = "\"$key\""
        val keyIdx = json.indexOf(token)
        if (keyIdx < 0) return null
        val braceStart = json.indexOf('{', keyIdx + token.length)
        if (braceStart < 0) return null
        val braceEnd = findMatchingBrace(json, braceStart) ?: return null
        return json.substring(braceStart, braceEnd + 1)
    }

    private fun findNextObjectStart(json: String, from: Int): Int? {
        var i = from
        var inString = false
        var escaped = false
        while (i < json.length) {
            val ch = json[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> return i
                    ']' -> return null
                }
            }
            i++
        }
        return null
    }

    private fun findMatchingBrace(json: String, openIndex: Int): Int? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in openIndex until json.length) {
            val ch = json[i]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
        }
        return null
    }

    private fun extractJsonDouble(obj: String, key: String): Double? {
        val pattern = "\"$key\""
        var searchFrom = 0
        while (searchFrom < obj.length) {
            val idx = obj.indexOf(pattern, searchFrom)
            if (idx < 0) return null
            var i = idx + pattern.length
            while (i < obj.length && obj[i].isWhitespace()) i++
            if (i >= obj.length || obj[i] != ':') {
                searchFrom = idx + pattern.length
                continue
            }
            i++
            while (i < obj.length && obj[i].isWhitespace()) i++
            val start = i
            while (i < obj.length && (obj[i] in '0'..'9' || obj[i] == '-' || obj[i] == '.' || obj[i] == 'e' || obj[i] == 'E' || obj[i] == '+')) {
                i++
            }
            if (i > start) {
                return obj.substring(start, i).toDoubleOrNull()
            }
            return null
        }
        return null
    }

    private fun extractJsonString(obj: String, key: String): String? {
        val pattern = "\"$key\""
        var searchFrom = 0
        while (searchFrom < obj.length) {
            val idx = obj.indexOf(pattern, searchFrom)
            if (idx < 0) return null
            var i = idx + pattern.length
            while (i < obj.length && obj[i].isWhitespace()) i++
            if (i >= obj.length || obj[i] != ':') {
                searchFrom = idx + pattern.length
                continue
            }
            i++
            while (i < obj.length && obj[i].isWhitespace()) i++
            if (i >= obj.length || obj[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < obj.length) {
                val ch = obj[i]
                if (ch == '"') return sb.toString()
                if (ch == '\\' && i + 1 < obj.length) {
                    val next = obj[i + 1]
                    when (next) {
                        '"', '\\', '/' -> {
                            sb.append(next)
                            i += 2
                        }
                        'n', 'r', 't' -> {
                            sb.append(' ')
                            i += 2
                        }
                        'u' -> {
                            if (i + 5 < obj.length) {
                                val code = obj.substring(i + 2, i + 6).toIntOrNull(16)
                                if (code != null) sb.append(code.toChar())
                                i += 6
                            } else {
                                i += 2
                            }
                        }
                        else -> {
                            sb.append(next)
                            i += 2
                        }
                    }
                } else {
                    sb.append(ch)
                    i++
                }
            }
            return null
        }
        return null
    }

    private fun formatCoord(v: Double): String {
        val scaled = (v * 100_000.0).roundToInt()
        val sign = if (scaled < 0) "-" else ""
        val absVal = abs(scaled)
        val whole = absVal / 100_000
        val frac = (absVal % 100_000).toString().padStart(5, '0')
        return "$sign$whole.$frac"
    }
}
