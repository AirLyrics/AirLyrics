package com.andsi.airlyrics.ui.components

import android.annotation.SuppressLint
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.RadioButton
import android.widget.TextView
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.KeyedOptionItem
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.model.OptionItem

@SuppressLint("ViewConstructor")
internal class LiveOptionGrid(
    private val host: MainUiHost,
    items: List<KeyedOptionItem> = emptyList(),
    comfortableLines: Int = 1,
) : AdaptiveGridLayout(
    host, AirUiTokens.Layout.OptionColumns,
    host.dp(AirUiTokens.SettingsPanel.ControlGap), host.dp(AirUiTokens.SettingsPanel.ControlGap),
    comfortableLines = comfortableLines,
) {
    private val options = mutableMapOf<String, OptionSelectionMotion>()

    init {
        setPadding(0, 0, 0, host.dp(AirUiTokens.Space.Sm))
        items.forEach(::addOption)
    }

    fun addOption(item: KeyedOptionItem): TextView {
        val button = gridButton(
            OptionItem(item.title, item.selected, mirrorContent = item.mirrorContent) {
                item.action()
                select(item.key)
            },
            checkable = true,
        )
        item.typeface?.let { button.typeface = it }
        item.accessibilityLabel?.let { button.contentDescription = it }
        val selection = OptionSelectionMotion(host, button, item.selected)
        item.createIllustration?.invoke(button)?.let { illustration ->
            button.setCompoundDrawablesRelative(button.compoundDrawablesRelative[0], illustration, null, null)
        }
        addView(button, options.size)
        options[item.key] = selection
        return button
    }

    fun select(key: String) {
        options.forEach { (optionKey, selection) -> selection.select(optionKey == key) }
    }

    fun removeOption(key: String) {
        options.remove(key)?.let { removeView(it.view) }
    }

    fun addAction(title: String, onClick: () -> Unit): TextView =
        gridButton(OptionItem(title, selected = false, action = onClick), checkable = false).also { addView(it) }

    private fun gridButton(item: OptionItem, checkable: Boolean): TextView =
        host.optionButton(item).apply {
            minimumHeight = host.dp(AirUiTokens.SettingsPanel.OptionMinHeight)
            val horizontal = host.dp(AirUiTokens.SettingsPanel.ControlGap)
            val vertical = host.dp(AirUiTokens.Space.ControlV)
            setPaddingRelative(horizontal, vertical, horizontal, vertical)
            isFocusable = true
            accessibilityDelegate = object : AccessibilityDelegate() {
                @Suppress("DEPRECATION") // Android 8–16 expose checked state as a Boolean.
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = if (checkable) RadioButton::class.java.name else Button::class.java.name
                    if (checkable) {
                        info.isCheckable = true
                        info.isChecked = host.isSelected
                    }
                }
            }
        }
}
