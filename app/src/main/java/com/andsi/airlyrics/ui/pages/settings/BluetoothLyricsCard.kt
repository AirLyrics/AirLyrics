package com.andsi.airlyrics.ui.pages.settings

import android.content.res.ColorStateList
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.components.actionButton
import com.andsi.airlyrics.ui.components.card
import com.andsi.airlyrics.ui.components.normalText
import com.andsi.airlyrics.ui.components.smallHint
import com.andsi.airlyrics.ui.model.BluetoothLyricsUiState
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.applyAirThemeTint
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorText
import com.andsi.airlyrics.ui.theme.colorTextStrong

private object BluetoothDeviceOptions

internal fun bluetoothLyricsCard(host: MainUiHost): View = with(host) {
    val state = bluetoothLyricsState()
    val devices = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        tag = BluetoothDeviceOptions
        renderOptions(host, state)
    }
    card(host) {
        addView(SwitchCompat(host).apply {
            setText(R.string.ui_bluetooth_lyrics)
            textSize = AirUiTokens.TextSize.Body
            minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
            switchPadding = dp(AirUiTokens.Space.Xl)
            isChecked = state.enabled
            bindAppearance(this) {
                it.setTextColor(colorTextStrong)
                it.applyAirThemeTint(host)
            }
            setOnCheckedChangeListener { _, enabled ->
                host.setBluetoothLyricsEnabled(enabled)
                devices.renderOptions(host, host.bluetoothLyricsState())
            }
        })
        addView(devices)
    }
}

internal fun MainUiHost.refreshBluetoothLyricsCard() {
    val options = contentContainer?.findViewWithTag<LinearLayout>(BluetoothDeviceOptions) ?: return
    options.renderOptions(this, bluetoothLyricsState())
}

private fun LinearLayout.renderOptions(host: MainUiHost, state: BluetoothLyricsUiState) {
    removeAllViews()
    visibility = if (state.enabled) View.VISIBLE else View.GONE
    if (!state.enabled) return
    addView(smallHint(host, host.getString(R.string.ui_bluetooth_lyrics_hint)))
    if (!state.hasPermission) {
        addView(actionButton(host, host.getString(R.string.ui_bluetooth_allow)) {
            host.requestBluetoothAccess()
        })
        return
    }
    if (state.devices.isEmpty()) {
        addView(smallHint(host, host.getString(R.string.ui_bluetooth_no_devices)))
        return
    }
    addView(normalText(host, host.getString(R.string.ui_bluetooth_devices)))
    val counts = state.devices.groupingBy { it.name }.eachCount()
    for (device in state.devices) {
        addView(AppCompatCheckBox(host).apply {
            text = if (counts[device.name] == 1) device.name else "${device.name} · ${device.address.takeLast(5)}"
            textSize = AirUiTokens.TextSize.Body
            minimumHeight = host.dp(AirUiTokens.Layout.IconTouchSize)
            host.bindAppearance(this) {
                it.setTextColor(host.colorText)
                it.buttonTintList = ColorStateList.valueOf(host.colorAccent)
            }
            isChecked = device.selected
            setOnCheckedChangeListener { _, selected -> host.setBluetoothLyricsDevice(device.address, selected) }
        })
    }
}
