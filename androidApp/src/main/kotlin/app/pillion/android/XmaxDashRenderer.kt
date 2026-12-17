package app.pillion.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import app.pillion.core.xmax.XmaxActionFeedback
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxFeedbackKind
import app.pillion.core.xmax.XmaxMenuItem
import app.pillion.core.xmax.XmaxNowPlaying
import app.pillion.core.xmax.XmaxPhoneBattery
import java.io.ByteArrayOutputStream

/**
 * High-contrast CarPlay Coolwalk-inspired Canvas renderer for the Yamaha XMAX 300 TFT (`480x234`).
 *
 * Follows `.agents/skills/xmax-hmi-ux/SKILL.md`:
 * - Zero left-LCD gauge duplication (no speedometer or clock rendered; `svc=65` stays silent).
 * - Pure dark `#090C10` safe gutters (`x = 0..50 px` left for Yamaha ▲/▼ arrows, `y = 188..234 px`
 *   bottom for Yamaha's native "Estrada" bar), matching verified physical XMAX `DashMargins(50, 46)`.
 * - Top status strip (BT LIVE + Phone Battery %) + tall Dynamic Hero Card (Full-card confirmation
 *   takeover -> Live Spotify Now Playing -> Focused App Summary).
 * - Right 3-card vertical launcher stack (1:1 mapping with physical ▲/▼ buttons).
 * - Flat dark surfaces and JPEG quality 42 targeting ≤ 5–6 KB/frame (~13–15 FPS over RFCOMM).
 */
object XmaxDashRenderer {
    const val DEFAULT_WIDTH = 480
    const val DEFAULT_HEIGHT = 234
    const val SAFE_LEFT_MARGIN_PX = 50f
    const val SAFE_BOTTOM_MARGIN_PX = 46f
    const val DEFAULT_JPEG_QUALITY = 42

    private const val BASE_W = 480f
    private const val BASE_H = 234f

    private val COLOR_BG = Color.parseColor("#090C10")
    private val COLOR_CARD = Color.parseColor("#0F141D")
    private val COLOR_CARD_BORDER = Color.parseColor("#1E293B")
    private val COLOR_CARD_FOCUSED = Color.parseColor("#13233A")
    private val COLOR_YAMAHA_BLUE = Color.parseColor("#2997FF")
    private val COLOR_CYAN = Color.parseColor("#38BDF8")
    private val COLOR_GREEN = Color.parseColor("#22C55E")
    private val COLOR_GREEN_TEXT = Color.parseColor("#4ADE80")
    private val COLOR_SPOTIFY = Color.parseColor("#1DB954")
    private val COLOR_AMBER = Color.parseColor("#F59E0B")
    private val COLOR_AMBER_TEXT = Color.parseColor("#FCD34D")
    private val COLOR_TEXT_PRIMARY = Color.WHITE
    private val COLOR_TEXT_SECONDARY = Color.parseColor("#CBD5E1")
    private val COLOR_TEXT_MUTED = Color.parseColor("#94A3B8")
    private val COLOR_TEXT_DIM = Color.parseColor("#64748B")
    private val COLOR_SUBTITLE_FOCUSED = Color.parseColor("#93C5FD")

