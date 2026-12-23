package com.andsi.airlyrics.settings.store

import com.andsi.airlyrics.testutil.seedLegacyFloatingPosition
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.core.model.FloatingLyricsFontFamily
import com.andsi.airlyrics.core.model.FloatingLyricsFontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FloatingLyricsStyleStoreTest : SettingsStoreTestBase() {
    @Test
    fun previewStartsCollapsedAndRemembersExpansion() = with(FloatingLyricsStyleStore) {
        assertFalse(isPreviewExpanded(context))
        setPreviewExpanded(context, expanded = true)
        assertTrue(isPreviewExpanded(context))
    }

    @Test
    fun initialStyleMatchesCleanAndPreservesSavedVinyl() = with(FloatingLyricsStyleStore) {
        assertEquals(getPresetDefaults(PRESET_SUBTITLE), getStyle(context))
        applyPreset(context, PRESET_BUBBLE)
        assertEquals(getPresetDefaults(PRESET_BUBBLE), getStyle(context))
    }

    @Test
    fun relativePositionTakesPrecedenceAndPreservesLegacyKeys() {
        val position = com.andsi.airlyrics.core.model.FloatingPosition(0.5f, 0.8f)
        seedLegacyFloatingPosition(context, 123, 456)
        FloatingLyricsStyleStore.saveRelativePosition(context, position)
        assertEquals(position, FloatingLyricsStyleStore.getRelativePosition(context))
        assertEquals(123 to 456, FloatingLyricsStyleStore.getPosition(context))
    }

    @Test
    fun invalidRelativePositionFallsBackToLegacyMigration() {
        context.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE).edit()
            .putFloat("position_horizontal_fraction", Float.NaN)
            .putFloat("position_vertical_fraction", 0.5f).commit()
        org.junit.Assert.assertNull(FloatingLyricsStyleStore.getRelativePosition(context))
        assertFalse(FloatingLyricsStyleStore.hasLegacyPosition(context))
        seedLegacyFloatingPosition(context, 5, 10)
        assertTrue(FloatingLyricsStyleStore.hasLegacyPosition(context))
    }

    @Test
    fun appliesPresetAndClampsEditableValues() {
        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_SUBTITLE)
        FloatingLyricsStyleStore.setTextSize(context, 100f)
        FloatingLyricsStyleStore.setShadowRadius(context, -4f)
        FloatingLyricsStyleStore.setPaddingHorizontal(context, 99)
        FloatingLyricsStyleStore.setPaddingVertical(context, -10)
        FloatingLyricsStyleStore.setMaxWidthPercent(context, 20)
        FloatingLyricsStyleStore.setBackgroundColor(context, Color.argb(12, 1, 2, 3))
        FloatingLyricsStyleStore.setBackgroundAlpha(context, 12)
        FloatingLyricsStyleStore.setBackgroundEnabled(context, true)
        seedLegacyFloatingPosition(context, 321, 654)
        FloatingLyricsStyleStore.setPreviewExpanded(context, false)

        val style = FloatingLyricsStyleStore.getStyle(context)

        assertEquals(FloatingLyricsStyleStore.PRESET_SUBTITLE, style.presetName)
        assertEquals(56f, style.textSizeSp)
        assertEquals(0f, style.shadowRadius)
        assertEquals(36, style.paddingHorizontalDp)
        assertEquals(0, style.paddingVerticalDp)
        assertEquals(45, style.maxWidthPercent)
        assertTrue(style.backgroundEnabled)
        assertEquals(Color.rgb(1, 2, 3), style.backgroundColor)
        assertEquals(12, style.backgroundAlpha)
        assertEquals(321 to 654, FloatingLyricsStyleStore.getPosition(context))
        assertFalse(FloatingLyricsStyleStore.isPreviewExpanded(context))
    }

    @Test
    fun cleanLettersMatchesBubbleExceptForDisabledBackground() {
        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_BUBBLE)
        val bubbleStyle = FloatingLyricsStyleStore.getStyle(context)

        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_SUBTITLE)
        val cleanLettersStyle = FloatingLyricsStyleStore.getStyle(context)

        assertEquals(
            bubbleStyle.copy(
                presetName = FloatingLyricsStyleStore.PRESET_SUBTITLE,
                backgroundEnabled = false,
            ),
            cleanLettersStyle,
        )
    }

    @Test
    fun presetDefaultsIgnoreEditsAndFullStyleCanBeRestored() {
        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_SUBTITLE)
        FloatingLyricsStyleStore.setTextSize(context, 44f)
        FloatingLyricsStyleStore.setBackgroundEnabled(context, true)
        FloatingLyricsStyleStore.setCornerRadius(context, 4)

        val editedStyle = FloatingLyricsStyleStore.getStyle(context)
        val defaults = FloatingLyricsStyleStore.getPresetDefaults(editedStyle.presetName)

        assertEquals(18f, defaults.textSizeSp)
        assertFalse(defaults.backgroundEnabled)
        assertEquals(20, defaults.cornerRadiusDp)

        FloatingLyricsStyleStore.setStyle(context, defaults)

        assertEquals(defaults, FloatingLyricsStyleStore.getStyle(context))
    }

    @Test
    fun savedPresetsRestoreIndependentStylesWithoutChangingWindowBehavior() = with(FloatingLyricsStyleStore) {
        val custom = getStyle(context).copy(
            textSizeSp = 31f, textColor = Color.argb(88, 1, 2, 3),
            wordByWordHighlightColor = Color.GREEN, shadowColor = Color.BLUE, shadowRadius = 5.5f,
            backgroundEnabled = false, backgroundColor = Color.GRAY, backgroundAlpha = 71,
            backgroundBlurPercent = 61, cornerRadiusDp = 12, paddingHorizontalDp = 7,
            paddingVerticalDp = 5, maxWidthPercent = 64, rotationDegrees = -36,
            gravity = Gravity.END or Gravity.CENTER_VERTICAL, fontFamily = FloatingLyricsFontFamily.SERIF,
            fontWeight = 600, glow = LyricsGlowStyle(enabled = false, 75, 160),
        )
        setStyle(context, custom)
        val first = savePreset(context)
        val expected = custom.copy(presetName = first.key)
        assertEquals(expected, getStyle(context))

        setStyle(context, getPresetDefaults(PRESET_SUBTITLE))
        val second = savePreset(context)
        val other = getStyle(context)
        setLocked(context, true)
        setAutoHideWhenPaused(context, true)
        seedLegacyFloatingPosition(context, 432, 123)

        applyPreset(context, first.key)
        assertEquals(expected, getStyle(context))
        setTextSize(context, 12f)
        assertEquals(expected, getPresetDefaults(context, first.key))
        applyPreset(context, second.key)
        assertEquals(other, getStyle(context))
        assertTrue(isLocked(context))
        assertTrue(isAutoHideWhenPaused(context))
        assertEquals(432 to 123, getPosition(context))

        removePreset(context, first)
        assertEquals(other, getStyle(context))
        assertEquals(listOf(PRESET_SUBTITLE, PRESET_BUBBLE, "recommended", second.key), presets(context).map { it.key })
        setStyle(context, expected)
        assertEquals(DEFAULT_PRESET, getStyle(context).presetName)
    }

    @Test
    fun fontSettingsRoundTripAndNormalizeWeight() {
        assertEquals(6, FloatingLyricsFontWeight.toLevel(555))
        assertEquals(600, FloatingLyricsFontWeight.fromLevel(6))

        FloatingLyricsStyleStore.setStyle(
            context,
            FloatingLyricsStyleStore.getStyle(context).copy(
                fontFamily = FloatingLyricsFontFamily.SERIF,
                fontWeight = 555,
            ),
        )

        var style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(FloatingLyricsFontFamily.SERIF, style.fontFamily)
        assertEquals(600, style.fontWeight)

        context.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE)
            .edit()
            .putString("font_family", "future_font")
            .putInt("font_weight", 2_000)
            .commit()

        style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(FloatingLyricsFontFamily.SYSTEM_DEFAULT, style.fontFamily)
        assertEquals(FloatingLyricsFontWeight.MAX, style.fontWeight)
    }

    @Test
    fun removedFontFamiliesFallBackToSystemDefaultWithoutChangingOtherSettings() {
        val prefs = context.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE)
        FloatingLyricsStyleStore.setTextSize(context, 32f)
        for (key in listOf("sans_serif", "monospace", "sans_serif_condensed")) {
            prefs.edit().putString("font_family", key).putInt("font_weight", 600).commit()

            val style = FloatingLyricsStyleStore.getStyle(context)

            assertEquals(key, FloatingLyricsFontFamily.SYSTEM_DEFAULT, style.fontFamily)
            assertEquals(600, style.fontWeight)
            assertEquals(32f, style.textSizeSp)
        }
    }

    @Test
    fun fontOpacitySurvivesColorAndPresetChanges() {
        FloatingLyricsStyleStore.setTextAlpha(context, 96)
        FloatingLyricsStyleStore.setTextColor(context, Color.argb(12, 1, 2, 3))

        var style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(Color.argb(96, 1, 2, 3), style.textColor)

        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_SUBTITLE)

        style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(96, Color.alpha(style.textColor))
        assertEquals(
            Color.WHITE,
            Color.rgb(Color.red(style.textColor), Color.green(style.textColor), Color.blue(style.textColor)),
        )

        FloatingLyricsStyleStore.setTextAlpha(context, 300)
        assertEquals(255, Color.alpha(FloatingLyricsStyleStore.getStyle(context).textColor))

        FloatingLyricsStyleStore.setTextAlpha(context, -1)
        assertEquals(0, Color.alpha(FloatingLyricsStyleStore.getStyle(context).textColor))
    }

    @Test
    fun backgroundControlsPersistIndependentlyAndClampAlpha() {
        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_SUBTITLE)
        FloatingLyricsStyleStore.setBackgroundColor(context, Color.argb(127, 1, 2, 3))

        var style = FloatingLyricsStyleStore.getStyle(context)
        assertFalse(style.backgroundEnabled)
        assertEquals(Color.rgb(1, 2, 3), style.backgroundColor)
        assertEquals(170, style.backgroundAlpha)

        FloatingLyricsStyleStore.setBackgroundAlpha(context, 300)

        style = FloatingLyricsStyleStore.getStyle(context)
        assertFalse(style.backgroundEnabled)
        assertEquals(255, style.backgroundAlpha)

        FloatingLyricsStyleStore.setBackgroundEnabled(context, true)
        FloatingLyricsStyleStore.setBackgroundAlpha(context, -1)

        style = FloatingLyricsStyleStore.getStyle(context)
        assertTrue(style.backgroundEnabled)
        assertEquals(0, style.backgroundAlpha)
    }

    @Test
    fun backgroundBlurPersistsIndependentlyAndResetsWithPreset() {
        assertEquals(0, FloatingLyricsStyleStore.getStyle(context).backgroundBlurPercent)
        FloatingLyricsStyleStore.setBackgroundBlurPercent(context, 65)
        FloatingLyricsStyleStore.setBackgroundEnabled(context, false)
        FloatingLyricsStyleStore.setBackgroundAlpha(context, 90)
        FloatingLyricsStyleStore.setBackgroundColor(context, Color.RED)

        var style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(65, style.backgroundBlurPercent)
        assertEquals(90, style.backgroundAlpha)
        assertEquals(Color.RED, style.backgroundColor)
        assertFalse(style.backgroundEnabled)

        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_BUBBLE)
        assertEquals(0, FloatingLyricsStyleStore.getStyle(context).backgroundBlurPercent)
        FloatingLyricsStyleStore.setStyle(context, style)
        assertEquals(style, FloatingLyricsStyleStore.getStyle(context))

        FloatingLyricsStyleStore.setBackgroundBlurPercent(context, 200)
        assertEquals(100, FloatingLyricsStyleStore.getStyle(context).backgroundBlurPercent)
        FloatingLyricsStyleStore.setStyle(context, style.copy(backgroundBlurPercent = -10))
        assertEquals(0, FloatingLyricsStyleStore.getStyle(context).backgroundBlurPercent)

        context.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE).edit()
            .putInt("background_blur_percent", 200).commit()
        style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(100, style.backgroundBlurPercent)
    }

    @Test
    fun wordByWordHighlightColor_usesCompatibilityPreferenceKey() {
        val preferences = context.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE)
        val writtenColor = Color.rgb(12, 34, 56)

        FloatingLyricsStyleStore.setWordByWordHighlightColor(context, writtenColor)

        assertTrue(preferences.contains("karaoke_highlight_color"))
        assertEquals(writtenColor, preferences.getInt("karaoke_highlight_color", Color.TRANSPARENT))

        val persistedColor = Color.rgb(65, 43, 21)
        preferences.edit()
            .clear()
            .putInt("karaoke_highlight_color", persistedColor)
            .commit()

        assertEquals(persistedColor, FloatingLyricsStyleStore.getStyle(context).wordByWordHighlightColor)
    }

    @Test
    fun changingLockPreservesClickThroughBeforeAndAfterItIsExplicitlySet() {
        assertFalse(FloatingLyricsStyleStore.isLocked(context))
        assertFalse(FloatingLyricsStyleStore.isClickThrough(context))

        FloatingLyricsStyleStore.setLocked(context, true)

        assertTrue(FloatingLyricsStyleStore.isLocked(context))
        assertFalse(FloatingLyricsStyleStore.isClickThrough(context))

        FloatingLyricsStyleStore.setClickThrough(context, true)
        FloatingLyricsStyleStore.setLocked(context, false)

        assertFalse(FloatingLyricsStyleStore.isLocked(context))
        assertTrue(FloatingLyricsStyleStore.isClickThrough(context))
    }

    @Test
    fun changingLegacyLockPreservesEffectiveClickThrough() {
        val preferences = context.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE)
        preferences.edit().putBoolean("locked", true).remove("click_through").commit()
        assertTrue(FloatingLyricsStyleStore.isClickThrough(context))

        FloatingLyricsStyleStore.setLocked(context, false)

        assertFalse(FloatingLyricsStyleStore.isLocked(context))
        assertTrue(FloatingLyricsStyleStore.isClickThrough(context))
        assertTrue(preferences.contains("click_through"))
    }

    @Test
    fun autoHideSettingsDefaultOffAndRoundTripIndependently() {
        assertFalse(FloatingLyricsStyleStore.isAutoHideWhenPaused(context))
        assertFalse(FloatingLyricsStyleStore.isAutoHideWhenLyricsUnavailable(context))

        FloatingLyricsStyleStore.setAutoHideWhenPaused(context, true)
        assertTrue(FloatingLyricsStyleStore.isAutoHideWhenPaused(context))
        assertFalse(FloatingLyricsStyleStore.isAutoHideWhenLyricsUnavailable(context))

        FloatingLyricsStyleStore.setAutoHideWhenLyricsUnavailable(context, true)
        assertTrue(FloatingLyricsStyleStore.isAutoHideWhenPaused(context))
        assertTrue(FloatingLyricsStyleStore.isAutoHideWhenLyricsUnavailable(context))

        FloatingLyricsStyleStore.setAutoHideWhenPaused(context, false)
        assertFalse(FloatingLyricsStyleStore.isAutoHideWhenPaused(context))
        assertTrue(FloatingLyricsStyleStore.isAutoHideWhenLyricsUnavailable(context))

        FloatingLyricsStyleStore.setAutoHideWhenLyricsUnavailable(context, false)
        assertFalse(FloatingLyricsStyleStore.isAutoHideWhenLyricsUnavailable(context))
    }

}
