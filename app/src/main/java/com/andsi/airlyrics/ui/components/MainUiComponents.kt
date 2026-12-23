package com.andsi.airlyrics.ui.components

import android.annotation.SuppressLint
import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.core.model.ButtonStyle
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorOnAccent
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorText
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import com.andsi.airlyrics.ui.theme.applyAirThemeTint
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal fun pageContainer(activity: MainUiHost, animateChanges: Boolean = true): LinearLayout  = with(activity) pageContainer@ {
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (animateChanges) {
            layoutTransition = softLayoutTransition()
        }
        setPadding(dp(AirUiTokens.Space.PageH), dp(AirUiTokens.Space.PageTop), dp(AirUiTokens.Space.PageH), dp(AirUiTokens.Space.PageBottom))
    }
}

internal fun scroll(activity: MainUiHost, child: View, animateChildren: Boolean = true, maxWidthDp: Int = 760): ScrollView  = with(activity) scroll@ {
    return ScrollView(this).apply {
        applyAirScrollbar(activity)
        isFillViewport = false
        addView(
            object : android.widget.FrameLayout(activity) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val width = MeasureSpec.getSize(widthMeasureSpec)
                    child.measure(MeasureSpec.makeMeasureSpec(width.coerceAtMost(dp(maxWidthDp)), MeasureSpec.EXACTLY), heightMeasureSpec)
                    setMeasuredDimension(width, child.measuredHeight)
                }
                override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                    val x = (width - child.measuredWidth) / 2
                    child.layout(x, 0, x + child.measuredWidth, child.measuredHeight)
                }
            }.apply { addView(child) },
        )
        if (animateChildren) {
            post { animateChildrenCascade(activity, child) }
        }
    }
}

internal fun sectionTitle(activity: MainUiHost, title: String): View = with(activity) sectionTitle@ {
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, dp(AirUiTokens.Space.Xl))
        addView(
            TextView(activity).apply {
                text = title
                textSize = AirUiTokens.TextSize.PageTitle
                typeface = Typeface.DEFAULT_BOLD
                bindAppearance(this) { it.setTextColor(colorTextStrong) }
            },
        )
    }
}

internal fun card(activity: MainUiHost, content: LinearLayout.() -> Unit): LinearLayout = with(activity) card@ {
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(AirUiTokens.Space.CardH), dp(AirUiTokens.Space.CardV), dp(AirUiTokens.Space.CardH), dp(AirUiTokens.Space.CardV))
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        params.setMargins(0, 0, 0, dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs))
        layoutParams = params
        elevation = dp(AirUiTokens.Space.Xxs).toFloat()
        background = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Card).toFloat()
            setColor(colorCard)
            setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
        }
        bindAppearance(this) { card ->
            (card.background as GradientDrawable).apply {
                setColor(colorCard)
                setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
            }
        }
        content()
    }
}

internal fun actionButton(activity: MainUiHost, text: String, onClick: () -> Unit): TextView = with(activity) actionButton@ {
    return TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        textSize = AirUiTokens.TextSize.Button
        typeface = Typeface.DEFAULT_BOLD
        minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
        setPadding(dp(AirUiTokens.Space.ButtonH), dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), dp(AirUiTokens.Space.ButtonH), dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs))
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        params.setMargins(0, dp(AirUiTokens.Space.Xxl), 0, 0)
        layoutParams = params
        activity.styleAirTonalButton(this, AirTonalButtonTone.PRIMARY)
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
        setOnClickListener {
            onClick()
            playTinyPulse(this)
        }
    }
}

internal fun dangerActionButton(activity: MainUiHost, text: String, onClick: () -> Unit): TextView = with(activity) dangerActionButton@ {
    return TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        textSize = AirUiTokens.TextSize.Button
        typeface = Typeface.DEFAULT_BOLD
        minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
        setPadding(
            dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
            dp(AirUiTokens.Space.Lg),
            dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
            dp(AirUiTokens.Space.Lg),
        )
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        activity.styleAirTonalButton(
            this,
            AirTonalButtonTone.DANGER,
            radiusDp = if (activity.buttonStyle() == ButtonStyle.SOLID) {
                AirUiTokens.Radius.Pill
            } else {
                AirUiTokens.Radius.Md
            },
        )
        enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
        setOnClickListener {
            onClick()
            playTinyPulse(this)
        }
    }
}

