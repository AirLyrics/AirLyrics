package com.andsi.airlyrics.ui.pages.floating

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.graphics.withSave
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.components.SettingTileLayout
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

@SuppressLint("ViewConstructor")
internal class TileDragLayer(
    private val scope: FloatingPageScope,
    private val page: View,
    private val bin: TileBinButton,
    private val store: (SettingTileLayout) -> Unit,
) : View(scope.host), SettingTileLayout.TileDrag {
    private val config = ViewConfiguration.get(context)
    private val pxPerDp = resources.displayMetrics.density
    private val location = IntArray(2)
    private var originX = 0f
    private var originY = 0f
    private var dock = 0f
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22000000 }
    private val radius = scope.host.dp(AirUiTokens.Radius.Card).toFloat()
    private var downX = 0f
    private var downY = 0f
    private var x = 0f
    private var y = 0f
    private var scale = 1f
    private var angle = 0f
    private var stretch = 0f
    private var hovering = false
    private var tile: SettingTileLayout? = null
    private var velocity: VelocityTracker? = null
    private var motion: ValueAnimator? = null
    private var swayStart = 0f
    private var pullStart = 0f
    private val sway = ValueAnimator.ofFloat(1f, 0f).apply {
        startDelay = 32
        duration = 360
        interpolator = OvershootInterpolator(3.2f)
        addUpdateListener {
            val factor = it.animatedValue as Float
            angle = swayStart * factor
            stretch = pullStart * factor
            invalidate()
        }
    }
    private enum class Stage { HELD, DRAGGING, RETURNING, DROPPING }
    private var stage = Stage.HELD
    val busy get() = tile != null
    private val targetX get() = bin.left + (bin.width / 2f)
    private val targetY get() = bin.top + (bin.height / 2f)
    private val animated get() = ValueAnimator.areAnimatorsEnabled()

    init {
        visibility = INVISIBLE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun hold(tile: SettingTileLayout): Boolean {
        if (busy || (scope.panelPresentation != null) || !tile.isShown) return false
        this.tile = tile
        stage = Stage.HELD
        tile.parent.requestDisallowInterceptTouchEvent(true)
        scope.panelBackCallback?.isEnabled = true
        getLocationOnScreen(location)
        downX -= location[0]
        downY -= location[1]
        val start = IntArray(2)
        tile.getLocationOnScreen(start)
        originX = (start[0] - location[0]).toFloat()
        originY = (start[1] - location[1]).toFloat()
        x = downX
        y = downY
        velocity = VelocityTracker.obtain()
        visibility = VISIBLE
        tile.showPanelHint(0f, 0f, scrollAllowed = false)
        bin.present(active = true)
        if ((Build.VERSION.SDK_INT >= 31) && page.isHardwareAccelerated) {
            page.setRenderEffect(RenderEffect.createBlurEffect(5 * pxPerDp, 5 * pxPerDp, Shader.TileMode.CLAMP))
        }
        if (animated) {
            motion = ValueAnimator.ofFloat(tile.scaleX, 1.08f).apply {
                duration = 230
                interpolator = OvershootInterpolator(2f)
                addUpdateListener {
                    scale = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        return true
    }

    override fun touch(tile: SettingTileLayout, event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            finish()
            downX = event.rawX
            downY = event.rawY
            return
        }
        if (this.tile !== tile) return
        val tracker = velocity ?: return
        tracker.addMovement(event)
        tracker.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
        val vx = tracker.xVelocity
        val vy = tracker.yVelocity
        val px = event.rawX - location[0]
        val py = event.rawY - location[1]
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (stage == Stage.HELD) {
                    if (hypot(px - downX, py - downY) <= config.scaledTouchSlop) return
                    stage = Stage.DRAGGING
                    clearBlur()
                    tile.setPanelHint(scope.nextTileHint(), animateReplacement = false)
                    tile.showPanelHint(0f, 1f, scrollAllowed = true)
                }
                val distance = hypot(targetX - px, targetY - py)
                val approach = (1.8f - (distance / bin.width)).coerceIn(0f, 1f)
                dock = approach * approach * (3 - (2 * approach))
                x = px + ((targetX - px) * dock)
                y = py + ((targetY - bin.height - py) * dock)
                if (animated) swing(vx, vy)
                val inside = inTarget(px, py)
                if (inside != hovering) {
                    hovering = inside
                    bin.setLid(inside)
                    if (inside) bin.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                if (stage == Stage.HELD) {
                    finish()
                    tile.readAfterHold()
                } else {
                    val drop = inTarget(px, py) || thrownAtBin(targetX - px, targetY - py, vx, vy)
                    release(drop, vx, vy)
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelHold()
        }
    }

    private fun inTarget(px: Float, py: Float) = hypot(targetX - px, targetY - py) <= (bin.width * .82f)

    private fun thrownAtBin(dx: Float, dy: Float, vx: Float, vy: Float): Boolean {
        val speed = hypot(vx, vy)
        if (speed < (850f * pxPerDp)) return false
        val forward = ((dx * vx) + (dy * vy)) / speed
        val miss = abs((dx * vy) - (dy * vx)) / speed
        return forward > 0 && forward < (speed * .55f) && miss < (bin.width * .65f) + (forward * .13f)
    }

    private fun swing(vx: Float, vy: Float) {
        val next = (vx / (160f * pxPerDp)).coerceIn(-16f, 16f)
        val strain = ((abs(vx) - abs(vy)) / (30000f * pxPerDp)).coerceIn(-.1f, .1f)
        sway.cancel()
        angle += (next - angle) * .32f
        stretch += (strain - stretch) * .32f
        swayStart = angle
        pullStart = stretch
        sway.start()
    }

    fun cancelHold(): Boolean {
        if (!busy) return false
        if (stage == Stage.DRAGGING) release(drop = false, 0f, 0f) else finish()
        return true
    }

    private fun release(drop: Boolean, vx: Float, vy: Float) {
        velocity?.recycle()
        velocity = null
        motion?.cancel()
        sway.cancel()
        bin.setLid(drop)
        stage = if (drop) Stage.DROPPING else Stage.RETURNING
        if (!animated) {
            finish()
            return
        }
        val startX = x
        val startY = y
        val startDock = dock
        val startAngle = angle
        val startScale = scale
        val startStretch = stretch
        val endX = if (drop) targetX else downX
        val endY = if (drop) targetY else downY
        val force = min(1f, hypot(vx, vy) / (4000f * pxPerDp))
        val reach = min(1f, hypot(startX - endX, startY - endY) / (350f * pxPerDp))
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (drop) (270 + reach * 120 - force * 70).toLong() else 355
            interpolator = LinearInterpolator()
            addUpdateListener {
                val t = it.animatedFraction
                val u = 1f - t
                val progress = if (drop) t * t * (3 - 2 * t) else 1 - u * u * (1 - 3.7f * t)
                val inertia = t * u * u * .12f * reach
                x = startX + (endX - startX) * progress + vx * inertia
                y = startY + (endY - startY) * progress + vy * inertia
                dock = startDock + ((if (drop) 1f else 0f) - startDock) * progress
                if (drop) y -= t * u * pxPerDp * (180 + 180 * reach) * (1 - startDock)
                scale = startScale + ((if (drop) 0f else 1f) - startScale) * progress
                angle = startAngle * (1 - progress) + (if (drop) 36f + 45f * force else 0f) * progress
                stretch = startStretch * u
                invalidate()
            }
            doOnEnd {
                if (motion === it) {
                    if (drop) bin.receive(force)
                    finish()
                }
            }
            start()
        }
    }

    private fun clearBlur() {
        if (Build.VERSION.SDK_INT >= 31) page.setRenderEffect(null)
    }

    private fun finish() {
        val source = tile ?: return
        tile = null
        val previous = motion
        motion = null
        previous?.cancel()
        sway.cancel()
        velocity?.recycle()
        velocity = null
        clearBlur()
        source.parent?.requestDisallowInterceptTouchEvent(false)
        source.showPanelHint(1f, 0f, scrollAllowed = false)
        visibility = INVISIBLE
        hovering = false
        dock = 0f
        angle = 0f
        stretch = 0f
        scale = 1f
        bin.setLid(raised = false)
        bin.present(active = false)
        scope.panelBackCallback?.isEnabled = false
        if (stage == Stage.DROPPING) store(source)
    }

    override fun onDetachedFromWindow() {
        finish()
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) finish()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (oldw > 0) finish()
    }

    override fun onDraw(canvas: Canvas) {
        val source = tile ?: return
        if (stage == Stage.HELD) canvas.drawColor(0x24000000)
        canvas.withSave {
            if ((stage == Stage.DROPPING) && (y > targetY - bin.height) && (scale < .8f)) {
                clipRect(0f, 0f, width.toFloat(), targetY - 9 * pxPerDp)
            }
            translate(x, y)
            rotate(angle)
            val fit = bin.width * .92f / maxOf(source.width, source.height)
            val size = scale * (1 + ((fit - 1) * dock))
            scale(size * (1 + stretch), size * (1 - stretch))
            translate(
                (originX - downX) * (1 - dock) - source.width * dock / 2,
                (originY - downY) * (1 - dock) - source.height * dock / 2,
            )
            val depth = 5f * pxPerDp
            drawRoundRect(0f, depth, source.width.toFloat(), source.height + depth, radius, radius, shadow)
            source.background.draw(this)
            source.drawOriginalContents(this)
        }
    }
}
