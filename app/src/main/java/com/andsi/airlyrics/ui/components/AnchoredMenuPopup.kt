package com.andsi.airlyrics.ui.components

import android.animation.Animator
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.transition.TransitionValues
import android.transition.Visibility
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import com.andsi.airlyrics.design.tokens.EntranceMotion
import android.widget.PopupWindow
import androidx.core.animation.doOnEnd
import androidx.core.graphics.drawable.toDrawable
import com.andsi.airlyrics.design.tokens.AirUiTokens.Motion
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class AnchoredMenuPopup(
    private val menu: ChoiceMenu,
    private val onRevealChanged: (Float) -> Unit,
) : PopupWindow(menu, WRAP_CONTENT, WRAP_CONTENT, true) {
    private var progress = 0f
    private var extent = 0f
    private var fadingOut = false
    private var fade: Runnable? = null

    init {
        setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        isOutsideTouchable = true
        inputMethodMode = INPUT_METHOD_NOT_NEEDED
        animationStyle = 0
    }

    override fun showAsDropDown(anchor: View, xoff: Int, yoff: Int, gravity: Int) {
        if (isShowing) return
        menu.activation = generateSequence(anchor) { it.parent as? View }
            .filterIsInstance<FloatingPanelOverlay>().firstOrNull()?.activation ?: PanelActivation.TOUCH
        if ((menu.activation == PanelActivation.TOUCH) && !anchor.isInTouchMode) {
            menu.activation = PanelActivation.KEYBOARD
        }
        menu.setOptionsActive(active = true)
        val start = progress
        val from = extent
        val spatial = ValueAnimator.areAnimatorsEnabled()
        enterTransition = if (spatial) revealTransition(from, start, 1f) else null
        super.showAsDropDown(anchor, xoff, yoff, gravity)
        if (spatial) {
            menu.alpha = 1f
            applyProgress(from, start)
        } else {
            fadeTo(1f)
        }
    }

    override fun dismiss() {
        if (!isShowing) return
        if (fadingOut) return
        menu.setOptionsActive(active = false)
        val start = progress
        val from = extent
        if (!ValueAnimator.areAnimatorsEnabled()) {
            fadeTo(0f)
            return
        }
        stopFade()
        exitTransition = if (from > 0f) revealTransition(from, start, 0f) else null
        super.dismiss()
        if (menu.isAttachedToWindow) applyProgress(from, start) else applyProgress(0f, 0f)
    }

    fun dismissImmediately() {
        stopFade()
        exitTransition = null
        super.dismiss()
        applyProgress(0f, 0f)
    }

    fun reopenIfFading(): Boolean {
        if (!fadingOut) return false
        menu.setOptionsActive(active = true)
        fadeTo(1f)
        return true
    }

    private fun stopFade() {
        fade?.let { menu.removeCallbacks(it) }
        fade = null
        fadingOut = false
    }

    // Platform animators skip even opacity changes when the system duration scale is zero.
    private fun fadeTo(target: Float) {
        stopFade()
        val start = progress
        fadingOut = target == 0f
        val began = SystemClock.uptimeMillis()
        val duration = Motion.MenuFadeMs * abs(target - start)
        menu.reveal(1f, 1f, isAboveAnchor, 0)
        onRevealChanged(target)
        val frame = object : Runnable {
            override fun run() {
                if (fade !== this) return
                val elapsed = SystemClock.uptimeMillis() - began
                val fraction = if (elapsed >= duration) 1f else elapsed / duration
                progress = start + ((target - start) * fraction)
                menu.alpha = progress
                if (fraction < 1f) menu.postOnAnimation(this) else {
                    fade = null
                    if (target == 0f) dismissImmediately()
                }
            }
        }
        fade = frame
        frame.run()
    }

    private fun revealTransition(initialExtent: Float, start: Float, target: Float): Visibility = object : Visibility() {
        override fun onAppear(root: ViewGroup, view: View, from: TransitionValues?, to: TransitionValues?) =
            revealAnimator(view, initialExtent, start, target)

        override fun onDisappear(root: ViewGroup, view: View, from: TransitionValues?, to: TransitionValues?) =
            revealAnimator(view, initialExtent, start, target)
    }.apply {
        mode = if (target == 1f) Visibility.MODE_IN else Visibility.MODE_OUT
    }

    private fun revealAnimator(view: View, from: Float, start: Float, target: Float): Animator {
        val opening = target == 1f
        val bounds = Rect()
        fun draw(fraction: Float) {
            val travel = if (opening) EntranceMotion.menu.getInterpolation(fraction) else fraction * fraction
            val amount = if (opening && fraction > 0.9f) 1f else from + ((target - from) * travel)
            val hidden = (1f - amount).coerceIn(0f, 1f)
            val dx = (view.width * 0.14f * hidden).roundToInt()
            val dy = (view.height * 0.32f * hidden).roundToInt()
            val left = if (menu.layoutDirection == View.LAYOUT_DIRECTION_RTL) 0 else dx
            val top = if (isAboveAnchor) dy else 0
            bounds.set(left, top, left + view.width - dx, top + view.height - dy)
            view.clipBounds = if (dx == 0 && dy == 0) null else bounds
            applyProgress(amount, start + (target - start) * fraction)
        }
        draw(0f)
        val full = if (opening) Motion.MenuEnterMs else Motion.MenuExitMs
        val remaining = maxOf(abs(target - start), abs(target - from)).coerceAtMost(1f)
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = (full * menu.activation.speedFactor() * remaining).roundToLong()
            interpolator = LinearInterpolator()
            addUpdateListener { draw(it.animatedValue as Float) }
            doOnEnd { view.clipBounds = null }
        }
    }

    private fun applyProgress(amount: Float, time: Float) {
        progress = time
        extent = amount
        menu.reveal(amount, time, isAboveAnchor, (Motion.MenuEnterMs * menu.activation.speedFactor()).roundToInt())
        onRevealChanged(amount.coerceIn(0f, 1f))
    }

    private fun PanelActivation.speedFactor() = when (this) {
        PanelActivation.TOUCH -> 1f
        PanelActivation.POINTER -> 2f / 3f
        PanelActivation.KEYBOARD -> 0.5f
    }
}
