package com.andsi.airlyrics.floating

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import androidx.core.graphics.withSave
import kotlin.math.abs
import kotlin.math.min

internal class SpicyLyricsSpan(
    val timing: SpicyTiming,
    val highlight: Int,
    val haloOnly: Boolean = false,
    val hideUnsungWords: Boolean = false,
) : CharacterStyle(), UpdateAppearance {
    var hidden = false
    var awaitingStart = false

    override fun updateDrawState(tp: TextPaint) {
        if (!hidden && !awaitingStart) return
        tp.alpha = 0
        tp.clearShadowLayer()
        // A foreground color span can reset Paint alpha later in the same text run.
        if (awaitingStart) tp.colorFilter = CLEAR_INK
    }

    private companion object {
        val CLEAR_INK = PorterDuffColorFilter(Color.TRANSPARENT, PorterDuff.Mode.SRC_IN)
    }
}

internal class SpicyLyricsDrawing(private val view: FloatingLyricsTextView) {
    private data class RunKey(val timing: SpicyTiming, val start: Int, val end: Int, val haloOnly: Boolean)

    private inner class Run(
        val start: Int, val end: Int, val contextStart: Int, val contextEnd: Int,
        val x: Float, val baseline: Float, val width: Float, val rtl: Boolean,
        val offset: Float, var totalWidth: Float, val span: SpicyLyricsSpan, val paint: TextPaint
    ) {
        val matrix = Matrix()
        var edge = 0f
            private set
        private val baseColor = (paint.color and 0x00ffffff) or ((Color.alpha(paint.color) / 2) shl 24)
        // Shader alpha is multiplied by Paint alpha. Normalize once so font opacity is
        // applied once, while color emoji still receive the same overall paint opacity.
        private val alpha = maxOf(Color.alpha(baseColor), Color.alpha(span.highlight))
        private fun normalized(color: Int): Int = (color and 0x00ffffff) or
            ((if (alpha == 0) 0 else Color.alpha(color) * 255 / alpha) shl 24)
        private val bright = normalized(span.highlight)
        private val dim = normalized(baseColor)
        lateinit var gradient: LinearGradient
            private set
        fun configureWidth(width: Float) {
            totalWidth = width
            edge = (width * .2f).coerceAtLeast(.5f)
            gradient = LinearGradient(0f, 0f, edge, 0f, bright, dim, Shader.TileMode.CLAMP)
        }
        init { paint.alpha = alpha }
        val scale = SpicySpring(.88, .64, .95f)
        val lift = SpicySpring(1.45, .4, .01f)
        var glow = SpicySpring(1.18, .56, 0f)
        val target = SpicyLyricsCurves.Pose()
        val halo = LyricsHalo(view, paint, span.highlight)
    }
    private var spans = emptyArray<SpicyLyricsSpan>()
    private var runs = emptyList<Run>()
    private var lastPosition: Long? = null
    private var lastFrame = 0L

    fun reset() {
        clearInkMasks()
        spans = emptyArray()
        runs = emptyList()
        lastPosition = null
    }

    private fun clearInkMasks() {
        for (span in spans) {
            span.hidden = false
            span.awaitingStart = false
        }
    }

    fun updateVisibility(positionMs: Long) {
        for (span in spans) {
            span.awaitingStart = span.hideUnsungWords && positionMs < span.timing.groupStartMs
        }
    }