internal fun horizontalButtons(activity: MainUiHost, vararg buttons: Pair<String, () -> Unit>): LinearLayout = with(activity) horizontalButtons@ {
    return AdaptiveGridLayout(this, buttons.size.coerceAtLeast(1), dp(AirUiTokens.Space.Lg * 2), dp(AirUiTokens.Space.Xxl)).apply {
        setPadding(0, dp(AirUiTokens.Space.Xxl), 0, 0)
        buttons.forEach { pair ->
            addView(
                TextView(activity).apply {
                    text = pair.first
                    gravity = Gravity.CENTER
                    textSize = AirUiTokens.TextSize.Button
                    typeface = Typeface.DEFAULT_BOLD
                    minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
                    setPadding(dp(AirUiTokens.Space.Xl), dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), dp(AirUiTokens.Space.Xl), dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs))
                    activity.styleAirTonalButton(this, AirTonalButtonTone.PRIMARY)
                    enableSoftPressFeedback(AirUiTokens.Motion.OptionPressScale)
                    setOnClickListener {
                        pair.second()
                        playTinyPulse(this)
                    }
                },
            )
        }
    }
}

internal fun settingRow(
    activity: MainUiHost,
    name: String,
    value: String,
    trailingView: View? = null,
    valuePolicy: TextDisplayPolicy = TextDisplayPolicy.Full,
): View = with(activity) settingRow@ {
    val labelView = TextView(activity).apply {
        text = name
        textSize = AirUiTokens.TextSize.Button
        bindAppearance(this) { it.setTextColor(colorTextStrong) }
    }
    val valueView = TextView(activity).apply {
        text = value
        textSize = AirUiTokens.TextSize.Body
        bindAppearance(this) { it.setTextColor(colorText) }
        gravity = Gravity.START
        if (valuePolicy == TextDisplayPolicy.SingleLineSummary) bindReadOnlyText(this, name)
    }

    return AdaptiveLabelValueLayout(
        context = this,
        labelView = labelView,
        valueView = if (valuePolicy == TextDisplayPolicy.ExpandableSummary) expandableText(valueView) else valueView,
        trailingView = trailingView,
        horizontalGapPx = dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
        verticalGapPx = dp(AirUiTokens.Space.Lg),
        trailingGapPx = dp(AirUiTokens.Space.Xl),
    ).apply {
        setPadding(0, dp(AirUiTokens.Space.Xl), 0, dp(AirUiTokens.Space.Xl))
    }
}

internal fun settingSwitch(
    activity: MainUiHost,
    text: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
): SwitchCompat = with(activity) settingSwitch@ {
    return SwitchCompat(this).apply {
        this.text = text
        textSize = AirUiTokens.TextSize.Button
        bindAppearance(this) { it.setTextColor(colorTextStrong) }
        isChecked = checked
        applyAirThemeTint(activity)
        setPadding(0, dp(AirUiTokens.Space.Xl), 0, dp(AirUiTokens.Space.Xl))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        setOnCheckedChangeListener { _, isChecked ->
            onCheckedChange(isChecked)
        }
    }
}

internal fun statusPill(activity: MainUiHost, text: String, playing: Boolean): TextView  = with(activity) statusPill@ {
    return TextView(this).apply {
        this.text = text
        textSize = AirUiTokens.TextSize.BodySmall
        setTextColor(if (playing) colorOnAccent else colorTextMuted)
        setPadding(dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), dp(AirUiTokens.Space.Lg), dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), dp(AirUiTokens.Space.Lg))
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        params.setMargins(0, dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs), 0, 0)
        layoutParams = params
        background = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Pill).toFloat()
            setColor(if (playing) colorAccent else colorSurfaceLight)
        }
    }
}

internal fun label(activity: MainUiHost, text: String, color: Int): TextView  = with(activity) label@ {
    return TextView(this).apply {
        this.text = text
        textSize = AirUiTokens.TextSize.BodySmall
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(color)
        setPadding(0, 0, 0, dp(AirUiTokens.Space.Xl))
    }
}

internal fun bigText(activity: MainUiHost, text: String): TextView  = with(activity) bigText@ {
    return TextView(this).apply {
        this.text = text
        textSize = AirUiTokens.TextSize.Title
        typeface = Typeface.DEFAULT_BOLD
        bindAppearance(this) { it.setTextColor(colorTextStrong) }
    }
}

internal fun normalText(activity: MainUiHost, text: String): TextView  = with(activity) normalText@ {
    return TextView(this).apply {
        this.text = text
        textSize = AirUiTokens.TextSize.Body
        bindAppearance(this) { it.setTextColor(colorText) }
        setPadding(0, dp(AirUiTokens.Space.Md), 0, 0)
    }
}

