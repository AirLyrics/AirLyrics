package com.andsi.airlyrics.ui.components

import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal fun Context.adaptiveHeader(title: View, actions: View? = null, endIcon: View? = null): View {
    fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    return AdaptiveLabelValueLayout(
        context = this,
        labelView = title,
        valueView = actions ?: View(this).apply { layoutParams = ViewGroup.LayoutParams(0, 0) },
        trailingView = endIcon,
        horizontalGapPx = if (actions == null) 0 else dp(AirUiTokens.Space.Xl),
        verticalGapPx = if (actions == null) 0 else dp(AirUiTokens.Space.Sm),
        trailingGapPx = dp(AirUiTokens.Space.Xl),
        trailingAtTop = true,
    )
}
