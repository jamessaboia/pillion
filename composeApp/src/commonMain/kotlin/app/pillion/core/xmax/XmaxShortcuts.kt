package app.pillion.core.xmax

/** Hands-free handlebar long-press Select destinations (`svc=53` / `svc=54`). */
enum class XmaxShortcutDestination {
    HOME,
    WORK,
}

/** Preferred navigation app used when launching Home or Work shortcuts hands-free. */
enum class XmaxShortcutNavApp(
    val appId: XmaxAppId,
    val packageName: String,
    val displayName: String,
) {
    GOOGLE_MAPS(XmaxAppId.GOOGLE_MAPS, PKG_GOOGLE_MAPS, "Google Maps"),
    WAZE(XmaxAppId.WAZE, PKG_WAZE, "Waze"),
    ;

    companion object {
        fun fromName(raw: String?): XmaxShortcutNavApp =
            entries.firstOrNull { it.name == raw } ?: GOOGLE_MAPS
    }
}

/** Saved Home / Work addresses and preferred navigation app for handlebar Select shortcuts. */
data class XmaxShortcutConfig(
    val homeAddress: String = "",
    val workAddress: String = "",
    val preferredNavApp: XmaxShortcutNavApp = XmaxShortcutNavApp.GOOGLE_MAPS,
) {
    fun addressFor(destination: XmaxShortcutDestination): String = when (destination) {
        XmaxShortcutDestination.HOME -> homeAddress
        XmaxShortcutDestination.WORK -> workAddress
    }.trim()
}

/**
 * Pure KMP builder and validator for Google Maps and Waze turn-by-turn deep-link URIs.
 * Shared between `:composeApp` logic/tests and `:androidApp` `DashServer` command validation.
 */
object XmaxShortcutNavUri {

    private const val MAX_ADDRESS_LENGTH = 240
    private const val MAX_URI_LENGTH = 1024
    private const val HEX_DIGITS = "0123456789ABCDEF"
    private val COORD_REGEX = Regex("""^\s*(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")

    /** Strips control characters, collapses whitespace/newlines, and caps length safely. */
    fun normalizeAddress(raw: String): String {
        if (raw.isBlank()) return ""
        val sb = StringBuilder(minOf(raw.length, MAX_ADDRESS_LENGTH))
        var prevSpace = true
        for (ch in raw) {
            if (sb.length >= MAX_ADDRESS_LENGTH) break
            if (ch < ' ' || ch == '\u007f' || ch.isWhitespace()) {
                if (!prevSpace) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else {
                sb.append(ch)
                prevSpace = false
            }
        }
        return sb.toString().trim()
    }

    /** Parses a valid `lat, lon` coordinate pair (`lat in -90..90`, `lon in -180..180`), or null. */
    fun parseCoordinates(raw: String): Pair<String, String>? {
        val match = COORD_REGEX.matchEntire(raw) ?: return null
        val latStr = match.groupValues[1]
        val lonStr = match.groupValues[2]
        val lat = latStr.toDoubleOrNull() ?: return null
        val lon = lonStr.toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return latStr to lonStr
    }

    /**
     * Builds a turn-by-turn navigation deep link prioritizing exact saved [coordinates] (`"lat,lon"`
     * captured silently from Photon/Geocoder autocomplete or GPS) so both Waze (`waze://?ll=...&navigate=yes`)
     * and Google Maps (`google.navigation:q=lat,lon&mode=l`) start routing immediately without text
     * search ambiguity or HTTPS App-Link interception on locked screens, falling back to [address]
     * when no coordinates are stored.
     */
    fun buildUri(address: String, coordinates: String?, app: XmaxShortcutNavApp): String? {
        val exactCoords = coordinates?.let(::parseCoordinates)
        if (exactCoords != null) {
            val pair = "${exactCoords.first},${exactCoords.second}"
            return when (app) {
                XmaxShortcutNavApp.GOOGLE_MAPS -> "google.navigation:q=$pair&mode=l"
                XmaxShortcutNavApp.WAZE -> "waze://?ll=$pair&navigate=yes"
            }
        }
        return buildUri(address, app)
    }

    /**
     * Builds a turn-by-turn navigation deep link for [address] in [app], or `null` if blank.
     * - Google Maps: `google.navigation:q=<coords|encoded>&mode=l` (motorcycle / two-wheeler mode;
     *   Maps automatically falls back to driving in regions without two-wheeler routing)
     * - Waze: native `waze://?ll=<lat>,<lon>&navigate=yes` (coords) or
     *   `waze://?q=<encoded>&navigate=yes` (street/place/postal code)
     */
    fun buildUri(address: String, app: XmaxShortcutNavApp): String? {
        val normalized = normalizeAddress(address)
        if (normalized.isEmpty()) return null
        val coords = parseCoordinates(normalized)
        return if (coords != null) {
            val pair = "${coords.first},${coords.second}"
            when (app) {
                XmaxShortcutNavApp.GOOGLE_MAPS -> "google.navigation:q=$pair&mode=l"
                XmaxShortcutNavApp.WAZE -> "waze://?ll=$pair&navigate=yes"
            }
        } else {
            val encoded = encodeUriComponent(normalized)
            when (app) {
                XmaxShortcutNavApp.GOOGLE_MAPS -> "google.navigation:q=$encoded&mode=l"
                XmaxShortcutNavApp.WAZE -> "waze://?q=$encoded&navigate=yes"
            }
        }
    }

    /** RFC 3986 UTF-8 percent-encoder safe for spaces, accents, punctuation, and TCP tokens. */
    fun encodeUriComponent(input: String): String {
        val bytes = input.encodeToByteArray()
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xff
            val unreserved = (v in 'A'.code..'Z'.code) ||
                (v in 'a'.code..'z'.code) ||
                (v in '0'.code..'9'.code) ||
                v == '-'.code || v == '_'.code || v == '.'.code || v == '~'.code
            if (unreserved) {
                out.append(v.toChar())
            } else {
                out.append('%')
                out.append(HEX_DIGITS[v ushr 4])
                out.append(HEX_DIGITS[v and 0x0f])
            }
        }
        return out.toString()
    }

    /**
     * Strict allowlist validation shared with `DashServer`'s loopback TCP command parser:
     * rejects whitespace, control characters, oversized URIs, and unknown schemes.
     */
    fun isSafeNavigationUri(uri: String): Boolean {
        if (uri.isBlank() || uri.length > MAX_URI_LENGTH) return false
        if (uri.any { it <= ' ' || it == '\u007f' }) return false
        return uri.startsWith("google.navigation:q=") ||
            uri.startsWith("waze://?") ||
            uri.startsWith("https://waze.com/ul?")
    }
}
