package app.pillion.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import app.pillion.core.xmax.XmaxActionFeedback
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxDeckMode
import app.pillion.core.xmax.XmaxFeedbackKind
import app.pillion.core.xmax.XmaxManeuverIcon
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.XmaxNavGuidance
import app.pillion.core.xmax.XmaxNowPlaying
import app.pillion.core.xmax.XmaxPhoneBattery
import app.pillion.core.xmax.XmaxSpotifyAction
import app.pillion.core.xmax.XmaxTouringCopilot
import app.pillion.core.xmax.formatXmaxWeatherPillText
import java.io.ByteArrayOutputStream

/**
 * High-contrast CarPlay Coolwalk-inspired Canvas renderer for the Yamaha XMAX 300 TFT (`480x234`).
 *
 * Follows `.agents/skills/xmax-hmi-ux/SKILL.md`:
 * - Zero left-LCD gauge duplication (no speedometer or clock rendered; `svc=65` stays silent).
 * - Obsidian `#090C10` canvas and safe gutters (`x = 0..50 px` left for Yamaha ▲/▼ arrows,
 *   `y = 188..234 px` bottom for Yamaha's native `svc=3` bar), matching verified physical XMAX
 *   `DashMargins(50, 46)` and matching the phone app's Obsidian palette without JPEG ringing halos
 *   on the XMAX 300 transmissive TFT LCD.
 * - Top status strip (Horizon Crest + crisp status dot & plain status + Phone Battery %) +
 *   tall Dynamic Hero Card (Full-card confirmation takeover -> Spotify Now Playing when in Spotify
 *   Deck -> Active Google Maps Route -> Spotify Now Playing -> Focused App Summary).
 * - Right vertical deck (1:1 mapping with physical ▲/▼ buttons):
 *   - `LAUNCHER`: 3 cards (`56 px` each, `y = 6..186`).
 *   - `SPOTIFY_DECK`: 4 compact cards (`41 px` each, `y = 6..185`, `16 px` bold labels).
 * - Flat dark surfaces and JPEG quality 42 targeting ≤ 5–6 KB/frame (~13–15 FPS over RFCOMM).
 */
object XmaxDashRenderer {
    const val DEFAULT_WIDTH = 480
    const val DEFAULT_HEIGHT = 234
    const val SAFE_LEFT_MARGIN_PX = 50f
    const val SAFE_BOTTOM_MARGIN_PX = 46f
    // Static UI frames deduplicate to 1 frame / 1.5 s (SPEC-11), so q=80 over Obsidian #090C10
    // delivers razor-sharp typography, clean 1 px borders & zero JPEG ringing (~11–13 KB, ~90 ms ACK).
    const val DEFAULT_JPEG_QUALITY = 80

    private const val BASE_W = 480f
    private const val BASE_H = 234f

    private val COLOR_BG = Color.parseColor("#090C10")
    private val COLOR_CARD = Color.parseColor("#0F141D")
    private val COLOR_SURFACE_ELEVATED = Color.parseColor("#162032")
    private val COLOR_CARD_BORDER = Color.parseColor("#1E293B")
    private val COLOR_CARD_FOCUSED = Color.parseColor("#102A47")
    private val COLOR_CREST_BG = Color.parseColor("#122640")
    private val COLOR_CREST_RIM = Color.parseColor("#23395B")
    private val COLOR_NAV_CARD_BG = Color.parseColor("#0C1C17")
    private val COLOR_YAMAHA_BLUE = Color.parseColor("#2997FF")
    private val COLOR_CYAN = Color.parseColor("#38BDF8")
    private val COLOR_CREST_HIGHLIGHT = Color.parseColor("#E0F2FE")
    private val COLOR_GREEN = Color.parseColor("#22C55E")
    private val COLOR_GREEN_TEXT = Color.parseColor("#4ADE80")
    private val COLOR_SPOTIFY = Color.parseColor("#1DB954")
    private val COLOR_AMBER = Color.parseColor("#F59E0B")
    private val COLOR_AMBER_TEXT = Color.parseColor("#FCD34D")
    private val COLOR_TEXT_PRIMARY = Color.parseColor("#F1F5F9")
    private val COLOR_TEXT_SECONDARY = Color.parseColor("#CBD5E1")
    private val COLOR_TEXT_MUTED = Color.parseColor("#94A3B8")
    private val COLOR_TEXT_DIM = Color.parseColor("#64748B")
    private val COLOR_SUBTITLE_FOCUSED = Color.parseColor("#BAE6FD")

