package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Dialog
import androidx.core.animation.doOnEnd
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.widget.TextViewCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import kotlin.math.roundToInt

@SuppressLint("ViewConstructor")
internal class SettingsSliderRow(
    private val host: MainUiHost,
    private val title: String,
    initialValue: String,
    compact: Boolean = false,
) : LinearLayout(host) {
    val valueView = AppCompatButton(host).apply {
        text = initialValue
        isAllCaps = false
        textSize = AirUiTokens.TextSize.Button
        typeface = Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        setTextColor(host.colorTextStrong)
        minHeight = host.dp(AirUiTokens.Layout.IconTouchSize)
        minWidth = host.dp(AirUiTokens.Layout.IconTouchSize)
        background = null
        setPaddingRelative(0, 0, 0, 0)
        enableSoftPressFeedback()
        contentDescription = host.getString(R.string.ui_edit_slider_value, title, initialValue)
    }

    private var range: SliderRange? = null
    private var valueDialog: Dialog? = null

    fun updateValue(value: String, announce: Boolean = true) {
        if (valueView.text != value) valueView.text = value
        if (announce) describeValue(value)
    }

    private fun describeValue(value: String) {
        valueView.contentDescription = host.getString(R.string.ui_edit_slider_value, title, value)
        ViewCompat.setStateDescription(seekBar, value)
    }

    fun bindRange(
        value: Int,
        min: Int,
        max: Int,
        step: Int = 1,
        format: (Int) -> String,
        onPreview: (Int) -> Unit,
        onCommit: (Int) -> Unit,
        onCancel: (() -> Unit)? = null,
    ) {
        val values = min..max step step
        val labelWidth = maxOf(
            valueView.paint.measureText(format(values.first)),
            valueView.paint.measureText(format(values.last)),
        )
        valueView.minWidth = maxOf(host.dp(AirUiTokens.Layout.IconTouchSize), kotlin.math.ceil(labelWidth).toInt())
        seekBar.max = (values.last - values.first) / values.step
        range = SliderRange(values, format, onPreview, onCommit, onCancel).also {
            it.show(value, animate = false)
            seekBar.setOnSeekBarChangeListener(it)
        }
    }

    fun showRangeValue(value: Int) {
        range?.show(value, animate = false)
    }

    fun captureRestore(): (Int) -> Unit {
        val startProgress = seekBar.progress
        return { target -> range?.show(target, animate = true, fromProgress = startProgress) }
    }

    fun finishRangeAnimation() {
        range?.finishAnimation()
    }

    fun cancelRangeDrag() {
        range?.cancelDrag()
    }

    override fun onDetachedFromWindow() {
        valueDialog?.dismissAirDialogImmediately()
        valueDialog = null
        range?.finishAnimation()
        cancelRangeDrag()
        super.onDetachedFromWindow()
    }

    val seekBar = object : AppCompatSeekBar(host) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    finishRangeAnimation()
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_UP -> parent?.requestDisallowInterceptTouchEvent(false)
                MotionEvent.ACTION_CANCEL -> {
                    cancelRangeDrag()
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
            return super.dispatchTouchEvent(event)
        }

        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
            finishRangeAnimation()
            return super.onKeyDown(keyCode, event)
        }

        override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
            if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id ||
                action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ||
                action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
                finishRangeAnimation()
            }
            return super.performAccessibilityAction(action, arguments)
        }
    }.apply {
        contentDescription = title
        minimumHeight = host.dp(AirUiTokens.Layout.IconTouchSize)
        thumbTintList = ColorStateList.valueOf(host.colorAccent)
        progressTintList = ColorStateList.valueOf(host.colorAccent)
        splitTrack = false
        ViewCompat.setStateDescription(this, initialValue)
    }

    init {
        orientation = VERTICAL
        setPadding(0, host.dp(AirUiTokens.Space.Xl), 0, host.dp(AirUiTokens.Space.Sm))
        val label = TextView(host).apply {
            text = title
            textSize = AirUiTokens.TextSize.Button
            setTextColor(host.colorTextStrong)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        valueView.setOnClickListener { range?.openValueEditor() }
        if (compact) {
            addView(
                AdaptiveSliderLayout(host, label, seekBar, valueView),
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
        } else {
            addView(
                AdaptiveLabelValueLayout(
                    host, label, valueView,
                    horizontalGapPx = host.dp(AirUiTokens.SettingsPanel.ControlGap),
                    verticalGapPx = host.dp(AirUiTokens.Space.Sm),
                    trailingGapPx = 0,
                ), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
            addView(seekBar, LayoutParams(LayoutParams.MATCH_PARENT, host.dp(AirUiTokens.Layout.IconTouchSize)))
        }
    }

    private inner class SliderRange(
        private val values: IntProgression,
        private val format: (Int) -> String,
        private val onPreview: (Int) -> Unit,
        private val onCommit: (Int) -> Unit,
        private val onCancel: (() -> Unit)?,
    ) : SeekBar.OnSeekBarChangeListener {
        private var targetProgress = 0
        private var tracking = false
        private var changed = false
        private var animator: ValueAnimator? = null

        private fun value(progress: Int) = values.first + progress * values.step

        fun openValueEditor() {
            if (tracking || valueDialog?.isShowing == true || !valueView.isShown) return
            finishAnimation()
            valueDialog = host.showSliderValueDialog(
                anchor = valueView,
                title = title,
                value = value(targetProgress),
                values = values,
                format = format,
                onClosed = {
                    if (valueDialog?.isShowing != true) {
                        valueDialog = null
                        if (valueView.isShown) valueView.requestFocus()
                    }
                },
            ) { next ->
                val progress = (next - values.first) / values.step
                if (range === this && valueView.isShown && progress != targetProgress) {
                    val previousProgress = seekBar.progress
                    updateFromUser(progress)
                    show(next, animate = true, fromProgress = previousProgress)
                }
            }
        }

        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
            updateValue(format(value(progress)), announce = animator == null)
            if (fromUser) updateFromUser(progress)
        }

        private fun updateFromUser(progress: Int) {
            onPreview(value(progress))
            if (tracking) changed = true else commit(progress)
        }

        override fun onStartTrackingTouch(bar: SeekBar) {
            tracking = true
            changed = false
        }

        override fun onStopTrackingTouch(bar: SeekBar) {
            tracking = false
            if (changed) commit(bar.progress)
            changed = false
        }

        private fun commit(progress: Int) {
            targetProgress = progress
            onCommit(value(progress))
        }

        fun cancelDrag() {
            val discard = onCancel ?: return
            val hadPreview = changed
            tracking = false
            changed = false
            if (hadPreview) {
                drawTarget()
                discard()
            }
        }

        fun show(value: Int, animate: Boolean, fromProgress: Int = seekBar.progress) {
            finishAnimation()
            targetProgress = ((value - values.first).toFloat() / values.step).roundToInt()
                .coerceIn(0, seekBar.max)
            if (!animate || !seekBar.canAnimateFloatingControl() || fromProgress == targetProgress) {
                drawTarget()
                return
            }
            seekBar.progress = fromProgress
            describeValue(format(value(targetProgress)))
            animator = ValueAnimator.ofFloat(fromProgress.toFloat(), targetProgress.toFloat()).apply {
                duration = AirUiTokens.Motion.UndoControlMs
                interpolator = floatingPanelEaseOut
                addUpdateListener { seekBar.progress = (it.animatedValue as Float).roundToInt() }
                doOnEnd {
                    if (animator === it) {
                        animator = null
                        drawTarget()
                    }
                }
            }.also { it.start() }
        }

        fun finishAnimation() {
            val running = animator ?: return
            animator = null
            running.cancel()
            drawTarget()
        }

        private fun drawTarget() {
            seekBar.progress = targetProgress
            updateValue(format(value(targetProgress)))
        }
    }
}

internal fun panelResetButton(
    host: MainUiHost,
    @StringRes labelRes: Int,
    horizontalMarginPx: Int = 0,
    onReset: () -> Unit,
): AppCompatButton = AppCompatButton(host).apply {
    setText(labelRes)
    isAllCaps = false
    textSize = AirUiTokens.TextSize.Caption
    val muted = host.colorTextMuted
    val ink = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(
            AirColorUtils.multiplyAlpha(muted, (255 * AirUiTokens.Button.DisabledAlpha).roundToInt()),
            muted,
        ),
    )
    setTextColor(ink)
    gravity = Gravity.CENTER
    includeFontPadding = false
    minWidth = 0
    minHeight = 0
    minimumWidth = host.dp(AirUiTokens.Layout.IconTouchSize)
    minimumHeight = host.dp(AirUiTokens.Layout.IconTouchSize)
    setPaddingRelative(0, 0, 0, 0)
    background = RippleDrawable(
        ColorStateList.valueOf(ColorUtils.setAlphaComponent(muted, 32)),
        null,
        GradientDrawable().apply {
            cornerRadius = host.dp(AirUiTokens.Radius.Sm).toFloat()
            setColor(Color.WHITE)
        },
    )
    setAirStartIcon(host, R.drawable.ic_air_reset, muted, sizeDp = 13)
    TextViewCompat.setCompoundDrawableTintList(this, ink)
    isEnabled = false
    setTag(R.id.interaction_anchor, "floating.panel.reset")
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply {
        gravity = Gravity.END
        marginStart = horizontalMarginPx
        marginEnd = horizontalMarginPx
        bottomMargin = host.dp(AirUiTokens.Space.Sm)
    }
    enableSoftPressFeedback()
    setOnClickListener { if (isEnabled) onReset() }
}

internal fun panelSectionLabel(host: MainUiHost, text: String): TextView = TextView(host).apply {
    this.text = text
    textSize = AirUiTokens.TextSize.BodySmall
    typeface = Typeface.DEFAULT_BOLD
    setTextColor(host.colorTextMuted)
    setPadding(0, host.dp(AirUiTokens.SettingsPanel.SectionGap), 0, host.dp(AirUiTokens.SettingsPanel.ControlGap))
    ViewCompat.setAccessibilityHeading(this, true)
}

internal fun panelSwitch(
    host: MainUiHost,
    text: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
): SwitchCompat = settingSwitch(host, text, checked, onCheckedChange).apply {
    minHeight = host.dp(AirUiTokens.SettingsPanel.SwitchMinHeight)
    switchPadding = host.dp(AirUiTokens.Space.ButtonH)
    setPadding(0, host.dp(AirUiTokens.SettingsPanel.ControlGap), 0, host.dp(AirUiTokens.SettingsPanel.ControlGap))
}
