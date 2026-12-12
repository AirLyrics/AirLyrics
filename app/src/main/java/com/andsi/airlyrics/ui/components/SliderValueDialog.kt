package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.doOnDetach
import androidx.core.widget.doAfterTextChanged
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorDanger
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong

internal fun MainUiHost.showSliderValueDialog(
    anchor: View,
    title: String,
    value: Int,
    values: IntProgression,
    format: (Int) -> String,
    onClosed: () -> Unit,
    onApply: (Int) -> Unit,
): Dialog {
    val host = this
    val rangeText = "${format(values.first)} – ${format(values.last)}"
    val strokeWidth = host.dp(AirUiTokens.Stroke.Hairline)
    val strokeColor = host.colorStroke
    val hintColor = host.colorTextMuted
    val errorColor = host.colorDanger
    val fieldBackground = GradientDrawable().apply {
        cornerRadius = host.dp(AirUiTokens.Radius.Sm).toFloat()
        setColor(host.colorSurfaceLight)
        setStroke(strokeWidth, strokeColor)
    }
    val input = CaretEditText(host).apply {
        setSingleLine()
        inputType = InputType.TYPE_CLASS_NUMBER or
            (if (values.first < 0) InputType.TYPE_NUMBER_FLAG_SIGNED else 0)
        imeOptions = EditorInfo.IME_ACTION_DONE
        contentDescription = title
        textSize = AirUiTokens.TextSize.Button
        minimumHeight = host.dp(AirUiTokens.Layout.IconTouchSize)
        setPaddingRelative(host.dp(AirUiTokens.Space.ButtonH), 0, host.dp(AirUiTokens.Space.ButtonH), 0)
        setTextColor(host.colorTextStrong)
        highlightColor = ColorUtils.setAlphaComponent(host.colorAccent, 80)
        backgroundTintList = null
        background = fieldBackground
        setText(value.toString())
    }
    val feedback = TextView(host).apply {
        text = rangeText
        textSize = AirUiTokens.TextSize.BodySmall
        setTextColor(hintColor)
        setPadding(0, host.dp(AirUiTokens.Space.Sm), 0, 0)
    }
    var rejected = false
    var feedbackAmount = 0f
    var feedbackMotion: ValueAnimator? = null

    fun renderFeedback(amount: Float) {
        feedbackAmount = amount
        fieldBackground.setStroke(strokeWidth, ColorUtils.blendARGB(strokeColor, errorColor, amount))
        feedback.setTextColor(ColorUtils.blendARGB(hintColor, errorColor, amount))
    }

    fun showFeedback(invalid: Boolean) {
        if (rejected == invalid) return
        rejected = invalid
        input.sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        feedbackMotion?.cancel()
        val target = if (invalid) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            renderFeedback(target)
            return
        }
        val motion = ValueAnimator.ofFloat(feedbackAmount, target).apply {
            duration = AirUiTokens.Motion.FeedbackInMs
            interpolator = floatingPanelEaseOut
            addUpdateListener { renderFeedback(it.animatedValue as Float) }
            doOnEnd { if (feedbackMotion === it) feedbackMotion = null }
        }
        feedbackMotion = motion
        motion.start()
    }

    ViewCompat.setAccessibilityDelegate(
        input,
        object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(hostView: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(hostView, info)
                info.isContentInvalid = rejected
                info.error = rangeText.takeIf { rejected }
            }
        },
    )
    fun validValue() = input.text?.toString()?.trim()?.replace('−', '-')?.toIntOrNull()?.takeIf { it in values }
    input.doAfterTextChanged {
        if (rejected && (validValue() != null)) showFeedback(invalid = false)
    }
    input.doOnDetach { feedbackMotion?.cancel() }

    var acceptingInput = true
    lateinit var dialog: Dialog
    fun submit() {
        if (!acceptingInput) return
        val next = validValue()
        if (next == null) {
            showFeedback(invalid = true)
            input.requestFocus()
            return
        }
        acceptingInput = false
        onApply(next)
        dialog.dismiss()
    }

    dialog = showAirDialog(
        title = title,
        revealFrom = anchor,
        positiveText = null,
        negativeText = null,
        onUserDismiss = { acceptingInput = false },
        afterUserDismiss = onClosed,
        body = {
            val field = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, host.dp(AirUiTokens.Space.Xl), 0, 0)
                addView(input)
                addView(feedback)
            }
            addView(field)
            val actions = AdaptiveGridLayout(host, 2, host.dp(AirUiTokens.Space.Xl), host.dp(AirUiTokens.Space.Sm))
            val cancel = actionButton(host, host.getString(R.string.ui_cancel)) { dialog.cancel() }
            host.styleAirTonalButton(cancel, AirTonalButtonTone.DEFAULT)
            cancel.isFocusable = true
            actions.addView(cancel)
            val apply = actionButton(host, host.getString(R.string.ui_apply), ::submit)
            apply.isFocusable = true
            actions.addView(apply)
            addView(actions)
        },
    )
    input.setOnEditorActionListener { _, action, _ ->
        if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
        submit()
        true
    }
    input.requestFocus()
    input.selectAll()
    @Suppress("DEPRECATION") // Android 8–10 need resize to receive IME insets.
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    input.post {
        if (dialog.isShowing && acceptingInput) {
            dialog.window?.let { WindowCompat.getInsetsController(it, input).show(WindowInsetsCompat.Type.ime()) }
        }
    }
    return dialog
}
