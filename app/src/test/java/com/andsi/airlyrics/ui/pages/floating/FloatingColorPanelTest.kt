package com.andsi.airlyrics.ui.pages.floating

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Looper
import android.os.SystemClock
import android.text.Spanned
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.floating.FloatingLyricsService
import com.andsi.airlyrics.floating.SpicyLyricsSpan
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.settings.store.FloatingColorSwatchStore
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import org.robolectric.util.ReflectionHelpers
import com.andsi.airlyrics.ui.components.AdaptiveGridLayout
import com.andsi.airlyrics.ui.components.SettingsPanelHeader
import com.andsi.airlyrics.ui.components.SettingsSliderRow
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.theme.colorBackground
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSettings
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingColorPanelTest {
    private var controller: ActivityController<MainActivity>? = null
    private lateinit var host: MainUiHost
    private lateinit var scope: FloatingPageScope
    private lateinit var page: View
    private var width = 360
    private var height = 640

    @Before fun clearPreferences() {
        val app = RuntimeEnvironment.getApplication()
        listOf("floating_lyrics_style", "app_theme", "floating_color_swatches").forEach {
            app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @After fun close() {
        controller?.close()
        RuntimeEnvironment.setFontScale(1f)
        clearPreferences()
    }

    private fun open(
        id: FloatingPanelId,
        width: Int = 360,
        height: Int = 640,
        scale: Float = 1f,
        initialize: Boolean = true,
        locale: String = "en-rUS",
    ) {
        this.width = width
        this.height = height
        RuntimeEnvironment.setQualifiers("$locale-w${width}dp-h${height}dp-mdpi")
        RuntimeEnvironment.setFontScale(scale)
        host = Robolectric.buildActivity(MainActivity::class.java).setup().also { controller = it }.get().graph.uiHost
        if (initialize) {
            val style = host.floatingStyle().copy(
                textColor = Color.argb(173, 12, 34, 56),
                wordByWordHighlightColor = Color.argb(91, 71, 83, 109),
                glow = LyricsGlowStyle(enabled = false, strengthPercent = 130, spreadPercent = 150),
            )
            host.applyFloatingStyle(style)
        }
        scope = FloatingPageScope(host)
        page = scope.createView()
        layout()
        scope.restoringPanel = true
        scope.panelOpeners.getValue(id).invoke()
        layout()
    }

    private fun layout() {
        all(page).forEach { it.layoutDirection = View.LAYOUT_DIRECTION_LTR }
        page.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        page.layout(0, 0, width, height)
    }

    private fun all(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    private fun visible(view: View): List<View> = if (view.visibility != View.VISIBLE) emptyList() else listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { visible(view.getChildAt(it)) } else emptyList()

    private fun panel() = requireNotNull(scope.activeBubble)
    private fun action(label: Int) = visible(panel()).single {
        it.isClickable && when (label) {
            R.string.ui_custom_color -> it.getTag(R.id.interaction_anchor) == "floating.color.custom"
            R.string.ui_reset_to_default -> it.getTag(R.id.interaction_anchor) == "floating.panel.reset"
            R.string.ui_undo -> it.getTag(R.id.interaction_anchor) == "floating.panel.undo"
            else -> it.contentDescription == host.getString(label)
        }
    }
    private fun saveCurrentColor() {
        val button = action(R.string.ui_save_color_swatch)
        button.performClick()
        awaitSaved(button)
    }

    private fun awaitSaved(button: View) = awaitUi {
        button.contentDescription == host.getString(R.string.ui_saved)
    }

    private fun awaitUi(completed: () -> Boolean) {
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
        while (!completed()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < deadline) { "Color operation did not complete" }
            Thread.sleep(1)
        }
    }

    private fun glow() = visible(panel()).filterIsInstance<SwitchCompat>().single()
    private fun rgb(name: String) = visible(panel()).filterIsInstance<SeekBar>().single {
        it.getTag(R.id.interaction_anchor) == "floating.color.rgb.$name"
    }
    private fun spread() = visible(panel()).filterIsInstance<SeekBar>().single {
        it.contentDescription == host.getString(R.string.ui_glow_spread_short)
    }

    private fun drag(slider: SeekBar, fraction: Float) {
        val x = slider.paddingLeft + ((slider.width - slider.paddingLeft - slider.paddingRight) * fraction)
        val start = SystemClock.uptimeMillis()
        listOf(
            MotionEvent.ACTION_DOWN to (slider.width * 0.2f),
            MotionEvent.ACTION_MOVE to x, MotionEvent.ACTION_UP to x,
        ).forEachIndexed { index, (action, px) ->
            val event = MotionEvent.obtain(start, start + (index * 20L), action, px, slider.height / 2f, 0)
            try { assertTrue(slider.dispatchTouchEvent(event)) } finally { event.recycle() }
        }
    }

    @Test fun glowRgbBackAndSpreadRemainIndependentAndLastTrackIsFullyOperable() {
        open(FloatingPanelId.HIGHLIGHT_COLOR, width = 320, height = 420, scale = 1.8f)
        val originalText = host.floatingStyle().textColor
        glow().performClick()
        layout()
        assertTrue(host.floatingStyle().glow.enabled)
        action(R.string.ui_custom_color).performClick()
        layout()
        assertEquals(3, visible(panel()).filterIsInstance<SeekBar>().size)
        assertTrue(visible(panel()).none { it is SwitchCompat })
        drag(rgb("R"), 0.25f)
        drag(rgb("G"), 0.5f)
        drag(rgb("B"), 0.75f)
        val adjusted = host.floatingStyle().wordByWordHighlightColor
        assertEquals(91, Color.alpha(adjusted))
        capture("rgb-small")
        action(R.string.ui_back).performClick()
        layout()
        assertEquals(FloatingPanelId.HIGHLIGHT_COLOR, host.interactions.panel)
        assertEquals(LyricsGlowStyle(enabled = true, 130, 150), host.floatingStyle().glow)
        val grid = visible(panel()).filterIsInstance<AdaptiveGridLayout>().single()
        assertEquals(0, (0 until grid.childCount).count { grid.getChildAt(it).isSelected })
        val scroll = all(panel()).filterIsInstance<ScrollView>().single()
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        layout()
        val slider = spread()
        val bounds = Rect(0, 0, slider.width, slider.height)
        panel().offsetDescendantRectToMyCoords(slider, bounds)
        assertTrue("last slider top is clipped: $bounds", bounds.top >= scroll.top)
        assertTrue("last slider bottom is clipped: $bounds", bounds.bottom <= scroll.bottom)
        assertEquals(host.dp(48), slider.height)
        drag(slider, 0.95f)
        val finalGlow = host.floatingStyle().glow
        assertEquals(130, finalGlow.strengthPercent)
        assertTrue(finalGlow.spreadPercent > 150)
        assertEquals(0, finalGlow.spreadPercent % 10)
        assertEquals(adjusted, host.floatingStyle().wordByWordHighlightColor)
        assertEquals(originalText, host.floatingStyle().textColor)
        capture("glow-small-bottom")

        glow().performClick()
        layout()
        assertTrue(visible(panel()).filterIsInstance<SeekBar>().isEmpty())
        glow().performClick()
        layout()
        assertEquals(finalGlow, host.floatingStyle().glow)
        action(R.string.ui_custom_color).performClick()
        layout()
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        layout()
        assertEquals(FloatingPanelId.HIGHLIGHT_COLOR, host.interactions.panel)
        assertEquals(finalGlow, host.floatingStyle().glow)
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        assertNull(host.interactions.panel)
    }

    @Test fun backgroundPaletteKeepsItsOpacityAndSwitchSeparateFromRgbAndFavorites() {
        ThemeSettingsStore.setDark(RuntimeEnvironment.getApplication(), enabled = true)
        open(FloatingPanelId.BACKGROUND)
        host.applyFloatingStyle(
            host.floatingStyle().copy(
                backgroundEnabled = true, backgroundAlpha = 123, backgroundColor = Color.rgb(9, 19, 29),
                backgroundBlurPercent = 35, cornerRadiusDp = 6,
            ),
        )
        scope.panelOpeners.getValue(FloatingPanelId.BACKGROUND).invoke()
        layout()
        val initial = host.floatingStyle()
        val backgroundSwitch = visible(panel()).filterIsInstance<SwitchCompat>().single()
        backgroundSwitch.performClick()
        val opacity = visible(panel()).filterIsInstance<SeekBar>().single {
            it.contentDescription == host.getString(R.string.ui_opacity)
        }
        drag(opacity, 0.7f)
        val alphaBeforeUndo = host.floatingStyle().backgroundAlpha
        backgroundSwitch.performClick()
        assertTrue(host.floatingStyle().backgroundEnabled)
        action(R.string.ui_undo).performClick()
        assertFalse(backgroundSwitch.isChecked)
        assertFalse(host.floatingStyle().backgroundEnabled)
        assertEquals(alphaBeforeUndo, host.floatingStyle().backgroundAlpha)
        assertFalse(action(R.string.ui_undo).isEnabled)
        val blur = visible(panel()).filterIsInstance<SeekBar>().single {
            it.contentDescription == host.getString(R.string.ui_blur_amount)
        }
        drag(blur, 0.8f)
        val blurPercent = host.floatingStyle().backgroundBlurPercent
        assertTrue(blurPercent > initial.backgroundBlurPercent)
        val cornerRadius = visible(panel()).filterIsInstance<SeekBar>().single {
            it.contentDescription == host.getString(R.string.ui_corner_radius)
        }
        drag(cornerRadius, 0.8f)
        assertTrue(host.floatingStyle().cornerRadiusDp > initial.cornerRadiusDp)
        val alpha = host.floatingStyle().backgroundAlpha
        action(R.string.ui_blue).performClick()
        assertEquals(Color.rgb(66, 165, 245), host.floatingStyle().backgroundColor)
        assertEquals(alpha, host.floatingStyle().backgroundAlpha)
        assertEquals(blurPercent, host.floatingStyle().backgroundBlurPercent)
        assertFalse(host.floatingStyle().backgroundEnabled)

        val favorite = Color.rgb(168, 83, 80)
        editRgb(favorite)
        assertEquals(3, visible(panel()).filterIsInstance<SeekBar>().size)
        assertTrue(visible(panel()).none { it is SwitchCompat })
        saveCurrentColor()
        action(R.string.ui_back).performClick()
        layout()
        assertEquals(listOf(favorite), FloatingColorSwatchStore.colors(host))
        assertEquals(favorite, host.floatingStyle().backgroundColor)
        assertEquals(alpha, host.floatingStyle().backgroundAlpha)
        assertEquals(blurPercent, host.floatingStyle().backgroundBlurPercent)
        assertFalse(host.floatingStyle().backgroundEnabled)
        capture("background-palette")
        val adjusted = host.floatingStyle()
        action(R.string.ui_reset_to_default).performClick()
        layout()
        val defaults = host.floatingStyleDefaults(adjusted.presetName)
        assertEquals(defaults.backgroundColor, host.floatingStyle().backgroundColor)
        assertEquals(defaults.backgroundAlpha, host.floatingStyle().backgroundAlpha)
        assertEquals(defaults.backgroundBlurPercent, host.floatingStyle().backgroundBlurPercent)
        assertEquals(defaults.cornerRadiusDp, host.floatingStyle().cornerRadiusDp)
        assertEquals(defaults.backgroundEnabled, host.floatingStyle().backgroundEnabled)
        assertEquals(initial.textColor, host.floatingStyle().textColor)
        assertEquals(initial.shadowColor, host.floatingStyle().shadowColor)
        action(R.string.ui_undo).performClick()
        layout()
        assertEquals(adjusted, host.floatingStyle())
        assertEquals(listOf(favorite), FloatingColorSwatchStore.colors(host))

        scope.panelOpeners.getValue(FloatingPanelId.SHADOW).invoke()
        layout()
        applySavedSwatch()
        assertEquals(favorite and 0xFFFFFF, host.floatingStyle().shadowColor and 0xFFFFFF)
        assertEquals(Color.alpha(initial.shadowColor), Color.alpha(host.floatingStyle().shadowColor))
        assertEquals(adjusted.backgroundColor, host.floatingStyle().backgroundColor)
        assertEquals(adjusted.wordByWordHighlightColor, host.floatingStyle().wordByWordHighlightColor)
    }

    @Test fun backgroundLayoutKeepsControlsAndColorsReachableAcrossLocalesAndFontScales() {
        listOf("en-rUS", "zh-rCN").forEach { locale ->
            listOf(360 to 1f, 320 to 1f, 320 to 1.8f).forEach { (screenWidth, fontScale) ->
                controller?.close()
                controller = null
                clearPreferences()
                ThemeSettingsStore.setDark(RuntimeEnvironment.getApplication(), fontScale > 1f)
                open(FloatingPanelId.BACKGROUND, width = screenWidth, scale = fontScale, locale = locale)
                assertEquals(
                    if (locale == "zh-rCN") "背景气泡" else "Background bubble",
                    host.getString(R.string.ui_background_bubble),
                )

                val bubble = panel()
                fun bounds(view: View) = Rect(0, 0, view.width, view.height).also {
                    bubble.offsetDescendantRectToMyCoords(view, it)
                }
                val toggle = visible(bubble).filterIsInstance<SwitchCompat>().single()
                val opacity = visible(bubble).filterIsInstance<SeekBar>().single {
                    it.contentDescription == host.getString(R.string.ui_opacity)
                }
                val blur = visible(bubble).filterIsInstance<SeekBar>().single {
                    it.contentDescription == host.getString(R.string.ui_blur_amount)
                }
                val cornerRadius = visible(bubble).filterIsInstance<SeekBar>().single {
                    it.contentDescription == host.getString(R.string.ui_corner_radius)
                }
                val opacityBounds = bounds(opacity)
                val blurBounds = bounds(blur)
                val cornerBounds = bounds(cornerRadius)
                assertEquals(opacityBounds.left, blurBounds.left)
                assertEquals(opacityBounds.right, blurBounds.right)
                assertTrue(bounds(toggle).bottom <= opacityBounds.top)
                assertTrue(opacityBounds.bottom <= blurBounds.top)
                assertTrue(opacity.width >= host.dp(96))
                assertTrue(opacity.height >= host.dp(48))
                assertTrue(blur.height >= host.dp(48))
                assertTrue(blurBounds.bottom <= cornerBounds.top)
                assertTrue(cornerRadius.height >= host.dp(48))
                val scroll = visible(bubble).filterIsInstance<ScrollView>().single()
                assertTrue(blurBounds.bottom <= scroll.bottom)
                scroll.scrollBy(0, (cornerBounds.bottom - scroll.bottom).coerceAtLeast(0))
                assertTrue(bounds(cornerRadius).bottom <= scroll.bottom)
                scroll.scrollTo(0, 0)
                visible(bubble).filterIsInstance<TextView>().forEach textViews@ { text ->
                    val textLayout = text.layout ?: return@textViews
                    repeat(textLayout.lineCount) { line ->
                        assertEquals("Text must remain complete: ${text.text}", 0, textLayout.getEllipsisCount(line))
                    }
                    assertTrue(
                        "Text must stay inside the panel: ${text.text}",
                        bounds(text).left >= 0 && bounds(text).right <= bubble.width,
                    )
                }
                val name = "background-undo-capsule-$locale-$screenWidth-$fontScale"
                val undo = action(R.string.ui_undo)
                val close = action(R.string.ui_close)
                val closeBounds = bounds(close)
                assertFalse(undo.isEnabled)
                toggle.performClick()
                layout()
                assertTrue(undo.isEnabled)
                assertEquals(closeBounds, bounds(close))
                assertEquals(closeBounds.left, bounds(undo).right)
                capture("$name-top")
                scroll.scrollTo(0, scroll.getChildAt(0).height)
                layout()
                val custom = action(R.string.ui_custom_color)
                val customBounds = bounds(custom)
                assertTrue(customBounds.top >= scroll.top)
                assertTrue(customBounds.bottom <= scroll.bottom)
                assertTrue(custom.height >= host.dp(48))
                capture("$name-bottom")
                custom.performClick()
                layout()
                assertEquals(3, visible(bubble).filterIsInstance<SeekBar>().size)
            }
        }
    }

    @Test fun fontWeightAndTextColorUseOneUndoCapsuleAndACompactReset() {
        for ((locale, viewport) in listOf("en-rUS" to 360, "zh-rCN" to 320)) {
            controller?.close()
            controller = null
            clearPreferences()
            ThemeSettingsStore.setDark(RuntimeEnvironment.getApplication(), enabled = true)
            open(FloatingPanelId.FONT_WEIGHT, width = viewport, initialize = false, locale = locale)
            fun bounds(view: View) = Rect(0, 0, view.width, view.height).also {
                panel().offsetDescendantRectToMyCoords(view, it)
            }
            fun capsule(): View {
                val undo = action(R.string.ui_undo)
                return visible(undo).single { it.background is RippleDrawable }.also {
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, it.importantForAccessibility)
                    assertEquals(bounds(undo).right, bounds(it).right)
                }
            }
            fun assertInlineTarget(capsule: View, target: View) {
                val children = visible(capsule)
                val arrow = children.filterIsInstance<ImageView>().single()
                val label = children.filterIsInstance<TextView>().single { it.text.toString() == host.getString(R.string.ui_undo) }
                val labelBounds = bounds(label)
                assertEquals(host.dp(6), labelBounds.left - bounds(arrow).right)
                assertEquals(host.dp(6), bounds(target).left - labelBounds.right)
                assertTrue(bounds(capsule).contains(bounds(target)))
                assertFalse(target.isClickable)
                assertFalse(target.isFocusable)
            }

            val reset = action(R.string.ui_reset_to_default) as TextView
            val slider = visible(panel()).filterIsInstance<SeekBar>().single()
            assertFalse(reset.isEnabled)
            assertTrue(Color.alpha(reset.currentTextColor) < 255)
            assertEquals(host.dp(13), reset.compoundDrawablesRelative[0]!!.bounds.width())
            assertEquals(host.dp(6), reset.compoundDrawablePadding)
            assertEquals(12f, reset.textSize, .1f)
            assertTrue(reset.height >= host.dp(48))
            assertEquals(bounds(slider).right, bounds(reset).right)
            assertTrue(bounds(reset).top - bounds(slider).bottom in 0..host.dp(6))

            drag(slider, .125f)
            layout()
            assertEquals(200, host.floatingStyle().fontWeight)
            assertTrue(reset.isEnabled)
            val weightCapsule = capsule()
            val value = visible(weightCapsule).filterIsInstance<TextView>().single { it.text.toString() == "4" }
            assertInlineTarget(weightCapsule, value)
            assertEquals(11f, value.textSize, .1f)
            capture("undo-capsule-font-weight-$locale")
            action(R.string.ui_undo).performClick()
            layout()
            assertEquals(400, host.floatingStyle().fontWeight)
            assertFalse(reset.isEnabled)
            assertEquals(1, visible(capsule()).filterIsInstance<TextView>().size)

            val cyan = Color.rgb(38, 198, 218)
            host.applyFloatingTextColor(cyan, refreshPage = false)
            scope.panelOpeners.getValue(FloatingPanelId.TEXT_COLOR).invoke()
            layout()
            action(R.string.ui_pink).performClick()
            layout()
            val colorCapsule = capsule()
            val swatch = visible(colorCapsule).single {
                (it.background as? GradientDrawable)?.color?.defaultColor == cyan
            }
            assertEquals(host.dp(12), swatch.width)
            assertEquals(host.dp(12), swatch.height)
            assertInlineTarget(colorCapsule, swatch)
            capture("undo-capsule-text-color-$locale")
            action(R.string.ui_undo).performClick()
            assertEquals(cyan, host.floatingStyle().textColor)
            action(R.string.ui_reset_to_default).performClick()
            val defaults = host.floatingStyleDefaults(host.floatingStyle().presetName)
            assertEquals(defaults.textColor, host.floatingStyle().textColor)
            assertFalse(action(R.string.ui_reset_to_default).isEnabled)
        }
    }

    @Test fun shadowPalettePreservesArgbAndRadiusAndKeepsLastControlReachableWithLargeFonts() {
        ThemeSettingsStore.setDark(RuntimeEnvironment.getApplication(), enabled = false)
        open(FloatingPanelId.SHADOW, width = 320, height = 420, scale = 1.8f)
        host.applyFloatingStyle(
            host.floatingStyle().copy(
                shadowColor = Color.argb(73, 9, 19, 29), shadowRadius = 9f,
            ),
        )
        scope.panelOpeners.getValue(FloatingPanelId.SHADOW).invoke()
        layout()
        val initial = host.floatingStyle()
        action(R.string.ui_red).performClick()
        assertEquals(Color.argb(73, 239, 83, 80), host.floatingStyle().shadowColor)
        val radius = visible(panel()).filterIsInstance<SeekBar>().single {
            it.contentDescription == host.getString(R.string.ui_shadow_radius)
        }
        drag(radius, 0.6f)
        val adjustedRadius = host.floatingStyle().shadowRadius
        capture("shadow-large")
        val header = all(panel()).filterIsInstance<SettingsPanelHeader>().single()
        val headerBounds = Rect(0, 0, header.width, header.height).also {
            (page as ViewGroup).offsetDescendantRectToMyCoords(header, it)
        }
        val scroll = all(panel()).filterIsInstance<ScrollView>().single()
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        layout()
        val opacity = visible(panel()).filterIsInstance<SeekBar>().single {
            it.contentDescription == host.getString(R.string.ui_opacity)
        }
        val bounds = Rect(0, 0, opacity.width, opacity.height)
        panel().offsetDescendantRectToMyCoords(opacity, bounds)
        assertTrue(bounds.top >= scroll.top)
        assertTrue(bounds.bottom <= scroll.bottom)
        drag(opacity, 0.8f)
        val adjustedAlpha = Color.alpha(host.floatingStyle().shadowColor)
        assertTrue(adjustedAlpha > 73)
        assertEquals(adjustedRadius, host.floatingStyle().shadowRadius)
        val finalHeaderBounds = Rect(0, 0, header.width, header.height).also {
            (page as ViewGroup).offsetDescendantRectToMyCoords(header, it)
        }
        assertEquals("Scrolling the controls must keep the header fixed", headerBounds, finalHeaderBounds)
        assertEquals(0, panel().scrollY)
        val visibleHeader = Rect()
        assertTrue(header.getLocalVisibleRect(visibleHeader))
        assertEquals(Rect(0, 0, header.width, header.height), visibleHeader)
        capture("shadow-large-bottom")

        editRgb(Color.rgb(18, 52, 86))
        val adjusted = host.floatingStyle()
        assertEquals(Color.argb(adjustedAlpha, 18, 52, 86), adjusted.shadowColor)
        assertEquals(adjustedRadius, adjusted.shadowRadius)
        action(R.string.ui_reset_to_default).performClick()
        layout()
        assertEquals(3, visible(panel()).filterIsInstance<SeekBar>().size)
        val defaults = host.floatingStyleDefaults(adjusted.presetName)
        assertEquals(defaults.shadowColor, host.floatingStyle().shadowColor)
        assertEquals(defaults.shadowRadius, host.floatingStyle().shadowRadius)
        action(R.string.ui_undo).performClick()
        layout()
        assertEquals(adjusted, host.floatingStyle())
        action(R.string.ui_back).performClick()
        layout()
        assertEquals(FloatingPanelId.SHADOW, host.interactions.panel)
        action(R.string.ui_blue).performClick()
        action(R.string.ui_blue).performClick()
        action(R.string.ui_undo).performClick()
        layout()
        assertEquals(adjusted, host.floatingStyle())
        val custom = action(R.string.ui_custom_color)
        assertTrue(custom.contentDescription.toString().endsWith("#123456"))
        val sample = all(custom).firstNotNullOf { it.background as? GradientDrawable }
        assertEquals(Color.rgb(18, 52, 86), sample.color?.defaultColor)
        assertEquals(
            com.andsi.airlyrics.core.color.AirColorUtils.multiplyAlpha(
                adjusted.shadowColor, Color.alpha(adjusted.textColor),
            ), scope.previewHandle!!.lyricTextView.shadowColor,
        )
        assertFalse(action(R.string.ui_undo).isEnabled)
        assertEquals(initial.textColor, host.floatingStyle().textColor)
        assertEquals(initial.backgroundColor, host.floatingStyle().backgroundColor)
        assertEquals(initial.wordByWordHighlightColor, host.floatingStyle().wordByWordHighlightColor)
    }

    @Test fun layoutUndoRestoresOnlyTheLatestEditOrAllChangesFromOneReset() {
        FloatingLyricsStyleStore.setCornerRadius(RuntimeEnvironment.getApplication(), 7)
        open(FloatingPanelId.WINDOW_LAYOUT)
        assertTrue(
            visible(panel()).filterIsInstance<SeekBar>().none {
                it.contentDescription == host.getString(R.string.ui_corner_radius)
            },
        )
        fun slider(label: Int) = visible(panel()).filterIsInstance<SeekBar>().single {
            it.contentDescription == host.getString(label)
        }
        val initial = host.floatingStyle()
        drag(slider(R.string.ui_max_width), .25f)
        val widthChanged = host.floatingStyle()
        assertNotEquals(initial.maxWidthPercent, widthChanged.maxWidthPercent)
        drag(slider(R.string.ui_horizontal_padding), .8f)
        assertNotEquals(initial.paddingHorizontalDp, host.floatingStyle().paddingHorizontalDp)
        val undo = action(R.string.ui_undo)
        undo.performClick()
        assertEquals(widthChanged, host.floatingStyle())
        assertFalse(undo.isEnabled)

        drag(slider(R.string.ui_horizontal_padding), .8f)
        drag(slider(R.string.ui_vertical_padding), .85f)
        val edited = host.floatingStyle()
        val reset = action(R.string.ui_reset_to_default)
        reset.performClick()
        assertEquals(initial, host.floatingStyle())
        assertFalse(reset.isEnabled)
        reset.performClick()
        undo.performClick()
        assertEquals(edited, host.floatingStyle())
        assertFalse(undo.isEnabled)
    }

    @Test fun windowLayoutDragUpdatesTheVisibleOverlayBeforeCommitAndCanBeCancelled() {
        FloatingLyricsStyleStore.setPreviewExpanded(RuntimeEnvironment.getApplication(), expanded = true)
        open(FloatingPanelId.WINDOW_LAYOUT, initialize = false)
        ShadowSettings.setCanDrawOverlays(true)
        val service = Robolectric.buildService(FloatingLyricsService::class.java).create()
        try {
            assertTrue(service.get().windowController.show())
            val window = requireNotNull(service.get().lyricsView)
            val params = window.rootView.layoutParams as WindowManager.LayoutParams
            val initialWidth = params.width
            val previewHandle = requireNotNull(scope.previewHandle)
            assertEquals(View.VISIBLE, previewHandle.bodyView.visibility)
            val preview = previewHandle.lyricTextView
            val initialPreviewWidth = preview.width
            assertTrue("The expanded preview must have a width before dragging", initialPreviewWidth > 0)
            val initialStyle = host.floatingStyle()
            val widthSlider = visible(panel()).filterIsInstance<SeekBar>().single {
                it.contentDescription == host.getString(R.string.ui_max_width)
            }
            val leftOfTrack = -0.15f
            var downTime = SystemClock.uptimeMillis()
            fun touch(action: Int, fraction: Float) {
                val time = SystemClock.uptimeMillis()
                if (action == MotionEvent.ACTION_DOWN) downTime = time
                val trackWidth = widthSlider.width - widthSlider.paddingLeft - widthSlider.paddingRight
                val x = widthSlider.paddingLeft + trackWidth * fraction
                val event = MotionEvent.obtain(downTime, time, action, x, widthSlider.height / 2f, 0)
                try {
                    assertTrue(widthSlider.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
            fun drawFrame() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))

            touch(MotionEvent.ACTION_DOWN, 0.7f)
            touch(MotionEvent.ACTION_MOVE, 0f)
            drawFrame()
            layout()
            assertTrue("The visible overlay must resize while the finger is still down", params.width < initialWidth)
            assertTrue("The page preview must keep a positive width during the drag", preview.width > 0)
            assertTrue("The page preview must also show the narrower width", preview.width < initialPreviewWidth)
            assertEquals(initialStyle, host.floatingStyle())
            assertFalse(action(R.string.ui_undo).isEnabled)

            touch(MotionEvent.ACTION_CANCEL, 0f)
            drawFrame()
            layout()
            assertEquals(initialWidth, params.width)
            assertEquals(initialPreviewWidth, preview.width)
            assertEquals(initialStyle, host.floatingStyle())

            touch(MotionEvent.ACTION_DOWN, 0.7f)
            touch(MotionEvent.ACTION_MOVE, leftOfTrack)
            touch(MotionEvent.ACTION_UP, leftOfTrack)
            drawFrame()
            assertEquals(45, host.floatingStyle().maxWidthPercent)
            assertTrue(params.width < initialWidth)
            assertSame(window, service.get().lyricsView)
            assertTrue(action(R.string.ui_undo).isEnabled)
        } finally {
            service.destroy()
        }
    }

    @Test fun fontSizeDragUpdatesBothPreviewsAndCommitsOneUndoEntry() {
        open(FloatingPanelId.TEXT_SIZE)
        withVisibleOverlay { window ->
            val initialStyle = host.floatingStyle()
            val initialWindowSize = window.textSize
            val preview = requireNotNull(scope.previewHandle).lyricTextView
            val initialPreviewSize = preview.textSize
            val sizeSlider = visible(panel()).filterIsInstance<SeekBar>().single {
                it.contentDescription == host.getString(R.string.ui_size)
            }
            val gesture = SliderGesture(sizeSlider)
            val undo = action(R.string.ui_undo)

            gesture.touch(MotionEvent.ACTION_DOWN, 0.4f)
            gesture.touch(MotionEvent.ACTION_MOVE, 0.65f)
            gesture.touch(MotionEvent.ACTION_MOVE, 1.15f)
            drawSliderFrame()
            assertTrue("The overlay font size must follow the slider before release", window.textSize > initialWindowSize)
            assertTrue(preview.textSize > initialPreviewSize)
            assertEquals(initialStyle, host.floatingStyle())
            assertFalse(undo.isEnabled)

            val draftWindowSize = window.textSize
            gesture.touch(MotionEvent.ACTION_UP, 1.15f)
            drawSliderFrame()
            assertTrue(host.floatingStyle().textSizeSp > initialStyle.textSizeSp)
            assertEquals(draftWindowSize, window.textSize, 0f)
            assertTrue(undo.isEnabled)

            undo.performClick()
            assertEquals(initialStyle, host.floatingStyle())
            assertFalse(undo.isEnabled)
        }
    }

    @Test fun rgbDragUpdatesBothPreviewsAndRestoresTheSavedColorOnCancel() {
        open(FloatingPanelId.TEXT_COLOR)
        action(R.string.ui_custom_color).performClick()
        layout()
        withVisibleOverlay { window ->
            val initialStyle = host.floatingStyle()
            val preview = requireNotNull(scope.previewHandle).lyricTextView
            val red = rgb("R")
            val gesture = SliderGesture(red)

            gesture.touch(MotionEvent.ACTION_DOWN, 0.15f)
            gesture.touch(MotionEvent.ACTION_MOVE, 1.15f)
            drawSliderFrame()
            val expected = Color.argb(
                Color.alpha(initialStyle.textColor), red.progress,
                Color.green(initialStyle.textColor), Color.blue(initialStyle.textColor),
            )
            assertTrue(expected != initialStyle.textColor)
            assertEquals("The overlay color must follow the RGB slider before release", expected, window.currentTextColor)
            assertEquals(expected, preview.currentTextColor)
            assertEquals(initialStyle, host.floatingStyle())
            assertFalse(action(R.string.ui_undo).isEnabled)

            gesture.touch(MotionEvent.ACTION_CANCEL, 1.15f)
            drawSliderFrame()
            assertEquals(initialStyle.textColor, window.currentTextColor)
            assertEquals(initialStyle.textColor, preview.currentTextColor)
            assertEquals(initialStyle, host.floatingStyle())
            assertFalse(action(R.string.ui_undo).isEnabled)
        }
    }

    @Test fun highlightRgbDragRecolorsPausedLyricsAndResetsWhenLeavingTheEditor() {
        open(FloatingPanelId.HIGHLIGHT_COLOR)
        host.setWordByWordLyricsEnabled(true)
        host.setWordByWordAnimationMode(WordByWordAnimationMode.SPICY)
        action(R.string.ui_custom_color).performClick()
        layout()
        withVisibleOverlay { window ->
            playbackClock.update(positionMs = 1_500L, isPlaying = false)
            val line = WordByWordLine(1_000L, 2_000L, "Hello", listOf(WordByWordSegment("Hello", 1_000L, 2_000L)))
            renderer.parseAndShow(
                lineLrc = "[00:01.00]Hello",
                wordByWordLines = listOf(line),
                emptyText = "empty",
            )
            fun displayedHighlight(): Int {
                val text = window.text as Spanned
                return text.getSpans(0, text.length, SpicyLyricsSpan::class.java)
                    .map { it.highlight }
                    .distinct()
                    .single()
            }
            val initialStyle = host.floatingStyle()
            val initialHighlight = displayedHighlight()
            val red = rgb("R")
            val gesture = SliderGesture(red)
            gesture.touch(MotionEvent.ACTION_DOWN, 0.4f)
            gesture.touch(MotionEvent.ACTION_MOVE, 1.15f)
            drawSliderFrame()

            val previewColor = displayedHighlight()
            assertNotEquals(initialHighlight, previewColor)
            assertEquals(red.progress, Color.red(previewColor))
            assertEquals(Color.alpha(initialHighlight), Color.alpha(previewColor))
            assertEquals("Hello", window.text.toString())
            assertEquals(1_500L, renderer.getEstimatedPositionMs())
            assertEquals(initialStyle, host.floatingStyle())

            assertTrue(requireNotNull(host.floatingPanelBackHandler).invoke())
            drawSliderFrame()
            assertEquals(initialHighlight, displayedHighlight())
            assertEquals(initialStyle, host.floatingStyle())
            assertFalse(action(R.string.ui_undo).isEnabled)
        }
    }

    private fun withVisibleOverlay(check: FloatingLyricsService.(TextView) -> Unit) {
        ShadowSettings.setCanDrawOverlays(true)
        val service = Robolectric.buildService(FloatingLyricsService::class.java).create()
        try {
            val overlayService = service.get()
            assertTrue(overlayService.windowController.show())
            overlayService.check(requireNotNull(overlayService.lyricsView))
        } finally {
            service.destroy()
        }
    }

    private fun drawSliderFrame() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))

    private class SliderGesture(private val slider: SeekBar) {
        private var downTime = 0L

        fun touch(action: Int, fraction: Float) {
            val time = SystemClock.uptimeMillis()
            if (action == MotionEvent.ACTION_DOWN) downTime = time
            val trackWidth = slider.width - slider.paddingLeft - slider.paddingRight
            val x = slider.paddingLeft + trackWidth * fraction
            val event = MotionEvent.obtain(downTime, time, action, x, slider.height / 2f, 0)
            try {
                assertTrue(slider.dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
    }

    @Test fun windowLayoutRotationSupportsWholeDegreesResetUndoAndColdReload() {
        open(FloatingPanelId.WINDOW_LAYOUT, initialize = false)
        val slider = visible(panel()).filterIsInstance<SeekBar>().singleOrNull {
            it.contentDescription == "Rotation angle"
        }
        assertNotNull("Window layout must expose a rotation angle slider", slider)
        val angle = requireNotNull(slider)
        fun displayedAngle(): String = androidx.core.view.ViewCompat.getStateDescription(angle).toString()

        assertEquals("0°", displayedAngle())
        val right = android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        assertTrue(angle.onKeyDown(right, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, right)))
        assertEquals("1°", displayedAngle())
        assertEquals(1f, scope.previewHandle!!.lyricTextView.rotation, 0f)
        drag(angle, 0f)
        assertEquals("-180°", displayedAngle())
        drag(angle, 1f)
        assertEquals("180°", displayedAngle())
        assertEquals(180f, scope.previewHandle!!.lyricTextView.rotation, 0f)

        action(R.string.ui_reset_to_default).performClick()
        assertEquals(0f, scope.previewHandle!!.lyricTextView.rotation, 0f)
        action(R.string.ui_undo).performClick()
        assertEquals(180f, scope.previewHandle!!.lyricTextView.rotation, 0f)

        coldRestart(FloatingPanelId.WINDOW_LAYOUT)
        assertEquals(180f, scope.previewHandle!!.lyricTextView.rotation, 0f)
    }

    @Test fun textPresetsStayInTwoRowsAndRgbKeepsBothAlphaAndHighlightColor() {
        open(FloatingPanelId.TEXT_COLOR)
        val highlight = host.floatingStyle().wordByWordHighlightColor
        val grid = visible(panel()).filterIsInstance<AdaptiveGridLayout>().single()
        assertEquals(4, grid.columns)
        assertEquals(8, grid.childCount)
        val bounds = (0 until grid.childCount).map { grid.getChildAt(it) }.associateWith {
            Rect(it.left, it.top, it.right, it.bottom)
        }
        bounds.keys.forEach {
            assertTrue(it.width >= host.dp(48))
            assertTrue(it.height >= host.dp(48))
            assertFalse(it.contentDescription.isNullOrBlank())
            assertFalse(it is TextView)
        }
        action(R.string.ui_blue).performClick()
        layout()
        assertEquals(Color.argb(173, 66, 165, 245), host.floatingStyle().textColor)
        action(R.string.ui_red).performClick()
        layout()
        bounds.forEach { (view, rect) -> assertEquals(rect, Rect(view.left, view.top, view.right, view.bottom)) }
        assertEquals(1, bounds.keys.count { it.isSelected })
        assertEquals(173, Color.alpha(host.floatingStyle().textColor))
        capture("text-presets")
        action(R.string.ui_custom_color).performClick()
        layout()
        drag(rgb("B"), 0.4f)
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        layout()
        assertEquals(0, bounds.keys.count { it.isSelected })
        assertEquals(173, Color.alpha(host.floatingStyle().textColor))
        assertEquals(highlight, host.floatingStyle().wordByWordHighlightColor)
        val texts = visible(panel()).filterIsInstance<TextView>().map { it.text.toString() }
        assertEquals(1, texts.count { it.matches(Regex("#[0-9A-F]{6}")) })
        assertFalse(texts.any { it.contains("A173") || it.contains("Opacity") || it.contains("RGB tune") })
    }

    @Test fun resetAndUndoInRgbEditorPreserveAlphaAndNestedNavigation() {
        open(FloatingPanelId.HIGHLIGHT_COLOR)
        val initial = host.floatingStyle()
        action(R.string.ui_custom_color).performClick()
        layout()
        drag(rgb("G"), 0.8f)
        val adjusted = host.floatingStyle()
        action(R.string.ui_reset_to_default).performClick()
        layout()
        val reset = host.floatingStyle()
        val defaults = host.floatingStyleDefaults(reset.presetName)
        assertEquals(initial.textColor, reset.textColor)
        assertEquals(91, Color.alpha(reset.wordByWordHighlightColor))
        assertEquals(defaults.wordByWordHighlightColor and 0xFFFFFF, reset.wordByWordHighlightColor and 0xFFFFFF)
        assertEquals(defaults.glow, reset.glow)
        assertEquals(3, visible(panel()).filterIsInstance<SeekBar>().size)
        action(R.string.ui_undo).performClick()
        layout()
        assertEquals(adjusted, host.floatingStyle())
        action(R.string.ui_back).performClick()
        layout()
        assertEquals(FloatingPanelId.HIGHLIGHT_COLOR, host.interactions.panel)
    }

    @Test fun normalHighlightLayoutAndLargeLightLayoutKeepOnlyContentScrollable() {
        val app = RuntimeEnvironment.getApplication()
        for (dark in listOf(true, false)) {
            ThemeSettingsStore.setDark(app, dark)
            open(FloatingPanelId.HIGHLIGHT_COLOR, height = if (dark) 640 else 420, scale = if (dark) 1f else 2f)
            glow().performClick()
            layout()
            val header = all(panel()).filterIsInstance<SettingsPanelHeader>().single()
            val scroll = all(panel()).filterIsInstance<ScrollView>().single()
            assertTrue(panel().height <= height)
            assertTrue(header.bottom <= scroll.top)
            assertTrue(scroll.height > 0)
            capture(if (dark) "highlight-dark" else "highlight-light-large")
            if (!dark) {
                scroll.scrollTo(0, scroll.getChildAt(0).height)
                layout()
                capture("highlight-light-large-bottom")
            }
            controller?.close()
            controller = null
        }
    }

    private fun presetGrid() = visible(panel()).filterIsInstance<AdaptiveGridLayout>().single {
        it.getTag(R.id.interaction_anchor) == "floating.color.presets"
    }

    private fun savedGrid() = visible(panel()).filterIsInstance<AdaptiveGridLayout>().single {
        it.getTag(R.id.interaction_anchor) == "floating.color.saved"
    }

    private fun applySavedSwatch() = visible(savedGrid()).single {
        it.contentDescription == "#A85350" && it.isClickable
    }.performClick()

    private fun editRgb(color: Int) {
        action(R.string.ui_custom_color).performClick()
        layout()
        // Exact channels use the native accessibility action: touch coordinates are pixel-quantized.
        listOf("R" to Color.red(color), "G" to Color.green(color), "B" to Color.blue(color)).forEach { (name, value) ->
            val arguments = android.os.Bundle().apply {
                putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value.toFloat())
            }
            assertTrue(
                rgb(name).performAccessibilityAction(
                    android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, arguments,
                ),
            )
        }
    }

    private fun coldRestart(id: FloatingPanelId) {
        val app = RuntimeEnvironment.getApplication()
        controller?.close()
        controller = null
        ReflectionHelpers.callStaticMethod<Any?>(Class.forName("android.app.QueuedWork"), "waitToFinish")
        assertTrue(File(app.applicationInfo.dataDir, "shared_prefs/floating_lyrics_style.xml").isFile)
        ReflectionHelpers.getStaticField<MutableMap<*, *>?>(
            Class.forName("android.app.ContextImpl"),
            "sSharedPrefsCache",
        )?.clear()
        open(id, initialize = false)
    }

    @Test fun appliedColorsAndSharedFavoritesSurviveColdPreferenceReloadIndependently() {
        ThemeSettingsStore.setDark(RuntimeEnvironment.getApplication(), enabled = true)
        open(FloatingPanelId.TEXT_COLOR)
        val unbookmarked = Color.rgb(18, 52, 86)
        editRgb(unbookmarked)
        assertEquals(unbookmarked and 0xFFFFFF, host.floatingStyle().textColor and 0xFFFFFF)
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        assertTrue(FloatingColorSwatchStore.colors(host).isEmpty())
        coldRestart(FloatingPanelId.TEXT_COLOR)
        assertEquals(Color.argb(173, 18, 52, 86), host.floatingStyle().textColor)
        assertTrue(FloatingColorSwatchStore.colors(host).isEmpty())

        val favorite = Color.rgb(168, 83, 80)
        editRgb(favorite)
        saveCurrentColor()
        layout()
        assertFalse(action(R.string.ui_saved).isEnabled)
        action(R.string.ui_back).performClick()
        layout()
        assertEquals(1, savedGrid().childCount)
        action(R.string.ui_blue).performClick()
        layout()
        coldRestart(FloatingPanelId.TEXT_COLOR)
        val blue = Color.argb(173, 66, 165, 245)
        assertEquals(blue, host.floatingStyle().textColor)
        assertEquals(listOf(favorite), FloatingColorSwatchStore.colors(host))
        assertTrue(action(R.string.ui_custom_color).contentDescription.toString().endsWith("#42A5F5"))
        assertEquals(4, savedGrid().columns)
        assertEquals(presetGrid().getChildAt(0).width, savedGrid().getChildAt(0).width)
        applySavedSwatch()
        layout()
        assertEquals(Color.argb(173, 168, 83, 80), host.floatingStyle().textColor)
        capture("text-favorites")
        action(R.string.ui_blue).performClick()
        layout()

        scope.panelOpeners.getValue(FloatingPanelId.HIGHLIGHT_COLOR).invoke()
        layout()
        applySavedSwatch()
        layout()
        assertEquals(blue, host.floatingStyle().textColor)
        assertEquals(Color.argb(91, 168, 83, 80), host.floatingStyle().wordByWordHighlightColor)
        action(R.string.ui_custom_color).performClick()
        layout()
        assertFalse(action(R.string.ui_saved).isEnabled)
        action(R.string.ui_saved).performClick()
        assertEquals(listOf(favorite), FloatingColorSwatchStore.colors(host))
        action(R.string.ui_back).performClick()
        layout()
        glow().performClick()
        layout()
        capture("highlight-favorites")
        action(R.string.ui_reset_to_default).performClick()
        layout()
        assertEquals(listOf(favorite), FloatingColorSwatchStore.colors(host))
        assertEquals(blue, host.floatingStyle().textColor)
        coldRestart(FloatingPanelId.HIGHLIGHT_COLOR)
        assertEquals(listOf(favorite), FloatingColorSwatchStore.colors(host))
        assertEquals(blue, host.floatingStyle().textColor)
        assertEquals(91, Color.alpha(host.floatingStyle().wordByWordHighlightColor))
    }

    @Test fun manyFavoritesRemainOrderedAndLastControlsFitInLandscape() {
        val app = RuntimeEnvironment.getApplication()
        val colors = (0 until 17).map { Color.rgb(it * 11, 40 + it, 100 + it) }
        colors.forEach { FloatingColorSwatchStore.save(app, it) }
        open(FloatingPanelId.HIGHLIGHT_COLOR, width = 640, height = 320, scale = 1.5f)
        glow().performClick()
        layout()
        assertEquals(colors, FloatingColorSwatchStore.colors(host))
        assertEquals(4, presetGrid().columns)
        assertEquals(4, savedGrid().columns)
        val scroll = all(panel()).filterIsInstance<ScrollView>().single()
        val header = all(panel()).filterIsInstance<SettingsPanelHeader>().single()
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        layout()
        assertTrue(header.bottom <= scroll.top)
        val slider = spread()
        val bounds = Rect(0, 0, slider.width, slider.height)
        panel().offsetDescendantRectToMyCoords(slider, bounds)
        assertTrue(bounds.top >= scroll.top)
        assertTrue(bounds.bottom <= scroll.bottom)
        drag(slider, 1f)
        assertEquals(200, host.floatingStyle().glow.spreadPercent)
        capture("landscape-undo-many-favorites")

        action(R.string.ui_custom_color).performClick()
        layout()
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        layout()
        val save = action(R.string.ui_save_color_swatch)
        val saveBounds = Rect(0, 0, save.width, save.height)
        panel().offsetDescendantRectToMyCoords(save, saveBounds)
        assertTrue(saveBounds.bottom <= scroll.bottom)
        save.performClick()
        awaitSaved(save)
        assertEquals(colors + Color.rgb(71, 83, 109), FloatingColorSwatchStore.colors(host))
    }

    @Test fun existingArgbKeysAndFontOpacityRemainCompatibleWithRgbFavorites() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE).edit()
            .putInt("text_color", Color.argb(47, 10, 20, 30))
            .putInt("karaoke_highlight_color", Color.argb(89, 40, 50, 60)).commit()
        open(FloatingPanelId.TEXT_COLOR, initialize = false)
        assertEquals(Color.argb(47, 10, 20, 30), host.floatingStyle().textColor)
        assertEquals(Color.argb(89, 40, 50, 60), host.floatingStyle().wordByWordHighlightColor)
        FloatingLyricsStyleStore.setTextAlpha(host, 113)
        editRgb(Color.rgb(168, 83, 80))
        assertEquals(Color.argb(113, 168, 83, 80), host.floatingStyle().textColor)
        assertEquals(Color.argb(89, 40, 50, 60), host.floatingStyle().wordByWordHighlightColor)
        assertEquals("#A85350", compactColorSummary(host.floatingStyle().textColor))
        assertEquals("#28323C", scope.highlightEffectsSubtitle())
    }

    @Test fun glowTogglesKeepPreviewGeometryAndBackgroundViewportStable() {
        open(FloatingPanelId.HIGHLIGHT_COLOR)
        host.setLyricsSwitchAnimationMode(com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode.NONE)
        host.setWordByWordLyricsEnabled(false)
        scope.refreshFloatingPreview()
        layout()
        val background = all(page).filterIsInstance<ScrollView>().single {
            it.parent is com.andsi.airlyrics.ui.layout.ResponsivePage
        }
        background.scrollTo(0, 500)
        layout()
        val tile = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:HIGHLIGHT_COLOR" }
        fun tileTop(): Int {
            val rect = Rect(0, 0, tile.width, tile.height)
            (page as ViewGroup).offsetDescendantRectToMyCoords(tile, rect)
            return rect.top
        }
        val originalTop = tileTop()
        val originalY = background.scrollY
        val originalPreviewHeight = scope.previewHandle!!.cardView.height
        val backgroundPage = background.parent as ViewGroup
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, backgroundPage.descendantFocusability)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, backgroundPage.importantForAccessibility)
        assertFalse("A modal must not refocus a background tile", tile.requestFocus())
        repeat(4) {
            glow().performClick()
            layout()
            assertEquals(
                "Glow must not resize the background preview", originalPreviewHeight,
                scope.previewHandle!!.cardView.height,
            )
            assertEquals(originalY, background.scrollY)
            assertEquals(originalTop, tileTop())
        }
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        assertNotEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, backgroundPage.descendantFocusability)
        assertNotEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, backgroundPage.importantForAccessibility)
    }

    @Test fun compactValueEntryRespectsGlowStepsAndEditsOnlyTheSelectedColorChannel() {
        open(FloatingPanelId.HIGHLIGHT_COLOR, width = 320, height = 420, locale = "zh-rCN")
        host.activity.setContentView(page)
        layout()

        fun openValueEditor(sliderLabel: String): Dialog {
            val row = visible(panel()).filterIsInstance<SettingsSliderRow>().single {
                it.seekBar.contentDescription == sliderLabel
            }
            assertTrue("The value for $sliderLabel should open an editor", row.valueView.performClick())
            return requireNotNull(ShadowDialog.getLatestDialog()).also { assertTrue(it.isShowing) }
        }
        fun input(dialog: Dialog) = all(dialog.window!!.decorView).filterIsInstance<EditText>().single()
        fun apply(dialog: Dialog) {
            val button = all(dialog.window!!.decorView).filterIsInstance<TextView>()
                .single { it.isClickable && it.text == host.getString(R.string.ui_apply) }
            assertTrue(button.performClick())
        }

        glow().performClick()
        layout()
        val strength = openValueEditor(host.getString(R.string.ui_glow_strength_short))
        val range = all(strength.window!!.decorView).filterIsInstance<TextView>()
            .single { it.text.toString().contains("200%") }
        assertEquals("0% – 200%", range.text.toString())
        input(strength).setText("135")
        apply(strength)
        assertTrue(strength.isShowing)
        assertEquals("0% – 200%", range.text.toString())
        assertEquals(130, host.floatingStyle().glow.strengthPercent)
        input(strength).setText("140")
        apply(strength)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
        assertFalse(strength.isShowing)
        assertEquals(140, host.floatingStyle().glow.strengthPercent)

        action(R.string.ui_custom_color).performClick()
        layout()
        val red = openValueEditor("R")
        assertEquals("71", input(red).text.toString())
        input(red).setText("127")
        apply(red)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
        assertFalse(red.isShowing)
        assertEquals(127, rgb("R").progress)
        assertEquals(Color.argb(91, 127, 83, 109), host.floatingStyle().wordByWordHighlightColor)
        assertEquals(Color.argb(173, 12, 34, 56), host.floatingStyle().textColor)
    }

    @Test fun hexEditorValidatesInputAndPreservesAlphaOtherColorAndFavorites() {
        for (id in listOf(FloatingPanelId.TEXT_COLOR, FloatingPanelId.HIGHLIGHT_COLOR)) {
            open(id)
            val before = host.floatingStyle()
            action(R.string.ui_custom_color).performClick()
            layout()
            visible(panel()).single { it.getTag(R.id.interaction_anchor) == "floating.color.hex" }.performClick()
            val dialog = ShadowDialog.getLatestDialog()
            val input = all(dialog.window!!.decorView).filterIsInstance<EditText>().single()
            input.setText("#77A85350")
            dialog.findViewById<View>(android.R.id.button1).performClick()
            assertTrue(dialog.isShowing)
            assertEquals(before, host.floatingStyle())
            assertEquals(
                View.VISIBLE, all(dialog.window!!.decorView).single {
                    it.getTag(R.id.interaction_anchor) == "floating.color.hex.error"
                }.visibility,
            )
            input.setText("a85350")
            if (id == FloatingPanelId.HIGHLIGHT_COLOR) {
                shadowOf(Looper.getMainLooper())
                    .idleFor(Duration.ofMillis(220))
                val decor = dialog.window!!.decorView
                decor.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                decor.layout(0, 0, width, height)
                captureView(decor, "hex-editor")
            }
            dialog.findViewById<View>(android.R.id.button1).performClick()
            shadowOf(Looper.getMainLooper())
                .idleFor(Duration.ofMillis(250))
            val after = host.floatingStyle()
            if (id == FloatingPanelId.TEXT_COLOR) {
                assertEquals(Color.argb(173, 168, 83, 80), after.textColor)
                assertEquals(before.wordByWordHighlightColor, after.wordByWordHighlightColor)
            } else {
                assertEquals(Color.argb(91, 168, 83, 80), after.wordByWordHighlightColor)
                assertEquals(before.textColor, after.textColor)
            }
            assertTrue(FloatingColorSwatchStore.colors(host).isEmpty())
            assertNull(host.interactions.read("panel.color.hex"))
            layout()
            val hex = visible(panel()).filterIsInstance<TextView>().single {
                it.getTag(R.id.interaction_anchor) == "floating.color.hex"
            }
            assertEquals("#A85350", hex.text.toString())
            hex.performClick()
            val cancelDialog = ShadowDialog.getLatestDialog()
            all(cancelDialog.window!!.decorView).filterIsInstance<EditText>().single().setText("#112233")
            cancelDialog.findViewById<View>(android.R.id.button2).performClick()
            assertEquals(after, host.floatingStyle())
            assertNull(host.interactions.read("panel.color.hex"))
            controller?.close()
            controller = null
            ShadowDialog.reset()
        }
    }

    @Test fun savedSwatchesRequireSelectionAndRedCrossConfirmationAndKeepTheAppliedColor() {
        val blue = Color.rgb(66, 165, 245)
        val other = Color.rgb(168, 83, 80)
        val app = RuntimeEnvironment.getApplication()
        FloatingColorSwatchStore.save(app, blue)
        FloatingColorSwatchStore.save(app, other)
        open(FloatingPanelId.TEXT_COLOR)
        val swatch = savedGrid().getChildAt(0) as FloatingColorSwatch
        val otherView = savedGrid().getChildAt(1)
        val original = host.floatingStyle()
        swatch.performClick()
        val applied = host.floatingStyle()
        assertEquals(Color.argb(173, 66, 165, 245), applied.textColor)
        assertTrue(swatch.isSelected)
        assertFalse(swatch.removalArmed)

        swatch.performClick()
        assertTrue(swatch.removalArmed)
        assertNull(swatch.tooltipText)
        capture("delete-armed")
        assertEquals(applied, host.floatingStyle())
        assertEquals(listOf(blue, other), FloatingColorSwatchStore.colors(host))
        val node = swatch.createAccessibilityNodeInfo()
        assertEquals(
            host.getString(R.string.ui_delete_color_swatch),
            node.actionList.single {
                it.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK
            }.label,
        )

        action(R.string.ui_red).performClick()
        assertFalse(swatch.removalArmed)
        assertSame(swatch, savedGrid().getChildAt(0))
        swatch.performClick()
        swatch.performClick()
        assertTrue(swatch.removalArmed)
        action(R.string.ui_custom_color).performClick()
        action(R.string.ui_back).performClick()
        layout()
        assertFalse(swatch.removalArmed)
        swatch.performClick()
        assertTrue(swatch.removalArmed)
        swatch.performClick()
        awaitUi { swatch.parent == null }
        layout()
        assertFalse(swatch.isEnabled)
        assertEquals(listOf(other), FloatingColorSwatchStore.colors(host))
        assertSame(otherView, savedGrid().getChildAt(0))
        assertEquals(applied, host.floatingStyle())

        repeat(3) { action(R.string.ui_blue).performClick() }
        assertEquals(listOf(other), FloatingColorSwatchStore.colors(host))
        assertEquals(original.wordByWordHighlightColor, host.floatingStyle().wordByWordHighlightColor)
        coldRestart(FloatingPanelId.SHADOW)
        assertEquals(listOf(other), FloatingColorSwatchStore.colors(host))
        assertEquals(applied.textColor, host.floatingStyle().textColor)
        assertEquals("#A85350", savedGrid().getChildAt(0).contentDescription)
    }

    @Test fun removingTheLastFavoriteWorksWithAnimationsDisabledAndCanBeSavedAgain() {
        open(FloatingPanelId.BACKGROUND)
        val original = host.floatingStyle()
        FloatingColorSwatchStore.save(host, original.backgroundColor)
        scope.panelOpeners.getValue(FloatingPanelId.BACKGROUND).invoke()
        layout()
        val swatch = savedGrid().getChildAt(0) as FloatingColorSwatch
        val scale = ReflectionHelpers.callStaticMethod<Float>(android.animation.ValueAnimator::class.java, "getDurationScale")
        try {
            ReflectionHelpers.callStaticMethod<Any?>(
                android.animation.ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, 0f),
            )
            swatch.performClick()
            assertTrue(swatch.removalArmed)
            swatch.performClick()
            awaitUi { swatch.parent == null }
            layout()
            assertTrue(FloatingColorSwatchStore.colors(host).isEmpty())
            assertEquals(original, host.floatingStyle())
            assertTrue(visible(panel()).none { it.getTag(R.id.interaction_anchor) == "floating.color.saved" })
            action(R.string.ui_custom_color).performClick()
            saveCurrentColor()
            action(R.string.ui_back).performClick()
            layout()
            assertEquals(
                listOf(com.andsi.airlyrics.core.color.AirColorUtils.opaqueRgb(original.backgroundColor)),
                FloatingColorSwatchStore.colors(host),
            )
            assertEquals(1, savedGrid().childCount)
            assertEquals(original, host.floatingStyle())
        } finally {
            ReflectionHelpers.callStaticMethod<Any?>(
                android.animation.ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, scale),
            )
        }
    }

    @Test fun savingInRgbEditorNeverDrawsTheHiddenPaletteOverItsControls() {
        open(FloatingPanelId.TEXT_COLOR)
        val bubble = panel()
        (bubble.parent as ViewGroup).removeView(bubble)
        val frame = android.widget.FrameLayout(host).apply {
            isFocusableInTouchMode = true
            addView(bubble)
        }
        controller!!.get().setContentView(frame)
        controller!!.visible()
        frame.requestFocus()
        fun advance(millis: Long) {
            frame.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            frame.layout(0, 0, width, height)
            frame.viewTreeObserver.dispatchOnPreDraw()
            shadowOf(Looper.getMainLooper())
                .idleFor(Duration.ofMillis(millis))
        }
        advance(220)
        action(R.string.ui_custom_color).performClick()
        advance(220)
        val save = action(R.string.ui_save_color_swatch)
        val buttonBounds = Rect(0, 0, save.width, save.height)
        frame.offsetDescendantRectToMyCoords(save, buttonBounds)
        val protectedHeight = buttonBounds.top - host.dp(8)
        assertTrue(protectedHeight > frame.height / 2)
        fun protectedPixels(): IntArray {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).apply { drawColor(host.colorBackground); frame.draw(this) }
            val pixels = IntArray(width * protectedHeight)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, protectedHeight)
            bitmap.recycle()
            return pixels
        }
        val before = protectedPixels()
        val style = host.floatingStyle()
        val inactiveFavorites = all(bubble).filterIsInstance<AdaptiveGridLayout>().single {
            it.getTag(R.id.interaction_anchor) == "floating.color.saved"
        }
        val inactiveCount = inactiveFavorites.childCount
        save.performClick()
        // Software bitmap drawing alone does not exercise the GPU transition overlay.
        // Keep the inactive page unchanged as well, so it cannot spawn transition ghosts.
        assertEquals(
            "Saving must leave the inactive palette untouched",
            inactiveCount, inactiveFavorites.childCount,
        )
        listOf(16L, 32L, 32L, 100L).forEach { millis ->
            advance(millis)
            assertTrue(
                "Saving must not flash palette pixels over the RGB editor",
                before.contentEquals(protectedPixels()),
            )
        }
        awaitSaved(save)
        assertEquals(style, host.floatingStyle())
        assertEquals(1, FloatingColorSwatchStore.colors(host).size)
        assertFalse(action(R.string.ui_saved).isEnabled)
        action(R.string.ui_back).performClick()
        advance(220)
        assertEquals(1, savedGrid().childCount)
    }

    @Test fun rapidPanelTransitionsAndDisabledAnimationsKeepTheActivePageUsable() {
        open(FloatingPanelId.HIGHLIGHT_COLOR)
        val bubble = panel()
        (bubble.parent as ViewGroup).removeView(bubble)
        val frame = android.widget.FrameLayout(host).apply {
            isFocusableInTouchMode = true
            addView(bubble)
        }
        controller!!.get().setContentView(frame)
        controller!!.visible()
        frame.requestFocus()
        fun settle() {
            frame.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            frame.layout(0, 0, width, height)
            frame.viewTreeObserver.dispatchOnPreDraw()
            shadowOf(Looper.getMainLooper())
                .idleFor(Duration.ofMillis(220))
        }
        settle()
        action(R.string.ui_custom_color).performClick()
        frame.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        frame.layout(0, 0, width, height)
        frame.viewTreeObserver.dispatchOnPreDraw()
        captureView(frame, "transition-start")
        shadowOf(Looper.getMainLooper())
            .idleFor(Duration.ofMillis(80))
        captureView(frame, "transition-middle")
        settle()
        captureView(frame, "transition-end")
        host.floatingPanelBackHandler!!.invoke()
        settle()
        repeat(3) {
            action(R.string.ui_custom_color).performClick()
            frame.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            frame.layout(0, 0, width, height)
            frame.viewTreeObserver.dispatchOnPreDraw()
            val outgoing = all(bubble).single { it.getTag(R.id.interaction_anchor) == "floating.color.editor" }
            host.floatingPanelBackHandler!!.invoke()
            val event = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
            try { assertFalse(outgoing.dispatchTouchEvent(event)) } finally { event.recycle() }
            settle()
            assertEquals(FloatingPanelId.HIGHLIGHT_COLOR, host.interactions.panel)
            assertTrue(action(R.string.ui_custom_color).isEnabled)
        }
        val scale = ReflectionHelpers.callStaticMethod<Float>(android.animation.ValueAnimator::class.java, "getDurationScale")
        try {
            ReflectionHelpers.callStaticMethod<Any?>(
                android.animation.ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, 0f),
            )
            action(R.string.ui_custom_color).performClick()
            settle()
            assertEquals(3, visible(bubble).filterIsInstance<SeekBar>().size)
            action(R.string.ui_back).performClick()
            settle()
            assertTrue(visible(bubble).filterIsInstance<SeekBar>().isEmpty())
            glow().performClick()
            settle()
            assertEquals(2, visible(bubble).filterIsInstance<SeekBar>().size)
            glow().performClick()
            settle()
            assertTrue(visible(bubble).filterIsInstance<SeekBar>().isEmpty())
        } finally {
            ReflectionHelpers.callStaticMethod<Any?>(
                android.animation.ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, scale),
            )
        }
    }

    private fun captureView(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(host.colorBackground); view.draw(this) }
        File("/tmp/airlyrics-color-panel-v4-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    private fun capture(name: String) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(host.colorBackground)
            page.draw(this)
        }
        File("/tmp/airlyrics-color-panel-v3-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
