package com.andsi.airlyrics.app.render

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withSave
import androidx.core.view.allViews
import androidx.core.view.doOnPreDraw
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.AirUiTokens.Motion
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.navigation.SettingsNavigation
import com.andsi.airlyrics.ui.navigation.SettingsNavigationDirection
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import com.andsi.airlyrics.ui.theme.colorBackground
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorStroke
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Motion Prompt #137 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#137
// Motion Prompt #005 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#005
internal class SettingsPageTransition {
    private val enterEase = EntranceMotion.ease
    private val exitEase = DecelerateInterpolator(1.15f)
    private var animator: ValueAnimator? = null
    private var outgoing: View? = null
    private var incoming: View? = null
    private var touchShield: View? = null
    private var incomingBackground: Drawable? = null
    private var incomingClip: Rect? = null

    fun start(
        container: FrameLayout,
        outgoing: View,
        incoming: View,
        route: SettingsNavigation,
        @ColorInt surfaceColor: Int,
        dp: (Int) -> Int,
    ) {
        val firstLevel = route.depth == 1
        val durationMs = 240L
        val exitMs = 120L
        val slideDistance = dp(8).toFloat()
        val recessedScale = if (firstLevel) 0.985f else 0.99f
        val forward = if (container.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
        val pushing = route.direction == SettingsNavigationDirection.PUSH
        val revealFromRight = pushing == (forward > 0f)
        val pageWidth = container.width
        val pageHeight = container.height
        val initialReveal = (pageWidth * 0.25f).roundToInt()

        fun reveal(progress: Float) {
            val visibleWidth = initialReveal + ((pageWidth - initialReveal) * progress).roundToInt()
            incoming.clipBounds = if (revealFromRight) {
                Rect(pageWidth - visibleWidth, 0, pageWidth, pageHeight)
            } else {
                Rect(0, 0, visibleWidth, pageHeight)
            }
        }

        val outgoingStartAlpha = outgoing.alpha
        val outgoingStartX = outgoing.translationX
        val outgoingStartScale = outgoing.scaleX
        val outgoingEndX = if (pushing) -forward * slideDistance else forward * slideDistance
        val outgoingEndScale = if (pushing) recessedScale else 1f
        val incomingStartX = if (pushing) forward * slideDistance else -forward * slideDistance
        val incomingStartScale = if (pushing) 1f else recessedScale

        outgoing.findFocus()?.clearFocus()
        outgoing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val shield = View(container.context).apply {
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        container.addView(
            shield,
            container.indexOfChild(incoming),
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        this.outgoing = outgoing
        touchShield = shield
        this.incoming = incoming
        incomingBackground = incoming.background
        incomingClip = incoming.clipBounds?.let(::Rect)
        incoming.setBackgroundColor(surfaceColor)
        reveal(0f)
        incoming.translationX = incomingStartX
        incoming.scaleX = incomingStartScale
        incoming.scaleY = incomingStartScale
        incoming.alpha = 1f

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { animation ->
                if (animator !== animation) return@addUpdateListener
                val elapsed = (animation.animatedValue as Float) * durationMs
                val exit = exitEase.getInterpolation((elapsed / exitMs).coerceIn(0f, 1f))
                val enter = enterEase.getInterpolation((elapsed / durationMs).coerceIn(0f, 1f))
                reveal(exit)
                if (elapsed < exitMs) {
                    outgoing.alpha = outgoingStartAlpha * (1f - exit)
                    outgoing.translationX = outgoingStartX + ((outgoingEndX - outgoingStartX) * exit)
                    val scale = outgoingStartScale + ((outgoingEndScale - outgoingStartScale) * exit)
                    outgoing.scaleX = scale
                    outgoing.scaleY = scale
                } else {
                    removeRetiring()
                }
                incoming.translationX = incomingStartX * (1f - enter)
                val scale = incomingStartScale + ((1f - incomingStartScale) * enter)
                incoming.scaleX = scale
                incoming.scaleY = scale
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animator !== animation) return
                        removeRetiring()
                        settleIncoming()
                        animator = null
                    }
                },
            )
            start()
        }
    }

    fun cancel(settleIncoming: Boolean = true) {
        animator?.let {
            it.removeAllUpdateListeners()
            it.removeAllListeners()
            it.cancel()
        }
        animator = null
        removeRetiring()
        if (settleIncoming) {
            settleIncoming()
        } else {
            restoreIncomingSurface()
            incoming = null
        }
    }

    private fun settleIncoming() {
        incoming?.apply {
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
        }
        restoreIncomingSurface()
        incoming = null
    }

    private fun restoreIncomingSurface() {
        incoming?.background = incomingBackground
        incoming?.clipBounds = incomingClip
        incomingBackground = null
        incomingClip = null
    }

    private fun removeRetiring() {
        outgoing?.let { (it.parent as? ViewGroup)?.removeView(it) }
        touchShield?.let { (it.parent as? ViewGroup)?.removeView(it) }
        outgoing = null
        touchShield = null
    }
}

