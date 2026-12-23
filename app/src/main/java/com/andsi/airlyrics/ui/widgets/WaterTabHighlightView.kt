package com.andsi.airlyrics.ui.widgets

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

internal val mainTabInterpolator = PathInterpolator(0.77f, 0f, 0.175f, 1f)

class WaterTabHighlightView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {
    constructor(context: Context, accentColor: Int) : this(context, null, 0) {
        setAccentColor(accentColor)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.TRANSPARENT }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.TRANSPARENT }
    private val drawn = RectF()
    private val inner = RectF()
    private val start = RectF()
    private val target = RectF()
    private val requested = RectF()
    private var animator: ValueAnimator? = null
    private var vertical = false
    var hasPosition = false
        private set
    var isAnimating = false
        private set

    fun setAccentColor(color: Int) {
        if (paint.color == color) return
        paint.color = color
        glowPaint.color = color
        glowPaint.alpha = 54
        invalidate()
    }

    internal fun grabBounds(x: Float, y: Float): RectF? {
        if (!hasPosition || !drawn.contains(x, y)) return null
        val radius = minOf(drawn.width(), drawn.height()) / 2f
        val dx = (abs(x - drawn.centerX()) - ((drawn.width() / 2f) - radius)).coerceAtLeast(0f)
        val dy = (abs(y - drawn.centerY()) - ((drawn.height() / 2f) - radius)).coerceAtLeast(0f)
        return if ((dx * dx) + (dy * dy) <= (radius * radius)) RectF(drawn) else null
    }

    internal fun dragTo(origin: RectF, dx: Float): Float {
        stopAnimator()
        isAnimating = false
        drawn.set(origin)
        drawn.offset(dx, 0f)
        fitInView(drawn)
        invalidate()
        return drawn.centerX()
    }

    fun moveTo(
        targetCenterX: Float,
        targetCenterY: Float,
        targetWidth: Float,
        targetHeight: Float,
        animate: Boolean,
        vertical: Boolean = false,
    ) {
        val bounds = RectF(
            targetCenterX - targetWidth / 2f, targetCenterY - targetHeight / 2f,
            targetCenterX + targetWidth / 2f, targetCenterY + targetHeight / 2f,
        )
        if (!prepareMove(bounds, animate, vertical, keepRunning = true)) return
        val running = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 250L
            interpolator = LinearInterpolator()
            addUpdateListener { drawProgress(it.animatedFraction) }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animator !== animation) return
                        animator = null
                        drawProgress(1f)
                    }
                },
            )
        }
        animator = running
        running.start()
    }

    internal fun prepareMove(
        bounds: RectF,
        animate: Boolean,
        vertical: Boolean,
        keepRunning: Boolean = false,
    ): Boolean {
        if ((width <= 0 || height <= 0) || bounds.isEmpty) return false

        requested.set(bounds)
        fitInView(requested)
        if (keepRunning && animate && animator?.isRunning == true && target == requested && this.vertical == vertical) {
            return false
        }
        stopAnimator()
        target.set(requested)
        if (!hasPosition || !animate || !ValueAnimator.areAnimatorsEnabled() || drawn == target) {
            drawn.set(target)
            hasPosition = true
            isAnimating = false
            invalidate()
            return false
        }

        start.set(drawn)
        this.vertical = vertical
        isAnimating = true
        return true
    }

    // Motion Prompt #057 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#057
    internal fun drawProgress(fraction: Float) {
        if (!isAnimating) return
        interpolateTabBounds(drawn, start, target, fraction, vertical)
        if (fraction >= 1f) isAnimating = false
        fitInView(drawn)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasPosition || drawn.isEmpty) return

        val radius = drawn.height().coerceAtLeast(2f) / 2f
        canvas.drawRoundRect(drawn, radius, radius, glowPaint)
        val inset = resources.displayMetrics.density * 2f
        inner.set(drawn)
        inner.inset(inset, inset)
        if (!inner.isEmpty) {
            val innerRadius = (radius - inset).coerceAtLeast(1f)
            canvas.drawRoundRect(inner, innerRadius, innerRadius, paint)
        }
    }

    override fun onDetachedFromWindow() {
        stopAnimator()
        isAnimating = false
        super.onDetachedFromWindow()
    }

    private fun stopAnimator() {
        animator?.let {
            it.removeAllListeners()
            it.removeAllUpdateListeners()
            it.cancel()
        }
        animator = null
    }

    private fun fitInView(rect: RectF) {
        val inset = (resources.displayMetrics.density * 8f).coerceAtMost(width / 2f)
        val right = width - inset
        if (rect.width() > right - inset) {
            rect.left = inset
            rect.right = right
        }
        if (rect.height() > height) {
            rect.top = 0f
            rect.bottom = height.toFloat()
        }
        val dx = rect.left.coerceIn(inset, (right - rect.width()).coerceAtLeast(inset)) - rect.left
        val dy = rect.top.coerceIn(0f, (height - rect.height()).coerceAtLeast(0f)) - rect.top
        rect.offset(dx, dy)
    }
}

internal fun interpolateTabBounds(
    drawn: RectF,
    start: RectF,
    target: RectF,
    fraction: Float,
    vertical: Boolean = false,
) {
    if (fraction <= 0f || fraction >= 1f) {
        drawn.set(if (fraction <= 0f) start else target)
        return
    }
    val delta = if (vertical) target.centerY() - start.centerY() else target.centerX() - start.centerX()
    val direction = when {
        abs(delta) < 0.5f -> 0
        delta > 0f -> 1
        else -> -1
    }
    val progress = mainTabInterpolator.getInterpolation(fraction)
    val lead = if (direction == 0) progress else ease(fraction / 0.88f)
    val trail = if (direction == 0) progress else ease((fraction - 0.12f) / 0.88f)
    val near = if (direction > 0) trail else lead
    val far = if (direction > 0) lead else trail
    val compression = if (direction == 0) 1f else 1f - 0.15f * sin(fraction * PI).toFloat()

    if (vertical) {
        val center = interpolate(start.centerX(), target.centerX(), progress)
        val radius = interpolate(start.width(), target.width(), progress) * compression / 2f
        drawn.set(
            center - radius, interpolate(start.top, target.top, near),
            center + radius, interpolate(start.bottom, target.bottom, far),
        )
    } else {
        val center = interpolate(start.centerY(), target.centerY(), progress)
        val radius = interpolate(start.height(), target.height(), progress) * compression / 2f
        drawn.set(
            interpolate(start.left, target.left, near), center - radius,
            interpolate(start.right, target.right, far), center + radius,
        )
    }
}

private fun interpolate(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction

private fun ease(fraction: Float): Float = mainTabInterpolator.getInterpolation(fraction.coerceIn(0f, 1f))
