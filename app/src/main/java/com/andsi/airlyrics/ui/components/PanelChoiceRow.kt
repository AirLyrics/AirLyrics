package com.andsi.airlyrics.ui.components

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatCheckedTextView
import androidx.core.view.ViewCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong

private const val CHOICE_MENU_WIDTH_DP = 184
private const val CHOICE_CHECK_WIDTH_DP = 16

internal fun MainUiHost.panelChoiceRow(
    label: CharSequence,
    options: List<CharSequence>,
    selectedIndex: Int,
    onSelectionChanged: (Int) -> Unit = {},
): View {
    require(selectedIndex in options.indices)
    var currentIndex = selectedIndex
    val labelView = TextView(this).apply {
        text = label
        textSize = AirUiTokens.TextSize.Button
        bindAppearance(this) { it.setTextColor(colorTextStrong) }
    }
    val valueView = TextView(this).apply {
        text = options[currentIndex]
        textSize = AirUiTokens.TextSize.Body
        bindAppearance(this) { it.setTextColor(colorTextMuted) }
    }
    val chevron = airIconView(R.drawable.ic_air_chevron_right, colorTextMuted).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        rotation = 90f
        layoutParams = LinearLayout.LayoutParams(dp(AirUiTokens.Layout.IconSize), dp(AirUiTokens.Layout.IconSize))
        bindAppearance(this) { it.imageTintList = ColorStateList.valueOf(colorTextMuted) }
    }
    val row = AdaptiveLabelValueLayout(
        context = this,
        labelView = labelView,
        valueView = valueView,
        trailingView = chevron,
        horizontalGapPx = dp(AirUiTokens.SettingsPanel.ControlGap),
        verticalGapPx = dp(AirUiTokens.Space.Lg),
        trailingGapPx = dp(AirUiTokens.Space.Sm),
    ).apply {
        minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
        setPadding(0, dp(AirUiTokens.Space.Xl), 0, dp(AirUiTokens.Space.Xl))
        isFocusable = true
        ViewCompat.setScreenReaderFocusable(this, true)
        enableSoftPressFeedback()
    }
    val menu = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val inset = dp(AirUiTokens.Space.Sm)
        setPadding(inset, inset, inset, inset)
        val surface = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Md).toFloat()
        }
        background = surface
        bindAppearance(this) {
            surface.setColor(colorCard)
            surface.setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
        }
        ViewCompat.setAccessibilityPaneTitle(this, label)
    }
    val popup = AnchoredMenuPopup(menu) { fraction ->
        chevron.rotation = 90f - (180f * fraction)
    }
    val buttons = options.mapIndexed { index, option ->
        panelMenuOption(option, index == currentIndex).also {
            menu.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }
    buttons.forEachIndexed { index, button ->
        button.setOnClickListener {
            val changed = index != currentIndex
            if (changed) {
                buttons[currentIndex].apply {
                    isChecked = false
                    updatePanelMenuSelection(this)
                }
                button.isChecked = true
                updatePanelMenuSelection(button)
                currentIndex = index
                valueView.text = options[index]
            }
            popup.dismiss()
            if (changed) onSelectionChanged(index)
        }
    }
    popup.setOnDismissListener {
        if (row.isAttachedToWindow && row.isShown && !row.isInTouchMode) row.requestFocus()
    }
    row.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = popup.dismissImmediately()
        },
    )
    row.setOnClickListener {
        if (popup.isShowing) {
            popup.dismiss()
            return@setOnClickListener
        }
        if (!row.isAttachedToWindow || !row.isShown || (row.width <= 0)) return@setOnClickListener
        popup.width = minOf(row.width, dp(CHOICE_MENU_WIDTH_DP))
        popup.showAsDropDown(row, 0, dp(AirUiTokens.Space.Sm), Gravity.END)
        if (!row.isInTouchMode) buttons[currentIndex].requestFocus()
    }
    return row
}

private fun MainUiHost.panelMenuOption(
    title: CharSequence,
    selected: Boolean,
): AppCompatCheckedTextView = AppCompatCheckedTextView(this).apply {
    text = title
    setCheckMarkDrawable(null)
    isChecked = selected
    textSize = AirUiTokens.TextSize.Button
    gravity = Gravity.START or Gravity.CENTER_VERTICAL
    minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
    val side = dp(AirUiTokens.SettingsPanel.ControlGap)
    val vertical = dp(AirUiTokens.Space.Lg)
    setPaddingRelative(side, vertical, side, vertical)
    setAirStartIcon(
        this@panelMenuOption,
        R.drawable.ic_air_check,
        Color.TRANSPARENT,
        paddingDp = AirUiTokens.Space.Xl,
        sizeDp = CHOICE_CHECK_WIDTH_DP,
    )
    bindAppearance(this) { updatePanelMenuSelection(it) }
    isFocusable = true
    enableSoftPressFeedback()
}

private fun MainUiHost.updatePanelMenuSelection(option: AppCompatCheckedTextView) {
    if (option.isChecked) {
        applyAirTonalButtonStyle(option, AirTonalButtonTone.SELECTED, AirUiTokens.Radius.Sm)
    } else {
        option.background = null
        option.setTextColor(colorTextStrong)
    }
    option.compoundDrawablesRelative[0]?.setTint(if (option.isChecked) option.currentTextColor else Color.TRANSPARENT)
}