internal fun smallHint(activity: MainUiHost, text: String): TextView  = with(activity) smallHint@ {
    return TextView(this).apply {
        this.text = text
        textSize = AirUiTokens.TextSize.BodySmall
        bindAppearance(this) { it.setTextColor(colorTextMuted) }
        setPadding(0, dp(AirUiTokens.Space.Xl), 0, 0)
    }
}

internal fun spacer(activity: MainUiHost, height: Int): View  = with(activity) spacer@ {
    return View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }
}

internal fun animateChildrenCascade(activity: MainUiHost, root: View) = with(activity) animateChildrenCascade@ {
    val parent = root as? ViewGroup ?: return
    val delayStep = AirUiTokens.Motion.ChildDelayStepMs
    for (index in 0 until parent.childCount) {
        val child = parent.getChildAt(index)
        child.alpha = 0f
        child.translationY = dp(AirUiTokens.Layout.ChildEnterDistance).toFloat()
        child.animate()
            .alpha(AirUiTokens.Motion.RestAlpha)
            .translationY(0f)
            .setStartDelay((index.coerceAtMost(AirUiTokens.Layout.ChildEnterMaxIndex)) * delayStep)
            .setDuration(AirUiTokens.Motion.ChildEnterMs)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }
}

internal fun softLayoutTransition(): LayoutTransition {
    return LayoutTransition().apply {
        enableTransitionType(LayoutTransition.CHANGING)
        setDuration(AirUiTokens.Motion.LayoutChangeMs)
    }
}

@SuppressLint("ClickableViewAccessibility")
internal fun View.enableSoftPressFeedback(pressedScale: Float = AirUiTokens.Motion.DefaultPressScale) {
    var pressing = false
    var restingAlpha = alpha
    fun release(view: View) {
        if (!pressing) return
        pressing = false
        view.animate().cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            view.scaleX = AirUiTokens.Motion.RestScale
            view.scaleY = AirUiTokens.Motion.RestScale
            view.alpha = restingAlpha
            return
        }
        view.animate()
            .scaleX(AirUiTokens.Motion.RestScale)
            .scaleY(AirUiTokens.Motion.RestScale)
            .alpha(restingAlpha)
            .setStartDelay(0)
            .setDuration(AirUiTokens.Motion.PressUpMs)
            .setInterpolator(
                if (view.floatingPanelMotionRoot() != null) floatingPanelEaseOut
                else OvershootInterpolator(AirUiTokens.Motion.OvershootSoft),
            )
            .start()
    }
    setOnTouchListener { v, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (v.isEnabled && ValueAnimator.areAnimatorsEnabled()) {
                    if (!pressing && v.scaleX == AirUiTokens.Motion.RestScale) {
                        restingAlpha = if (v.floatingPanelMotionRoot() != null) 1f else v.alpha
                    }
                    pressing = true
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .alpha(restingAlpha * AirUiTokens.Motion.PressAlpha)
                        .setStartDelay(0)
                        .setDuration(AirUiTokens.Motion.PressDownMs)
                        .setInterpolator(
                            if (v.floatingPanelMotionRoot() != null) floatingPanelEaseOut
                            else DecelerateInterpolator(),
                        )
                        .start()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.x < 0 || event.x > v.width || event.y < 0 || event.y > v.height) release(v)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release(v)
        }
        false
    }
}

internal fun playTinyPulse(view: View) {
    if (!view.isEnabled || !ValueAnimator.areAnimatorsEnabled() ||
        (view.hasFocus() && !view.isInTouchMode)) {
        view.animate().cancel()
        view.scaleX = AirUiTokens.Motion.RestScale
        view.scaleY = AirUiTokens.Motion.RestScale
        return
    }
    if (view.floatingPanelMotionRoot() != null) {
        view.animate().cancel()
        view.animate().scaleX(1f).scaleY(1f).alpha(1f)
            .setStartDelay(0)
            .setDuration(AirUiTokens.Motion.PressUpMs)
            .setInterpolator(floatingPanelEaseOut)
            .start()
        return
    }
    view.animate()
        .scaleX(AirUiTokens.Motion.TinyPulseScale)
        .scaleY(AirUiTokens.Motion.TinyPulseScale)
        .setDuration(AirUiTokens.Motion.PulseUpMs)
        .setInterpolator(DecelerateInterpolator())
        .withEndAction {
            view.animate()
                .scaleX(AirUiTokens.Motion.RestScale)
                .scaleY(AirUiTokens.Motion.RestScale)
                .setDuration(AirUiTokens.Motion.PulseDownMs)
                .setInterpolator(OvershootInterpolator(AirUiTokens.Motion.OvershootTiny))
                .start()
        }
        .start()
}
