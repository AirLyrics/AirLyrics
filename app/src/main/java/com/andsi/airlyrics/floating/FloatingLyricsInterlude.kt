package com.andsi.airlyrics.floating

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.text.style.ReplacementSpan
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.TextView
import com.andsi.airlyrics.R
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val DOT_COUNT = 3
internal const val INTERLUDE_COUNTDOWN_MS = 3_000L
internal const val INTERLUDE_DOTS = "•••"

internal data class InterludeLine(val index: Int, val timeMs: Long)

internal data class LyricsInterlude(
    val previousLine: InterludeLine?,
    val nextLine: InterludeLine,
    val wordOnly: Boolean,
) {
    val intervalStartMs: Long get() = previousLine?.timeMs ?: 0L
    val intervalMs: Long get() = nextLine.timeMs - intervalStartMs
    val countdownStartMs: Long get() = if (previousLine == null) 0L else nextLine.timeMs - INTERLUDE_COUNTDOWN_MS

    fun dotBoundaryMs(index: Int): Long {
        val durationMs = nextLine.timeMs - countdownStartMs
        val baseOffsetMs = (durationMs / DOT_COUNT) * index
        val remainderOffsetMs = ((durationMs % DOT_COUNT) * index) / DOT_COUNT
        return countdownStartMs + baseOffsetMs + remainderOffsetMs
    }

    fun nextBoundaryMs(positionMs: Long): Long {
        for (index in 0 until DOT_COUNT) {
            val boundaryMs = dotBoundaryMs(index)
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
        val textSize = paint.textSize
        val radius = textSize * RADIUS_EM
        val spacing = textSize * SPACING_EM
        paint.getFontMetrics(fontMetrics)
        val centerY = y + ((fontMetrics.ascent + fontMetrics.descent) / 2f)
        val peakRise = (centerY - radius - top).coerceIn(0f, textSize * RISE_EM)
        dotPaint.color = paint.color

        var animatingDot = false
        for (index in 0 until DOT_COUNT) {
            val startMs = interlude.dotBoundaryMs(index)
            val endMs = interlude.dotBoundaryMs(index + 1)
            val fill: Float
            val rise: Float
            if (animate && (position in (startMs until endMs))) {
                animatingDot = true
                val progress = (position - startMs).toFloat() / (endMs - startMs)
                fill = easeInOut.getInterpolation(progress)
                val liftProgress = if (progress < RISE_PEAK_PROGRESS) {
                    progress / RISE_PEAK_PROGRESS
                } else {
                    (1f - progress) / (1f - RISE_PEAK_PROGRESS)
                }
                rise = peakRise * easeInOut.getInterpolation(liftProgress)
            } else {
                fill = if (position >= startMs) 1f else 0f
                rise = 0f
            }
            val opacity = DIM_ALPHA + ((1f - DIM_ALPHA) * fill)
            dotPaint.alpha = (paint.alpha * opacity).roundToInt()
            val centerX = x + radius + (index * spacing)
            canvas.drawCircle(centerX, centerY - rise, radius, dotPaint)
        }

        if (animatingDot && isPlaying() && view.isAttachedToWindow && view.isShown &&
            (view.windowVisibility == View.VISIBLE)
        ) {
            view.postInvalidateOnAnimation()
        }
    }

    private companion object {
        const val RADIUS_EM = 0.18f
        const val SPACING_EM = 0.48f
        const val WIDTH_EM = (2 * RADIUS_EM) + ((DOT_COUNT - 1) * SPACING_EM)
        const val DIM_ALPHA = 0.35f
        const val RISE_EM = 0.14f
        const val RISE_PEAK_PROGRESS = 0.8f
        val easeInOut = AccelerateDecelerateInterpolator()
    }
}
