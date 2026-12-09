package com.andsi.airlyrics.ui.refs

import android.widget.TextView

internal class FloatingPageRefs {
    val tileSubtitles: MutableMap<String, TextView> = mutableMapOf()
    var displayControlSubtitle: TextView? = null
    var lockButton: TextView? = null
    var clickThroughButton: TextView? = null
    var refreshPreview: (() -> Unit)? = null
    var refreshDisplayScopeControls: (() -> Unit)? = null
    var refreshFonts: ((String) -> Unit)? = null

    fun registerTileSubtitle(title: String, view: TextView) {
        tileSubtitles[title] = view
    }

    fun clear() {
        tileSubtitles.clear()
        displayControlSubtitle = null
        lockButton = null
        clickThroughButton = null
        refreshPreview = null
        refreshDisplayScopeControls = null
        refreshFonts = null
    }
}
