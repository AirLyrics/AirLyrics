package com.andsi.airlyrics.ui.components

import android.animation.Animator
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Rect
import android.transition.TransitionValues
import android.transition.Visibility
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.PathInterpolator
import android.widget.PopupWindow
import androidx.core.animation.doOnEnd
import androidx.core.graphics.drawable.toDrawable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val MENU_ENTER_MS = 210L
private const val MENU_EXIT_MS = 135L

private val anchoredMenuMotionEase = PathInterpolator(0f, 0.15f, 0.25f, 0.99f)

internal class AnchoredMenuPopup(
    content: View,
    private val onRevealChanged: (Float) -> Unit = {},
) : PopupWindow(content, WRAP_CONTENT, WRAP_CONTENT, true) {
    private var shownFraction = 0f

    init {
        setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        isOutsideTouchable = true
        inputMethodMode = INPUT_METHOD_NOT_NEEDED
        animationStyle = 0
    }

    override fun showAsDropDown(anchor: View, xoff: Int, yoff: Int, gravity: Int) {
        if (isShowing) return
        // The framework finishes the previous transition when showing or dismissing a popup.
        val start = shownFraction
        val animated = ValueAnimator.areAnimatorsEnabled()
        enterTransition = if (animated) revealTransition(start, 1f) else null
        super.showAsDropDown(anchor, xoff, yoff, gravity)
        setReveal(if (animated) start else 1f)
    }

    override fun dismiss() {
        if (!isShowing) return
        val start = shownFraction
        val animated = (start > 0f) && ValueAnimator.areAnimatorsEnabled()
        exitTransition = if (animated) revealTransition(start, 0f) else null
        super.dismiss()
        setReveal(if (animated && contentView.isAttachedToWindow) start else 0f)
    }

    fun dismissImmediately() {
        exitTransition = null
        super.dismiss()
        setReveal(0f)
    }

    private fun revealTransition(start: Float, target: Float): Visibility = object : Visibility() {
        override fun onAppear(root: ViewGroup, view: View, from: TransitionValues?, to: TransitionValues?): Animator =
            revealAnimator(view, start, target, MENU_ENTER_MS)

        override fun onDisappear(root: ViewGroup, view: View, from: TransitionValues?, to: TransitionValues?): Animator =
            revealAnimator(view, start, target, MENU_EXIT_MS)
    }.apply {
        mode = if (target == 1f) Visibility.MODE_IN else Visibility.MODE_OUT
    }

    private fun revealAnimator(view: View, start: Float, target: Float, fullDuration: Long): ValueAnimator {
        val fromBottom = isAboveAnchor
        val clip = Rect()
        fun draw(fraction: Float) {
            val height = (view.height * fraction).roundToInt()
            val top = if (fromBottom) view.height - height else 0
            clip.set(0, top, view.width, top + height)
            view.clipBounds = clip
            setReveal(fraction)
        }
        draw(start)
        return ValueAnimator.ofFloat(start, target).apply {
            duration = (fullDuration * abs(target - start)).roundToLong()
            interpolator = anchoredMenuMotionEase
            addUpdateListener { draw(it.animatedValue as Float) }
            doOnEnd { view.clipBounds = null }
        }
    }

    private fun setReveal(fraction: Float) {
        shownFraction = fraction
        onRevealChanged(fraction)
    }
}