    private val BOLD_SANS = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    private val REGULAR_SANS = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)

    fun renderJpeg(
        state: XmaxDashState,
        width: Int = DEFAULT_WIDTH,
        height: Int = DEFAULT_HEIGHT,
        jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    ): ByteArray {
        val safeW = width.coerceAtLeast(160)
        val safeH = height.coerceAtLeast(100)
        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            draw(canvas, state, safeW, safeH)
            val out = ByteArrayOutputStream(5120)
            bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(30, 85), out)
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    fun draw(canvas: Canvas, state: XmaxDashState, width: Int, height: Int) {
        canvas.drawColor(COLOR_BG)
        canvas.save()
        canvas.scale(width / BASE_W, height / BASE_H)
        try {
            drawLeftStatusStrip(canvas, state)
            drawHeroCard(canvas, state)
            drawLauncherDeck(canvas, state)
        } finally {
            canvas.restore()
        }
    }

    private fun drawLeftStatusStrip(canvas: Canvas, state: XmaxDashState) {
        val rect = RectF(SAFE_LEFT_MARGIN_PX + 2f, 6f, 236f, 30f) // x = 52..236 (w = 184), h = 24
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        canvas.drawRoundRect(rect, 7f, 7f, fillPaint)

        // Left: BT link dot + label
        val statusColor = when {
            state.linkConnected -> COLOR_GREEN
            state.isPreview -> COLOR_CYAN
            else -> COLOR_AMBER
        }
        val statusLabel = when {
            state.linkConnected -> "BT LIVE"
            state.isPreview -> "SIM"
            else -> "BT WAIT"
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = statusColor }
        canvas.drawCircle(rect.left + 12f, rect.centerY(), 4f, dotPaint)

        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = statusColor
            textSize = 11f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val baseline = rect.centerY() - (statusPaint.ascent() + statusPaint.descent()) / 2f
        canvas.drawText(statusLabel, rect.left + 21f, baseline, statusPaint)

        // Right: Phone Battery % + flat vector gauge
        drawBatteryIndicator(canvas, state.battery, rect.right - 9f, rect.centerY())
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

    private fun drawHeroCard(canvas: Canvas, state: XmaxDashState) {
        // x = 52..236 (50 px left gutter clear of ▲/▼), y = 36..186 (46 px bottom gutter clear of "Estrada").
        val rect = RectF(SAFE_LEFT_MARGIN_PX + 2f, 36f, 236f, BASE_H - SAFE_BOTTOM_MARGIN_PX - 2f) // 184 x 150 px
        val feedback = state.activeFeedback
        val nowPlaying = state.nowPlaying

        when {
            feedback != null -> drawFeedbackTakeoverHero(canvas, rect, feedback)
            nowPlaying != null && nowPlaying.isPlaying -> drawNowPlayingHero(canvas, rect, nowPlaying, state)
            else -> drawFocusedAppHero(canvas, rect, state)
        }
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

        // Crisp geometric glyph inside confirmation badge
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

    private fun drawNowPlayingHero(
        canvas: Canvas,
        rect: RectF,
        nowPlaying: XmaxNowPlaying,
        state: XmaxDashState,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_SPOTIFY
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        val padLeft = rect.left + 13f
        val maxTextW = rect.width() - 26f

        // Header: Spotify dot + NOW PLAYING
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_SPOTIFY }
        canvas.drawCircle(padLeft + 4.5f, rect.top + 18f, 4.5f, dotPaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_GREEN_TEXT
            textSize = 10.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText("NOW PLAYING", padLeft + 14f, rect.top + 22f, headerPaint)

        // Track title (up to 2 bold lines)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 18f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val titleLines = wrapTwoLines(nowPlaying.title, titlePaint, maxTextW)
        titleLines.forEachIndexed { idx, line ->
            canvas.drawText(line, padLeft, rect.top + 52f + idx * 22f, titlePaint)
        }

        // Artist name
        if (nowPlaying.artist.isNotBlank()) {
            val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEXT_SECONDARY
                textSize = 13f
                typeface = REGULAR_SANS
                textAlign = Paint.Align.LEFT
            }
            val artistY = if (titleLines.size > 1) rect.top + 98f else rect.top + 80f
            canvas.drawText(ellipsize(nowPlaying.artist, artistPaint, maxTextW), padLeft, artistY, artistPaint)
        }

        // Footer hint
        val dividerPaint = Paint().apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1f
        }
        canvas.drawLine(padLeft, rect.bottom - 28f, rect.right - 13f, rect.bottom - 28f, dividerPaint)

        val spotifyFocused = state.selectedItem?.id == XmaxAppId.SPOTIFY
        val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (spotifyFocused) COLOR_GREEN_TEXT else COLOR_TEXT_MUTED
            textSize = 11.5f
            typeface = BOLD_SANS
            textAlign = Paint.Align.LEFT
        }
        val hintText = if (spotifyFocused) "▲▲ Pause Spotify" else "Spotify · Playing"
        canvas.drawText(hintText, padLeft, rect.bottom - 10f, hintPaint)
    }

    private fun drawFocusedAppHero(
        canvas: Canvas,
        rect: RectF,
        state: XmaxDashState,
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

        // Centered geometric app icon
        val iconSize = 40f
        val iconRect = RectF(cx - iconSize / 2f, rect.top + 14f, cx + iconSize / 2f, rect.top + 14f + iconSize)
        drawAppIcon(canvas, item.id, iconRect, focused = true)

        // App name
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 19f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(ellipsize(item.label, titlePaint, rect.width() - 18f), cx, rect.top + 79f, titlePaint)

        // Contextual status & action hint
        val pausedTrack = state.nowPlaying?.takeIf { !it.isPlaying }
        val (statusText, statusColor, hintText, hintColor) = when {
            !item.installed -> QuadStatus(
                status = "NO APP",
                statusColor = COLOR_AMBER_TEXT,
                hint = "Install on phone",
                hintColor = COLOR_TEXT_MUTED,
            )
            item.id == XmaxAppId.SPOTIFY && pausedTrack != null -> QuadStatus(
                status = "PAUSED",
                statusColor = COLOR_SUBTITLE_FOCUSED,
                hint = pausedTrack.title,
                hintColor = COLOR_TEXT_SECONDARY,
            )
            item.id == XmaxAppId.SPOTIFY && !state.mediaAccessGranted -> QuadStatus(
                status = "MEDIA ACCESS",
                statusColor = COLOR_AMBER_TEXT,
                hint = "Enable in Pillion",
                hintColor = COLOR_TEXT_MUTED,
            )
            item.id == XmaxAppId.SPOTIFY -> QuadStatus(
                status = "READY",
                statusColor = COLOR_GREEN_TEXT,
                hint = "▲▲ Play / Pause",
                hintColor = COLOR_SUBTITLE_FOCUSED,
            )
            else -> QuadStatus(
                status = "READY",
                statusColor = COLOR_GREEN_TEXT,
                hint = "▲▲ Open on phone",
                hintColor = COLOR_SUBTITLE_FOCUSED,
            )
        }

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
            color = hintColor
            textSize = 12f
            typeface = BOLD_SANS
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(ellipsize(hintText, hintPaint, rect.width() - 22f), cx, rect.bottom - 11f, hintPaint)
    }

    private fun drawLauncherDeck(canvas: Canvas, state: XmaxDashState) {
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
            )
        }
    }

    private fun drawAppCard(
        canvas: Canvas,
        item: XmaxMenuItem,
        state: XmaxDashState,
        rect: RectF,
        focused: Boolean,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_CARD_FOCUSED else COLOR_CARD
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_YAMAHA_BLUE else COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = if (focused) 2.5f else 1f
        }
        canvas.drawRoundRect(rect, 10f, 10f, bgPaint)
        canvas.drawRoundRect(rect, 10f, 10f, borderPaint)

        if (focused) {
            val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CYAN }
            canvas.drawRoundRect(
                RectF(rect.left + 5f, rect.top + 9f, rect.left + 9f, rect.bottom - 9f),
                2f,
                2f,
                indicatorPaint,
            )
        }

        // Geometric icon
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
        canvas.drawText(item.label, textLeft, rect.top + 25f, titlePaint)

        val np = state.nowPlaying
        val isSpotifyPlaying = item.id == XmaxAppId.SPOTIFY && np?.isPlaying == true
        val isSpotifyPaused = item.id == XmaxAppId.SPOTIFY && np != null && !np.isPlaying

        val subtitleText = when {
            !item.installed -> "Not installed"
            isSpotifyPlaying -> "Playing · ▲▲ Pause"
            isSpotifyPaused -> "Paused · ▲▲ Play"
            item.id == XmaxAppId.SPOTIFY && !state.mediaAccessGranted -> "Enable access"
            else -> item.subtitle
        }
        val subtitleColor = when {
            !item.installed -> COLOR_TEXT_DIM
            isSpotifyPlaying -> COLOR_GREEN_TEXT
            focused -> COLOR_SUBTITLE_FOCUSED
            else -> COLOR_TEXT_MUTED
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = subtitleColor
            textSize = 11.5f
            typeface = if (isSpotifyPlaying) BOLD_SANS else REGULAR_SANS
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(ellipsize(subtitleText, subtitlePaint, rect.right - textLeft - 46f), textLeft, rect.top + 43f, subtitlePaint)

        // Clean right-aligned status tag (no extra box border to save JPEG bytes)
        val statusText = when {
            !item.installed -> "NO APP"
            isSpotifyPlaying -> "PLAY"
            else -> "READY"
        }
        val statusColor = when {
            !item.installed -> COLOR_TEXT_DIM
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
