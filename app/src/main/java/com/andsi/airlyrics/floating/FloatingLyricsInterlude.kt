package com.andsi.airlyrics.floating

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.text.style.ReplacementSpan
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.TextView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val DOT_COUNT = 3
private const val COUNTDOWN_MS = 3_000L
internal const val INTERLUDE_DOTS = "•••"

internal data class InterludeLine(val index: Int, val timeMs: Long)

internal data class LyricsInterlude(
    val previousLine: InterludeLine?,
    val nextLine: InterludeLine,
    val wordOnly: Boolean,
) {
    val intervalStartMs: Long get() = previousLine?.timeMs ?: 0L
    val intervalMs: Long get() = nextLine.timeMs - intervalStartMs
    val countdownStartMs: Long get() = if (previousLine == null) 0L else nextLine.timeMs - COUNTDOWN_MS

    fun dotStartMs(index: Int): Long {
        val durationMs = nextLine.timeMs - countdownStartMs
        val baseOffsetMs = (durationMs / DOT_COUNT) * index
        val remainderOffsetMs = ((durationMs % DOT_COUNT) * index) / DOT_COUNT
        return countdownStartMs + baseOffsetMs + remainderOffsetMs
    }

    fun nextBoundaryMs(positionMs: Long): Long {
        for (index in 0 until DOT_COUNT) {
            val boundaryMs = dotStartMs(index)
            if (boundaryMs > positionMs) return boundaryMs
        }
        return nextLine.timeMs
    }
}

internal class InterludeDotsSpan(
    private val view: TextView,
    private val interlude: LyricsInterlude,
    private val positionMs: () -> Long,
    private val isPlaying: () -> Boolean,
) : ReplacementSpan() {
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fontMetrics = Paint.FontMetrics()

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            contentDescription = view.context.getText(R.string.ui_lyrics_interlude)
        }
    }

    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        fm?.let { paint.getFontMetricsInt(it) }
        return ceil(paint.textSize * WIDTH_EM).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val position = positionMs()
        val animate = ValueAnimator.areAnimatorsEnabled()
        val radius = paint.textSize * RADIUS_EM
        val spacing = paint.textSize * SPACING_EM
        paint.getFontMetrics(fontMetrics)
        val centerY = y + ((fontMetrics.ascent + fontMetrics.descent) / 2f)
        dotPaint.color = paint.color

        var lightingDot = false
        for (index in 0 until DOT_COUNT) {
            val sinceDotStartMs = position - interlude.dotStartMs(index)
            val fill = if (animate) {
                if (sinceDotStartMs in (0L until LIGHT_UP_MS)) lightingDot = true
                val fraction = (sinceDotStartMs.toFloat() / LIGHT_UP_MS).coerceIn(0f, 1f)
                easeOut.getInterpolation(fraction)
            } else if (sinceDotStartMs >= 0L) 1f else 0f
            val opacity = DIM_ALPHA + ((1f - DIM_ALPHA) * fill)
            dotPaint.alpha = (paint.alpha * opacity).roundToInt()
            val rise = if (animate) radius * RISE_FACTOR * fill else 0f
            val centerX = x + radius + (index * spacing)
            canvas.drawCircle(centerX, centerY - rise, radius, dotPaint)
        }

        if (lightingDot && isPlaying() && view.isAttachedToWindow && view.isShown &&
            (view.windowVisibility == View.VISIBLE)
        ) {
            view.postInvalidateOnAnimation()
        }
    }

    private companion object {
        const val RADIUS_EM = 0.13f
        const val SPACING_EM = 0.42f
        const val WIDTH_EM = (2 * RADIUS_EM) + ((DOT_COUNT - 1) * SPACING_EM)
        const val DIM_ALPHA = 0.35f
        const val RISE_FACTOR = 0.45f
        const val LIGHT_UP_MS = AirUiTokens.Layout.LyricsFadeMs
        val easeOut = PathInterpolator(0.23f, 1f, 0.32f, 1f)
    }
}
