package app.pillion.core.xmax

/**
 * Raw fields extracted from an Android Google Maps (`com.google.android.apps.maps`) notification
 * before pure KMP parsing. Keeps regex/locale logic 100% JVM-testable without Android framework mocks.
 */
data class RawNavNotification(
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val bigText: String? = null,
    val infoText: String? = null,
    val isOngoing: Boolean = false,
    val category: String? = null,
    val remoteTexts: List<String> = emptyList(),
)

/**
 * Pure KMP parser converting Google Maps ongoing navigation notifications (PT-BR and EN) into
 * compact [XmaxNavGuidance] suitable for the `480x234` XMAX Hero Card and native `svc=3` bottom bar.
 */
object XmaxNavParser {

    private const val CATEGORY_NAVIGATION = "navigation"

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val DISTANCE_REGEX = Regex(
        pattern = "\\b(\\d+(?:[.,]\\d+)?)\\s?(km|m|mi|ft|yd)\\b",
        option = RegexOption.IGNORE_CASE,
    )
    private val ETA_REGEX = Regex(
        pattern = "(?:\\b\\d+\\s?(?:min|h|hr)\\b|\\b\\d{1,2}:\\d{2}\\b|chegada|eta)",
        option = RegexOption.IGNORE_CASE,
    )
    private val LEADING_DISTANCE_SEP_REGEX = Regex(
        pattern = "^\\s*\\d+(?:[.,]\\d+)?\\s?(?:km|m|mi|ft|yd)\\s*(?:[·•|\\-–—,:]\\s*)?",
        option = RegexOption.IGNORE_CASE,
    )
    private val LEADING_IN_DISTANCE_REGEX = Regex(
        pattern = "^\\s*(?:em|in)\\s+\\d+(?:[.,]\\d+)?\\s?(?:km|m|mi|ft|yd)\\s*[,·•\\-–—:]?\\s*",
        option = RegexOption.IGNORE_CASE,
    )

    private val NON_NAV_KEYWORDS = listOf(
        "baixando mapa",
        "mapa off-line",
        "mapas off-line",
        "downloading offline",
        "offline map",
        "compartilhamento de local",
        "compartilhando local",
        "sharing your location",
        "avalie ",
        "como foi ",
        "rate ",
        "linha do tempo",
        "timeline",
        "atualizacao disponivel",
        "nova avaliacao",
        "perguntas sobre",
        "toque para abrir",
        "tap to open",
    )

    private val ROAD_PREPOSITIONS = listOf(
        " em direcao a ",
        " na ",
        " no ",
        " para a ",
        " para o ",
        " para ",
        " pela ",
        " pelo ",
        " onto ",
        " toward ",
        " towards ",
        " on ",
        " via ",
    )

    fun parse(raw: RawNavNotification): XmaxNavGuidance? {
        val isNavCategory = raw.category.equals(CATEGORY_NAVIGATION, ignoreCase = true)
        if (!raw.isOngoing && !isNavCategory) return null

        val title = clean(raw.title)
        val text = clean(raw.text)
        val bigText = clean(raw.bigText)
        val subText = clean(raw.subText)
        val infoText = clean(raw.infoText)
        val remoteCleaned = raw.remoteTexts.map(::clean).filter { it.isNotBlank() }.distinct()

        val allLines = buildList {
            if (title.isNotBlank()) add(title)
            if (text.isNotBlank()) add(text)
            if (bigText.isNotBlank()) add(bigText)
            if (subText.isNotBlank()) add(subText)
            if (infoText.isNotBlank()) add(infoText)
            addAll(remoteCleaned)
        }.distinct()

        if (allLines.isEmpty()) return null

        val combinedFolded = foldAccents(allLines.joinToString(" ").lowercase())
        if (NON_NAV_KEYWORDS.any { combinedFolded.contains(it) }) return null

        // Separate ETA candidates from maneuver/street lines.
        val eta = pickEta(subText, infoText, text, bigText, remoteCleaned)

        // Primary candidates excluding the chosen ETA line so trip total distance ("5,4 km") doesn't
        // get mistaken for next-turn distance ("350 m").
        val primaryLines = buildList {
            if (title.isNotBlank() && title != eta) add(title)
            if (text.isNotBlank() && text != eta) add(text)
            if (bigText.isNotBlank() && bigText != eta) add(bigText)
            remoteCleaned.filter { it != eta }.forEach { add(it) }
        }.distinct()

        if (primaryLines.isEmpty()) return null

        val distance = primaryLines.firstNotNullOfOrNull { extractDistance(it) }.orEmpty()

        // Strip standalone/leading distance to isolate maneuver & road text.
        val nonDistanceLines = primaryLines.mapNotNull { line ->
            val stripped = stripLeadingDistance(line)
            if (stripped.isNotBlank() && !isPureDistance(line)) stripped else null
        }.distinct()

        val maneuver = detectManeuver(primaryLines.joinToString(" "))

        val instruction = when {
            nonDistanceLines.isNotEmpty() -> nonDistanceLines.first()
            primaryLines.isNotEmpty() -> primaryLines.first()
            else -> ""
        }

        val roadName = extractRoadName(
            primaryLines = primaryLines,
            nonDistanceLines = nonDistanceLines,
            instruction = instruction,
        )

        if (distance.isBlank() && instruction.isBlank() && roadName.isBlank()) return null

        return XmaxNavGuidance(
            distance = distance,
            instruction = instruction.ifBlank { roadName },
            roadName = roadName,
            eta = eta,
            maneuver = maneuver,
        )
    }

