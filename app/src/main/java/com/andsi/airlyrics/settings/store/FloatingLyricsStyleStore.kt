package com.andsi.airlyrics.settings.store

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import com.andsi.airlyrics.core.model.FloatingPosition
import com.andsi.airlyrics.core.model.FloatingLyricsFontFamily
import com.andsi.airlyrics.core.model.FloatingLyricsFontWeight
import com.andsi.airlyrics.core.model.FloatingLyricsPreset
import com.andsi.airlyrics.core.model.FloatingLyricsRotation
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.core.model.FloatingLyricsTextSize
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.core.prefs.PreferenceStore
import com.andsi.airlyrics.core.prefs.prefs as preferenceStore
import com.andsi.airlyrics.core.color.AirColorUtils

object FloatingLyricsStyleStore {
    private const val PREFS_NAME = "floating_lyrics_style"

    private const val KEY_PRESET = "preset"
    private const val KEY_TEXT_SIZE = "text_size"
    private const val KEY_TEXT_COLOR = "text_color"
    // Persisted compatibility contract. Do not change the serialized value.
    private const val KEY_WORD_BY_WORD_HIGHLIGHT_COLOR = "karaoke_highlight_color"
    private const val KEY_GLOW_ENABLED = "glow_enabled"
    private const val KEY_GLOW_STRENGTH = "glow_strength_percent"
    private const val KEY_GLOW_SPREAD = "glow_spread_percent"
    private const val KEY_SHADOW_COLOR = "shadow_color"
    private const val KEY_SHADOW_RADIUS = "shadow_radius"
    private const val KEY_BACKGROUND_ENABLED = "background_enabled"
    private const val KEY_BACKGROUND_COLOR = "background_color"
    private const val KEY_BACKGROUND_ALPHA = "background_alpha"
    private const val KEY_BACKGROUND_BLUR = "background_blur_percent"
    private const val KEY_CORNER_RADIUS = "corner_radius"
    private const val KEY_PADDING_HORIZONTAL = "padding_horizontal"
    private const val KEY_PADDING_VERTICAL = "padding_vertical"
    private const val KEY_MAX_WIDTH_PERCENT = "max_width_percent"
    private const val KEY_ROTATION_DEGREES = "rotation_degrees"
    private const val KEY_GRAVITY = "gravity"
    private const val KEY_FONT_FAMILY = "font_family"
    private const val KEY_CUSTOM_FONT_ID = "custom_font_id"
    private const val KEY_FONT_WEIGHT = "font_weight"
    private const val KEY_LOCKED = "locked"
    private const val KEY_CLICK_THROUGH = "click_through"
    private const val KEY_POS_X = "pos_x"
    private const val KEY_POS_Y = "pos_y"
    private const val KEY_POSITION_HORIZONTAL = "position_horizontal_fraction"
    private const val KEY_POSITION_VERTICAL = "position_vertical_fraction"
    private const val KEY_POSITION_VERTICAL_VERSION = "position_vertical_version"
    private const val KEY_PREVIEW_EXPANDED = "preview_expanded"
    private const val KEY_AUTO_HIDE_WHEN_PAUSED = "auto_hide_when_paused"
    private const val KEY_AUTO_HIDE_WHEN_LYRICS_UNAVAILABLE =
        "auto_hide_when_lyrics_unavailable"

    private const val DEFAULT_X = 100
    private const val DEFAULT_Y = 300
    private const val CURRENT_VERTICAL_POSITION_VERSION = 1

    const val PRESET_SUBTITLE = "subtitle"
    const val PRESET_BUBBLE = "bubble"
    const val DEFAULT_PRESET = PRESET_BUBBLE

    private data class PresetValues(
        val key: String,
        val textColor: Int = Color.WHITE,
        val wordByWordHighlightColor: Int = Color.rgb(120, 220, 255),
        val shadowColor: Int = Color.BLACK,
        val shadowRadius: Float,
        val backgroundEnabled: Boolean,
        val backgroundColor: Int,
        val backgroundAlpha: Int,
        val cornerRadiusDp: Int,
        val paddingHorizontalDp: Int,
        val paddingVerticalDp: Int,
        val maxWidthPercent: Int,
        val gravity: Int = Gravity.CENTER
    )