    private val BOLD_SANS = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val REGULAR_SANS = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)

    /** Generates a compact 64x64 synthetic album cover JPEG for the WYSIWYG simulator preview. */
    fun createSampleAlbumArtJpeg(): ByteArray {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        return try {
            val c = Canvas(bmp)
            c.drawColor(Color.parseColor("#180B2E"))
            val topGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E11D48") }
            c.drawCircle(32f, 26f, 18f, topGlow)
            val sun = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") }
            c.drawCircle(32f, 28f, 12f, sun)
            val horizon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B1026") }
            c.drawRect(0f, 38f, size.toFloat(), size.toFloat(), horizon)
            val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#38BDF8")
                strokeWidth = 1.5f
            }
            c.drawLine(0f, 38f, 64f, 38f, grid)
            c.drawLine(0f, 46f, 64f, 46f, grid)
            c.drawLine(0f, 55f, 64f, 55f, grid)
            c.drawLine(32f, 38f, 32f, 64f, grid)
            c.drawLine(22f, 38f, 8f, 64f, grid)
            c.drawLine(42f, 38f, 56f, 64f, grid)
            val out = ByteArrayOutputStream(2048)
            bmp.compress(Bitmap.CompressFormat.JPEG, 78, out)
            out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    private val artCacheLock = Any()
    private var cachedArtBytes: ByteArray? = null
    private var cachedArtBitmap: Bitmap? = null

    private fun decodeCachedAlbumArt(bytes: ByteArray?): Bitmap? {
        if (bytes == null || bytes.isEmpty()) return null
        synchronized(artCacheLock) {
            val prevBytes = cachedArtBytes
            val prevBmp = cachedArtBitmap
            if (prevBmp != null && !prevBmp.isRecycled && prevBytes != null &&
                (bytes === prevBytes || (bytes.size == prevBytes.size && bytes.contentEquals(prevBytes)))
            ) {
                return prevBmp
            }
            val decoded = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            cachedArtBytes = bytes
            cachedArtBitmap = decoded
            return decoded
        }
    }

    fun renderJpeg(
        state: XmaxDashState,
        width: Int = DEFAULT_WIDTH,
        height: Int = DEFAULT_HEIGHT,
        jpegQuality: Int = DEFAULT_JPEG_QUALITY,
        strings: Strings = AppStrings.current(),
    ): ByteArray {
        val safeW = width.coerceAtLeast(160)
        val safeH = height.coerceAtLeast(100)
        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            draw(canvas, state, safeW, safeH, strings)
            val out = ByteArrayOutputStream(5120)
            bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(28, 85), out)
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    fun draw(
        canvas: Canvas,
        state: XmaxDashState,
        width: Int,
        height: Int,
        strings: Strings = AppStrings.current(),
    ) {
        canvas.drawColor(COLOR_BG)
        canvas.save()
        canvas.scale(width / BASE_W, height / BASE_H)
        try {
            drawLeftStatusStrip(canvas, state, strings)
            drawHeroCard(canvas, state, strings)
            when (state.deckMode) {
                XmaxDeckMode.LAUNCHER -> drawLauncherDeck(canvas, state, strings)
                XmaxDeckMode.LIVE_MAP -> drawLiveMapStartingDeck(canvas, state, strings)
                XmaxDeckMode.SPOTIFY_DECK -> drawSpotifyDeck(canvas, state, strings)
            }
        } finally {
            canvas.restore()
        }
    }

    private fun drawLeftStatusStrip(canvas: Canvas, state: XmaxDashState, strings: Strings) {
        val rect = RectF(SAFE_LEFT_MARGIN_PX + 2f, 6f, 236f, 30f) // x = 52..236 (w = 184), h = 24
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRoundRect(rect, 7f, 7f, fillPaint)
        canvas.drawRoundRect(rect, 7f, 7f, borderPaint)

        // Far-left: compact 16x16 "Horizon Crest" XMAX Ride brand emblem (mirrors phone BrandMark.kt)
        val logoSize = 16f
        val logoTop = rect.centerY() - logoSize / 2f
        val logoRect = RectF(rect.left + 5f, logoTop, rect.left + 5f + logoSize, logoTop + logoSize)
        drawHorizonCrestLogo(canvas, logoRect)

        // Center-left: crisp solid status dot + plain-language status label (no diagonal aliasing on 480x234 TFT)
        val statusColor = when {
            state.linkConnected -> COLOR_GREEN
            state.isPreview -> COLOR_CYAN
            else -> COLOR_AMBER
        }
        val statusLabel = when {
            state.linkConnected -> strings.tftBtLive
            state.isPreview -> strings.tftSim
            else -> strings.tftBtWait
        }
        val dotX = logoRect.right + 7f
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = statusColor }
        canvas.drawCircle(dotX, rect.centerY(), 3.5f, dotPaint)

        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = statusColor
            textSize = 10.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val baseline = rect.centerY() - (statusPaint.ascent() + statusPaint.descent()) / 2f
        canvas.drawText(statusLabel, dotX + 7f, baseline, statusPaint)

        // Right: Phone Battery % + flat vector gauge
        drawBatteryIndicator(canvas, state.battery, rect.right - 8f, rect.centerY())
    }

    /**
     * Pure-vector mini "Horizon Crest" emblem mirroring phone `BrandMark.kt`:
     * Obsidian/deep-blue badge (`#122640`) + `#23395B` rim + twin `#38BDF8` XMAX side blades +
     * `#2997FF` touring navigation chevron + `#E0F2FE` center highlight.
     */
    private fun drawHorizonCrestLogo(canvas: Canvas, rect: RectF) {
        val w = rect.width()
        val h = rect.height()
        val l = rect.left
        val t = rect.top
        val radius = w * 0.24f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CREST_BG }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CREST_RIM
            style = Paint.Style.STROKE
            strokeWidth = (w * 0.055f).coerceAtLeast(0.8f)
        }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, rimPaint)

        val wingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CYAN
            alpha = 190
            style = Paint.Style.STROKE
            strokeWidth = (w * 0.075f).coerceAtLeast(1f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val leftWing = Path().apply {
            moveTo(l + w * 0.19f, t + h * 0.32f)
            lineTo(l + w * 0.29f, t + h * 0.50f)
            lineTo(l + w * 0.19f, t + h * 0.68f)
        }
        val rightWing = Path().apply {
            moveTo(l + w * 0.81f, t + h * 0.32f)
            lineTo(l + w * 0.71f, t + h * 0.50f)
            lineTo(l + w * 0.81f, t + h * 0.68f)
        }
        canvas.drawPath(leftWing, wingPaint)
        canvas.drawPath(rightWing, wingPaint)

        val chevron = Path().apply {
            moveTo(l + w * 0.50f, t + h * 0.20f)
            lineTo(l + w * 0.71f, t + h * 0.75f)
            lineTo(l + w * 0.50f, t + h * 0.62f)
            lineTo(l + w * 0.29f, t + h * 0.75f)
            close()
        }
        val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_YAMAHA_BLUE }
        canvas.drawPath(chevron, chevronPaint)

        val centerLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CREST_HIGHLIGHT
            strokeWidth = (w * 0.055f).coerceAtLeast(0.9f)
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(l + w * 0.50f, t + h * 0.31f, l + w * 0.50f, t + h * 0.55f, centerLine)
    }

    private fun drawBatteryIndicator(
        canvas: Canvas,
        battery: XmaxPhoneBattery?,
        rightEdge: Float,
        centerY: Float,
    ) {
        val bodyW = 20f
        val bodyH = 11f
        val capW = 2.5f
        val capH = 5f
        val bodyRight = rightEdge - capW - 1f
        val bodyLeft = bodyRight - bodyW
        val bodyTop = centerY - bodyH / 2f
        val bodyBottom = centerY + bodyH / 2f

        val levelColor = when {
            battery == null -> COLOR_TEXT_DIM
            battery.isCharging -> COLOR_GREEN_TEXT
            battery.percent <= 20 -> COLOR_AMBER
            else -> COLOR_TEXT_PRIMARY
        }

        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        canvas.drawRoundRect(RectF(bodyLeft, bodyTop, bodyRight, bodyBottom), 2.5f, 2.5f, outlinePaint)

        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_TEXT_MUTED }
        canvas.drawRect(bodyRight + 0.8f, centerY - capH / 2f, rightEdge, centerY + capH / 2f, capPaint)

        if (battery != null) {
            val fillFraction = battery.percent.coerceIn(0, 100) / 100f
            val innerMaxW = bodyW - 4f
            val fillW = (innerMaxW * fillFraction).coerceAtLeast(if (battery.percent > 0) 2f else 0f)
            if (fillW > 0f) {
                val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = when {
                        battery.isCharging -> COLOR_GREEN
                        battery.percent <= 20 -> COLOR_AMBER
                        else -> COLOR_GREEN_TEXT
                    }
                }
                canvas.drawRect(bodyLeft + 2f, bodyTop + 2f, bodyLeft + 2f + fillW, bodyBottom - 2f, barPaint)
            }
        }

        val label = when {
            battery == null -> "--%"
            battery.isCharging -> "+${battery.percent}%"
            else -> "${battery.percent}%"
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = levelColor
            textSize = 11.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.RIGHT
        }
        val baseline = centerY - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(label, bodyLeft - 5f, baseline, textPaint)
    }

    private fun drawHeroCard(canvas: Canvas, state: XmaxDashState, strings: Strings) {
        // x = 52..236 (50 px left gutter clear of ▲/▼), y = 36..186 (46 px bottom gutter clear of native bar).
        val rect = RectF(SAFE_LEFT_MARGIN_PX + 2f, 36f, 236f, BASE_H - SAFE_BOTTOM_MARGIN_PX - 2f) // 184 x 150 px
        val feedback = state.activeFeedback
        val nowPlaying = state.nowPlaying
        val nav = state.navGuidance

        when {
            feedback != null -> drawFeedbackTakeoverHero(canvas, rect, feedback)
            state.deckMode == XmaxDeckMode.LIVE_MAP -> drawLiveMapStartingHero(canvas, rect, state, strings)
            state.deckMode == XmaxDeckMode.SPOTIFY_DECK && nowPlaying != null ->
                drawNowPlayingHero(canvas, rect, nowPlaying, state, strings)
            state.deckMode == XmaxDeckMode.SPOTIFY_DECK ->
                drawSpotifyDeckIdleHero(canvas, rect, state, strings)
            nav != null -> drawNavTbtHero(canvas, rect, nav, state.etaAfterSunset, strings)
            nowPlaying != null && nowPlaying.isPlaying -> drawNowPlayingHero(canvas, rect, nowPlaying, state, strings)
            else -> drawFocusedAppHero(canvas, rect, state, strings)
        }
    }

    private fun drawLiveMapStartingHero(
        canvas: Canvas,
        rect: RectF,
        state: XmaxDashState,
        strings: Strings,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0D2642") }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_YAMAHA_BLUE
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        val cx = rect.centerX()
        val appId = state.activeLiveMapApp ?: XmaxAppId.GOOGLE_MAPS
        val iconSize = 40f
        val iconRect = RectF(cx - iconSize / 2f, rect.top + 14f, cx + iconSize / 2f, rect.top + 14f + iconSize)
        drawAppIcon(canvas, appId, iconRect, focused = true)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 18f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(ellipsize(strings.tftLiveMapOpeningTitle, titlePaint, rect.width() - 18f), cx, rect.top + 80f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_SUBTITLE_FOCUSED
            textSize = 12.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(ellipsize(strings.tftLiveMapOpeningSubtitle, subPaint, rect.width() - 20f), cx, rect.top + 102f, subPaint)

        val dividerPaint = Paint().apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1f
        }
        canvas.drawLine(rect.left + 16f, rect.bottom - 29f, rect.right - 16f, rect.bottom - 29f, dividerPaint)

        val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CYAN
            textSize = 11.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(
            ellipsize("${strings.tftBackBadge} · ${strings.spotifyBackToMenu}", hintPaint, rect.width() - 20f),
            cx,
            rect.bottom - 11f,
            hintPaint,
        )
    }

    private fun drawFeedbackTakeoverHero(
        canvas: Canvas,
        rect: RectF,
        feedback: XmaxActionFeedback,
    ) {
        val (fillColor, borderColor, badgeColor, subColor) = when (feedback.kind) {
            XmaxFeedbackKind.CONFIRMED -> QuadColor(
                fill = Color.parseColor("#113D23"),
                border = COLOR_GREEN,
                badge = COLOR_GREEN,
                sub = Color.parseColor("#BBF7D0"),
            )
            XmaxFeedbackKind.WARNING -> QuadColor(
                fill = Color.parseColor("#472608"),
                border = COLOR_AMBER,
                badge = COLOR_AMBER,
                sub = Color.parseColor("#FDE68A"),
            )
            XmaxFeedbackKind.DIAGNOSTIC -> QuadColor(
                fill = Color.parseColor("#0D314A"),
                border = COLOR_CYAN,
                badge = COLOR_CYAN,
                sub = Color.parseColor("#BAE6FD"),
            )
        }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        val cx = rect.centerX()
        val badgeCy = rect.top + 38f
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = badgeColor }
        canvas.drawCircle(cx, badgeCy, 18f, circlePaint)

        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BG
            style = Paint.Style.STROKE
            strokeWidth = 3.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        when (feedback.kind) {
            XmaxFeedbackKind.CONFIRMED -> {
                val check = Path().apply {
                    moveTo(cx - 7.5f, badgeCy + 1f)
                    lineTo(cx - 1.5f, badgeCy + 7f)
                    lineTo(cx + 8.5f, badgeCy - 6f)
                }
                canvas.drawPath(check, glyphPaint)
            }
            XmaxFeedbackKind.WARNING -> {
                canvas.drawLine(cx, badgeCy - 7.5f, cx, badgeCy + 1.5f, glyphPaint)
                val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_BG }
                canvas.drawCircle(cx, badgeCy + 7.5f, 2.2f, dotPaint)
            }
            XmaxFeedbackKind.DIAGNOSTIC -> {
                canvas.drawLine(cx - 7f, badgeCy - 5f, cx + 7f, badgeCy - 5f, glyphPaint)
                canvas.drawLine(cx - 7f, badgeCy, cx + 7f, badgeCy, glyphPaint)
                canvas.drawLine(cx - 7f, badgeCy + 5f, cx + 7f, badgeCy + 5f, glyphPaint)
            }
        }

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 20f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        val titleText = ellipsize(feedback.title, titlePaint, rect.width() - 18f)
        canvas.drawText(titleText, cx, rect.top + 86f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = subColor
            textSize = 13f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        val subLines = wrapTwoLines(feedback.subtitle, subPaint, rect.width() - 20f)
        subLines.forEachIndexed { idx, line ->
            canvas.drawText(line, cx, rect.top + 111f + idx * 17f, subPaint)
        }
    }

    private fun drawNavTbtHero(
        canvas: Canvas,
        rect: RectF,
        nav: XmaxNavGuidance,
        etaAfterSunset: Boolean,
        strings: Strings,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_NAV_CARD_BG }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_GREEN
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        val padLeft = rect.left + 12f
        val iconBox = RectF(padLeft, rect.top + 11f, padLeft + 38f, rect.top + 49f)
        drawManeuverArrow(canvas, nav.maneuver, iconBox)

        val textX = iconBox.right + 10f
        val rightMaxW = rect.right - textX - 10f

        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_GREEN_TEXT
            textSize = 10f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(strings.tftMapsTbt, textX, rect.top + 21f, eyebrowPaint)

        val distLabel = nav.distance.ifBlank { strings.tftNavBadge }
        val distPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 22f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(ellipsize(distLabel, distPaint, rightMaxW), textX, rect.top + 46f, distPaint)

        // Primary street / maneuver instruction (2 bold lines)
        val bodyMaxW = rect.width() - 24f
        val primaryLine = nav.roadName.ifBlank { nav.instruction }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 15f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val lines = wrapTwoLines(primaryLine, bodyPaint, bodyMaxW)
        lines.forEachIndexed { idx, line ->
            canvas.drawText(line, padLeft, rect.top + 76f + idx * 19f, bodyPaint)
        }

        // Secondary instruction cue if roadName differed from instruction and space allows
        if (lines.size == 1 && nav.roadName.isNotBlank() && nav.instruction.isNotBlank() &&
            !nav.instruction.equals(nav.roadName, ignoreCase = true)
        ) {
            val subInstrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEXT_SECONDARY
                textSize = 12f
                typeface = REGULAR_SANS
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText(ellipsize(nav.instruction, subInstrPaint, bodyMaxW), padLeft, rect.top + 97f, subInstrPaint)
        }

        // Clean trip progress footer (remaining km · arrival time), shifting to amber + crisp
        // setting-sun horizon glyph when ETA exceeds today's sunset.
        val dividerPaint = Paint().apply {
            color = if (etaAfterSunset) Color.parseColor("#473110") else Color.parseColor("#1B3A2F")
            strokeWidth = 1f
        }
        canvas.drawLine(padLeft, rect.bottom - 28f, rect.right - 12f, rect.bottom - 28f, dividerPaint)

        val footerText = XmaxTouringCopilot.formatHeroTripSummary(nav, strings.tftNavigatingPocket)
        val etaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (etaAfterSunset) COLOR_AMBER_TEXT else COLOR_GREEN_TEXT
            textSize = 11.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val footerTextY = rect.bottom - 10f
        if (etaAfterSunset) {
            drawSunsetIcon(canvas, left = padLeft, centerY = rect.bottom - 14f, color = COLOR_AMBER_TEXT)
            val iconReserve = 16f
            canvas.drawText(
                ellipsize(footerText, etaPaint, (bodyMaxW - iconReserve).coerceAtLeast(40f)),
                padLeft + iconReserve,
                footerTextY,
                etaPaint,
            )
        } else {
            canvas.drawText(ellipsize(footerText, etaPaint, bodyMaxW), padLeft, footerTextY, etaPaint)
        }
    }

    /** Crisp 12x9 vector setting-sun horizon glyph (zero emoji font dependency on 480x234 TFT). */
    private fun drawSunsetIcon(canvas: Canvas, left: Float, centerY: Float, color: Int) {
        val horizonY = centerY + 3.2f
        val cx = left + 6f
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            strokeCap = Paint.Cap.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        // Horizon line
        canvas.drawLine(left, horizonY, left + 12f, horizonY, strokePaint)
        // Half-sun dome above horizon
        val sunOval = RectF(cx - 3.6f, horizonY - 3.6f, cx + 3.6f, horizonY + 3.6f)
        canvas.drawArc(sunOval, 180f, 180f, true, fillPaint)
        // 3 short top/side rays
        canvas.drawLine(cx, horizonY - 5.2f, cx, horizonY - 6.6f, strokePaint)
        canvas.drawLine(cx - 4.1f, horizonY - 3.7f, cx - 5.2f, horizonY - 4.8f, strokePaint)
        canvas.drawLine(cx + 4.1f, horizonY - 3.7f, cx + 5.2f, horizonY - 4.8f, strokePaint)
    }

    private fun drawManeuverArrow(canvas: Canvas, icon: XmaxManeuverIcon, rect: RectF) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#143929") }
        canvas.drawRoundRect(rect, 9f, 9f, bgPaint)

        val cx = rect.centerX()
        val cy = rect.centerY()
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            style = Paint.Style.STROKE
            strokeWidth = 3.2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when (icon) {
            XmaxManeuverIcon.TURN_RIGHT -> {
                val p = Path().apply {
                    moveTo(cx - 5f, cy + 10f)
                    lineTo(cx - 5f, cy - 2f)
                    lineTo(cx + 9f, cy - 2f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx + 9f, cy - 2f, dirX = 1f, dirY = 0f, stroke)
            }
            XmaxManeuverIcon.TURN_LEFT -> {
                val p = Path().apply {
                    moveTo(cx + 5f, cy + 10f)
                    lineTo(cx + 5f, cy - 2f)
                    lineTo(cx - 9f, cy - 2f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx - 9f, cy - 2f, dirX = -1f, dirY = 0f, stroke)
            }
            XmaxManeuverIcon.SLIGHT_RIGHT,
            XmaxManeuverIcon.EXIT -> {
                val p = Path().apply {
                    moveTo(cx - 5f, cy + 10f)
                    lineTo(cx - 5f, cy + 1f)
                    lineTo(cx + 7f, cy - 9f)
                }
                canvas.drawPath(p, stroke)
                val head = Path().apply {
                    moveTo(cx + 1f, cy - 9f)
                    lineTo(cx + 7f, cy - 9f)
                    lineTo(cx + 7f, cy - 3f)
                }
                canvas.drawPath(head, stroke)
            }
            XmaxManeuverIcon.SLIGHT_LEFT -> {
                val p = Path().apply {
                    moveTo(cx + 5f, cy + 10f)
                    lineTo(cx + 5f, cy + 1f)
                    lineTo(cx - 7f, cy - 9f)
                }
                canvas.drawPath(p, stroke)
                val head = Path().apply {
                    moveTo(cx - 1f, cy - 9f)
                    lineTo(cx - 7f, cy - 9f)
                    lineTo(cx - 7f, cy - 3f)
                }
                canvas.drawPath(head, stroke)
            }
            XmaxManeuverIcon.SHARP_RIGHT -> {
                val p = Path().apply {
                    moveTo(cx - 6f, cy + 10f)
                    lineTo(cx - 6f, cy - 6f)
                    lineTo(cx + 7f, cy + 6f)
                }
                canvas.drawPath(p, stroke)
                val head = Path().apply {
                    moveTo(cx + 1f, cy + 6f)
                    lineTo(cx + 7f, cy + 6f)
                    lineTo(cx + 7f, cy)
                }
                canvas.drawPath(head, stroke)
            }
            XmaxManeuverIcon.SHARP_LEFT -> {
                val p = Path().apply {
                    moveTo(cx + 6f, cy + 10f)
                    lineTo(cx + 6f, cy - 6f)
                    lineTo(cx - 7f, cy + 6f)
                }
                canvas.drawPath(p, stroke)
                val head = Path().apply {
                    moveTo(cx - 1f, cy + 6f)
                    lineTo(cx - 7f, cy + 6f)
                    lineTo(cx - 7f, cy)
                }
                canvas.drawPath(head, stroke)
            }
            XmaxManeuverIcon.UTURN -> {
                val p = Path().apply {
                    moveTo(cx + 6f, cy + 10f)
                    lineTo(cx + 6f, cy - 3f)
                    arcTo(RectF(cx - 6f, cy - 10f, cx + 6f, cy + 2f), 0f, -180f, false)
                    lineTo(cx - 6f, cy + 7f)
                }
                canvas.drawPath(p, stroke)
                drawArrowHead(canvas, cx - 6f, cy + 7f, dirX = 0f, dirY = 1f, stroke)
            }
            XmaxManeuverIcon.ROUNDABOUT -> {
                canvas.drawCircle(cx, cy, 6.5f, stroke)
                canvas.drawLine(cx, cy + 12f, cx, cy + 6.5f, stroke)
                canvas.drawLine(cx + 5f, cy - 5f, cx + 10f, cy - 10f, stroke)
                val head = Path().apply {
                    moveTo(cx + 5f, cy - 10f)
                    lineTo(cx + 10f, cy - 10f)
                    lineTo(cx + 10f, cy - 5f)
                }
                canvas.drawPath(head, stroke)
            }
            XmaxManeuverIcon.ARRIVE -> {
                val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_GREEN_TEXT }
                canvas.drawCircle(cx, cy - 3f, 7.5f, pinPaint)
                val tip = Path().apply {
                    moveTo(cx - 6f, cy + 1f)
                    lineTo(cx, cy + 11f)
                    lineTo(cx + 6f, cy + 1f)
                    close()
                }
                canvas.drawPath(tip, pinPaint)
                val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#143929") }
                canvas.drawCircle(cx, cy - 3f, 2.8f, hole)
            }
            XmaxManeuverIcon.STRAIGHT,
            XmaxManeuverIcon.GENERIC -> {
                canvas.drawLine(cx, cy + 10f, cx, cy - 9f, stroke)
                drawArrowHead(canvas, cx, cy - 9f, dirX = 0f, dirY = -1f, stroke)
            }
        }
    }

    private fun drawArrowHead(
        canvas: Canvas,
        tipX: Float,
        tipY: Float,
        dirX: Float,
        dirY: Float,
        paint: Paint,
    ) {
        val len = 5.5f
        val p = Path().apply {
            moveTo(tipX - dirX * len - dirY * len, tipY - dirY * len + dirX * len)
            lineTo(tipX, tipY)
            lineTo(tipX - dirX * len + dirY * len, tipY - dirY * len - dirX * len)
        }
        canvas.drawPath(p, paint)
    }

    private fun drawNowPlayingHero(
        canvas: Canvas,
        rect: RectF,
        nowPlaying: XmaxNowPlaying,
        state: XmaxDashState,
        strings: Strings,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (nowPlaying.isPlaying) COLOR_SPOTIFY else COLOR_YAMAHA_BLUE
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        val padLeft = rect.left + 11f
        val padRight = rect.right - 11f
        val maxTextW = padRight - padLeft

        // Top row: CarPlay-style 52x52 rounded album cover on the left + status pill & brand tag on the right.
        val artSize = 52f
        val artRect = RectF(padLeft, rect.top + 9f, padLeft + artSize, rect.top + 9f + artSize)
        val artBitmap = decodeCachedAlbumArt(nowPlaying.albumArtBytes)
        if (artBitmap != null) {
            val clipPath = Path().apply { addRoundRect(artRect, 8f, 8f, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clipPath)
            val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(artBitmap, Rect(0, 0, artBitmap.width, artBitmap.height), artRect, bmpPaint)
            canvas.restore()
            val artBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2A3648")
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
            }
            canvas.drawRoundRect(artRect, 8f, 8f, artBorder)
        } else {
            val fallbackBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#131B26") }
            val fallbackBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_CARD_BORDER
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
            }
            canvas.drawRoundRect(artRect, 8f, 8f, fallbackBg)
            canvas.drawRoundRect(artRect, 8f, 8f, fallbackBorder)
            val inset = RectF(artRect.left + 8f, artRect.top + 8f, artRect.right - 8f, artRect.bottom - 8f)
            drawAppIcon(canvas, XmaxAppId.SPOTIFY, inset, focused = true)
        }

        val metaLeft = artRect.right + 9f
        val metaW = padRight - metaLeft
        val pillRect = RectF(metaLeft, artRect.top + 2f, padRight, artRect.top + 23f)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (nowPlaying.isPlaying) Color.parseColor("#113D23") else COLOR_CARD_FOCUSED
        }
        canvas.drawRoundRect(pillRect, 6f, 6f, pillBg)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (nowPlaying.isPlaying) COLOR_SPOTIFY else COLOR_YAMAHA_BLUE
        }
        canvas.drawCircle(pillRect.left + 9f, pillRect.centerY(), 3.4f, dotPaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (nowPlaying.isPlaying) COLOR_GREEN_TEXT else COLOR_SUBTITLE_FOCUSED
            textSize = 9.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val pillText = if (nowPlaying.isPlaying) strings.tftNowPlaying else strings.tftSpotifyPaused
        val pillBaseline = pillRect.centerY() - (headerPaint.ascent() + headerPaint.descent()) / 2f
        canvas.drawText(ellipsize(pillText, headerPaint, metaW - 18f), pillRect.left + 16f, pillBaseline, headerPaint)

        // Compact equalizer glyph + Spotify brand label aligned below status pill
        val brandY = artRect.top + 42f
        val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (nowPlaying.isPlaying) COLOR_SPOTIFY else COLOR_TEXT_DIM
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.4f
        }
        val barHeights = if (nowPlaying.isPlaying) floatArrayOf(7f, 12f, 9f) else floatArrayOf(5f, 5f, 5f)
        barHeights.forEachIndexed { idx, h ->
            val bx = metaLeft + 4f + idx * 5f
            canvas.drawLine(bx, brandY, bx, brandY - h, eqPaint)
        }
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 11.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText("Spotify", metaLeft + 21f, brandY, brandPaint)

        // Full-width track title + artist for instant <0.5s legibility at arm's length
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 17f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(ellipsize(nowPlaying.title, titlePaint, maxTextW), padLeft, rect.top + 83f, titlePaint)

        if (nowPlaying.artist.isNotBlank()) {
            val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEXT_SECONDARY
                textSize = 12.5f
                typeface = REGULAR_SANS
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText(ellipsize(nowPlaying.artist, artistPaint, maxTextW), padLeft, rect.top + 103f, artistPaint)
        }

        val dividerPaint = Paint().apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1f
        }
        canvas.drawLine(padLeft, rect.bottom - 27f, padRight, rect.bottom - 27f, dividerPaint)

        val inSpotifyDeck = state.deckMode == XmaxDeckMode.SPOTIFY_DECK
        val spotifyFocused = state.selectedItem?.id == XmaxAppId.SPOTIFY
        val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (inSpotifyDeck || spotifyFocused) COLOR_GREEN_TEXT else COLOR_TEXT_MUTED
            textSize = 11.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val hintText = when {
            inSpotifyDeck -> strings.spotifyDeckHint
            spotifyFocused -> strings.tftSpotifyControlsHint
            else -> strings.tftSpotifyPlayingHint
        }
        canvas.drawText(ellipsize(hintText, hintPaint, maxTextW), padLeft, rect.bottom - 10f, hintPaint)
    }

    private fun drawSpotifyDeckIdleHero(
        canvas: Canvas,
        rect: RectF,
        state: XmaxDashState,
        strings: Strings,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_SPOTIFY
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        val cx = rect.centerX()
        val iconSize = 40f
        val iconRect = RectF(cx - iconSize / 2f, rect.top + 14f, cx + iconSize / 2f, rect.top + 14f + iconSize)
        drawAppIcon(canvas, XmaxAppId.SPOTIFY, iconRect, focused = true)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 19f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("Spotify", cx, rect.top + 79f, titlePaint)

        val statusText = if (state.mediaAccessGranted) strings.tftReady else strings.tftMediaAccess
        val statusColor = if (state.mediaAccessGranted) COLOR_GREEN_TEXT else COLOR_AMBER_TEXT
        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = statusColor
            textSize = 12f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(statusText, cx, rect.top + 100f, statusPaint)

        val dividerPaint = Paint().apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1f
        }
        canvas.drawLine(rect.left + 16f, rect.bottom - 29f, rect.right - 16f, rect.bottom - 29f, dividerPaint)

        val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_SUBTITLE_FOCUSED
            textSize = 11.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        val hintText = if (!state.mediaAccessGranted) strings.tftEnableInApp else strings.spotifyDeckHint
        canvas.drawText(ellipsize(hintText, hintPaint, rect.width() - 20f), cx, rect.bottom - 11f, hintPaint)
    }

    private fun drawFocusedAppHero(
        canvas: Canvas,
        rect: RectF,
        state: XmaxDashState,
        strings: Strings,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        val item = state.selectedItem ?: return
        val cx = rect.centerX()
        // Only render a weather pill when an actionable rain alert exists (zero redundancy with
        // Yamaha XMAX 300's native ambient temperature/status bar in dry weather).
        val rainPillText = state.weather?.let { formatXmaxWeatherPillText(it, strings) }
        val hasRainPill = rainPillText != null

        val iconSize = if (hasRainPill) 34f else 40f
        val iconTop = if (hasRainPill) rect.top + 9f else rect.top + 14f
        val iconRect = RectF(cx - iconSize / 2f, iconTop, cx + iconSize / 2f, iconTop + iconSize)
        drawAppIcon(canvas, item.id, iconRect, focused = true)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = if (hasRainPill) 17.5f else 19f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        val titleY = if (hasRainPill) rect.top + 63f else rect.top + 79f
        canvas.drawText(ellipsize(item.label, titlePaint, rect.width() - 18f), cx, titleY, titlePaint)

        val pausedTrack = state.nowPlaying?.takeIf { !it.isPlaying }
        val isMapApp = item.id == XmaxAppId.GOOGLE_MAPS || item.id == XmaxAppId.WAZE
        val isWarmLiveMap = state.activeLiveMapApp == item.id
        val (statusText, statusColor, hintText, hintColor) = when {
            !item.installed -> QuadStatus(
                status = strings.tftNoApp,
                statusColor = COLOR_AMBER_TEXT,
                hint = strings.tftInstallOnPhone,
                hintColor = COLOR_TEXT_MUTED,
            )
            item.id == XmaxAppId.SPOTIFY && pausedTrack != null -> QuadStatus(
                status = strings.tftPaused,
                statusColor = COLOR_SUBTITLE_FOCUSED,
                hint = "${strings.tftSpotifyControlsHint} · ${pausedTrack.title}",
                hintColor = COLOR_TEXT_SECONDARY,
            )
            item.id == XmaxAppId.SPOTIFY && !state.mediaAccessGranted -> QuadStatus(
                status = strings.tftMediaAccess,
                statusColor = COLOR_AMBER_TEXT,
                hint = strings.tftEnableInApp,
                hintColor = COLOR_TEXT_MUTED,
            )
            item.id == XmaxAppId.SPOTIFY -> QuadStatus(
                status = strings.tftReady,
                statusColor = COLOR_GREEN_TEXT,
                hint = strings.tftSpotifyControlsHint,
                hintColor = COLOR_SUBTITLE_FOCUSED,
            )
            isMapApp && isWarmLiveMap -> QuadStatus(
                status = strings.tftLiveBadge,
                statusColor = COLOR_GREEN_TEXT,
                hint = strings.tftLiveMapReturnHint,
                hintColor = COLOR_GREEN_TEXT,
            )
            isMapApp && state.liveMapReady -> QuadStatus(
                status = strings.tftReady,
                statusColor = COLOR_GREEN_TEXT,
                hint = strings.tftLiveMapReadyHint,
                hintColor = COLOR_SUBTITLE_FOCUSED,
            )
            isMapApp -> QuadStatus(
                status = strings.tftLiveMapOffTitle,
                statusColor = COLOR_AMBER_TEXT,
                hint = strings.tftLiveMapOffSubtitle,
                hintColor = COLOR_TEXT_MUTED,
            )
            else -> QuadStatus(
                status = strings.tftReady,
                statusColor = COLOR_GREEN_TEXT,
                hint = strings.tftLauncherControlsHint,
                hintColor = COLOR_SUBTITLE_FOCUSED,
            )
        }

        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = statusColor
            textSize = if (hasRainPill) 11.5f else 12f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        val statusY = if (hasRainPill) rect.top + 81f else rect.top + 100f
        canvas.drawText(statusText, cx, statusY, statusPaint)

        if (rainPillText != null) {
            val pillRect = RectF(rect.left + 12f, rect.top + 90f, rect.right - 12f, rect.top + 111f)
            val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3B2007") }
            val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_AMBER
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
            canvas.drawRoundRect(pillRect, 6f, 6f, pillBg)
            canvas.drawRoundRect(pillRect, 6f, 6f, pillBorder)

            val weatherPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_AMBER_TEXT
                textSize = 11f
                typeface = BOLD_SANS
                textAlign = Paint.Align.LEFT
            }
            val dropW = 7f
            val dropGap = 5f
            val label = ellipsize(rainPillText, weatherPaint, pillRect.width() - dropW - dropGap - 14f)
            val textW = weatherPaint.measureText(label)
            val contentLeft = cx - (dropW + dropGap + textW) / 2f

            // Crisp vector raindrop icon in amber (replaces raw ASCII "!" on the TFT canvas).
            val dropCx = contentLeft + dropW / 2f
            val dropCy = pillRect.centerY()
            val dropPath = Path().apply {
                moveTo(dropCx, dropCy - 5.2f)
                cubicTo(dropCx + 0.8f, dropCy - 3.0f, dropCx + 3.5f, dropCy - 0.5f, dropCx + 3.5f, dropCy + 1.7f)
                cubicTo(dropCx + 3.5f, dropCy + 3.8f, dropCx + 1.9f, dropCy + 5.2f, dropCx, dropCy + 5.2f)
                cubicTo(dropCx - 1.9f, dropCy + 5.2f, dropCx - 3.5f, dropCy + 3.8f, dropCx - 3.5f, dropCy + 1.7f)
                cubicTo(dropCx - 3.5f, dropCy - 0.5f, dropCx - 0.8f, dropCy - 3.0f, dropCx, dropCy - 5.2f)
                close()
            }
            val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_AMBER_TEXT }
            canvas.drawPath(dropPath, dropPaint)

            val weatherBaseline = pillRect.centerY() - (weatherPaint.ascent() + weatherPaint.descent()) / 2f
            canvas.drawText(label, contentLeft + dropW + dropGap, weatherBaseline, weatherPaint)
        }

        val dividerPaint = Paint().apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1f
        }
        canvas.drawLine(rect.left + 12f, rect.bottom - 32f, rect.right - 12f, rect.bottom - 32f, dividerPaint)

        // Crystal-clear persistent 2-button legend for any first-time rider:
        // Left: ▼ Próximo / ▼ Next  |  Right: ▲ Abrir / ▲ Open (blue accent pill)
        if (!item.installed || (item.id == XmaxAppId.SPOTIFY && !state.mediaAccessGranted) || (isMapApp && !state.liveMapReady)) {
            val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = hintColor
                textSize = 11.5f
                typeface = BOLD_SANS
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(ellipsize(hintText, hintPaint, rect.width() - 20f), cx, rect.bottom - 11f, hintPaint)
        } else {
            val pillTop = rect.bottom - 26f
            val pillBottom = rect.bottom - 6f
            val midGap = 6f
            val leftPill = RectF(rect.left + 10f, pillTop, cx - midGap / 2f, pillBottom)
            val rightPill = RectF(cx + midGap / 2f, pillTop, rect.right - 10f, pillBottom)

            val nextBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_SURFACE_ELEVATED }
            val openBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_YAMAHA_BLUE }
            canvas.drawRoundRect(leftPill, 6f, 6f, nextBg)
            canvas.drawRoundRect(rightPill, 6f, 6f, openBg)

            val parts = strings.tftLauncherControlsHint.split("·").map { it.trim() }
            val openLabel = parts.getOrNull(0)?.ifBlank { strings.tftOpenBadge } ?: strings.tftOpenBadge
            val nextLabel = parts.getOrNull(1)?.ifBlank { "▼" } ?: "▼"

            val leftTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEXT_SECONDARY
                textSize = 10.5f
                typeface = BOLD_SANS
                textAlign = Paint.Align.CENTER
            }
            val rightTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_BG
                textSize = 10.5f
                typeface = BOLD_SANS
                textAlign = Paint.Align.CENTER
            }
            val baseL = leftPill.centerY() - (leftTextPaint.ascent() + leftTextPaint.descent()) / 2f
            val baseR = rightPill.centerY() - (rightTextPaint.ascent() + rightTextPaint.descent()) / 2f
            canvas.drawText(ellipsize(nextLabel, leftTextPaint, leftPill.width() - 6f), leftPill.centerX(), baseL, leftTextPaint)
            canvas.drawText(ellipsize(openLabel, rightTextPaint, rightPill.width() - 6f), rightPill.centerX(), baseR, rightTextPaint)
        }
    }

    private fun drawLauncherDeck(canvas: Canvas, state: XmaxDashState, strings: Strings) {
        val left = 244f
        val right = 472f
        val cardHeight = 56f
        val gap = 6f
        val startTop = 6f // 6..62, 68..124, 130..186 (46 px bottom safe zone clear)

        state.items.take(3).forEachIndexed { index, item ->
            val top = startTop + index * (cardHeight + gap)
            val bottom = top + cardHeight
            drawAppCard(
                canvas = canvas,
                item = item,
                state = state,
                rect = RectF(left, top, right, bottom),
                focused = index == state.selectedIndex,
                strings = strings,
            )
        }
    }

    /**
     * Clean navigation-focused loading panel displayed on the right while Google Maps / Waze
     * warms up on the VirtualDisplay (`y = 6..186`), avoiding any visual confusion with the
     * Spotify controls deck.
     */
    private fun drawLiveMapStartingDeck(canvas: Canvas, state: XmaxDashState, strings: Strings) {
        val left = 244f
        val right = 472f
        val headerRect = RectF(left, 6f, right, 30f) // aligns horizontally with left status strip
        val headerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        val headerBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRoundRect(headerRect, 7f, 7f, headerBg)
        canvas.drawRoundRect(headerRect, 7f, 7f, headerBorder)

        val appId = state.activeLiveMapApp ?: XmaxAppId.GOOGLE_MAPS
        val accentColor = if (appId == XmaxAppId.WAZE) COLOR_CYAN else COLOR_GREEN_TEXT

        val headerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        canvas.drawCircle(headerRect.left + 12f, headerRect.centerY(), 3.6f, headerDot)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = 10.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val headerBase = headerRect.centerY() - (headerPaint.ascent() + headerPaint.descent()) / 2f
        canvas.drawText(
            ellipsize(strings.tftLiveMapControlsTitle, headerPaint, headerRect.width() - 28f),
            headerRect.left + 21f,
            headerBase,
            headerPaint,
        )

        val cardRect = RectF(left, 36f, right, BASE_H - SAFE_BOTTOM_MARGIN_PX - 2f) // 228 x 150 px
        val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRoundRect(cardRect, 11f, 11f, cardBg)
        canvas.drawRoundRect(cardRect, 11f, 11f, cardBorder)

        val padX = cardRect.left + 16f
        val maxW = cardRect.width() - 32f
        val appLabel = if (appId == XmaxAppId.WAZE) "Waze" else "Google Maps"

        val appTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 18.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(ellipsize(appLabel, appTitlePaint, maxW), padX, cardRect.top + 34f, appTitlePaint)

        val waitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_SUBTITLE_FOCUSED
            textSize = 12.5f
            typeface = REGULAR_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(ellipsize(strings.tftLiveMapLoadingWait, waitPaint, maxW), padX, cardRect.top + 55f, waitPaint)

        // Clean OEM progress track
        val trackRect = RectF(padX, cardRect.top + 68f, cardRect.right - 16f, cardRect.top + 74f)
        val trackBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_SURFACE_ELEVATED }
        val trackFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_YAMAHA_BLUE }
        canvas.drawRoundRect(trackRect, 3f, 3f, trackBg)
        canvas.drawRoundRect(
            RectF(trackRect.left, trackRect.top, trackRect.left + trackRect.width() * 0.58f, trackRect.bottom),
            3f,
            3f,
            trackFill,
        )

        // Subtle single-line music hint only when Spotify/media is active (no Spotify deck tiles!)
        if (state.nowPlaying != null) {
            val mediaHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEXT_MUTED
                textSize = 11f
                typeface = REGULAR_SANS
                textAlign = Paint.Align.LEFT
            }
            canvas.drawText(
                ellipsize(strings.tftLiveMapMediaShortcuts, mediaHintPaint, maxW),
                padX,
                cardRect.bottom - 48f,
                mediaHintPaint,
            )
        }

        // Clear exit pill at bottom of loading panel
        val backPill = RectF(padX, cardRect.bottom - 36f, cardRect.right - 16f, cardRect.bottom - 12f)
        val backBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD_FOCUSED }
        val backBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CYAN
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
        }
        canvas.drawRoundRect(backPill, 7f, 7f, backBg)
        canvas.drawRoundRect(backPill, 7f, 7f, backBorder)

        val backTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CYAN
            textSize = 12f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        val backBase = backPill.centerY() - (backTextPaint.ascent() + backTextPaint.descent()) / 2f
        canvas.drawText(
            ellipsize("${strings.tftBackBadge}  ${strings.spotifyBackToMenu}", backTextPaint, backPill.width() - 12f),
            backPill.centerX(),
            backBase,
            backTextPaint,
        )
    }

    /**
     * 3 large glove-friendly 1-click tiles stacked vertically (`y = 6..186`, matching ▲ above ▼):
     * - Top: `▲` Next Track
     * - Middle: `▼` Play / Pause
     * - Bottom: `SEL` Back to Menu
     */
    private fun drawSpotifyDeck(canvas: Canvas, state: XmaxDashState, strings: Strings) {
        val left = 244f
        val right = 472f
        val cardHeight = 56f
        val gap = 6f
        val startTop = 6f // 6..62, 68..124, 130..186
        val isPlaying = state.nowPlaying?.isPlaying == true

        val tiles = listOf(
            Triple(XmaxSpotifyAction.NEXT, "▲", COLOR_YAMAHA_BLUE),
            Triple(XmaxSpotifyAction.TOGGLE_PLAY_PAUSE, "▼", COLOR_SPOTIFY),
            Triple(XmaxSpotifyAction.BACK, strings.tftBackBadge, COLOR_CYAN),
        )

        tiles.forEachIndexed { index, (action, keyBadge, accentColor) ->
            val top = startTop + index * (cardHeight + gap)
            val bottom = top + cardHeight
            drawSpotifyDirectTile(
                canvas = canvas,
                action = action,
                keyBadge = keyBadge,
                accentColor = accentColor,
                isPlaying = isPlaying,
                rect = RectF(left, top, right, bottom),
                strings = strings,
            )
        }
    }

    private fun drawSpotifyDirectTile(
        canvas: Canvas,
        action: XmaxSpotifyAction,
        keyBadge: String,
        accentColor: Int,
        isPlaying: Boolean,
        rect: RectF,
        strings: Strings,
    ) {
        val isBack = action == XmaxSpotifyAction.BACK
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isBack) COLOR_CARD else COLOR_CARD_FOCUSED
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isBack) COLOR_CARD_BORDER else accentColor
            style = Paint.Style.STROKE
            strokeWidth = if (isBack) 1.2f else 2f
        }
        canvas.drawRoundRect(rect, 10f, 10f, bgPaint)
        canvas.drawRoundRect(rect, 10f, 10f, borderPaint)

        // Left physical-button pill (▲ / ▼ / SEL)
        val badgeW = if (keyBadge.length > 1) 38f else 32f
        val badgeRect = RectF(rect.left + 10f, rect.centerY() - 14f, rect.left + 10f + badgeW, rect.centerY() + 14f)
        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isBack) COLOR_SURFACE_ELEVATED else accentColor
        }
        canvas.drawRoundRect(badgeRect, 7f, 7f, badgeBg)

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isBack) COLOR_CYAN else COLOR_BG
            textSize = if (keyBadge.length > 1) 11.5f else 15f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        val badgeBase = badgeRect.centerY() - (badgePaint.ascent() + badgePaint.descent()) / 2f
        canvas.drawText(keyBadge, badgeRect.centerX(), badgeBase, badgePaint)

        val iconLeft = badgeRect.right + 10f
        val iconRect = RectF(iconLeft, rect.centerY() - 12f, iconLeft + 24f, rect.centerY() + 12f)
        drawSpotifyActionIcon(canvas, action, isPlaying, iconRect, focused = !isBack)

        val label = when (action) {
            XmaxSpotifyAction.NEXT -> strings.spotifyNextTrack
            XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> if (isPlaying) strings.spotifyPause else strings.spotifyPlay
            XmaxSpotifyAction.PREVIOUS -> strings.spotifyPrevTrack
            XmaxSpotifyAction.BACK -> strings.spotifyBackToMenu
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isBack) COLOR_TEXT_SECONDARY else COLOR_TEXT_PRIMARY
            textSize = 16.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val textLeft = iconRect.right + 10f
        val maxTextW = rect.right - textLeft - 10f
        val baseline = rect.centerY() - (titlePaint.ascent() + titlePaint.descent()) / 2f
        canvas.drawText(ellipsize(label, titlePaint, maxTextW), textLeft, baseline, titlePaint)
    }

    private fun drawSpotifyActionIcon(
        canvas: Canvas,
        action: XmaxSpotifyAction,
        isPlaying: Boolean,
        rect: RectF,
        focused: Boolean,
    ) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                action == XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> if (focused) COLOR_SPOTIFY else COLOR_TEXT_DIM
                action == XmaxSpotifyAction.BACK -> if (focused) COLOR_CYAN else COLOR_TEXT_MUTED
                else -> if (focused) COLOR_TEXT_PRIMARY else COLOR_TEXT_DIM
            }
        }

        when (action) {
            XmaxSpotifyAction.TOGGLE_PLAY_PAUSE -> {
                if (isPlaying) {
                    canvas.drawRoundRect(RectF(cx - 6.5f, cy - 7f, cx - 2f, cy + 7f), 1.5f, 1.5f, fill)
                    canvas.drawRoundRect(RectF(cx + 2f, cy - 7f, cx + 6.5f, cy + 7f), 1.5f, 1.5f, fill)
                } else {
                    val tri = Path().apply {
                        moveTo(cx - 5f, cy - 7.5f)
                        lineTo(cx + 8f, cy)
                        lineTo(cx - 5f, cy + 7.5f)
                        close()
                    }
                    canvas.drawPath(tri, fill)
                }
            }
            XmaxSpotifyAction.NEXT -> {
                val tri = Path().apply {
                    moveTo(cx - 7.5f, cy - 6.5f)
                    lineTo(cx + 3f, cy)
                    lineTo(cx - 7.5f, cy + 6.5f)
                    close()
                }
                canvas.drawPath(tri, fill)
                canvas.drawRoundRect(RectF(cx + 4.5f, cy - 6.5f, cx + 8f, cy + 6.5f), 1f, 1f, fill)
            }
            XmaxSpotifyAction.PREVIOUS -> {
                canvas.drawRoundRect(RectF(cx - 8f, cy - 6.5f, cx - 4.5f, cy + 6.5f), 1f, 1f, fill)
                val tri = Path().apply {
                    moveTo(cx + 7.5f, cy - 6.5f)
                    lineTo(cx - 3f, cy)
                    lineTo(cx + 7.5f, cy + 6.5f)
                    close()
                }
                canvas.drawPath(tri, fill)
            }
            XmaxSpotifyAction.BACK -> {
                val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = fill.color
                    style = Paint.Style.STROKE
                    strokeWidth = 2.6f
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawLine(cx + 7f, cy, cx - 6f, cy, stroke)
                val head = Path().apply {
                    moveTo(cx - 1f, cy - 5.5f)
                    lineTo(cx - 6.5f, cy)
                    lineTo(cx - 1f, cy + 5.5f)
                }
                canvas.drawPath(head, stroke)
            }
        }
    }

    private fun drawAppCard(
        canvas: Canvas,
        item: XmaxMenuItem,
        state: XmaxDashState,
        rect: RectF,
        focused: Boolean,
        strings: Strings,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_CARD_FOCUSED else COLOR_CARD
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_YAMAHA_BLUE else COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = if (focused) 2.2f else 1f
        }
        canvas.drawRoundRect(rect, 10f, 10f, bgPaint)
        canvas.drawRoundRect(rect, 10f, 10f, borderPaint)

        if (focused) {
            val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_YAMAHA_BLUE }
            canvas.drawRoundRect(
                RectF(rect.left + 5f, rect.top + 9f, rect.left + 8.5f, rect.bottom - 9f),
                2f,
                2f,
                indicatorPaint,
            )
        }

        val iconTop = rect.centerY() - 17f
        val iconRect = RectF(rect.left + 15f, iconTop, rect.left + 49f, iconTop + 34f)
        drawAppIcon(canvas, item.id, iconRect, focused)

        val textLeft = rect.left + 59f
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_TEXT_PRIMARY else COLOR_TEXT_SECONDARY
            textSize = 17f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(ellipsize(item.label, titlePaint, rect.right - textLeft - 58f), textLeft, rect.top + 25f, titlePaint)

        val np = state.nowPlaying
        val nav = state.navGuidance
        val isMapsNavigating = item.id == XmaxAppId.GOOGLE_MAPS && nav != null
        val isSpotifyPlaying = item.id == XmaxAppId.SPOTIFY && np?.isPlaying == true
        val isSpotifyPaused = item.id == XmaxAppId.SPOTIFY && np != null && !np.isPlaying
        val isWarmLiveMap = state.activeLiveMapApp == item.id

        val subtitleText = when {
            !item.installed -> strings.tftNotInstalled
            isWarmLiveMap -> strings.tftLiveMapReturnHint
            isMapsNavigating -> listOf(nav.distance, nav.eta).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { nav.roadName.ifBlank { strings.tftNavigating } }
            isSpotifyPlaying -> strings.tftSpotifyPlayingHint
            isSpotifyPaused -> "${strings.tftPaused} · ${strings.tftMusicControlsSubtitle}"
            item.id == XmaxAppId.SPOTIFY && !state.mediaAccessGranted -> strings.tftEnableAccessShort
            item.id == XmaxAppId.SPOTIFY -> strings.tftMusicControlsSubtitle
            else -> strings.tftNavigationSubtitle
        }
        val subtitleColor = when {
            !item.installed -> COLOR_TEXT_DIM
            isWarmLiveMap || isMapsNavigating || isSpotifyPlaying -> COLOR_GREEN_TEXT
            focused -> COLOR_SUBTITLE_FOCUSED
            else -> COLOR_TEXT_MUTED
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = subtitleColor
            textSize = 11.5f
            typeface = if (isWarmLiveMap || isMapsNavigating || isSpotifyPlaying) BOLD_SANS else REGULAR_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(ellipsize(subtitleText, subtitlePaint, rect.right - textLeft - 56f), textLeft, rect.top + 43f, subtitlePaint)

        if (focused && item.installed) {
            val pillLabel = if (isWarmLiveMap) "▲ ${strings.tftLiveBadge}" else strings.tftOpenBadge
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isWarmLiveMap) COLOR_GREEN else COLOR_YAMAHA_BLUE
            }
            val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_BG
                textSize = 10f
                typeface = BOLD_SANS
                textAlign = Paint.Align.CENTER
            }
            val pillW = (pillTextPaint.measureText(pillLabel) + 12f).coerceIn(48f, 66f)
            val pillRect = RectF(rect.right - pillW - 8f, rect.top + 10f, rect.right - 8f, rect.top + 28f)
            canvas.drawRoundRect(pillRect, 6f, 6f, pillPaint)
            val pillBase = pillRect.centerY() - (pillTextPaint.ascent() + pillTextPaint.descent()) / 2f
            canvas.drawText(pillLabel, pillRect.centerX(), pillBase, pillTextPaint)
        } else {
            // Only render right-side badges on unfocused cards for active/exceptional states
            // (eliminates repetitive "PRONTO"/"READY" noise so the focused ▲ OPEN pill pops).
            val statusText: String? = when {
                !item.installed -> strings.tftNoApp
                isWarmLiveMap -> strings.tftLiveBadge
                isMapsNavigating -> strings.tftNavBadge
                isSpotifyPlaying -> strings.tftPlayBadge
                else -> null
            }
            if (statusText != null) {
                val statusColor = when {
                    !item.installed -> COLOR_TEXT_DIM
                    isWarmLiveMap -> COLOR_GREEN_TEXT
                    isMapsNavigating -> COLOR_CYAN
                    else -> COLOR_GREEN_TEXT
                }
                val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = statusColor
                    textSize = 10f
                    typeface = BOLD_SANS
                    textAlign = Paint.Align.RIGHT
                }
                canvas.drawText(statusText, rect.right - 10f, rect.top + 24f, statusPaint)
            }
        }
    }

    private fun drawAppIcon(canvas: Canvas, id: XmaxAppId, rect: RectF, focused: Boolean) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val scale = rect.width() / 36f
        when (id) {
            XmaxAppId.GOOGLE_MAPS -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (focused) Color.parseColor("#113527") else Color.parseColor("#0E261D")
                }
                canvas.drawRoundRect(rect, 9f * scale, 9f * scale, bg)
                val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#34D399") }
                canvas.drawCircle(cx, cy - 3f * scale, 7.8f * scale, pinPaint)
                val tip = Path().apply {
                    moveTo(cx - 6.6f * scale, cy + 1f * scale)
                    lineTo(cx, cy + 11.5f * scale)
                    lineTo(cx + 6.6f * scale, cy + 1f * scale)
                    close()
                }
                canvas.drawPath(tip, pinPaint)
                val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_BG }
                canvas.drawCircle(cx, cy - 3f * scale, 3f * scale, holePaint)
            }
            XmaxAppId.WAZE -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (focused) Color.parseColor("#0F3244") else Color.parseColor("#0D2533")
                }
                canvas.drawRoundRect(rect, 9f * scale, 9f * scale, bg)
                val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CYAN }
                canvas.drawOval(
                    RectF(cx - 10f * scale, cy - 7.5f * scale, cx + 10f * scale, cy + 7.5f * scale),
                    bodyPaint,
                )
                val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0EA5E9") }
                canvas.drawCircle(cx - 5f * scale, cy + 8.5f * scale, 2.4f * scale, wheelPaint)
                canvas.drawCircle(cx + 5f * scale, cy + 8.5f * scale, 2.4f * scale, wheelPaint)
                val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_BG }
                canvas.drawCircle(cx - 3.5f * scale, cy - 1.5f * scale, 1.7f * scale, eyePaint)
                canvas.drawCircle(cx + 3.5f * scale, cy - 1.5f * scale, 1.7f * scale, eyePaint)
            }
            XmaxAppId.SPOTIFY -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_SPOTIFY }
                canvas.drawCircle(cx, cy, rect.width() / 2f, bg)
                val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COLOR_BG
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                }
                wavePaint.strokeWidth = 2.6f * scale
                canvas.drawArc(
                    RectF(cx - 11f * scale, cy - 6f * scale, cx + 11f * scale, cy + 10f * scale),
                    215f,
                    110f,
                    false,
                    wavePaint,
                )
                wavePaint.strokeWidth = 2.2f * scale
                canvas.drawArc(
                    RectF(cx - 9f * scale, cy - 1f * scale, cx + 9f * scale, cy + 13f * scale),
                    218f,
                    104f,
                    false,
                    wavePaint,
                )
                wavePaint.strokeWidth = 1.9f * scale
                canvas.drawArc(
                    RectF(cx - 7f * scale, cy + 4f * scale, cx + 7f * scale, cy + 16f * scale),
                    222f,
                    96f,
                    false,
                    wavePaint,
                )
            }
        }
    }

    private fun wrapTwoLines(text: String, paint: Paint, maxWidth: Float): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (paint.measureText(trimmed) <= maxWidth) return listOf(trimmed)

        val words = trimmed.split(Regex("\\s+"))
        if (words.size == 1) {
            return listOf(ellipsize(trimmed, paint, maxWidth))
        }

        val first = StringBuilder()
        var idx = 0
        while (idx < words.size) {
            val candidate = if (first.isEmpty()) words[idx] else "$first ${words[idx]}"
            if (paint.measureText(candidate) <= maxWidth) {
                first.clear()
                first.append(candidate)
                idx++
            } else {
                break
            }
        }
        if (first.isEmpty()) {
            return listOf(ellipsize(trimmed, paint, maxWidth))
        }
        val remainder = words.drop(idx).joinToString(" ")
        return if (remainder.isEmpty()) {
            listOf(first.toString())
        } else {
            listOf(first.toString(), ellipsize(remainder, paint, maxWidth))
        }
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 2 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    private data class QuadColor(
        val fill: Int,
        val border: Int,
        val badge: Int,
        val sub: Int,
    )

    private data class QuadStatus(
        val status: String,
        val statusColor: Int,
        val hint: String,
        val hintColor: Int,
    )
}
