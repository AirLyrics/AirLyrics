package com.andsi.airlyrics.ui.pages.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.core.view.isVisible
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.components.adaptiveHeader
import com.andsi.airlyrics.ui.components.airIconView
import com.andsi.airlyrics.ui.components.bigText
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted

@SuppressLint("ViewConstructor")
internal class LyricsSettingsHeader(
    host: MainUiHost,
    @StringRes title: Int,
    @StringRes message: Int,
    action: View,
    feedback: View? = null,
) : LinearLayout(host) {
    private val offset = host.dp(AirUiTokens.Space.Sm).toFloat()
    private val hint = TextView(host).apply {
        setText(message)
        textSize = AirUiTokens.TextSize.Caption
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(host.colorTextMuted)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        isVisible = false
        alpha = 0f
    }
    private val help = host.airIconView(R.drawable.ic_air_info, host.colorTextMuted, host.getString(title))
    private var motion: ValueAnimator? = null

    init {
        orientation = VERTICAL
        val size = host.dp(AirUiTokens.Layout.IconTouchSize)
        val inset = (size - host.dp(AirUiTokens.Layout.CompactIconButtonSize)) / 2
        help.apply {
            layoutParams = LayoutParams(size, size)
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(host.colorSurfaceLight)
                setStroke(host.dp(AirUiTokens.Stroke.Hairline), host.colorStroke)
            }
            background = InsetDrawable(circle, inset)
            isFocusable = true
            enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
            setOnClickListener { displayHint(!isSelected, animate = true) }
        }
        val icons = LinearLayout(host).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(help)
            addView(action)
        }
        addView(host.adaptiveHeader(bigText(host, host.getString(title)), feedback, icons))
        addView(hint)
        updateAction()
    }

    fun closeHint() = displayHint(show = false, animate = true)

    private fun updateAction() {
        val label = if (help.isSelected) R.string.ui_collapse_text else R.string.ui_expand_text
        ViewCompat.replaceAccessibilityAction(help, AccessibilityActionCompat.ACTION_CLICK, context.getString(label)) { view, _ ->
            view.performClick()
        }
    }

    private fun displayHint(show: Boolean, animate: Boolean) {
        if ((show == help.isSelected) && (animate || (motion == null))) return
        help.isSelected = show
        updateAction()
        motion?.removeAllListeners()
        motion?.cancel()
        motion = null
        val target = if (show) 1f else 0f
        if (!animate || !isLaidOut || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() || (hint.alpha == target)) {
            hint.isVisible = show
            hint.alpha = target
            hint.translationY = 0f
            return
        }
        if (!hint.isVisible) {
            beginLyricsCardLayoutTransition(parent as? ViewGroup)
            hint.isVisible = true
        }
        motion = ValueAnimator.ofFloat(hint.alpha, target).apply {
            duration = if (show) AirUiTokens.Motion.FeedbackInMs else AirUiTokens.Motion.FeedbackOutMs
            interpolator = if (show) DecelerateInterpolator() else AccelerateDecelerateInterpolator()
            addUpdateListener {
                hint.alpha = it.animatedValue as Float
                positionHint()
            }
            doOnEnd {
                motion = null
                if (!show) {
                    beginLyricsCardLayoutTransition(parent as? ViewGroup)
                    hint.isVisible = false
                }
            }
        }
        motion?.start()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (hint.isVisible) {
            if (motion == null) hint.translationY = 0f else positionHint()
        }
    }

    private fun positionHint() {
        val remaining = (hint.bottom - height).coerceIn(0, hint.lineHeight)
        hint.translationY = -maxOf(remaining.toFloat(), offset * (1f - hint.alpha))
    }

    override fun onDetachedFromWindow() {
        displayHint(show = false, animate = false)
        super.onDetachedFromWindow()
    }
}
