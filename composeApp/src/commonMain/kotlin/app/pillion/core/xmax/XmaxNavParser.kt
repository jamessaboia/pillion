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
    private val ARRIVAL_TIME_REGEX = Regex(
        pattern = "\\b(\\d{1,2}):(\\d{2})(?:\\s*(am|pm))?\\b",
        option = RegexOption.IGNORE_CASE,
    )
    private val DURATION_HOURS_MINS_REGEX = Regex(
        pattern = "\\b(\\d{1,2})\\s?(?:h|hr|hrs)\\b(?:\\s*(\\d{1,2})\\s?min\\b)?",
        option = RegexOption.IGNORE_CASE,
    )
    private val DURATION_ONLY_MINS_REGEX = Regex(
        pattern = "\\b(\\d{1,3})\\s?min\\b",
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
        val etaCandidates = collectEtaCandidates(subText, infoText, text, bigText, remoteCleaned)
        val eta = etaCandidates.firstOrNull().orEmpty()

        // Primary candidates excluding ETA lines so trip total distance ("5,4 km") doesn't
        // get mistaken for next-turn distance ("350 m").
        val etaSet = etaCandidates.toSet()
        val primaryLines = buildList {
            if (title.isNotBlank() && title !in etaSet) add(title)
            if (text.isNotBlank() && text !in etaSet) add(text)
            if (bigText.isNotBlank() && bigText !in etaSet) add(bigText)
            remoteCleaned.filter { it !in etaSet }.forEach { add(it) }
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

        val etaDetails = mergeEtaDetails(etaCandidates)
        return XmaxNavGuidance(
            distance = distance,
            instruction = instruction.ifBlank { roadName },
            roadName = roadName,
            eta = eta,
            maneuver = maneuver,
            remainingDistanceText = etaDetails.remainingDistanceText,
            remainingDistanceKm = etaDetails.remainingDistanceKm,
            arrivalTimeText = etaDetails.arrivalTimeText,
            arrivalMinutesOfDay = etaDetails.arrivalMinutesOfDay,
            remainingDurationMinutes = etaDetails.remainingDurationMinutes,
        )
    }

    private data class ParsedEtaDetails(
        val remainingDistanceText: String? = null,
        val remainingDistanceKm: Double? = null,
        val arrivalTimeText: String? = null,
        val arrivalMinutesOfDay: Int? = null,
        val remainingDurationMinutes: Int? = null,
    )

    private fun mergeEtaDetails(candidates: List<String>): ParsedEtaDetails {
        var remDistText: String? = null
        var remDistKm: Double? = null
        var arrivalTimeText: String? = null
        var arrivalMinutes: Int? = null
        var durationMinutes: Int? = null
        for (line in candidates) {
            val d = parseEtaDetails(line)
            if (remDistKm == null && d.remainingDistanceKm != null) {
                remDistKm = d.remainingDistanceKm
                remDistText = d.remainingDistanceText
            }
            if (arrivalMinutes == null && d.arrivalMinutesOfDay != null) {
                arrivalMinutes = d.arrivalMinutesOfDay
                arrivalTimeText = d.arrivalTimeText
            }
            if (durationMinutes == null && d.remainingDurationMinutes != null) {
                durationMinutes = d.remainingDurationMinutes
            }
        }
        return ParsedEtaDetails(
            remainingDistanceText = remDistText,
            remainingDistanceKm = remDistKm,
            arrivalTimeText = arrivalTimeText,
            arrivalMinutesOfDay = arrivalMinutes,
            remainingDurationMinutes = durationMinutes,
        )
    }

    private fun parseEtaDetails(etaLine: String): ParsedEtaDetails {
        if (etaLine.isBlank()) return ParsedEtaDetails()

        val distMatch = DISTANCE_REGEX.find(etaLine)
        val remDistText = distMatch?.let { "${it.groupValues[1]} ${it.groupValues[2].lowercase()}" }
        val remDistKm = distMatch?.let {
            val numeric = it.groupValues[1].replace(',', '.').toDoubleOrNull()
            val unit = it.groupValues[2].lowercase()
            if (numeric == null || !numeric.isFinite() || numeric < 0.0) {
                null
            } else {
                when (unit) {
                    "km" -> numeric
                    "m" -> numeric / 1000.0
                    "mi" -> numeric * 1.60934
                    "yd" -> numeric * 0.0009144
                    "ft" -> numeric * 0.0003048
                    else -> null
                }
            }
        }

        val arrivalMatch = ARRIVAL_TIME_REGEX.find(etaLine)
        var arrivalMinutes: Int? = null
        var arrivalText: String? = null
        if (arrivalMatch != null) {
            val rawHour = arrivalMatch.groupValues[1].toIntOrNull()
            val rawMin = arrivalMatch.groupValues[2].toIntOrNull()
            val amPm = arrivalMatch.groupValues[3].lowercase()
            if (rawHour != null && rawMin != null && rawMin in 0..59) {
                val hour24 = when {
                    amPm == "pm" && rawHour in 1..12 -> if (rawHour == 12) 12 else rawHour + 12
                    amPm == "am" && rawHour in 1..12 -> if (rawHour == 12) 0 else rawHour
                    amPm.isEmpty() && rawHour in 0..23 -> rawHour
                    else -> null
                }
                if (hour24 != null) {
                    arrivalMinutes = hour24 * 60 + rawMin
                    arrivalText = XmaxTouringCopilot.formatMinutesOfDay(arrivalMinutes)
                }
            }
        }

        val durationMinutes = parseDurationMinutes(etaLine)

        return ParsedEtaDetails(
            remainingDistanceText = remDistText,
            remainingDistanceKm = remDistKm,
            arrivalTimeText = arrivalText,
            arrivalMinutesOfDay = arrivalMinutes,
            remainingDurationMinutes = durationMinutes,
        )
    }

    private fun parseDurationMinutes(etaLine: String): Int? {
        val hmMatch = DURATION_HOURS_MINS_REGEX.find(etaLine)
        if (hmMatch != null) {
            val hours = hmMatch.groupValues[1].toIntOrNull() ?: return null
            val mins = hmMatch.groupValues[2].toIntOrNull() ?: 0
            if (hours in 0..48 && mins in 0..59) {
                val total = hours * 60 + mins
                if (total > 0) return total
            }
        }
        val mMatch = DURATION_ONLY_MINS_REGEX.find(etaLine)
        if (mMatch != null) {
            val mins = mMatch.groupValues[1].toIntOrNull()
            if (mins != null && mins > 0) return mins
        }
        return null
    }

    private fun collectEtaCandidates(
        subText: String,
        infoText: String,
        text: String,
        bigText: String,
        remoteCleaned: List<String>,
    ): List<String> = buildList {
        if (subText.isNotBlank() && looksLikeEta(subText)) add(compactEta(subText))
        if (infoText.isNotBlank() && looksLikeEta(infoText)) add(compactEta(infoText))
        remoteCleaned.filter { looksLikeEta(it) && !hasManeuverKeyword(it) }.forEach { add(compactEta(it)) }
        if (bigText.isNotBlank() && looksLikeEta(bigText) && !hasManeuverKeyword(bigText)) add(compactEta(bigText))
        if (text.isNotBlank() && looksLikeEta(text) && !hasManeuverKeyword(text)) add(compactEta(text))
    }.distinct()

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
