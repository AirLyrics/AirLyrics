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
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import kotlin.math.abs
import kotlin.math.min

internal class SpicyLyricsSpan(
    val timing: SpicyTiming,
    val highlight: Int,
    val mode: WordByWordAnimationMode = WordByWordAnimationMode.SPICY,
    val hideUnsungWords: Boolean = false,
) : CharacterStyle(), UpdateAppearance {
    val haloOnly: Boolean get() = mode == WordByWordAnimationMode.CLASSIC
    var hidden = false
    private var started = false
    var awaitingStart = false
        private set

    fun updatePosition(positionMs: Long) {
        started = positionMs >= timing.groupStartMs
        awaitingStart = hideUnsungWords && !started
    }

    fun clearDrawingState() {
        hidden = false
        started = false
        awaitingStart = false
    }

    override fun updateDrawState(tp: TextPaint) {
        if (hidden || awaitingStart) {
            tp.alpha = 0
            tp.clearShadowLayer()
            // A foreground color span can reset Paint alpha later in the same text run.
            if (awaitingStart) tp.colorFilter = CLEAR_INK
        } else if (started && mode.highlightsWholeWord) {
            tp.color = highlight
        }
    }

    private companion object {
        val CLEAR_INK = PorterDuffColorFilter(Color.TRANSPARENT, PorterDuff.Mode.SRC_IN)
    }
}

internal class SpicyLyricsDrawing(private val view: FloatingLyricsTextView) {
    private data class RunKey(val timing: SpicyTiming, val start: Int, val end: Int, val mode: WordByWordAnimationMode)

    private inner class Run(
        val start: Int, val end: Int, val contextStart: Int, val contextEnd: Int,
        val x: Float, val baseline: Float, val width: Float, val rtl: Boolean,
        val offset: Float, val span: SpicyLyricsSpan, val paint: TextPaint,
    ) {
        val baseColor = paint.color
        val maximumScale = 1f + (paint.textSize * .35f / width.coerceAtLeast(1f))
        val spicy = if (span.mode.highlightsWholeWord) null
        else SpicyRunState(paint, span.highlight)
        val halo = LyricsHalo(view, paint, span.highlight)
    }

    private class SpicyRunState(paint: TextPaint, highlight: Int) {
        val matrix = Matrix()
        var edge = 0f
            private set
        var totalWidth = 0f
            private set
        private val baseColor = (paint.color and 0x00ffffff) or ((Color.alpha(paint.color) / 2) shl 24)
        // Shader alpha is multiplied by Paint alpha. Normalize once so font opacity is
        // applied once, while color emoji still receive the same overall paint opacity.
        private val alpha = maxOf(Color.alpha(baseColor), Color.alpha(highlight))
        private fun normalized(color: Int): Int = (color and 0x00ffffff) or
            ((if (alpha == 0) 0 else (Color.alpha(color) * 255) / alpha) shl 24)
        private val bright = normalized(highlight)
        private val dim = normalized(baseColor)
        lateinit var gradient: LinearGradient
            private set

        init { paint.alpha = alpha }

        fun configureWidth(width: Float) {
            totalWidth = width
            edge = (width * .2f).coerceAtLeast(.5f)
            gradient = LinearGradient(0f, 0f, edge, 0f, bright, dim, Shader.TileMode.CLAMP)
        }

        val scale = SpicySpring(.88, .64, .95f)
        val lift = SpicySpring(1.45, .4, .01f)
        var glow = SpicySpring(1.18, .56, 0f)
        val target = SpicyLyricsCurves.Pose()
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
        for (span in spans) span.clearDrawingState()
    }

    fun updateVisibility(positionMs: Long) {
        for (span in spans) span.updatePosition(positionMs)
    }

