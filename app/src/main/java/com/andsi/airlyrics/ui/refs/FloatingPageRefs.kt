package com.andsi.airlyrics.ui.refs

import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat

internal class FloatingPageRefs {
    val tileSubtitles: MutableMap<String, TextView> = mutableMapOf()
    var displayControlSubtitle: TextView? = null
    var dragLockSwitch: SwitchCompat? = null
    var clickThroughSwitch: SwitchCompat? = null
    var refreshLyricsOffset: (() -> Unit)? = null
    var refreshPreview: (() -> Unit)? = null
    var refreshDisplayScopeControls: (() -> Unit)? = null
    var refreshFonts: ((String) -> Unit)? = null

    fun registerTileSubtitle(title: String, view: TextView) {
        tileSubtitles[title] = view
    }

    fun clear() {
        tileSubtitles.clear()
        displayControlSubtitle = null
        dragLockSwitch = null
        clickThroughSwitch = null
        refreshLyricsOffset = null
        refreshPreview = null
        refreshDisplayScopeControls = null
        refreshFonts = null
    }
}