    private val bubblePresetValues = PresetValues(
        key = PRESET_BUBBLE,
        shadowRadius = 8f,
        backgroundEnabled = true,
        backgroundColor = Color.rgb(10, 14, 24),
        backgroundAlpha = 170,
        cornerRadiusDp = 20,
        paddingHorizontalDp = 18,
        paddingVerticalDp = 10,
        maxWidthPercent = 85
    )

    private val presetValues = listOf(
        bubblePresetValues.copy(
            key = PRESET_SUBTITLE,
            backgroundEnabled = false
        ),
        bubblePresetValues
    ).associateBy { it.key }

    val presets = listOf(
        FloatingLyricsPreset(PRESET_SUBTITLE, "Clean letters"),
        FloatingLyricsPreset(PRESET_BUBBLE, "Vinyl bubble")
    )

    private fun prefs(context: Context): PreferenceStore {
        return preferenceStore(context, PREFS_NAME)
    }

    private fun normalizePreset(key: String?): String {
        return if (key != null && presetValues.containsKey(key)) key else DEFAULT_PRESET
    }

    fun isPreviewExpanded(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_PREVIEW_EXPANDED, true)
    }

    fun setPreviewExpanded(context: Context, expanded: Boolean) {
        prefs(context).setBoolean(KEY_PREVIEW_EXPANDED, expanded)
    }

    fun getGlowStyle(context: Context): LyricsGlowStyle {
        val prefs = prefs(context)
        return LyricsGlowStyle(
            prefs.getBoolean(KEY_GLOW_ENABLED, true),
            prefs.getInt(KEY_GLOW_STRENGTH, 100),
            prefs.getInt(KEY_GLOW_SPREAD, 100)
        ).normalized()
    }

    fun getStyle(context: Context): FloatingLyricsStyle = synchronized(FloatingLyricsFontStore.mutationLock) {
        val prefs = prefs(context)
        val style = FloatingLyricsStyle(
            presetName = normalizePreset(prefs.getString(KEY_PRESET, DEFAULT_PRESET)),
            textSizeSp = FloatingLyricsTextSize.normalize(
                prefs.getFloat(KEY_TEXT_SIZE, FloatingLyricsTextSize.DEFAULT_SP)
            ),
            textColor = prefs.getInt(KEY_TEXT_COLOR, Color.WHITE),
            wordByWordHighlightColor = prefs.getInt(KEY_WORD_BY_WORD_HIGHLIGHT_COLOR, Color.rgb(120, 220, 255)),
            shadowColor = prefs.getInt(KEY_SHADOW_COLOR, Color.BLACK),
            shadowRadius = prefs.getFloat(KEY_SHADOW_RADIUS, 8f),
            backgroundEnabled = prefs.getBoolean(KEY_BACKGROUND_ENABLED, true),
            backgroundColor = prefs.getInt(KEY_BACKGROUND_COLOR, Color.rgb(10, 14, 24)),
            backgroundAlpha = prefs.getInt(KEY_BACKGROUND_ALPHA, 170),
            backgroundBlurPercent = prefs.getInt(KEY_BACKGROUND_BLUR, 0).coerceIn(0, 100),
            cornerRadiusDp = prefs.getInt(KEY_CORNER_RADIUS, 20),
            paddingHorizontalDp = prefs.getInt(KEY_PADDING_HORIZONTAL, 18),
            paddingVerticalDp = prefs.getInt(KEY_PADDING_VERTICAL, 10),
            maxWidthPercent = prefs.getInt(KEY_MAX_WIDTH_PERCENT, 85),
            gravity = prefs.getInt(KEY_GRAVITY, Gravity.CENTER),
            fontFamily = FloatingLyricsFontFamily.fromKey(
                prefs.getString(KEY_FONT_FAMILY, FloatingLyricsFontFamily.SYSTEM_DEFAULT.key)
            ),
            fontWeight = FloatingLyricsFontWeight.normalize(
                prefs.getInt(KEY_FONT_WEIGHT, FloatingLyricsFontWeight.DEFAULT)
            ),
            glow = getGlowStyle(context),
            customFontId = prefs.getString(KEY_CUSTOM_FONT_ID),
            rotationDegrees = FloatingLyricsRotation.normalize(
                prefs.getInt(KEY_ROTATION_DEGREES, FloatingLyricsRotation.DEFAULT_DEGREES)
            )
        )
        val available = FloatingLyricsFontStore.normalizeStyle(context, style)
        if (available.fontFamily.key != prefs.getString(KEY_FONT_FAMILY,
                FloatingLyricsFontFamily.SYSTEM_DEFAULT.key) || available.customFontId != style.customFontId) {
            prefs.edit {
                putString(KEY_FONT_FAMILY, available.fontFamily.key)
                putString(KEY_CUSTOM_FONT_ID, available.customFontId)
            }
        }
        available
    }

    fun getPresetDefaults(preset: String): FloatingLyricsStyle {
        val values = presetValues[normalizePreset(preset)] ?: bubblePresetValues
        return FloatingLyricsStyle(
            presetName = values.key,
            textSizeSp = FloatingLyricsTextSize.DEFAULT_SP,
            textColor = values.textColor,
            wordByWordHighlightColor = values.wordByWordHighlightColor,
            shadowColor = values.shadowColor,
            shadowRadius = values.shadowRadius,
            backgroundEnabled = values.backgroundEnabled,
            backgroundColor = values.backgroundColor,
            backgroundAlpha = values.backgroundAlpha,
            cornerRadiusDp = values.cornerRadiusDp,
            paddingHorizontalDp = values.paddingHorizontalDp,
            paddingVerticalDp = values.paddingVerticalDp,
            maxWidthPercent = values.maxWidthPercent,
            gravity = values.gravity,
            fontFamily = FloatingLyricsFontFamily.SYSTEM_DEFAULT,
            fontWeight = FloatingLyricsFontWeight.DEFAULT
        )
    }

    fun setStyle(context: Context, style: FloatingLyricsStyle) = synchronized(FloatingLyricsFontStore.mutationLock) {
        val available = FloatingLyricsFontStore.normalizeStyle(context, style)
        prefs(context).edit {
            putString(KEY_PRESET, normalizePreset(style.presetName))
            putFloat(KEY_TEXT_SIZE, FloatingLyricsTextSize.normalize(style.textSizeSp))
            putInt(KEY_TEXT_COLOR, style.textColor)
            putInt(KEY_WORD_BY_WORD_HIGHLIGHT_COLOR, style.wordByWordHighlightColor)
            val glow = style.glow.normalized()
            putBoolean(KEY_GLOW_ENABLED, glow.enabled)
            putInt(KEY_GLOW_STRENGTH, glow.strengthPercent)
            putInt(KEY_GLOW_SPREAD, glow.spreadPercent)
            putInt(KEY_SHADOW_COLOR, style.shadowColor)
            putFloat(KEY_SHADOW_RADIUS, style.shadowRadius)
            putBoolean(KEY_BACKGROUND_ENABLED, style.backgroundEnabled)
            putInt(KEY_BACKGROUND_COLOR, style.backgroundColor)
            putInt(KEY_BACKGROUND_ALPHA, style.backgroundAlpha)
            putInt(KEY_BACKGROUND_BLUR, style.backgroundBlurPercent.coerceIn(0, 100))
            putInt(KEY_CORNER_RADIUS, style.cornerRadiusDp)
            putInt(KEY_PADDING_HORIZONTAL, style.paddingHorizontalDp)
            putInt(KEY_PADDING_VERTICAL, style.paddingVerticalDp)
            putInt(KEY_MAX_WIDTH_PERCENT, style.maxWidthPercent)
            putInt(KEY_ROTATION_DEGREES, FloatingLyricsRotation.normalize(style.rotationDegrees))
            putInt(KEY_GRAVITY, style.gravity)
            putString(KEY_FONT_FAMILY, available.fontFamily.key)
            putString(KEY_CUSTOM_FONT_ID, available.customFontId)
            putInt(KEY_FONT_WEIGHT, FloatingLyricsFontWeight.normalize(style.fontWeight))
        }
    }

    fun applyPreset(context: Context, preset: String) {
        val values = presetValues[normalizePreset(preset)] ?: return
        val prefs = prefs(context)
        val textAlpha = Color.alpha(prefs.getInt(KEY_TEXT_COLOR, Color.WHITE))
        prefs.edit {
            putString(KEY_PRESET, values.key)
            putInt(KEY_TEXT_COLOR, AirColorUtils.withAlpha(values.textColor, textAlpha))
            putInt(KEY_WORD_BY_WORD_HIGHLIGHT_COLOR, values.wordByWordHighlightColor)
            putBoolean(KEY_GLOW_ENABLED, true)
            putInt(KEY_GLOW_STRENGTH, 100)
            putInt(KEY_GLOW_SPREAD, 100)
            putInt(KEY_SHADOW_COLOR, values.shadowColor)
            putFloat(KEY_SHADOW_RADIUS, values.shadowRadius)
            putBoolean(KEY_BACKGROUND_ENABLED, values.backgroundEnabled)
            putInt(KEY_BACKGROUND_COLOR, values.backgroundColor)
            putInt(KEY_BACKGROUND_ALPHA, values.backgroundAlpha)
            putInt(KEY_BACKGROUND_BLUR, 0)
            putInt(KEY_CORNER_RADIUS, values.cornerRadiusDp)
            putInt(KEY_PADDING_HORIZONTAL, values.paddingHorizontalDp)
            putInt(KEY_PADDING_VERTICAL, values.paddingVerticalDp)
            putInt(KEY_MAX_WIDTH_PERCENT, values.maxWidthPercent)
            putInt(KEY_GRAVITY, values.gravity)
        }
    }

    fun setTextSize(context: Context, textSizeSp: Float) {
        prefs(context).setFloat(KEY_TEXT_SIZE, FloatingLyricsTextSize.normalize(textSizeSp))
    }

    fun setTextColor(context: Context, color: Int) {
        val prefs = prefs(context)
        val currentAlpha = Color.alpha(prefs.getInt(KEY_TEXT_COLOR, Color.WHITE))
        prefs.setInt(KEY_TEXT_COLOR, AirColorUtils.withAlpha(color, currentAlpha))
    }

    fun setTextAlpha(context: Context, alpha: Int) {
        val prefs = prefs(context)
        val color = prefs.getInt(KEY_TEXT_COLOR, Color.WHITE)
        prefs.setInt(KEY_TEXT_COLOR, AirColorUtils.withAlpha(color, alpha))
    }

    fun setWordByWordHighlightColor(context: Context, color: Int) {
        prefs(context).setInt(KEY_WORD_BY_WORD_HIGHLIGHT_COLOR, color)
    }

    fun setBackgroundColor(context: Context, color: Int) {
        prefs(context).setInt(KEY_BACKGROUND_COLOR, AirColorUtils.opaqueRgb(color))
    }

    fun setBackgroundEnabled(context: Context, enabled: Boolean) {
        prefs(context).setBoolean(KEY_BACKGROUND_ENABLED, enabled)
    }

    fun setBackgroundAlpha(context: Context, alpha: Int) {
        prefs(context).setInt(KEY_BACKGROUND_ALPHA, alpha.coerceIn(0, 255))
    }

    fun setBackgroundBlurPercent(context: Context, percent: Int) {
        prefs(context).setInt(KEY_BACKGROUND_BLUR, percent.coerceIn(0, 100))
    }

    fun setGravity(context: Context, gravity: Int) {
        prefs(context).setInt(KEY_GRAVITY, gravity)
    }

    fun setShadowColor(context: Context, color: Int) {
        prefs(context).setInt(KEY_SHADOW_COLOR, color)
    }

    fun setShadowRadius(context: Context, radius: Float) {
        prefs(context).setFloat(KEY_SHADOW_RADIUS, radius.coerceIn(0f, 24f))
    }

    fun setCornerRadius(context: Context, radiusDp: Int) {
        prefs(context).setInt(KEY_CORNER_RADIUS, radiusDp.coerceIn(0, 36))
    }

    fun setPaddingHorizontal(context: Context, paddingDp: Int) {
        prefs(context).setInt(KEY_PADDING_HORIZONTAL, paddingDp.coerceIn(0, 36))
    }

    fun setPaddingVertical(context: Context, paddingDp: Int) {
        prefs(context).setInt(KEY_PADDING_VERTICAL, paddingDp.coerceIn(0, 28))
    }

    fun setMaxWidthPercent(context: Context, percent: Int) {
        prefs(context).setInt(KEY_MAX_WIDTH_PERCENT, percent.coerceIn(45, 100))
    }

    fun setLocked(context: Context, locked: Boolean) {
        val prefs = prefs(context)
        val clickThroughWasFollowingLocked = !prefs.contains(KEY_CLICK_THROUGH)
        val previousClickThrough = prefs.getBoolean(KEY_LOCKED, false)
        prefs.edit {
            if (clickThroughWasFollowingLocked) {
                putBoolean(KEY_CLICK_THROUGH, previousClickThrough)
            }
            putBoolean(KEY_LOCKED, locked)
        }
    }

    fun isLocked(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_LOCKED, false)
    }

    fun setClickThrough(context: Context, clickThrough: Boolean) {
        prefs(context).setBoolean(KEY_CLICK_THROUGH, clickThrough)
    }

    fun isClickThrough(context: Context): Boolean {
        val prefs = prefs(context)
        return prefs.getBoolean(KEY_CLICK_THROUGH, prefs.getBoolean(KEY_LOCKED, false))
    }

    fun setAutoHideWhenPaused(context: Context, enabled: Boolean) {
        prefs(context).setBoolean(KEY_AUTO_HIDE_WHEN_PAUSED, enabled)
    }

    fun isAutoHideWhenPaused(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_HIDE_WHEN_PAUSED, false)
    }

    fun setAutoHideWhenLyricsUnavailable(context: Context, enabled: Boolean) {
        prefs(context).setBoolean(KEY_AUTO_HIDE_WHEN_LYRICS_UNAVAILABLE, enabled)
    }

    fun isAutoHideWhenLyricsUnavailable(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_HIDE_WHEN_LYRICS_UNAVAILABLE, false)
    }

    fun getPosition(context: Context): Pair<Int, Int> {
        val prefs = prefs(context)
        return prefs.getInt(KEY_POS_X, DEFAULT_X) to prefs.getInt(KEY_POS_Y, DEFAULT_Y)
    }

    internal fun hasLegacyPosition(context: Context): Boolean =
        prefs(context).contains(KEY_POS_X) || prefs(context).contains(KEY_POS_Y)

    internal fun getRelativePosition(context: Context): FloatingPosition? {
        val store = prefs(context)
        val horizontal = store.getFloat(KEY_POSITION_HORIZONTAL, Float.NaN)
        val vertical = store.getFloat(KEY_POSITION_VERTICAL, Float.NaN)
        if (!horizontal.isFinite() || !vertical.isFinite()) return null
        return FloatingPosition(horizontal.coerceIn(0f, 1f), vertical.coerceIn(0f, 1f))
    }

    internal fun usesLegacyVerticalPosition(context: Context): Boolean =
        prefs(context).getInt(KEY_POSITION_VERTICAL_VERSION, 0) < CURRENT_VERTICAL_POSITION_VERSION

    internal fun saveRelativePosition(
        context: Context,
        position: FloatingPosition,
        usesLegacyVerticalPosition: Boolean = false,
    ) {
        require(position.horizontalTravelFraction.isFinite() && position.verticalTravelFraction.isFinite())
        prefs(context).edit {
            putFloat(KEY_POSITION_HORIZONTAL, position.horizontalTravelFraction.coerceIn(0f, 1f))
            putFloat(KEY_POSITION_VERTICAL, position.verticalTravelFraction.coerceIn(0f, 1f))
            putInt(KEY_POSITION_VERTICAL_VERSION, if (usesLegacyVerticalPosition) 0 else CURRENT_VERTICAL_POSITION_VERSION)
        }
    }

}
