package com.andsi.airlyrics.settings.store

import android.content.Context
import android.content.SharedPreferences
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
    private const val KEY_LAST_PRESET_NUMBER = "last_preset_number"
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

    val PRESET_SUBTITLE = FloatingLyricsPreset.Clean.key
    val PRESET_BUBBLE = FloatingLyricsPreset.Vinyl.key
    val DEFAULT_PRESET = PRESET_BUBBLE

    private val bubble = FloatingLyricsStyle(
        presetName = PRESET_BUBBLE,
        textSizeSp = FloatingLyricsTextSize.DEFAULT_SP,
        textColor = Color.WHITE,
        wordByWordHighlightColor = Color.rgb(120, 220, 255),
        shadowColor = Color.BLACK,
        shadowRadius = 8f,
        backgroundEnabled = true,
        backgroundColor = Color.rgb(10, 14, 24),
        backgroundAlpha = 170,
        cornerRadiusDp = 20,
        paddingHorizontalDp = 18,
        paddingVerticalDp = 10,
        maxWidthPercent = 85,
        gravity = Gravity.CENTER,
    )
    private val builtIns = mapOf(
        FloatingLyricsPreset.Clean to bubble.copy(presetName = PRESET_SUBTITLE, backgroundEnabled = false),
        FloatingLyricsPreset.Vinyl to bubble,
        FloatingLyricsPreset.Recommended to bubble.copy(
            presetName = FloatingLyricsPreset.Recommended.key,
            textSizeSp = 14f,
            fontWeight = 300,
            textColor = Color.argb(204, 38, 198, 218),
            wordByWordHighlightColor = Color.rgb(236, 64, 122),
            backgroundEnabled = false,
        ),
    )

    private fun prefs(context: Context) = preferenceStore(context, PREFS_NAME)

    private val FloatingLyricsPreset.Saved.prefix get() = "$key."

    private fun PreferenceStore.resolvePreset(key: String?): FloatingLyricsPreset {
        val preset = FloatingLyricsPreset.fromKey(key)
        if (preset !is FloatingLyricsPreset.Saved) return preset
        return if (contains(preset.prefix + KEY_PRESET)) preset else FloatingLyricsPreset.Vinyl
    }

    fun presets(context: Context): List<FloatingLyricsPreset> {
        val saved = prefs(context).keys.mapNotNull { key ->
            if (key.endsWith(".$KEY_PRESET")) {
                FloatingLyricsPreset.fromKey(key.removeSuffix(".$KEY_PRESET")) as? FloatingLyricsPreset.Saved
            } else null
        }
        return builtIns.keys.toList() + saved.sortedBy(FloatingLyricsPreset.Saved::number)
    }

    fun savePreset(context: Context): FloatingLyricsPreset.Saved = synchronized(FloatingLyricsFontStore.mutationLock) {
        val store = prefs(context)
        val saved = FloatingLyricsPreset.Saved(store.getInt(KEY_LAST_PRESET_NUMBER, 0) + 1)
        val snapshot = getStyle(context)
        store.edit {
            writeStyle(snapshot, savedAs = saved)
            putInt(KEY_LAST_PRESET_NUMBER, saved.number)
            putString(KEY_PRESET, saved.key)
            putBoolean(KEY_BACKGROUND_ENABLED, snapshot.backgroundEnabled)
        }
        saved
    }

    fun removePreset(
        context: Context,
        preset: FloatingLyricsPreset.Saved,
    ) = synchronized(FloatingLyricsFontStore.mutationLock) {
        val store = prefs(context)
        val prefix = preset.prefix
        store.edit {
            store.keys.filter { it.startsWith(prefix) }.forEach { remove(it) }
            if (store.getString(KEY_PRESET) == preset.key) putString(KEY_PRESET, DEFAULT_PRESET)
        }
    }

    fun isPreviewExpanded(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_PREVIEW_EXPANDED, defaultValue = false)
    }

    fun setPreviewExpanded(context: Context, expanded: Boolean) {
        prefs(context).setBoolean(KEY_PREVIEW_EXPANDED, expanded)
    }

    fun getGlowStyle(context: Context) = prefs(context).readGlowStyle("")

    private fun PreferenceStore.readGlowStyle(prefix: String) = LyricsGlowStyle(
        getBoolean(prefix + KEY_GLOW_ENABLED, bubble.glow.enabled),
        getInt(prefix + KEY_GLOW_STRENGTH, bubble.glow.strengthPercent),
        getInt(prefix + KEY_GLOW_SPREAD, bubble.glow.spreadPercent),
    ).normalized()

    private fun PreferenceStore.readStyle(prefix: String = ""): FloatingLyricsStyle {
        val preset = resolvePreset(getString(prefix + KEY_PRESET, PRESET_SUBTITLE))
        val backgroundEnabled = (builtIns[preset] ?: bubble).backgroundEnabled
        return FloatingLyricsStyle(
            presetName = preset.key,
            textSizeSp = FloatingLyricsTextSize.normalize(
                getFloat(prefix + KEY_TEXT_SIZE, bubble.textSizeSp),
            ),
            textColor = getInt(prefix + KEY_TEXT_COLOR, bubble.textColor),
            wordByWordHighlightColor = getInt(
                prefix + KEY_WORD_BY_WORD_HIGHLIGHT_COLOR,
                bubble.wordByWordHighlightColor,
            ),
            shadowColor = getInt(prefix + KEY_SHADOW_COLOR, bubble.shadowColor),
            shadowRadius = getFloat(prefix + KEY_SHADOW_RADIUS, bubble.shadowRadius),
            backgroundEnabled = getBoolean(prefix + KEY_BACKGROUND_ENABLED, backgroundEnabled),
            backgroundColor = getInt(prefix + KEY_BACKGROUND_COLOR, bubble.backgroundColor),
            backgroundAlpha = getInt(prefix + KEY_BACKGROUND_ALPHA, bubble.backgroundAlpha),
            backgroundBlurPercent = getInt(prefix + KEY_BACKGROUND_BLUR, bubble.backgroundBlurPercent).coerceIn(0, 100),
            cornerRadiusDp = getInt(prefix + KEY_CORNER_RADIUS, bubble.cornerRadiusDp),
            paddingHorizontalDp = getInt(prefix + KEY_PADDING_HORIZONTAL, bubble.paddingHorizontalDp),
            paddingVerticalDp = getInt(prefix + KEY_PADDING_VERTICAL, bubble.paddingVerticalDp),
            maxWidthPercent = getInt(prefix + KEY_MAX_WIDTH_PERCENT, bubble.maxWidthPercent),
            gravity = getInt(prefix + KEY_GRAVITY, bubble.gravity),
            fontFamily = FloatingLyricsFontFamily.fromKey(
                getString(prefix + KEY_FONT_FAMILY, bubble.fontFamily.key),
            ),
            fontWeight = FloatingLyricsFontWeight.normalize(
                getInt(prefix + KEY_FONT_WEIGHT, bubble.fontWeight),
            ),
            glow = readGlowStyle(prefix),
            customFontId = getString(prefix + KEY_CUSTOM_FONT_ID),
            rotationDegrees = FloatingLyricsRotation.normalize(
                getInt(prefix + KEY_ROTATION_DEGREES, bubble.rotationDegrees),
            ),
        )
    }

    fun getStyle(context: Context): FloatingLyricsStyle = synchronized(FloatingLyricsFontStore.mutationLock) {
        val prefs = prefs(context)
        val style = prefs.readStyle()
        val available = FloatingLyricsFontStore.normalizeStyle(context, style)
        val storedFamily = prefs.getString(KEY_FONT_FAMILY, bubble.fontFamily.key)
        if (available.fontFamily.key != storedFamily || available.customFontId != style.customFontId) {
            prefs.edit {
                putString(KEY_FONT_FAMILY, available.fontFamily.key)
                putString(KEY_CUSTOM_FONT_ID, available.customFontId)
            }
        }
        available
    }

    fun getPresetDefaults(preset: String): FloatingLyricsStyle =
        builtIns[FloatingLyricsPreset.fromKey(preset)] ?: bubble

    private fun PreferenceStore.defaultsFor(preset: FloatingLyricsPreset): FloatingLyricsStyle =
        if (preset is FloatingLyricsPreset.Saved) readStyle(preset.prefix) else getPresetDefaults(preset.key)

    fun getPresetDefaults(
        context: Context,
        preset: String,
    ): FloatingLyricsStyle = synchronized(FloatingLyricsFontStore.mutationLock) {
        val store = prefs(context)
        val defaults = store.defaultsFor(store.resolvePreset(preset))
        if (defaults.fontFamily == FloatingLyricsFontFamily.SYSTEM_DEFAULT) defaults
        else FloatingLyricsFontStore.normalizeStyle(context, defaults)
    }

    fun setStyle(context: Context, style: FloatingLyricsStyle) = synchronized(FloatingLyricsFontStore.mutationLock) {
        val store = prefs(context)
        val available = FloatingLyricsFontStore.normalizeStyle(context, style)
        val key = store.resolvePreset(style.presetName).key
        val normalized = if (key == available.presetName) available else available.copy(presetName = key)
        store.edit { writeStyle(normalized) }
    }

    private fun SharedPreferences.Editor.writeStyle(
        style: FloatingLyricsStyle,
        savedAs: FloatingLyricsPreset.Saved? = null,
    ) {
        val prefix = savedAs?.prefix.orEmpty()
        putString(prefix + KEY_PRESET, savedAs?.key ?: style.presetName)
        putFloat(prefix + KEY_TEXT_SIZE, FloatingLyricsTextSize.normalize(style.textSizeSp))
        putInt(prefix + KEY_TEXT_COLOR, style.textColor)
        putInt(prefix + KEY_WORD_BY_WORD_HIGHLIGHT_COLOR, style.wordByWordHighlightColor)
        val (enabled, strength, spread) = style.glow.normalized()
        putBoolean(prefix + KEY_GLOW_ENABLED, enabled)
        putInt(prefix + KEY_GLOW_STRENGTH, strength)
        putInt(prefix + KEY_GLOW_SPREAD, spread)
        putInt(prefix + KEY_SHADOW_COLOR, style.shadowColor)
        putFloat(prefix + KEY_SHADOW_RADIUS, style.shadowRadius)
        putBoolean(prefix + KEY_BACKGROUND_ENABLED, style.backgroundEnabled)
        putInt(prefix + KEY_BACKGROUND_COLOR, style.backgroundColor)
        putInt(prefix + KEY_BACKGROUND_ALPHA, style.backgroundAlpha)
        putInt(prefix + KEY_BACKGROUND_BLUR, style.backgroundBlurPercent.coerceIn(0, 100))
        putInt(prefix + KEY_CORNER_RADIUS, style.cornerRadiusDp)
        putInt(prefix + KEY_PADDING_HORIZONTAL, style.paddingHorizontalDp)
        putInt(prefix + KEY_PADDING_VERTICAL, style.paddingVerticalDp)
        putInt(prefix + KEY_MAX_WIDTH_PERCENT, style.maxWidthPercent)
        putInt(prefix + KEY_ROTATION_DEGREES, FloatingLyricsRotation.normalize(style.rotationDegrees))
        putInt(prefix + KEY_GRAVITY, style.gravity)
        putString(prefix + KEY_FONT_FAMILY, style.fontFamily.key)
        putString(prefix + KEY_CUSTOM_FONT_ID, style.customFontId)
        putInt(prefix + KEY_FONT_WEIGHT, FloatingLyricsFontWeight.normalize(style.fontWeight))
    }

    fun applyPreset(context: Context, preset: String) = synchronized(FloatingLyricsFontStore.mutationLock) {
        val store = prefs(context)
        val selected = store.resolvePreset(preset)
        val defaults = store.defaultsFor(selected)
        val target = when (selected) {
            FloatingLyricsPreset.Recommended, is FloatingLyricsPreset.Saved -> defaults
            FloatingLyricsPreset.Clean, FloatingLyricsPreset.Vinyl -> {
                val current = store.readStyle()
                defaults.copy(
                    textSizeSp = current.textSizeSp,
                    textColor = AirColorUtils.withAlpha(defaults.textColor, Color.alpha(current.textColor)),
                    fontFamily = current.fontFamily,
                    customFontId = current.customFontId,
                    fontWeight = current.fontWeight,
                    rotationDegrees = current.rotationDegrees,
                )
            }
        }
        setStyle(context, target)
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
