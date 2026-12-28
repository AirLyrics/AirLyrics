package com.andsi.airlyrics.floating

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import android.view.Gravity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.text.Layout
import android.text.Spanned
import android.text.SpannedString
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.withSave
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import kotlin.math.roundToInt

/**
 * Lets the renderer animate lyric glyphs without transforming the floating bubble itself.
 *
 * A TextView draws its background before [onDraw], so applying the transition only while
 * delegating to TextView's content drawing keeps the background fully visible and stationary.
 */
internal class FloatingLyricsTextView @JvmOverloads constructor(
    context: Context,
    private val preview: Boolean = false,
) : AppCompatTextView(context),
    LyricsTextAnimationTarget {

    internal var lyricsGlowStyle = LyricsGlowStyle()
        private set

    internal fun updateLyricsGlow(style: LyricsGlowStyle) {
        val normalized = style.normalized()
        if (lyricsGlowStyle == normalized) return
        val previousInset = spicyInset()
        if (lyricsGlowStyle.enabled != normalized.enabled) {
            preparedLayout = null
            playbackSpanText = null
        }
        lyricsGlowStyle = normalized
        if (previousInset != spicyInset()) requestLayout()
        invalidate()
    }

    internal var previewEffectsVisible = !preview
        private set
    internal var onPreviewVisibilityChanged: ((Boolean) -> Unit)? = null

    private var previewInterlude: CharSequence? = null
    private var previewInterludeLayout: StaticLayout? = null

    internal fun setPreviewInterlude(dots: CharSequence?) {
        if (previewInterlude === dots) return
        previewInterlude = dots
        previewInterludeLayout = null
        invalidate()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        previewInterlude?.let { info.text = it }
    }

    internal fun syncPreviewVisibility(visible: Boolean) {
        if (!preview || previewEffectsVisible == visible) return
        previewEffectsVisible = visible
        onPreviewVisibilityChanged?.invoke(visible)
        resetSpicyDrawing()
        cancelLyricsTextAnimation()
        setLyricsTextAlpha(REST_ALPHA)
        updateSpicyPlayback(spicyPosition, spicyPlaying)
    }

    private val spicyDrawing = SpicyLyricsDrawing(this)
    private val spicyLineDrawing = SpicyLineDrawing(this)
    // SpannedString freezes span membership. The animated and haloOnly flags are immutable too.
    private var playbackSpanText: SpannedString? = null
    private var activeSpanText: SpannedString? = null
    private var spicyLineActive = false
    private var spicyEffectsActive = false
    private var lineScaleInset = 0
    private val spicyBasePaint = TextPaint()
    private var preparedLayout: Layout? = null
    private var preparedText: Spanned? = null
    private var preparedTextColor = 0
    private var spicyPosition: (() -> Long)? = null
    private var spicyPlaying = false
    private var spicyRequestedPosition: Long? = null
    private val spicyVisibleRect = android.graphics.Rect()
    private enum class PendingFrame { NONE, ANIMATION, OFFSCREEN }

    private val spicyFrame = object : Runnable {
        private var pending = PendingFrame.NONE

        fun schedule(active: Boolean) {
            // A delayed visibility check must yield to an immediate playback update.
            if (active && pending == PendingFrame.ANIMATION) return
            if (pending != PendingFrame.NONE) removeCallbacks(this)
            pending = if (active) PendingFrame.ANIMATION else PendingFrame.NONE
            if (active) postOnAnimation(this)
        }

        override fun run() {
            pending = PendingFrame.NONE
            if (!previewEffectsVisible || spicyPosition == null || !spicyPlaying || !isShown || windowVisibility != VISIBLE || !isAttachedToWindow) return
            if (getLocalVisibleRect(spicyVisibleRect)) {
                invalidate()
                schedule(true)
            } else if (postDelayed(this, 300L)) {
                pending = PendingFrame.OFFSCREEN
            }
        }
    }

    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) {
        playbackSpanText = null
        activeSpanText = null
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
    }

    internal fun hasSpicyPlaybackSpans(): Boolean {
        val current = text as? Spanned ?: return false
        if (current === activeSpanText) return true
        val active = current.getSpans(0, current.length, SpicyLyricsSpan::class.java).isNotEmpty() ||
            current.getSpans(0, current.length, SpicyLineSpan::class.java).isNotEmpty()
        if (active) activeSpanText = current as? SpannedString
        return active
    }

    internal fun updateSpicyPlayback(position: (() -> Long)?, playing: Boolean) {
        val timedText = if (position != null) text as? Spanned else null
        var layoutChanged = false
        if (timedText == null || timedText !== playbackSpanText) {
            val lineSpans = timedText?.getSpans(0, timedText.length, SpicyLineSpan::class.java)
            val lineActive = lineSpans?.any { it.animated } == true
            val effectsActive = timedText != null && (
                !lineSpans.isNullOrEmpty() || lyricsGlowStyle.enabled ||
                    timedText.getSpans(0, timedText.length, SpicyLyricsSpan::class.java).any { !it.haloOnly }
                )
            layoutChanged = lineActive != spicyLineActive || effectsActive != spicyEffectsActive
            spicyLineActive = lineActive
            spicyEffectsActive = effectsActive
            playbackSpanText = timedText as? SpannedString
        }
        val effectsActive = spicyEffectsActive
        val requestedPosition = position?.invoke()
        val needsRedraw = layoutChanged || playing != spicyPlaying || requestedPosition != spicyRequestedPosition
        spicyRequestedPosition = requestedPosition
        spicyPosition = position
        spicyPlaying = playing
        spicyFrame.schedule(
            position != null && effectsActive && previewEffectsVisible && playing && isShown &&
                windowVisibility == VISIBLE && isAttachedToWindow,
        )
        if (position == null) resetSpicyDrawing()
        if (layoutChanged) requestLayout()
        if (needsRedraw) invalidate()
    }

    private fun spicyInset(): Int = if (preview || spicyEffectsActive) maxOf(
        kotlin.math.ceil(textSize * .24f).toInt(),
        LyricsHalo.outset(textSize, if (preview) PREVIEW_GLOW_SPACE else lyricsGlowStyle),
    ) else 0
    override fun getCompoundPaddingLeft() = super.getCompoundPaddingLeft() + spicyInset() + if (spicyLineActive) lineScaleInset else 0
    override fun getCompoundPaddingRight() = super.getCompoundPaddingRight() + spicyInset() + if (spicyLineActive) lineScaleInset else 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        lineScaleInset = if (spicyLineActive) kotlin.math.ceil(
            (MeasureSpec.getSize(widthMeasureSpec) - super.getCompoundPaddingLeft() - super.getCompoundPaddingRight())
                .coerceAtLeast(0) * .05f,
        ).toInt() else 0
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // TextView can reuse a BoringLayout instance after font or size changes.
        // Identity alone cannot tell the drawing caches that its paint/geometry changed.
        preparedLayout = null
        previewInterludeLayout = null
    }

    override fun getCompoundPaddingTop() = super.getCompoundPaddingTop() + spicyInset()
    override fun getCompoundPaddingBottom() = super.getCompoundPaddingBottom() + spicyInset()

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        // Called by TextView's constructor, before Kotlin fields are initialized.
        if (spicyPosition != null) updateSpicyPlayback(spicyPosition, spicyPlaying)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (spicyPosition != null) updateSpicyPlayback(spicyPosition, spicyPlaying)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSpicyPlayback(spicyPosition, spicyPlaying)
    }

    // Called inside onDraw: draw() would recurse and redraw the stationary bubble background.
    @android.annotation.SuppressLint("WrongCall")
    private fun drawLyrics(canvas: Canvas) {
        val position = spicyPosition
        val textLayout = layout
        val lyrics = text as? Spanned
        if (position == null || !previewEffectsVisible || textLayout == null || lyrics == null) {
            super.onDraw(canvas)
            return
        }
        val textColor = currentTextColor
        if (textLayout !== preparedLayout || lyrics !== preparedText || textColor != preparedTextColor) {
            spicyDrawing.prepare(textLayout, lyrics)
            spicyLineDrawing.prepare(textLayout, lyrics)
            preparedLayout = textLayout
            preparedText = lyrics
            preparedTextColor = textColor
        }
        val currentPosition = position()
        spicyDrawing.updateVisibility(currentPosition)
        // TextView may pass its own paint to CharacterStyle. The temporary ink mask
        // must not permanently clear the user's shadow (or leak transparent paint).
        spicyBasePaint.set(paint)
        try {
            super.onDraw(canvas)
        } finally {
            paint.set(spicyBasePaint)
        }
        val space = height - compoundPaddingTop - compoundPaddingBottom - textLayout.height
        val verticalOffset = when (gravity and Gravity.VERTICAL_GRAVITY_MASK) {
            Gravity.BOTTOM -> space
            Gravity.CENTER_VERTICAL -> space / 2
            else -> 0
        }.coerceAtLeast(0)
        canvas.withSave {
            translate(compoundPaddingLeft.toFloat(), (extendedPaddingTop + verticalOffset).toFloat())
            val now = SystemClock.uptimeMillis()
            spicyDrawing.draw(this, lyrics, currentPosition, now)
            spicyLineDrawing.draw(this, lyrics, currentPosition, now)
        }
    }

    internal var onWindowConfigurationChanged: (() -> Unit)? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        onWindowConfigurationChanged?.invoke()
    }

    private var lyricContentAlpha: Float = REST_ALPHA

    private var lyricAnimator: ValueAnimator? = null

    override fun cancelLyricsTextAnimation() {
        val animator = lyricAnimator ?: return
        lyricAnimator = null
        animator.cancel()
    }

    override fun setLyricsTextAlpha(alpha: Float) {
        lyricContentAlpha = alpha.coerceIn(0f, 1f)
        invalidate()
    }

    override fun animateLyricsTextToRest(
        durationMs: Long,
        interpolator: TimeInterpolator,
    ) {
        cancelLyricsTextAnimation()

        if (lyricContentAlpha == REST_ALPHA) return

        val animator = ValueAnimator.ofFloat(lyricContentAlpha, REST_ALPHA).apply {
            duration = durationMs
            this.interpolator = interpolator
            addUpdateListener { animation ->
                setLyricsTextAlpha(animation.animatedValue as Float)
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (lyricAnimator !== animation) return
                        lyricAnimator = null
                        setLyricsTextAlpha(REST_ALPHA)
                    }
                },
            )
        }
        lyricAnimator = animator
        animator.start()
    }

    private fun drawPreviewInterlude(canvas: Canvas, dots: CharSequence) {
        val lyricLayout = layout ?: return
        if (lyricLayout.width <= 0) return
        val dotLayout = previewInterludeLayout ?: StaticLayout.Builder
            .obtain(dots, 0, dots.length, TextPaint(paint), lyricLayout.width)
            .setAlignment(lyricLayout.alignment)
            .setIncludePad(includeFontPadding)
            .setTextDirection(
                if (lyricLayout.getParagraphDirection(0) < 0) TextDirectionHeuristics.RTL
                else TextDirectionHeuristics.LTR,
            )
            .build()
            .also { previewInterludeLayout = it }
        dotLayout.paint.color = currentTextColor

        val space = (height - extendedPaddingTop - extendedPaddingBottom - dotLayout.height).coerceAtLeast(0)
        val offset = when (gravity and Gravity.VERTICAL_GRAVITY_MASK) {
            Gravity.BOTTOM -> space
            Gravity.CENTER_VERTICAL -> space / 2
            else -> 0
        }
        canvas.translate(compoundPaddingLeft.toFloat(), (extendedPaddingTop + offset).toFloat())
        dotLayout.draw(canvas)
    }

    override fun onDraw(canvas: Canvas) {
        val dots = previewInterlude
        if ((dots == null) && (lyricContentAlpha <= 0f)) return

        canvas.withSave {
            clipRect(0, 0, width, height)
            if (dots != null) {
                drawPreviewInterlude(this, dots)
            } else if (lyricContentAlpha >= REST_ALPHA) {
                drawLyrics(this)
            } else {
                val layerSaveCount = saveLayerAlpha(
                    0f,
                    0f,
                    width.toFloat(),
                    height.toFloat(),
                    (lyricContentAlpha * 255f).roundToInt(),
                )
                drawLyrics(this)
                restoreToCount(layerSaveCount)
            }
        }
    }

    private fun resetSpicyDrawing() {
        playbackSpanText = null
        preparedLayout = null
        preparedText = null
        spicyDrawing.reset()
        spicyLineDrawing.reset()
    }

    override fun onDetachedFromWindow() {
        activeSpanText = null
        spicyFrame.schedule(false)
        resetSpicyDrawing()
        cancelLyricsTextAnimation()
        setLyricsTextAlpha(REST_ALPHA)
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private companion object {
        val PREVIEW_GLOW_SPACE = LyricsGlowStyle(spreadPercent = LyricsGlowStyle.MAX_SPREAD_PERCENT)
        const val REST_ALPHA = 1f
    }
}

internal interface LyricsTextAnimationTarget {
    fun cancelLyricsTextAnimation()

    fun setLyricsTextAlpha(alpha: Float)

    fun animateLyricsTextToRest(durationMs: Long, interpolator: TimeInterpolator)
}
