package com.andsi.airlyrics.ui.components

import android.animation.Animator
import android.animation.ValueAnimator
import android.graphics.Color
import android.os.SystemClock
import android.transition.TransitionValues
import android.transition.Visibility
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.PopupWindow
import androidx.core.animation.doOnEnd
import androidx.core.graphics.drawable.toDrawable
import com.andsi.airlyrics.design.tokens.AirUiTokens.Motion
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val menuEase = PathInterpolator(0.32f, 0.72f, 0f, 1f)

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
        fun draw(fraction: Float) {
            val travel = if (opening) (fraction / 0.75f).coerceAtMost(1f) else fraction
            val content = if (opening) fraction else (fraction / 0.30f).coerceAtMost(1f)
            val amount = from + ((target - from) * menuEase.getInterpolation(travel))
            applyProgress(amount, start + ((target - start) * content))
            view.clipBounds = if (amount == 1f) null else menu.surfaceBounds
        }
        draw(0f)
        val full = if (opening) Motion.MenuEnterMs else Motion.MenuExitMs
        val remaining = maxOf(abs(target - start), abs(target - from))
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
        onRevealChanged(amount)
    }

    private fun PanelActivation.speedFactor() = when (this) {
        PanelActivation.TOUCH -> 1f
        PanelActivation.POINTER -> 2f / 3f
        PanelActivation.KEYBOARD -> 0.5f
    }
}