internal class SettingsMotionLayout(context: Context) : FrameLayout(context) {
    var motion: SettingsCardMotion? = null
    var durationMs = Motion.SettingsCardTouchMs
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            durationMs = if (event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                event.isFromSource(InputDevice.SOURCE_TOUCHPAD)) Motion.SettingsCardPointerMs
            else Motion.SettingsCardTouchMs
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        durationMs = Motion.SettingsCardKeyboardMs
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchDraw(canvas: Canvas) {
        val active = motion
        if (active == null || !active.draw(canvas)) super.dispatchDraw(canvas)
    }

    fun drawPage(canvas: Canvas, page: View) {
        if (page.alpha > 0f) drawChild(canvas, page, drawingTime)
    }
}

internal class SettingsCardMotion(
    private val container: SettingsMotionLayout,
    private val home: View,
    private val detail: View,
    val category: SettingsSubPage,
    host: MainUiHost,
    opening: Boolean,
    initial: Float,
) {
    private val cardColor = host.colorCard
    private val pageColor = host.colorBackground
    private val strokeColor = host.colorStroke
    private val strokeWidth = host.dp(AirUiTokens.Stroke.Hairline)
    private val radius = host.dp(AirUiTokens.Radius.Card).toFloat()
    private var reduced = !ValueAnimator.areAnimatorsEnabled()
    private val clip = Path()
    private val bounds = RectF()
    private val start = Rect()
    private val titles = mutableListOf<MovingTitle>()
    private val card = home.allViews.firstOrNull { it.transitionName == category.name }
    private val surface = card?.background?.constantState?.newDrawable()?.mutate() as? GradientDrawable
    private val heading = detail.heading(category)
    private val back = detail.heading(SettingsSubPage.HOME)
    private var clock: ValueAnimator? = null
    private var fadeFrame: Runnable? = null
    private var measured = false
    private var gestureStart: Float? = null
    private var toDetail = opening
    var progress = initial
        private set

    private fun View.heading(page: SettingsSubPage) =
        allViews.filterIsInstance<TextView>().firstOrNull { it.transitionName == page.name }

    fun start(gesture: Boolean = false) {
        container.motion = this
        if (gesture) gestureStart = progress
        setActivePage()
        container.doOnPreDraw {
            if (container.motion !== this) return@doOnPreDraw
            if (!reduced && !measure()) reduced = true
            measured = true
            apply(progress)
            if (gestureStart == null) animate()
        }
    }

    private fun measure(): Boolean {
        val source = card ?: return false
        if (surface == null) return false
        val target = heading ?: return false
        val title = source.allViews.filterIsInstance<TextView>().firstOrNull { it.text == target.text } ?: return false
        if (!title.getGlobalVisibleRect(Rect()) || !target.getGlobalVisibleRect(Rect())) return false
        if (title.lineCount != 1 || target.lineCount != 1) return false
        source.getDrawingRect(start)
        container.offsetDescendantRectToMyCoords(source, start)
        titles.add(MovingTitle(title, target))
        val previous = home.heading(SettingsSubPage.HOME)
        if (previous != null && back != null && previous.getGlobalVisibleRect(Rect())) {
            titles.add(MovingTitle(previous, back))
        }
        return true
    }

    private fun setActivePage() {
        val active = if (toDetail) detail else home
        val retiring = if (toDetail) home else detail
        retiring.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        active.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (container.getChildAt(container.childCount - 1) !== active) active.bringToFront()
    }

    fun beginBack() {
        stopClock()
        gestureStart = progress
    }

    fun seekBack(fraction: Float) {
        val origin = gestureStart ?: return
        apply(origin * (1f - fraction.coerceIn(0f, 1f)))
    }

    fun cancelBack() {
        if (gestureStart != null) settle(opening = true)
    }

    fun settle(opening: Boolean) {
        gestureStart = null
        toDetail = opening
        setActivePage()
        if (measured) animate()
    }

    private fun animate() {
        stopClock()
        val origin = progress
        val target = if (toDetail) 1f else 0f
        val distance = abs(target - origin)
        if (distance == 0f) {
            finish()
            return
        }
        if (reduced) {
            val frame = object : Runnable {
                private var began = -1L
                override fun run() {
                    if (fadeFrame !== this) return
                    val now = SystemClock.uptimeMillis()
                    if (began < 0L) began = now
                    val fraction = ((now - began) / (Motion.SettingsCardFadeMs * distance)).coerceAtMost(1f)
                    apply(origin + ((target - origin) * fraction))
                    if (fraction == 1f) finish() else container.postOnAnimation(this)
                }
            }
            fadeFrame = frame
            container.postOnAnimation(frame)
        } else {
            val animator = ValueAnimator.ofFloat(origin, target).apply {
                duration = (container.durationMs * distance).roundToLong().coerceAtLeast(1L)
                interpolator = PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener { apply(it.animatedValue as Float) }
                doOnEnd { if (clock === it) finish() }
            }
            clock = animator
            animator.start()
        }
    }

    private fun apply(value: Float) {
        progress = value
        if (!measured) return
        if (!reduced) {
            val endpoint = value == 0f || value == 1f
            titles.forEach { it.showEndpoints(endpoint) }
            card?.background?.alpha = if (endpoint) 255 else 0
        }
        home.alpha = if (reduced) 1f - value else (1f - value / 0.30f).coerceAtLeast(0f)
        detail.alpha = if (reduced) value else ((value - 0.5f) * 2f).coerceAtLeast(0f)
        container.invalidate()
    }

    fun draw(canvas: Canvas): Boolean {
        if (!measured || reduced || progress == 0f || progress == 1f) return false
        val p = progress
        val rest = 1f - p
        val shape = surface ?: return false
        bounds.left = start.left * rest
        bounds.top = start.top * rest
        bounds.right = (start.right * rest) + (container.width * p)
        bounds.bottom = (start.bottom * rest) + (container.height * p)
        val corner = radius * rest
        clip.rewind()
        clip.addRoundRect(bounds, corner, corner, Path.Direction.CW)
        if (home.alpha > 0f) canvas.withSave {
            clipOutPath(clip)
            container.drawPage(this, home)
        }
        shape.setBounds(
            bounds.left.roundToInt(), bounds.top.roundToInt(),
            bounds.right.roundToInt(), bounds.bottom.roundToInt(),
        )
        shape.cornerRadius = corner
        shape.setColor(ColorUtils.blendARGB(cardColor, pageColor, p))
        shape.setStroke(strokeWidth, ColorUtils.blendARGB(strokeColor, pageColor, p))
        shape.draw(canvas)
        canvas.withSave {
            clipPath(clip)
            if (home.alpha > 0f && card != null) {
                translate(start.left.toFloat(), start.top.toFloat())
                val layer = saveLayerAlpha(
                    0f, 0f, card.width.toFloat(), card.height.toFloat(),
                    (home.alpha * 255).roundToInt(),
                )
                card.draw(this)
                restoreToCount(layer)
            } else if (detail.alpha > 0f) {
                translate(0f, titles.first().verticalDistance * rest)
                container.drawPage(this, detail)
            }
        }
        titles.forEach { it.draw(canvas, p) }
        return true
    }

    private fun stopClock() {
        val old = clock
        clock = null
        old?.cancel()
        fadeFrame?.let(container::removeCallbacks)
        fadeFrame = null
    }

    fun finish() {
        stopClock()
        container.motion = null
        titles.forEach { it.showEndpoints(visible = true) }
        if (!reduced) card?.background?.alpha = 255
        home.alpha = 1f
        detail.alpha = 1f
        val active = if (toDetail) detail else home
        val focus = if (toDetail) back?.parent as? View else card
        if (focus != null && !focus.isInTouchMode && !active.hasFocus()) focus.requestFocus()
        container.removeView(if (toDetail) home else detail)
    }

    private inner class MovingTitle(private val source: TextView, private val target: TextView) {
        private val from = position(source)
        private val to = position(target)
        private val ratio = source.textSize / target.textSize
        private val arrow = if (target === back) {
            (target.parent as View).allViews.filterIsInstance<ImageView>().firstOrNull()
        } else null
        private val arrowBounds = arrow?.let {
            Rect().apply {
                it.getDrawingRect(this)
                container.offsetDescendantRectToMyCoords(it, this)
            }
        }
        val verticalDistance = from.y - to.y

        private fun position(view: TextView): PointF {
            val rect = Rect()
            view.getDrawingRect(rect)
            container.offsetDescendantRectToMyCoords(view, rect)
            return PointF(rect.left + textLeft(view), (rect.top + view.baseline).toFloat())
        }

        private fun textLeft(view: TextView) = view.compoundPaddingLeft + view.layout.getLineLeft(0)

        fun draw(canvas: Canvas, fraction: Float) {
            val scale = ratio + ((1f - ratio) * fraction)
            canvas.withSave {
                translate(from.x + ((to.x - from.x) * fraction), from.y + ((to.y - from.y) * fraction))
                if (arrow != null && arrowBounds != null && detail.alpha > 0f) {
                    withSave {
                        translate(arrowBounds.left - to.x, arrowBounds.top - to.y)
                        val layer = saveLayerAlpha(
                            0f, 0f, arrow.width.toFloat(), arrow.height.toFloat(),
                            (detail.alpha * 255).roundToInt(),
                        )
                        arrow.draw(this)
                        restoreToCount(layer)
                    }
                }
                scale(scale, scale)
                val layout = target.layout
                translate(-layout.getLineLeft(0), -layout.getLineBaseline(0).toFloat())
                val original = target.paint.color
                target.paint.color = ColorUtils.blendARGB(source.currentTextColor, target.currentTextColor, fraction)
                layout.draw(this)
                target.paint.color = original
            }
        }

        fun showEndpoints(visible: Boolean) {
            source.alpha = if (visible) 1f else 0f
            target.alpha = source.alpha
            arrow?.alpha = source.alpha
        }
    }
}
