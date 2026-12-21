package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.isVisible
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.EntranceMotion
import kotlin.math.abs
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
internal class ExpandableSection(content: View, initiallyExpanded: Boolean = false) : FrameLayout(content.context) {
    private var expanded = initiallyExpanded
    private var fraction = if (expanded) 1f else 0f
    private var motion: ValueAnimator? = null

    init {
        addView(content, content.layoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        isVisible = expanded
        alpha = fraction
    }

    fun setExpanded(open: Boolean, animate: Boolean = true, onExpanded: (() -> Unit)? = null) {
        expanded = open
        motion?.removeAllListeners()
        motion?.cancel()
        motion = null
        val target = if (open) 1f else 0f
        descendantFocusability = if (open) FOCUS_AFTER_DESCENDANTS else FOCUS_BLOCK_DESCENDANTS
        importantForAccessibility = if (open) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (!open) clearFocus()
        val ready = isAttachedToWindow && ((parent as? View)?.isLaidOut == true)
        if (!animate || !ready || (fraction == target) || !ValueAnimator.areAnimatorsEnabled()) {
            render(target)
            isVisible = open
            if (open) onExpanded?.invoke()
            return
        }
        isVisible = true
        motion = ValueAnimator.ofFloat(fraction, target).apply {
            duration = (AirUiTokens.Motion.LayoutChangeMs * abs(target - fraction)).roundToInt().toLong()
            interpolator = EntranceMotion.ease
            addUpdateListener { render(it.animatedValue as Float) }
            doOnEnd {
                isVisible = open
                motion = null
                if (open) onExpanded?.invoke()
            }
        }
        motion?.start()
    }

    private fun render(value: Float) {
        if (fraction == value) return
        fraction = value
        alpha = value
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(measuredWidth, (measuredHeight * fraction).roundToInt())
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        expanded && super.dispatchTouchEvent(event)

    override fun onDetachedFromWindow() {
        if (motion != null) setExpanded(expanded, animate = false)
        super.onDetachedFromWindow()
    }
}
