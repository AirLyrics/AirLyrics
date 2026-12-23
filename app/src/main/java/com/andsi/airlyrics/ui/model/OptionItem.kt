package com.andsi.airlyrics.ui.model

import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.TextView

internal data class OptionItem(
    val title: String,
    val selected: Boolean,
    val mirrorContent: Boolean = false,
    val action: () -> Unit,
)

internal data class KeyedOptionItem(
    val key: String,
    val title: String,
    val selected: Boolean,
    val typeface: Typeface? = null,
    val createIllustration: ((TextView) -> Drawable)? = null,
    val accessibilityLabel: String? = null,
    val mirrorContent: Boolean = false,
    val action: () -> Unit,
)

internal data class FloatingSettingTile(
    val title: String,
    val subtitle: String,
    val iconRes: Int,
    val enabled: Boolean = true,
    val onClick: (View) -> Unit,
    val onSubtitleViewCreated: ((TextView) -> Unit)? = null,
    val onViewCreated: ((View) -> Unit)? = null,
)
