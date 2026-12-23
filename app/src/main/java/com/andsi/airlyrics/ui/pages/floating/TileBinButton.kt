package com.andsi.airlyrics.ui.pages.floating

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.withSave
import com.andsi.airlyrics.R
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorIconOnAccent
import kotlin.math.sin

@SuppressLint("ViewConstructor")
internal class TileBinButton(private val host: MainUiHost) : View(host) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val body = Path().apply {
        moveTo(-10f, -6f)
        lineTo(-8.7f, 10f)
        quadTo(-8.4f, 14f, -4.5f, 14f)
        lineTo(4.5f, 14f)
        quadTo(8.4f, 14f, 8.7f, 10f)
        lineTo(10f, -6f)
        moveTo(-3.3f, -3.5f)
        lineTo(-3f, 8f)
        moveTo(3.3f, -3.5f)
        lineTo(3f, 8f)
    }
    private val lidOutline = Path().apply {
        moveTo(-13f, -9f)
        lineTo(13f, -9f)
        moveTo(-5f, -9f)
        lineTo(-4.2f, -12f)
        quadTo(-3.7f, -14f, -1.8f, -14f)
        lineTo(1.8f, -14f)
        quadTo(3.7f, -14f, 4.2f, -12f)
        lineTo(5f, -9f)
    }
    private var reveal = 0f
    private var slide: ValueAnimator? = null
    private var compression = 0f
    private var pressMotion: ValueAnimator? = null
    private var scrolling = false
    private val reappear = Runnable { present(active = false) }
    private var lidMotion: ValueAnimator? = null
    private var lid = 0f
    private var open = false
    private var impact = 0f
    private var bounce: ValueAnimator? = null

    init {
        contentDescription = host.getString(R.string.ui_tile_trash)
        isFocusable = true
        present(active = false, animate = false)
    }

    override fun setPressed(pressed: Boolean) {
        if (isPressed == pressed) return
        super.setPressed(pressed)
        pressMotion?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            compression = 0f
            invalidate()
            return
        }
        pressMotion = ValueAnimator.ofFloat(compression, if (pressed) 1f else 0f).apply {
            duration = if (pressed) 105 else 230
            if (!pressed) interpolator = OvershootInterpolator(2f)
            addUpdateListener {
                compression = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun hideForScroll() {
        if (hasFocus()) return
        removeCallbacks(reappear)
        postDelayed(reappear, 220)
        if (scrolling) return
        scrolling = true
        isClickable = false
        slideTo(-1f, ValueAnimator.areAnimatorsEnabled())
    }

    fun present(active: Boolean, animate: Boolean = ValueAnimator.areAnimatorsEnabled()) {
        removeCallbacks(reappear)
        scrolling = false
        isClickable = true
        slideTo(if (active) 1f else 0f, animate)
    }

    private fun slideTo(target: Float, animate: Boolean) {
        slide?.cancel()
        if (!animate || (reveal == target)) {
            applyReveal(target)
            return
        }
        val returningFromScroll = (target == 0f) && (reveal < 0f)
        slide = ValueAnimator.ofFloat(reveal, target).apply {
            duration = when (target) {
                -1f -> 145
                0f -> if (returningFromScroll) 260 else 235
                else -> 265
            }
            if (returningFromScroll) {
                interpolator = DecelerateInterpolator()
            } else if (target >= 0f) {
                interpolator = OvershootInterpolator(1.2f)
            }
            if ((target == 0f) && (bounce?.isRunning == true)) startDelay = 105
            addUpdateListener { applyReveal(it.animatedValue as Float) }
            start()
        }
    }

    private fun applyReveal(value: Float) {
        reveal = value
        alpha = if (value < 0f) .68f * (1f + value) else .68f + (.32f * value.coerceAtMost(1f))
        invalidate()
    }

    fun setLid(raised: Boolean) {
        if (open == raised) return
        open = raised
        lidMotion?.cancel()
        val end = if (raised) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            lid = end
            invalidate()
            return
        }
        lidMotion = ValueAnimator.ofFloat(lid, end).apply {
            duration = if (raised) 195 else 240
            interpolator = OvershootInterpolator(if (raised) 1.1f else 1.65f)
            addUpdateListener {
                lid = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun receive(force: Float) {
        setLid(raised = false)
        if (!ValueAnimator.areAnimatorsEnabled()) return
        bounce?.cancel()
        bounce = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 330
            interpolator = null
            addUpdateListener {
                val t = it.animatedFraction
                impact = sin(t * 3 * Math.PI).toFloat() * (1 - t) * (1 - t) * (.19f + (.13f * force))
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val edge = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1f else 1f
        val expansion = reveal.coerceAtLeast(0f)
        val travel = expansion * (1f - expansion)
        val radius = 20f + (7f * expansion)
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(width / 64f, height / 64f)
        val offset = (27f * (1f - reveal)) - (3f * compression)
        canvas.translate(edge * offset, 0f)
        val stretch = (.24f * travel) - (.08f * compression)
        canvas.scale(1f + stretch, 1f - (stretch * .7f))
        paint.style = Paint.Style.FILL
        paint.color = host.colorAccent
        canvas.drawCircle(0f, 0f, radius, paint)

        canvas.translate(-edge * 6.5f * (1f - expansion), 1.5f * lid)
        val size = .54f + (.46f * expansion)
        canvas.scale(size, size)
        canvas.rotate(edge * ((-21f * travel) + (4f * compression)))
        canvas.scale(1f + impact, 1f - impact, 0f, 14f)
        paint.color = host.colorIconOnAccent
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.8f - (.55f * expansion)
        canvas.drawPath(body, paint)
        canvas.withSave {
            rotate(-31f * lid, -10f, -9f)
            drawPath(lidOutline, paint)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(reappear)
        pressMotion?.cancel()
        compression = 0f
        lidMotion?.cancel()
        bounce?.cancel()
        impact = 0f
        lid = 0f
        open = false
        present(active = false, animate = false)
        super.onDetachedFromWindow()
    }
}
