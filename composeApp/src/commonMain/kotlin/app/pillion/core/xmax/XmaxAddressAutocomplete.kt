package app.pillion.core.xmax

import kotlin.math.abs
import kotlin.math.roundToInt

/** One human-readable address suggestion returned by free Photon / OpenStreetMap autocomplete. */
data class XmaxAddressSuggestion(
    val title: String,
    val subtitle: String,
    val fullAddress: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
) {
    /** Canonical `"lat,lon"` coordinate pair when available, used for exact navigation deep links. */
    fun toCoordinatesString(): String? {
        val lat = latitude ?: return null
        val lon = longitude ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return XmaxAddressAutocomplete.formatCoordinates(lat, lon).replace(" ", "")
    }
}

/** Readable address paired with exact `"lat,lon"` coordinates (e.g. from device GPS). */
data class XmaxResolvedPlace(
    val address: String,
    val coordinates: String? = null,
)

/**
 * Pure KMP URL builder & GeoJSON parser for free, zero-key address autocomplete via
 * Photon by Komoot (`https://photon.komoot.io/api/`, OpenStreetMap data, ODbL).
 */
object XmaxAddressAutocomplete {

    const val MIN_QUERY_LENGTH = 3
    const val DEFAULT_LIMIT = 5

    /** Builds a Photon autocomplete URL (optionally biased near the phone's current GPS), or null. */
    fun buildPhotonUrl(
        query: String,
        biasLat: Double? = null,
        biasLon: Double? = null,
        limit: Int = DEFAULT_LIMIT,
    ): String? {
        val cleaned = XmaxShortcutNavUri.normalizeAddress(query)
        if (cleaned.length < MIN_QUERY_LENGTH) return null
        val encoded = XmaxShortcutNavUri.encodeUriComponent(cleaned)
        val clampedLimit = limit.coerceIn(1, 8)
        val base = "https://photon.komoot.io/api/?q=$encoded&limit=$clampedLimit"
        return if (biasLat != null && biasLon != null && biasLat in -90.0..90.0 && biasLon in -180.0..180.0) {
            "$base&lat=${formatCoord(biasLat)}&lon=${formatCoord(biasLon)}"
        } else {
            base
        }
    }

    /** Formats a coordinate pair (`lat, lon`) cleanly to 5 decimals (~1 m precision) for GPS fill. */
    fun formatCoordinates(latitude: Double, longitude: Double): String =
        "${formatCoord(latitude, 5)}, ${formatCoord(longitude, 5)}"

    /**
     * Parses Photon's GeoJSON `{"features":[...]}` response into deduplicated rider-friendly
     * suggestions with zero third-party JSON dependencies.
     */
    fun parsePhotonResponse(json: String, maxItems: Int = DEFAULT_LIMIT): List<XmaxAddressSuggestion> {
        val featuresIdx = json.indexOf("\"features\"")
        if (featuresIdx < 0) return emptyList()
        val arrayStart = json.indexOf('[', featuresIdx)
        if (arrayStart < 0) return emptyList()

        val results = mutableListOf<XmaxAddressSuggestion>()
        val seen = HashSet<String>()
        var pos = arrayStart + 1
        while (pos < json.length && results.size < maxItems) {
            val objStart = findNextObjectStart(json, pos) ?: break
            val objEnd = findMatchingBrace(json, objStart) ?: break
            val featureJson = json.substring(objStart, objEnd + 1)
            parseFeature(featureJson)?.let { suggestion ->
                val dedupeKey = "${suggestion.title.lowercase()}|${suggestion.subtitle.lowercase()}"
                if (seen.add(dedupeKey)) {
                    results += suggestion
                }
            }
            pos = objEnd + 1
        }
        return results
    }

    private fun parseFeature(featureJson: String): XmaxAddressSuggestion? {
        val propsObj = extractChildObject(featureJson, "properties") ?: return null
        val name = extractJsonString(propsObj, "name").orEmpty().trim()
        val street = extractJsonString(propsObj, "street").orEmpty().trim()
        val houseNumber = extractJsonString(propsObj, "housenumber").orEmpty().trim()
        val district = extractJsonString(propsObj, "district")
            ?: extractJsonString(propsObj, "suburb")
            ?: ""
        val city = extractJsonString(propsObj, "city")
            ?: extractJsonString(propsObj, "town")
            ?: extractJsonString(propsObj, "village")
            ?: extractJsonString(propsObj, "county")
            ?: ""
        val state = extractJsonString(propsObj, "state").orEmpty().trim()
        val postcode = extractJsonString(propsObj, "postcode").orEmpty().trim()

        val streetLine = when {
            street.isNotBlank() && houseNumber.isNotBlank() -> "$street, $houseNumber"
            street.isNotBlank() -> street
            else -> ""
        }
        val title = when {
            name.isNotBlank() && streetLine.isNotBlank() && !name.equals(street, ignoreCase = true) ->
                "$name · $streetLine"
            streetLine.isNotBlank() -> streetLine
            name.isNotBlank() -> name
            city.isNotBlank() -> city
            else -> return null
        }

        val subtitleParts = buildList {
            if (district.isNotBlank() && !title.contains(district, ignoreCase = true)) add(district.trim())
            if (city.isNotBlank() && !title.equals(city, ignoreCase = true)) add(city.trim())
            if (state.isNotBlank() && !state.equals(city, ignoreCase = true)) add(state)
            if (postcode.isNotBlank() && size < 2) add(postcode)
        }
        val subtitle = subtitleParts.joinToString(", ")

        val fullParts = buildList {
            if (streetLine.isNotBlank()) {
                add(streetLine)
            } else if (name.isNotBlank()) {
                add(name)
            }
            if (district.isNotBlank() && none { it.equals(district, ignoreCase = true) }) add(district.trim())
            if (city.isNotBlank() && none { it.equals(city, ignoreCase = true) }) add(city.trim())
            if (state.isNotBlank() && none { it.equals(state, ignoreCase = true) }) add(state)
        }
        val fullAddress = fullParts.joinToString(", ").ifBlank { title }

        val coords = extractCoordinates(featureJson)
        return XmaxAddressSuggestion(
            title = title,
            subtitle = subtitle,
            fullAddress = fullAddress,
            latitude = coords?.first,
            longitude = coords?.second,
        )
    }

    private fun extractCoordinates(featureJson: String): Pair<Double, Double>? {
        val geomObj = extractChildObject(featureJson, "geometry") ?: return null
        val keyIdx = geomObj.indexOf("\"coordinates\"")
        if (keyIdx < 0) return null
        val arrStart = geomObj.indexOf('[', keyIdx)
        val arrEnd = if (arrStart >= 0) geomObj.indexOf(']', arrStart) else -1
        if (arrStart < 0 || arrEnd < 0) return null
        val parts = geomObj.substring(arrStart + 1, arrEnd).split(',')
        if (parts.size < 2) return null
        val lon = parts[0].trim().toDoubleOrNull() ?: return null
        val lat = parts[1].trim().toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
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
                        'n' -> { sb.append(' '); i += 2 }
                        'r', 't' -> { sb.append(' '); i += 2 }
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

    private fun formatCoord(v: Double, decimals: Int = 4): String {
        val scale = if (decimals == 5) 100_000.0 else 10_000.0
        val factor = if (decimals == 5) 100_000 else 10_000
        val scaled = (v * scale).roundToInt()
        val sign = if (scaled < 0) "-" else ""
        val absVal = abs(scaled)
        val whole = absVal / factor
        val frac = (absVal % factor).toString().padStart(decimals, '0')
        return "$sign$whole.$frac"
    }
}
