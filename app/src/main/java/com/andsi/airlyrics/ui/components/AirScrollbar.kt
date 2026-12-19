package com.andsi.airlyrics.ui.components

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import androidx.core.graphics.ColorUtils
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.AirLyricsPalette
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorTextStrong
import kotlin.math.roundToInt

internal fun View.applyAirScrollbar(host: MainUiHost) {
    val thumb = configureVerticalScrollbar() ?: return
    host.bindAppearance(this) { thumb.setColor(scrollbarColor(host.colorTextStrong)) }
}

internal fun View.applyAirScrollbar(palette: AirLyricsPalette) {
    configureVerticalScrollbar()?.setColor(scrollbarColor(palette.textStrong))
}

private fun scrollbarColor(ink: Int) = ColorUtils.setAlphaComponent(ink, 102)

private fun View.configureVerticalScrollbar(): GradientDrawable? {
    val width = (4 * resources.displayMetrics.density).roundToInt()
    isVerticalScrollBarEnabled = true
    scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
    scrollBarSize = width
    isScrollbarFadingEnabled = true
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null

    verticalScrollbarTrackDrawable = null
    val thumb = GradientDrawable().apply {
        setSize(width, width)
        cornerRadius = width / 2f
    }
    verticalScrollbarThumbDrawable = thumb
    return thumb
}
