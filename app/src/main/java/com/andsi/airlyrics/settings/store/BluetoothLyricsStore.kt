package com.andsi.airlyrics.settings.store

import android.content.Context
import com.andsi.airlyrics.core.prefs.prefs

internal object BluetoothLyricsStore {
    private const val PREFS = "bluetooth_lyrics"
    private const val ENABLED = "enabled"
    private const val DEVICES = "devices"
    private val addressPattern = Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")
    private val listeners = mutableSetOf<() -> Unit>()

    fun isEnabled(context: Context) = prefs(context, PREFS).getBoolean(ENABLED, false)

    fun selectedDevices(context: Context) = prefs(context, PREFS).getStringSet(DEVICES)

    fun setEnabled(context: Context, enabled: Boolean) {
        if (enabled == isEnabled(context)) return
        prefs(context, PREFS).setBoolean(ENABLED, enabled)
        listeners.toList().forEach { it() }
    }

    fun setDeviceSelected(context: Context, address: String, selected: Boolean) {
        val id = address.uppercase()
        if (!addressPattern.matches(id)) return
        val previous = selectedDevices(context)
        if ((id in previous) == selected) return
        prefs(context, PREFS).setStringSet(DEVICES, if (selected) previous + id else previous - id)
        listeners.toList().forEach { it() }
    }

    // Both the settings page and the running overlay service use the main thread.
    fun observe(listener: () -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }
}