    fun prepare(layout: Layout, text: Spanned) {
        val previous = runs.associateBy { RunKey(it.span.timing, it.start, it.end, it.span.haloOnly) }
        clearInkMasks()
        spans = text.getSpans(0, text.length, SpicyLyricsSpan::class.java)
        val built = mutableListOf<Run>()
        val runBounds = SpicyRunBounds()
        // TextView reports -1 when height is constrained in pixels (as in the overlay).
        // In that mode there is no line-count limit; the window clips to its pixel height.
        val maxLines = view.maxLines.takeIf { it >= 0 } ?: Int.MAX_VALUE
        for (span in spans) {
            if (span.haloOnly && !view.lyricsGlowStyle.enabled) continue
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            if ((layout.getLineForOffset(start)..layout.getLineForOffset((end - 1).coerceAtLeast(start))).any {
                it >= maxLines || layout.getEllipsisCount(it) > 0
            }) continue
            span.hidden = !span.haloOnly
            val pieces = mutableListOf<Run>()
            var offset = 0f
            var from = start
            while (from < end) {
                val line = layout.getLineForOffset(from)
                if (line >= maxLines || layout.getEllipsisCount(line) > 0) break
                val to = min(end, layout.getLineVisibleEnd(line))
                if (to <= from) { from = layout.getLineEnd(line); continue }
                val rtl = layout.isRtlCharAt(from)
                // A bidi boundary is a shaping boundary; never draw through the next run.
                var runEnd = from + 1
                while (runEnd < to && layout.isRtlCharAt(runEnd) == rtl &&
                    layout.getPrimaryHorizontal(runEnd) == layout.getSecondaryHorizontal(runEnd)) runEnd++
                val bounds = runBounds.measure(layout, line, from, runEnd)
                val width = bounds.width()
                val paint = TextPaint(view.paint)
                paint.color = view.currentTextColor
                for (style in text.getSpans(from, runEnd, CharacterStyle::class.java)) {
                    if (style !is SpicyLyricsSpan) style.updateDrawState(paint)
                }
                pieces += Run(
                    from, runEnd, layout.getLineStart(line), layout.getLineEnd(line), bounds.left,
                    layout.getLineBaseline(line).toFloat(), width, rtl, offset, 0f, span, paint,
                ).also { run ->
                    previous[RunKey(span.timing, from, runEnd, span.haloOnly)]?.let { run.glow = it.glow }
                }
                offset += width
                from = runEnd
            }
            for (piece in pieces) {
                piece.configureWidth(offset)
                built += piece
            }
        }
        runs = built
    }

    fun draw(canvas: Canvas, text: Spanned, position: Long, now: Long) {
        if (runs.isEmpty()) return
        val delta = if (lastFrame == 0L || position == lastPosition) 0.0 else ((now - lastFrame) / 1000.0).coerceIn(0.0, .05)
        val seek = lastPosition == null || position < (lastPosition ?: position) || abs(position - (lastPosition ?: position)) > 250
        val motionEnabled = ValueAnimator.areAnimatorsEnabled()
        for (run in runs) {
            val timing = run.span.timing
            val p = spicyProgress(position, timing.startMs, timing.endMs)
            val motion = motionEnabled && timing.motion && !run.span.haloOnly
            SpicyLyricsCurves.targets(timing, position, run.target)
            val target = run.target
            if (seek || !motion) {
                run.scale.reset(target.scale)
                run.lift.reset(target.lift)
            }
            val glowTarget = if (motionEnabled) target.glow else if (position in timing.startMs until timing.endMs) .35f else 0f
            if (seek || !motionEnabled) run.glow.reset(glowTarget)
            val scale = if (motion) run.scale.step(target.scale, delta)
                .coerceAtMost(1f + run.paint.textSize * .35f / run.width.coerceAtLeast(1f)) else 1f
            val lift = if (motion) run.lift.step(target.lift, delta) * run.paint.textSize *
                (if (timing.emphasized) 2f else 1f) else 0f
            val springGlow = run.glow.step(glowTarget, delta).coerceIn(0f, 1f)
            // Keep spring smoothing, but do not let a short word develop a new glow peak
            // after its fill has finished. Emphasis follows the active letter's proximity.
            val glow = when {
                position >= timing.groupEndMs -> 0f
                !timing.emphasized && p >= .6f -> min(springGlow, target.glow)
                else -> springGlow
            }
            if (run.span.awaitingStart) continue
            val front = SpicyLyricsCurves.fillProgress(timing, position) * (run.totalWidth + run.edge) - run.edge - run.offset
            if (run.rtl) {
                run.matrix.setScale(-1f, 1f)
                run.matrix.postTranslate(run.x + run.width - front, 0f)
            } else run.matrix.setTranslate(run.x + front, 0f)
            run.gradient.setLocalMatrix(run.matrix)
            run.paint.shader = run.gradient
            run.paint.clearShadowLayer()
            canvas.withSave {
                translate(0f, lift)
                scale(scale, scale, run.x + run.width / 2f, run.baseline)
                drawHalo(this, text, run, glow)
                if (!run.span.haloOnly) drawTextRun(text, run.start, run.end, run.contextStart, run.contextEnd,
                    run.x, run.baseline, run.rtl, run.paint)
            }
            run.paint.clearShadowLayer()
        }
        lastPosition = position
        lastFrame = now
    }
    private fun drawHalo(canvas: Canvas, text: CharSequence, run: Run, strength: Float) {
        run.halo.draw(canvas, text, run.start, run.end, run.contextStart, run.contextEnd,
            run.x, run.baseline, run.rtl, run.width,
            strength * if (run.span.timing.emphasized) 1.3f else 1f,
            view.lyricsGlowStyle, includeUserShadow = !run.span.haloOnly)
    }
}
