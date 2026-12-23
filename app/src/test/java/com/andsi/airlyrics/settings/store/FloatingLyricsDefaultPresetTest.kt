package com.andsi.airlyrics.settings.store

import android.graphics.Color
import android.view.Gravity
import com.andsi.airlyrics.core.model.FloatingLyricsFontFamily
import com.andsi.airlyrics.core.model.FloatingLyricsFontWeight
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FloatingLyricsDefaultPresetTest : SettingsStoreTestBase() {
    @Test
    fun startsWithSubtitleStyleAndCollapsedPreview() {
        val style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(FloatingLyricsStyleStore.PRESET_SUBTITLE, style.presetName)
        assertFalse(style.backgroundEnabled)
        assertDefaultAppearance(style)
        assertEquals(100 to 300, FloatingLyricsStyleStore.getPosition(context))
        assertFalse(FloatingLyricsStyleStore.isPreviewExpanded(context))
        assertFalse(FloatingLyricsStyleStore.isAutoHideWhenPaused(context))
        assertFalse(FloatingLyricsStyleStore.isAutoHideWhenLyricsUnavailable(context))
    }

    @Test
    fun returnsDefaultBubbleStyle() {
        FloatingLyricsStyleStore.applyPreset(context, FloatingLyricsStyleStore.PRESET_BUBBLE)
        val style = FloatingLyricsStyleStore.getStyle(context)
        assertEquals(FloatingLyricsStyleStore.PRESET_BUBBLE, style.presetName)
        assertTrue(style.backgroundEnabled)
        assertDefaultAppearance(style)
    }

    @Test
    fun appliesRecommendedPhoneStyle() = with(FloatingLyricsStyleStore) {
        val recommended = presets(context).single { it.key == "recommended" }
        applyPreset(context, recommended.key)
        with(getStyle(context)) {
            assertEquals(recommended.key, presetName)
            assertEquals(14f, textSizeSp)
            assertEquals(300, fontWeight)
            assertEquals(Color.argb(204, 38, 198, 218), textColor)
            assertEquals(Color.rgb(236, 64, 122), wordByWordHighlightColor)
            assertFalse(backgroundEnabled)
            assertTrue(glow.enabled)
            assertEquals(100, glow.strengthPercent)
            assertEquals(100, glow.spreadPercent)
        }
    }

    private fun assertDefaultAppearance(style: FloatingLyricsStyle) {
        assertEquals(18f, style.textSizeSp)
        assertEquals(Color.WHITE, style.textColor)
        assertEquals(Color.rgb(120, 220, 255), style.wordByWordHighlightColor)
        assertEquals(Color.BLACK, style.shadowColor)
        assertEquals(8f, style.shadowRadius)
        assertEquals(Color.rgb(10, 14, 24), style.backgroundColor)
        assertEquals(170, style.backgroundAlpha)
        assertEquals(20, style.cornerRadiusDp)
        assertEquals(18, style.paddingHorizontalDp)
        assertEquals(10, style.paddingVerticalDp)
        assertEquals(85, style.maxWidthPercent)
        assertEquals(Gravity.CENTER, style.gravity)
        assertEquals(FloatingLyricsFontFamily.SYSTEM_DEFAULT, style.fontFamily)
        assertEquals(FloatingLyricsFontWeight.DEFAULT, style.fontWeight)
    }
}