    fun prepare(layout: Layout, text: Spanned) {
        val previous = runs.associateBy { RunKey(it.span.timing, it.start, it.end, it.span.mode) }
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
                    layout.getLineBaseline(line).toFloat(), width, rtl, offset, span, paint,
                ).also { run ->
                    previous[RunKey(span.timing, from, runEnd, span.mode)]?.spicy?.glow?.let {
                        run.spicy?.glow = it
                    }
                }
                offset += width
                from = runEnd
            }
            for (piece in pieces) {
                piece.spicy?.configureWidth(offset)
                built += piece
            }
        }
        runs = built
    }

    fun draw(canvas: Canvas, text: Spanned, position: Long, now: Long) {
        if (runs.isEmpty()) return
        val previousPosition = lastPosition
        val delta = if (lastFrame == 0L || position == previousPosition) 0.0
        else ((now - lastFrame) / 1000.0).coerceIn(0.0, .05)
        val seek = previousPosition == null || position < previousPosition || abs(position - previousPosition) > 250
        val motionEnabled = ValueAnimator.areAnimatorsEnabled()
        for (run in runs) {
            val state = run.spicy
            if (state == null) drawWholeWord(canvas, text, run, position, motionEnabled)
            else drawSpicy(canvas, text, run, state, position, delta, seek, motionEnabled)
        }
        lastPosition = position
        lastFrame = now
    }

    private fun drawWholeWord(canvas: Canvas, text: Spanned, run: Run, position: Long, motionEnabled: Boolean) {
        if (run.span.awaitingStart) return
        val timing = run.span.timing
        val elapsed = position - timing.groupStartMs
        val glow = when {
            !view.lyricsGlowStyle.enabled || position !in timing.startMs until timing.endMs -> 0f
            motionEnabled -> SpicyLyricsCurves.wordGlow(spicyProgress(position, timing.startMs, timing.endMs))
            else -> .35f
        }
        run.paint.color = if (elapsed >= 0L) run.span.highlight else run.baseColor
        run.paint.clearShadowLayer()
        canvas.withSave {
            if (motionEnabled && timing.motion) {
                if (run.span.mode == WordByWordAnimationMode.SCALE_POP_IN) {
                    val peak = min(ScalePopIn.PEAK_SCALE, run.maximumScale)
                    val scale = ScalePopIn.scale(elapsed, run.span.hideUnsungWords, peak)
                    scale(scale, scale, run.x + run.width / 2f, run.baseline)
                } else {
                    timing.sixSeven?.let { swingWord(run, it.swing(position)) }
                }
            }
            drawHalo(this, text, run, glow)
            drawRunInk(text, run)
        }
    }

    private fun Canvas.swingWord(run: Run, swing: Float) {
        if (swing == 0f) return
        val size = run.paint.textSize
        val centerX = run.x + run.width / 2f
        val centerY = run.baseline + (run.paint.ascent() + run.paint.descent()) / 2f
        val lift = if (swing > 0f) .24f else .20f
        val scale = if (swing > 0f) min(1f + swing * .05f, run.maximumScale) else 1f + swing * .03f
        val tilt = 6f * min(1f, size / run.width.coerceAtLeast(1f))
        translate(0f, -swing * size * lift)
        rotate(swing * tilt, centerX, centerY)
        scale(scale, scale, centerX, centerY)
    }

    private fun drawSpicy(
        canvas: Canvas,
        text: Spanned,
        run: Run,
        state: SpicyRunState,
        position: Long,
        delta: Double,
        seek: Boolean,
        motionEnabled: Boolean,
    ) {
        val timing = run.span.timing
        val p = spicyProgress(position, timing.startMs, timing.endMs)
        val motion = motionEnabled && timing.motion && !run.span.haloOnly
        SpicyLyricsCurves.targets(timing, position, state.target)
        val target = state.target
        if (seek || !motion) {
            state.scale.reset(target.scale)
            state.lift.reset(target.lift)
        }
        val glowTarget = if (motionEnabled) target.glow else if (position in timing.startMs until timing.endMs) .35f else 0f
        if (seek || !motionEnabled) state.glow.reset(glowTarget)
        val scale = if (motion) state.scale.step(target.scale, delta).coerceAtMost(run.maximumScale) else 1f
        val lift = if (motion) state.lift.step(target.lift, delta) * run.paint.textSize *
            (if (timing.emphasized) 2f else 1f) else 0f
        val springGlow = state.glow.step(glowTarget, delta).coerceIn(0f, 1f)
        // Keep spring smoothing, but do not let a short word develop a new glow peak
        // after its fill has finished. Emphasis follows the active letter's proximity.
        val glow = when {
            position >= timing.groupEndMs -> 0f
            !timing.emphasized && p >= .6f -> min(springGlow, target.glow)
            else -> springGlow
        }
        if (run.span.awaitingStart) return
        val front = SpicyLyricsCurves.fillProgress(timing, position) * (state.totalWidth + state.edge) - state.edge - run.offset
        if (run.rtl) {
            state.matrix.setScale(-1f, 1f)
            state.matrix.postTranslate(run.x + run.width - front, 0f)
        } else state.matrix.setTranslate(run.x + front, 0f)
        state.gradient.setLocalMatrix(state.matrix)
        run.paint.shader = state.gradient
        run.paint.clearShadowLayer()
        canvas.withSave {
            translate(0f, lift)
            scale(scale, scale, run.x + run.width / 2f, run.baseline)
            drawHalo(this, text, run, glow)
            if (!run.span.haloOnly) drawRunInk(text, run)
        }
    }

    private fun Canvas.drawRunInk(text: Spanned, run: Run) {
        drawTextRun(text, run.start, run.end, run.contextStart, run.contextEnd, run.x, run.baseline, run.rtl, run.paint)
    }

    private fun drawHalo(canvas: Canvas, text: CharSequence, run: Run, strength: Float) {
        run.halo.draw(
            canvas, text, run.start, run.end, run.contextStart, run.contextEnd,
            run.x, run.baseline, run.rtl, run.width,
            strength * if (run.span.timing.emphasized) 1.3f else 1f,
            view.lyricsGlowStyle, includeUserShadow = !run.span.haloOnly,
        )
    }
}