    private fun pickEta(
        subText: String,
        infoText: String,
        text: String,
        bigText: String,
        remoteCleaned: List<String>,
    ): String {
        if (subText.isNotBlank() && looksLikeEta(subText)) return compactEta(subText)
        if (infoText.isNotBlank() && looksLikeEta(infoText)) return compactEta(infoText)
        val remoteEta = remoteCleaned.firstOrNull { looksLikeEta(it) }
        if (remoteEta != null) return compactEta(remoteEta)
        if (bigText.isNotBlank() && looksLikeEta(bigText) && !hasManeuverKeyword(bigText)) return compactEta(bigText)
        if (text.isNotBlank() && looksLikeEta(text) && !hasManeuverKeyword(text)) return compactEta(text)
        return ""
    }

    private fun looksLikeEta(line: String): Boolean = ETA_REGEX.containsMatchIn(line)

    private fun compactEta(line: String): String =
        line.replace("·", "·").replace("•", "·").trim()

    private fun extractDistance(line: String): String? {
        val match = DISTANCE_REGEX.find(line) ?: return null
        val number = match.groupValues[1]
        val unit = match.groupValues[2].lowercase()
        return "$number $unit"
    }

    private fun isPureDistance(line: String): Boolean {
        val stripped = stripLeadingDistance(line)
        return stripped.isBlank() && DISTANCE_REGEX.containsMatchIn(line)
    }

    private fun stripLeadingDistance(line: String): String {
        var out = LEADING_IN_DISTANCE_REGEX.replaceFirst(line, "")
        out = LEADING_DISTANCE_SEP_REGEX.replaceFirst(out, "")
        return out.trim()
    }

    private fun extractRoadName(
        primaryLines: List<String>,
        nonDistanceLines: List<String>,
        instruction: String,
    ): String {
        // 1. If there are two distinct non-distance lines (e.g. "Vire à direita" + "Av. Paulista"),
        //    the line without maneuver verbs is usually the exact road name.
        val pureRoadLine = nonDistanceLines.firstOrNull { !hasManeuverKeyword(it) && !looksLikeEta(it) }
        if (pureRoadLine != null) return pureRoadLine

        // 2. Otherwise extract road suffix after prepositions ("Vire à direita na Av. Paulista" -> "Av. Paulista").
        for (line in primaryLines) {
            val extracted = extractAfterPreposition(line)
            if (extracted.isNotBlank()) return extracted
        }

        // 3. Fallback to concise instruction.
        return instruction
    }

    private fun extractAfterPreposition(line: String): String {
        val folded = foldAccents(line.lowercase())
        for (prep in ROAD_PREPOSITIONS) {
            val idx = folded.indexOf(prep)
            if (idx >= 0) {
                val start = idx + prep.length
                if (start < line.length) {
                    val candidate = line.substring(start).trim().trimEnd('.', ',', ';')
                    if (candidate.length >= 2 && !isPureDistance(candidate)) {
                        return candidate
                    }
                }
            }
        }
        return ""
    }

    private fun hasManeuverKeyword(line: String): Boolean =
        detectManeuver(line) != XmaxManeuverIcon.GENERIC

    internal fun detectManeuver(text: String): XmaxManeuverIcon {
        val f = foldAccents(text.lowercase())
        return when {
            containsAny(f, "rotatoria", "roundabout", "rotunda", "girador") -> XmaxManeuverIcon.ROUNDABOUT
            containsAny(f, "retorno", "u-turn", "uturn", "meia-volta") -> XmaxManeuverIcon.UTURN
            containsAny(f, "chegada", "chegou", "destino", "arrive", "destination") -> XmaxManeuverIcon.ARRIVE
            containsAny(f, "acentuada a esquerda", "forte a esquerda", "sharp left") -> XmaxManeuverIcon.SHARP_LEFT
            containsAny(f, "acentuada a direita", "forte a direita", "sharp right") -> XmaxManeuverIcon.SHARP_RIGHT
            containsAny(
                f,
                "mantenha-se a esquerda",
                "mantenha a esquerda",
                "leve a esquerda",
                "pegue a esquerda",
                "keep left",
                "slight left",
                "bear left",
            ) -> XmaxManeuverIcon.SLIGHT_LEFT
            containsAny(
                f,
                "mantenha-se a direita",
                "mantenha a direita",
                "leve a direita",
                "pegue a direita",
                "keep right",
                "slight right",
                "bear right",
            ) -> XmaxManeuverIcon.SLIGHT_RIGHT
            containsAny(f, "saida", "exit", "alca de acesso", "ramp") -> XmaxManeuverIcon.EXIT
            containsAny(f, "esquerda", "left") -> XmaxManeuverIcon.TURN_LEFT
            containsAny(f, "direita", "right") -> XmaxManeuverIcon.TURN_RIGHT
            containsAny(f, "siga ", "continue", "em frente", "straight", "head ", "proceed") -> XmaxManeuverIcon.STRAIGHT
            else -> XmaxManeuverIcon.GENERIC
        }
    }

    private fun containsAny(haystack: String, vararg needles: String): Boolean =
        needles.any { haystack.contains(it) }

    private fun clean(raw: String?): String =
        raw.orEmpty()
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(WHITESPACE_REGEX, " ")
            .trim()

    /** ASCII accent fold covering PT-BR/Latin-1 characters without java.text.Normalizer (KMP-safe). */
    private fun foldAccents(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(
                when (ch) {
                    'á', 'à', 'â', 'ã', 'ä' -> 'a'
                    'é', 'è', 'ê', 'ë' -> 'e'
                    'í', 'ì', 'î', 'ï' -> 'i'
                    'ó', 'ò', 'ô', 'õ', 'ö' -> 'o'
                    'ú', 'ù', 'û', 'ü' -> 'u'
                    'ç' -> 'c'
                    'ñ' -> 'n'
                    else -> ch
                },
            )
        }
        return sb.toString()
    }
}
