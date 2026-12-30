package com.andsi.airlyrics.ui.pages.floating

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inspector.WindowInspector
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.TextView
import android.widget.SeekBar
import android.graphics.Color
import androidx.activity.BackEventCompat
import androidx.appcompat.widget.SwitchCompat
import androidx.core.widget.NestedScrollView
import com.andsi.airlyrics.ui.components.SettingTileLayout
import com.andsi.airlyrics.ui.components.SettingsPanelHeader
import com.andsi.airlyrics.ui.components.SettingsSliderRow
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.FloatingLyricsFontFamily
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.ui.components.AirTonalButtonTone
import com.andsi.airlyrics.ui.components.airTonalButtonStyle
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorBackground
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorDanger
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingPanelMotionTest {
    private val previousPaused = ShadowChoreographer.isPaused()
    private val previousDelay = ShadowChoreographer.getFrameDelay()
    private val controller = Robolectric.buildActivity(MainActivity::class.java)
    private val activity get() = controller.get()
    private val host get() = activity.graph.uiHost
    private lateinit var scope: FloatingPageScope
    private lateinit var page: View

    @Before fun setup() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        controller.setup().visible()
        host.setLyricsSwitchAnimationMode(LyricsSwitchAnimationMode.NONE)
        // These tests measure control motion, so no lyric playback loop should post frames.
        host.setWordByWordLyricsEnabled(false)
        scope = FloatingPageScope(host)
        page = scope.createView()
        activity.setContentView(page)
        settle()
        scope.restoringPanel = true
        scope.panelOpeners.getValue(FloatingPanelId.ANIMATION).invoke()
        settle()
    }

    @After fun cleanup() {
        try {
            controller.close()
        } finally {
            ShadowChoreographer.setFrameDelay(previousDelay)
            ShadowChoreographer.setPaused(previousPaused)
        }
    }

    private fun all(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    private fun options() = all(requireNotNull(scope.activeBubble)).filterIsInstance<TextView>()
        .filter { it.isClickable && it.compoundDrawablesRelative[0] != null }

    private fun frame() {
        val width = activity.resources.configuration.screenWidthDp
        page.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
        )
        page.layout(0, 0, width, 640)
        page.viewTreeObserver.dispatchOnPreDraw()
    }

    private fun advanceFrames(count: Int) {
        repeat(count) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    }

    private fun settle() {
        frame()
        advanceFrames(20)
        frame()
    }

    private fun touch(view: View, action: Int, fraction: Float = .5f) {
        val now = SystemClock.uptimeMillis()
        val x = view.paddingLeft + (view.width - view.paddingLeft - view.paddingRight) * fraction
        val event = MotionEvent.obtain(now, now, action, x, view.height / 2f, 0)
        try { view.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun withoutAnimations(block: () -> Unit) {
        val scale = ReflectionHelpers.callStaticMethod<Float>(ValueAnimator::class.java, "getDurationScale")
        try {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, 0f),
            )
            block()
        } finally {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, scale),
            )
        }
    }

    private fun pixels(view: View, screenshot: String? = null): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bitmap)
            if (screenshot != null && view === page) canvas.drawColor(host.colorBackground)
            view.clipBounds?.let(canvas::clipRect)
            view.draw(canvas)
            screenshot?.let {
                File(System.getProperty("java.io.tmpdir"), "airlyrics-floating-$it.png").outputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                }
            }
            IntArray(view.width * view.height).also {
                bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height)
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun panelStartsAsAnOpaqueSurfaceAtTheMeasuredTile() {
        val tile = visiblePresetTile()
        val start = Rect(0, 0, tile.width, tile.height)
        (page as ViewGroup).offsetDescendantRectToMyCoords(tile, start)
        assertTrue(tile.performClick())
        frame()
        val overlay = requireNotNull(scope.focusOverlay)
        val bubble = requireNotNull(scope.activeBubble)

        advanceFrames(2)
        val early = opaqueBounds(overlay)
        val tileVisible = Rect()
        tile.getLocalVisibleRect(tileVisible)
        assertFalse(
            "The panel should be opaque near $start. Visible tile is $tileVisible, " +
            "panel opacity is ${bubble.alpha}, viewport is ${overlay.width} × ${overlay.height}",
            early.isEmpty,
        )
        assertTrue(early.width() >= start.width() - 3)
        assertTrue("The panel should still be expanding", early.width() < bubble.width - 8)
        assertTrue(
            kotlin.math.abs(early.centerY() - start.centerY()) <
                kotlin.math.abs(early.centerY() - (bubble.top + bubble.height / 2)),
        )
        assertEquals(0f, bubble.alpha, 0f)

        advanceFrames(30)
        assertEquals(Rect(bubble.left, bubble.top, bubble.right, bubble.bottom), opaqueBounds(overlay))
        assertEquals(1f, bubble.alpha, 0f)
    }

    @Test fun predictingBackMovesThePanelAndCancellingRestoresTheOpenFrame() {
        val (_, bubble) = openVisiblePresetTile()
        val overlay = requireNotNull(scope.focusOverlay)
        val opened = pixels(overlay)
        val back = activity.onBackPressedDispatcher
        back.dispatchOnBackStarted(BackEventCompat(0f, 160f, 0f, BackEventCompat.EDGE_LEFT))
        back.dispatchOnBackProgressed(BackEventCompat(56f, 160f, 0.6f, BackEventCompat.EDGE_LEFT))
        assertFalse("Predictive back should change the drawn panel", opened.contentEquals(pixels(overlay)))
        assertEquals(FloatingPanelId.PRESET, host.interactions.panel)

        back.dispatchOnBackCancelled()
        advanceFrames(30)
        frame()
        assertSame(bubble, scope.activeBubble)
        assertArrayEquals(opened, pixels(overlay))
    }

    @Test fun tilesInDifferentSectionsDrawFromTheSameHintPool() {
        visiblePresetTile()
        val samples = host.resources.getStringArray(R.array.ui_floating_tile_hints).toSet()
        val panels = listOf(
            FloatingPanelId.PRESET,
            FloatingPanelId.CONTENT,
            FloatingPanelId.ANIMATION,
            FloatingPanelId.AUTO_HIDE,
        )
        val shown = List(samples.size) { index ->
            val id = panels[index % panels.size]
            val tile = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:${id.name}" }
            tile.requestRectangleOnScreen(Rect(0, 0, tile.width, tile.height), true)
            frame()
            val originalLabels = displayedTileLabels(tile)
            val originalBounds = Rect(tile.left, tile.top, tile.right, tile.bottom)
            assertTrue(tile.performClick())
            frame()
            advanceFrames(30)
            frame()

            assertEquals(id, host.interactions.panel)
            assertEquals(originalBounds, Rect(tile.left, tile.top, tile.right, tile.bottom))
            val hint = displayedTileLabels(tile).singleOrNull()
            assertTrue("Expected a hint on the $id tile", hint?.text?.toString() in samples)
            val label = requireNotNull(hint)
            assertHintTextColor(label)
            assertTrue("The $id hint should be visible on the page", visibleLabelPixels(label).isNotEmpty())
            pixels(page, "shared-tile-hint-${id.name.lowercase()}")
            val text = label.text.toString()

            assertTrue(host.floatingPanelBackHandler!!.invoke())
            advanceFrames(30)
            frame()
            assertEquals(originalLabels, displayedTileLabels(tile))
            text
        }
        assertEquals(samples, shown.toSet())
    }

    @Test fun openingTextColorShowsDifferentHintsAndRestoresTheTileOnClose() =
        verifyTextColorHints(width = 360, previewLocale = "en")

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-mdpi")
    fun textColorHintsFitTheNarrowChineseLayout() =
        verifyTextColorHints(width = 320, previewLocale = "zh-cn")

    @Test
    @Config(qualifiers = "es-rES-w320dp-h640dp-mdpi")
    fun longSpanishHintsCanBeReadWithAnimationsDisabled() = withoutAnimations {
        verifyTextColorHints(width = 320, previewLocale = "es", automaticScroll = false)
    }

    private fun verifyTextColorHints(width: Int, previewLocale: String, automaticScroll: Boolean = true) {
        visiblePresetTile()
        assertEquals(width, page.width)
        val tile = textColorTile()
        val title = host.getString(R.string.ui_text_color)
        val restingLabels = displayedTileLabels(tile)
        val restingWidth = tile.width
        val restingHeight = tile.height
        assertTrue(restingLabels.any { it.text.toString() == title })
        val samples = host.resources.getStringArray(R.array.ui_floating_tile_hints)
        val shortest = samples.minBy(String::length)
        val longest = samples.maxBy(String::length)
        val hints = mutableSetOf<String>()

        repeat(samples.size) {
            assertTrue(tile.performClick())
            frame()
            advanceFrames(30)
            frame()
            val panel = requireNotNull(scope.activeBubble)
            val header = all(panel).filterIsInstance<SettingsPanelHeader>().single()
            assertEquals(title, header.titleView.text.toString())
            val visibleLabels = displayedTileLabels(tile)
            assertEquals("The open tile should show a single hint in the original position", 1, visibleLabels.size)
            val label = visibleLabels.single()
            assertHintTextColor(label)
            val hint = label.text.toString()
            assertTrue("Each hint should appear once before the list repeats", hints.add(hint))
            assertEquals(restingWidth, tile.width)
            assertEquals(restingHeight, tile.height)
            val layout = requireNotNull(label.layout)
            assertTrue("The whole hint should fit vertically", layout.height <= label.height)
            assertTrue((0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 })
            val viewport = label.parent as View
            when (hint) {
                shortest -> {
                    assertFalse(viewport.canScrollVertically(1))
                    pixels(page, "shared-tile-hint-$previewLocale-short")
                }
                longest -> {
                    pixels(page, "shared-tile-hint-$previewLocale-long-start")
                    verifyLongestHintScroll(label, viewport, automaticScroll)
                    pixels(page, "shared-tile-hint-$previewLocale-long-reading")
                }
            }

            val beforeClose = viewport.scrollY
            assertTrue(host.floatingPanelBackHandler!!.invoke())
            advanceFrames(2)
            assertEquals("Hint scrolling should pause when the panel closes", beforeClose, viewport.scrollY)
            advanceFrames(28)
            frame()
            assertEquals(restingLabels, displayedTileLabels(tile))
        }
        assertEquals(samples.toSet(), hints)
    }

    private fun verifyLongestHintScroll(label: TextView, viewport: View, automatic: Boolean) {
        val end = label.height - viewport.height
        assertTrue("The longest hint should have more text below the tile", end > 0)
        assertEquals(0, viewport.scrollY)
        val delayFrames = (AirUiTokens.Motion.FloatingTipScrollDelayMs / 16L).toInt()
        advanceFrames(delayFrames + 12)
        if (automatic) {
            assertTrue("The hint should advance gradually", viewport.scrollY in 1 until end)
        } else {
            assertEquals("Disabled animations should keep the hint at the start", 0, viewport.scrollY)
            dragHint(viewport)
            assertTrue("The user should be able to scroll the hint by touch", viewport.scrollY > 0)
        }
    }

    private fun dragHint(viewport: View) {
        val bounds = Rect(0, 0, viewport.width, viewport.height)
        (page as ViewGroup).offsetDescendantRectToMyCoords(viewport, bounds)
        val x = bounds.exactCenterX()
        val downTime = SystemClock.uptimeMillis()
        fun dispatch(action: Int, fraction: Float) {
            val event = MotionEvent.obtain(
                downTime, SystemClock.uptimeMillis(), action, x, bounds.top + bounds.height() * fraction, 0,
            )
            try {
                assertTrue(page.dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
            advanceFrames(1)
        }
        dispatch(MotionEvent.ACTION_DOWN, 0.75f)
        dispatch(MotionEvent.ACTION_MOVE, 0.50f)
        dispatch(MotionEvent.ACTION_MOVE, 0.25f)
        dispatch(MotionEvent.ACTION_UP, 0.25f)
    }

    private fun assertHintTextColor(label: TextView) {
        val color = label.currentTextColor
        val (accentHue, accentSaturation) = FloatArray(3).also { ColorUtils.colorToHSL(host.colorAccentText, it) }
        val (hintHue, hintSaturation) = FloatArray(3).also { ColorUtils.colorToHSL(color, it) }
        val hueDifference = kotlin.math.abs(hintHue - accentHue)
        assertTrue("The hint should stay close to the accent hue", minOf(hueDifference, 360f - hueDifference) <= 20f)
        assertTrue(
            "The hint should use a subtle accent",
            hintSaturation > 0f && hintSaturation <= accentSaturation / 2f,
        )
        val hintContrast = ColorUtils.calculateContrast(color, host.colorCard)
        val summaryContrast = ColorUtils.calculateContrast(host.colorTextMuted, host.colorCard)
        assertEquals("The hint should have the contrast of a tile summary", summaryContrast, hintContrast, 0.1)
        assertTrue("The hint should be readable on the tile", hintContrast >= 4.5)
    }

    @Test fun textColorHintIsUncoveredAndCoveredByTheMovingPanel() {
        visiblePresetTile()
        val tile = textColorTile()
        val closedLabels = displayedTileLabels(tile)
        pixels(page, "text-color-tip-before-uncover")
        assertTrue(tile.performClick())
        frame()
        val samples = host.resources.getStringArray(R.array.ui_floating_tile_hints)
        val hint = all(tile).filterIsInstance<TextView>().single { it.text.toString() in samples }
        assertTrue(visibleLabelPixels(hint).isEmpty())

        fun visibleInk(): Set<Int> {
            val ink = visibleLabelPixels(hint)
            if (ink.isNotEmpty()) {
                assertEquals("The uncovered hint should be fully opaque", 1f, tileLabelOpacity(hint, tile), 0f)
            }
            return ink
        }

        val opening = List(30) {
            advanceFrames(1)
            visibleInk()
        }
        frame()
        val uncovered = visibleInk()
        assertTrue(uncovered.isNotEmpty())
        assertTrue(
            "The departing panel should uncover part of the hint in flight",
            opening.any { it.isNotEmpty() && it.size < uncovered.size },
        )
        assertTrue("The hint should stay in its final position as it is uncovered", opening.all(uncovered::containsAll))
        pixels(page, "text-color-tip-uncovered")

        val back = activity.onBackPressedDispatcher
        back.dispatchOnBackStarted(BackEventCompat(0f, 160f, 0f, BackEventCompat.EDGE_LEFT))
        var partiallyCovered = false
        for (step in 1..19) {
            back.dispatchOnBackProgressed(BackEventCompat(56f, 160f, step / 20f, BackEventCompat.EDGE_LEFT))
            val remaining = visibleInk()
            assertTrue("The returning hint should not move", uncovered.containsAll(remaining))
            if (remaining.isEmpty() || remaining.size == uncovered.size) continue
            val surface = pixels(requireNotNull(scope.focusOverlay))
            assertTrue(remaining.all { Color.alpha(surface[it]) < 255 })
            if ((uncovered - remaining).any { Color.alpha(surface[it]) == 255 }) {
                partiallyCovered = true
                break
            }
        }
        assertTrue("The opaque panel should cover part of the hint before hiding it", partiallyCovered)
        pixels(page, "text-color-tip-partly-covered")
        back.dispatchOnBackProgressed(BackEventCompat(56f, 160f, 0.98f, BackEventCompat.EDGE_LEFT))
        assertTrue("The hint should be hidden under the returning panel", visibleInk().isEmpty())
        back.onBackPressed()
        advanceFrames(30)
        frame()
        assertEquals(closedLabels, displayedTileLabels(tile))
    }

    @Test fun textColorTileKeepsItsSurfaceDuringTheHandoff() {
        visiblePresetTile()
        val tile = textColorTile()
        assertTrue(tile.performClick())
        frame()
        advanceFrames(2)
        val overlay = requireNotNull(scope.focusOverlay)
        val outline = opaqueBounds(overlay)
        assertFalse(outline.isEmpty)
        val interior = outline.centerY() * overlay.width + outline.centerX()
        assertEquals(255, Color.alpha(pixels(overlay)[interior]))
        assertEquals("The moving panel should leave an opaque tile behind it", 1f, tile.alpha, 0f)
        assertEquals(1f, tile.scaleX, 0f)
        assertEquals(1f, tile.scaleY, 0f)
        advanceFrames(10)
        pixels(page, "text-color-hint-handoff")
    }

    @Test fun reopeningTextColorContinuesTheHandoffAndRefreshesTheHint() {
        visiblePresetTile()
        val tile = textColorTile()
        assertTrue(tile.performClick())
        frame()
        advanceFrames(30)
        frame()
        val panel = requireNotNull(scope.activeBubble)
        val close = all(panel).single { it.contentDescription == host.getString(R.string.ui_close) }
        for (frames in listOf(0, 3)) {
            val previous = displayedTileLabels(tile).single().text.toString()
            assertTrue(close.performClick())
            advanceFrames(frames)
            val closing = pixels(page)

            assertTrue(tile.performClick())
            frame()
            assertSame(panel, scope.activeBubble)
            assertArrayEquals(closing, pixels(page))
            advanceFrames(30)
            frame()
            assertSame(panel, scope.activeBubble)
            assertNotEquals(previous, displayedTileLabels(tile).single().text.toString())
        }
    }

    private fun textColorTile() = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:TEXT_COLOR" }

    private fun displayedTileLabels(tile: View): List<TextView> =
        all(tile).filterIsInstance<TextView>().filter { label ->
            label.text.isNotBlank() && tileLabelOpacity(label, tile) > 0.99f
        }

    private fun visibleLabelPixels(label: TextView): Set<Int> {
        if (!label.isShown) return emptySet()
        val drawn = pixels(page)
        val opacity = label.alpha
        label.alpha = 0f
        return try {
            val withoutLabel = pixels(page)
            drawn.indices.filterTo(mutableSetOf()) { drawn[it] != withoutLabel[it] }
        } finally {
            label.alpha = opacity
        }
    }

    private fun tileLabelOpacity(label: TextView, tile: View): Float =
        if (!label.isShown) 0f else generateSequence<View>(label) { it.parent as? View }
            .takeWhile { it !== tile }
            .fold(1f) { opacity, view -> opacity * view.alpha }

    @Test fun colorPanelKeepsItsSwatchesVisibleWhileTheContainerIsStillShrinking() {
        visiblePresetTile()
        val tile = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:TEXT_COLOR" }
        pixels(page, "text-color-tile")
        assertTrue(tile.performClick())
        frame()
        advanceFrames(30)
        val overlay = requireNotNull(scope.focusOverlay)
        val resting = opaqueBounds(overlay)
        pixels(page, "text-color-panel")

        val back = activity.onBackPressedDispatcher
        back.dispatchOnBackStarted(BackEventCompat(0f, 160f, 0f, BackEventCompat.EDGE_LEFT))
        back.dispatchOnBackProgressed(BackEventCompat(56f, 160f, 0.58f, BackEventCompat.EDGE_LEFT))
        assertTrue(opaqueBounds(overlay).width() < resting.width())
        pixels(page, "text-color-handoff-aligned")
        val inFlight = pixels(overlay)
        val swatchTop = inFlight.indexOfFirst { pixel ->
            (Color.blue(pixel) > Color.red(pixel) + 20) && Color.green(pixel) > Color.red(pixel) + 8
        }
        val title = all(requireNotNull(scope.activeBubble)).filterIsInstance<SettingsPanelHeader>().single().titleView
        val titleBottom = inFlight.indexOfLast { it == title.currentTextColor }
        assertTrue("The moving panel should still show the color swatches", swatchTop >= 0)
        assertTrue(
            "The moving title should remain above the color swatches",
            (titleBottom >= 0) && (swatchTop / overlay.width > titleBottom / overlay.width),
        )
        back.dispatchOnBackCancelled()
        advanceFrames(30)
        assertEquals(resting, opaqueBounds(overlay))
    }

    @Test fun tappingTheSameTileDuringCloseContinuesFromTheDrawnFrame() {
        val (tile, bubble) = openVisiblePresetTile()
        val overlay = requireNotNull(scope.focusOverlay)
        val close = all(bubble).single { it.contentDescription == host.getString(R.string.ui_close) }
        val opened = pixels(overlay)
        close.performClick()
        advanceFrames(5)
        val closing = pixels(overlay)
        assertFalse(opened.contentEquals(closing))

        assertTrue(tile.performClick())
        frame()
        assertSame(bubble, scope.activeBubble)
        assertArrayEquals(closing, pixels(overlay))

        advanceFrames(30)
        frame()
        assertArrayEquals(opened, pixels(overlay))
    }

    @Test fun anotherTileOpensWhileThePreviousSurfaceContinuesClosing() {
        val (_, original) = openVisiblePresetTile()
        val overlay = requireNotNull(scope.focusOverlay)
        val close = all(original).single { it.contentDescription == host.getString(R.string.ui_close) }
        assertTrue(close.performClick())
        advanceFrames(5)
        val closing = pixels(overlay)

        val next = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:TEXT_COLOR" }
        assertTrue(next.performClick())
        frame()
        assertEquals(FloatingPanelId.TEXT_COLOR, host.interactions.panel)
        assertArrayEquals(closing, pixels(overlay))

        advanceFrames(31)
        frame()
        assertEquals(1, overlay.childCount)
        assertEquals(1f, requireNotNull(scope.activeBubble).alpha, 0f)
    }

    @Test fun reducedMotionFadesInPlaceAndReturnsFocusOnClose() {
        val tile = visiblePresetTile()
        tile.isFocusableInTouchMode = true
        assertTrue(tile.requestFocus())
        withoutAnimations {
            assertTrue(tile.performClick())
            frame()
            val bubble = requireNotNull(scope.activeBubble)

            advanceFrames(4)
            assertTrue(bubble.alpha in 0.01f..0.99f)
            assertEquals(0f, bubble.translationX, 0f)
            assertEquals(0f, bubble.translationY, 0f)
            assertEquals(1f, bubble.scaleX, 0f)
            assertEquals(1f, bubble.scaleY, 0f)
            assertEquals(1f, tile.alpha, 0f)

            advanceFrames(10)
            assertEquals(1f, bubble.alpha, 0f)
            assertTrue(host.floatingPanelBackHandler!!.invoke())
            advanceFrames(10)
            assertNull(scope.activeBubble)
            assertTrue(tile.isFocused)
        }
    }

    private fun opaqueBounds(view: View): Rect {
        val image = pixels(view)
        val bounds = Rect()
        image.forEachIndexed { index, value ->
            if (Color.alpha(value) == 255) {
                val x = index % view.width
                val y = index / view.width
                bounds.union(x, y, x + 1, y + 1)
            }
        }
        return bounds
    }

    private fun binGesture(tile: View, end: Int, target: View, throwFraction: Float = 1f, during: () -> Unit = {}) {
        fun center(view: View) = Rect(0, 0, view.width, view.height).also {
            (page as ViewGroup).offsetDescendantRectToMyCoords(view, it)
        }
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, at: Rect) {
            val event = MotionEvent.obtain(
                start, SystemClock.uptimeMillis(), action,
                at.exactCenterX(), at.exactCenterY(), 0,
            )
            try { page.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, center(tile))
        shadowOf(Looper.getMainLooper()).idleFor(
            Duration.ofMillis(
                (android.view.ViewConfiguration.getLongPressTimeout() + android.view.ViewConfiguration.getTapTimeout()).toLong() + 16,
            ),
        )
        val from = center(tile)
        val to = center(target)
        fun point(fraction: Float) = Rect(from).apply {
            offset(
                ((to.centerX() - from.centerX()) * fraction).toInt(),
                ((to.centerY() - from.centerY()) * fraction).toInt(),
            )
        }
        for (i in 1..3) {
            advanceFrames(1)
            send(MotionEvent.ACTION_MOVE, point(throwFraction * i / 3))
        }
        frame()
        during()
        send(end, point(throwFraction))
        settle()
        settle()
    }

    @Test fun binThrowRequiresDirectionAndCommitsFromADistance() {
        val tile = visiblePresetTile()
        binGesture(tile, MotionEvent.ACTION_UP, binButton(), -.35f)
        assertTrue(tile.isShown)
        binGesture(tile, MotionEvent.ACTION_UP, binButton(), .35f)
        assertFalse(tile.isShown)
    }

    private fun binButton() = all(page).single { it.contentDescription == "Trash" }

    private fun binBubble() = all(page).single {
        androidx.core.view.ViewCompat.getAccessibilityPaneTitle(it) == "Trash"
    }

    @Test fun binRestsHalfVisibleThenExpandsWithAnOpenLid() {
        visiblePresetTile()
        val bin = binButton()
        val resting = pixels(bin)
        assertTrue(bin.performClick())
        settle()
        val opened = pixels(bin)
        val full = opened.count { Color.alpha(it) > 0 }
        val partial = resting.count { Color.alpha(it) > 0 }
        assertTrue("Visible area was $partial of $full", partial in (full / 5)..(full / 2))
        assertTrue(binBubble().isShown)
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        settle()
        assertArrayEquals(resting, pixels(bin))
        assertFalse(binBubble().isShown)
    }

    @Test fun binBubbleIsVisibleBeforeItTravelsHalfwayAndContentsFollow() {
        visiblePresetTile()
        assertTrue(binButton().performClick())
        frame()
        val sheet = binBubble() as ViewGroup
        val panel = sheet.parent as View
        repeat(20) {
            advanceFrames(1)
            if (sheet.alpha * panel.alpha >= .4f) {
                assertTrue("Bubble first became clear at scale ${sheet.scaleX}", sheet.scaleX < .6f)
                assertEquals(0f, sheet.getChildAt(0).alpha, 0f)
                settle()
                assertEquals(1f, sheet.getChildAt(0).alpha, 0f)
                return
            }
        }
        error("Trash bubble never appeared")
    }

    @Test fun binGlyphFitsTheVisibleTabAndStaysInsideTheDiscAsTheLidOpens() {
        visiblePresetTile()
        val bin = binButton()
        val accent = host.colorAccent
        fun checkGlyph(snapshot: String? = null) {
            val colors = pixels(bin, snapshot)
            val ink = colors.indices.filter { ColorUtils.calculateContrast(colors[it], accent) > 1.65 }
            assertTrue("The trash symbol must remain legible", ink.isNotEmpty())
            assertTrue(
                "The trash symbol must not touch the screen edge",
                ink.none { it % bin.width == bin.width - 1 },
            )
            assertTrue(
                "Keep the lid inside the backplate",
                ink.all { i ->
                    i >= bin.width * 2 && Color.alpha(colors[i - bin.width * 2]) > 0
                },
            )
        }
        pixels(page, "bin-en-idle")
        checkGlyph("trash-tab-idle")
        bin.performClick()
        frame()
        repeat(17) {
            advanceFrames(1)
            checkGlyph(if (it == 3) "trash-unfold" else null)
        }
        checkGlyph("trash-open")
        pixels(page, "bin-en-open")
    }

    @Test fun binRespondsToPressAndReleasesOnCancelWithoutOpening() {
        visiblePresetTile()
        val bin = binButton()
        val idle = pixels(bin)
        touch(bin, MotionEvent.ACTION_DOWN, .83f)
        advanceFrames(5)
        assertFalse(idle.contentEquals(pixels(bin, "trash-pressed")))
        touch(bin, MotionEvent.ACTION_CANCEL, .83f)
        settle()
        assertArrayEquals(idle, pixels(bin))
        assertFalse(host.floatingPanelBackHandler!!.invoke())
    }

    @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-mdpi")
    @Test fun binSlidesToTheEdgeWhileScrollingAndReturnsToItsRestingShape() {
        visiblePresetTile()
        settle()
        settle()
        val bin = all(page).single { it.contentDescription == host.getString(R.string.ui_tile_trash) }
        val idle = pixels(bin)
        val bottom = all(page).filterIsInstance<SettingTileLayout>().last()
        assertTrue(bottom.requestRectangleOnScreen(Rect(0, 0, bottom.width, bottom.height), true))
        frame()
        advanceFrames(5)
        assertFalse(bin.isClickable)
        assertTrue(bin.alpha in 0f..<.68f)
        assertEquals(0f, bin.translationY, 0f)
        repeat(26) {
            advanceFrames(1)
            assertTrue("Scroll recovery should not expand the tab", bin.alpha <= .68f)
        }
        settle()
        settle()
        assertArrayEquals(idle, pixels(bin))
        pixels(page, "bin-zh-rest")
        assertTrue(bin.isClickable)
        assertTrue(bin.performClick())
        settle()
        pixels(page, "bin-zh-open")
        assertTrue(host.floatingPanelBackHandler!!.invoke())
    }

    @Test fun binCanReverseClosingAndCloseWithoutMotion() {
        visiblePresetTile()
        val bin = binButton()
        assertTrue(bin.performClick())
        settle()
        val bubble = binBubble()
        val open = pixels(page)
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        advanceFrames(5)
        assertTrue(bubble.isShown)
        assertTrue(bubble.scaleX in .01f..<1f)
        val intermediate = pixels(page, "bin-closing")
        assertFalse(intermediate.contentEquals(open))
        val scale = bubble.scaleX
        assertTrue(bin.performClick())
        assertEquals(scale, bubble.scaleX, .001f)
        settle()
        assertTrue(bubble.isShown)
        assertEquals(1f, bubble.scaleX, .001f)
        withoutAnimations {
            assertTrue(host.floatingPanelBackHandler!!.invoke())
            assertFalse(bubble.isShown)
            assertTrue(bin.performClick())
            frame()
            assertTrue(bubble.isShown)
            assertEquals(1f, bubble.scaleX, .001f)
        }
    }

    @Test fun binRemovingARowShrinksThePanelWithoutJumping() {
        val first = visiblePresetTile()
        repeat(3) {
            val tile = if (it == 0) first else all(page).first { view ->
                view.isShown && view.getTag(R.id.interaction_anchor)?.toString()?.startsWith("panel:") == true
            }
            binGesture(tile, MotionEvent.ACTION_UP, binButton())
        }
        binButton().performClick()
        settle()
        val sheet = binBubble()
        fun height() = Rect().also { sheet.getGlobalVisibleRect(it) }.height()
        val tall = height()
        val restore = all(page).first { it.isShown && it.contentDescription?.startsWith("Put back ") == true }
        assertTrue(restore.performClick())
        frame()
        advanceFrames(5)
        val shrinking = height()
        pixels(page, "bin-shrinking")
        val remaining = all(sheet).filterIsInstance<SettingTileLayout>()
        val bounds = remaining.map { view -> Rect().also { view.getGlobalVisibleRect(it) } }
        assertEquals(2, bounds.size)
        assertFalse("Tiles crossed during reflow: $bounds", Rect.intersects(bounds.first(), bounds.last()))
        settle()
        assertTrue("Expected $tall > $shrinking > ${height()}", shrinking in (height() + 1) until tall)
    }

    @Test fun binRestoreMovesRemainingTileAndAnimatesLastReturn() {
        val first = visiblePresetTile()
        val second = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:TEXT_COLOR" }
        binGesture(first, MotionEvent.ACTION_UP, binButton())
        binGesture(second, MotionEvent.ACTION_UP, binButton())
        binButton().performClick()
        settle()
        fun x() = IntArray(2).also { second.getLocationOnScreen(it) }[0]
        fun restoreFirst() {
            val button = all(page).first { it.isShown && it.contentDescription?.startsWith("Put back ") == true }
            assertTrue(button.performClick())
            frame()
            advanceFrames(5)
        }
        val before = x()
        restoreFirst()
        val moving = x()
        pixels(page, "bin-return")
        settle()
        assertTrue("Expected $before > $moving > ${x()}", moving in (x() + 1) until before)
        restoreFirst()
        assertTrue(binBubble().isShown)
        assertTrue(second.isShown)
        settle()
        assertFalse(binBubble().isShown)
        assertTrue(first.isShown && second.isShown)
    }

    @Test fun binDragExposesHintAndCancellationKeepsTheTile() {
        val tile = visiblePresetTile()
        val labels = displayedTileLabels(tile)
        val hints = host.resources.getStringArray(R.array.ui_floating_tile_hints)
        binGesture(tile, MotionEvent.ACTION_CANCEL, binButton()) {
            assertTrue(displayedTileLabels(tile).single().text.toString() in hints)
            advanceFrames(16)
            val bin = binButton()
            val hovering = pixels(page, "bin-hover")
            bin.alpha = 0f
            val withoutBin = pixels(page, "bin-hover-hidden")
            bin.alpha = 1f
            assertTrue(
                "The dragged tile must leave the bin visible",
                hovering.indices.count { hovering[it] != withoutBin[it] } > bin.width * bin.height / 4,
            )
        }
        assertTrue(tile.isShown)
        assertEquals(labels, displayedTileLabels(tile))
        assertNull(scope.activeBubble)
        assertTrue(tile.performClick())
        assertNotNull(scope.activeBubble)
    }

    @Test fun binKeepsInsertionOrderAndReturnsTilesToTheirOriginalSlots() {
        val first = visiblePresetTile()
        val second = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:TEXT_COLOR" }
        val third = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:BACKGROUND" }
        val left = first.left
        val right = second.left
        binGesture(second, MotionEvent.ACTION_UP, binButton())
        assertEquals(right, third.left)
        binGesture(first, MotionEvent.ACTION_UP, binButton())
        assertEquals(left, third.left)
        binButton().performClick()
        settle()
        val stored = all(page).filter { it.isShown && (it === first || it === second) }
        assertEquals(listOf(second, first), stored)
        assertTrue((second.parent as View).left < (first.parent as View).left)
        pixels(page, "bin-grid")
        repeat(2) {
            all(page).first { it.isShown && it.contentDescription?.startsWith("Put back ") == true }.performClick()
            settle()
        }
        assertEquals(left, first.left)
        assertEquals(right, second.left)
        assertTrue(first.isShown && second.isShown)
    }

    @Test fun binHoldWithoutMovementKeepsTileAndDoesNotOpenSettings() {
        val tile = visiblePresetTile()
        val labels = displayedTileLabels(tile)
        binGesture(tile, MotionEvent.ACTION_UP, tile, 0f)
        assertTrue(tile.isShown)
        assertEquals(labels, displayedTileLabels(tile))
        assertNull(scope.activeBubble)
    }

    @Test fun binDropPersistsAndStoredTileStillOpensAndRestores() {
        val tile = visiblePresetTile()
        val original = Rect(tile.left, tile.top, tile.right, tile.bottom)
        withoutAnimations { binGesture(tile, MotionEvent.ACTION_UP, binButton()) }
        assertFalse(tile.isShown)
        scope = FloatingPageScope(host)
        page = scope.createView()
        activity.setContentView(page)
        settle()
        fun preset() = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:PRESET" }
        assertFalse(preset().isShown)
        assertTrue(binButton().performClick())
        settle()
        assertTrue(preset().isShown)
        assertTrue(preset().performClick())
        settle()
        assertNotNull(scope.activeBubble)
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        settle()
        settle()
        val restore = all(page).single { it.isShown && it.contentDescription?.startsWith("Put back ") == true }
        assertTrue(restore.performClick())
        settle()
        assertTrue(preset().isShown)
        assertEquals(original, Rect(preset().left, preset().top, preset().right, preset().bottom))
    }

    private fun visiblePresetTile(): View {
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        advanceFrames(30)
        frame()
        scope.restoringPanel = false
        val tile = all(page).single { it.getTag(R.id.interaction_anchor) == "panel:PRESET" }
        tile.requestRectangleOnScreen(Rect(0, 0, tile.width, tile.height), true)
        frame()
        return tile
    }

    private fun openVisiblePresetTile(): Pair<View, View> {
        val tile = visiblePresetTile()
        assertTrue(tile.performClick())
        frame()
        advanceFrames(30)
        frame()
        return tile to requireNotNull(scope.activeBubble)
    }

    private fun presetButton(label: String): TextView =
        all(requireNotNull(scope.activeBubble)).filterIsInstance<TextView>()
            .singleOrNull { it.isShown && it.isClickable && it.text.toString() == label }
            ?: error("Missing preset button '$label'")

    @Test fun newPresetSavesTheLiveStyleAndRestoresItAfterReopening() {
        val (tile, panel) = openVisiblePresetTile()
        val create = presetButton("New")
        val clean = presetButton("Clean")
        assertSame(clean.parent, create.parent)
        assertTrue(create.isFocusable)
        assertFalse(create.createAccessibilityNodeInfo().isCheckable)
        pixels(page, "preset-start-en")

        assertTrue(clean.performClick())
        val initial = host.floatingStyle().copy(
            textSizeSp = 27f, textColor = Color.argb(97, 40, 90, 180),
            backgroundBlurPercent = 35, rotationDegrees = 12, fontWeight = 700,
        )
        host.applyFloatingStyle(initial)
        val originalKeys = host.floatingPresets().map { it.key }
        assertTrue(create.performClick())
        frame()
        val saved = presetButton("Preset 1")
        val snapshot = host.floatingStyle()
        assertEquals(initial.copy(presetName = snapshot.presetName), snapshot)
        assertFalse(snapshot.presetName in originalKeys)
        assertEquals(originalKeys + snapshot.presetName, host.floatingPresets().map { it.key })
        assertEquals(snapshot, host.floatingStyleDefaults(snapshot.presetName))
        assertSame(panel, scope.activeBubble)
        assertSame(clean, presetButton("Clean"))
        assertTrue(saved.isSelected)
        assertFalse(clean.isSelected)
        assertFalse(presetButton("New").isSelected)
        val labels = all(tile).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue("Expected Preset 1 on tile, got $labels", "Preset 1" in labels)
        advanceFrames(3)
        pixels(page, "preset-reveal-en")
        val check = requireNotNull(saved.compoundDrawablesRelative[0])
        assertTrue("Expected a fading checkmark, got alpha ${check.alpha}", check.alpha in 1..254)
        settle()
        assertEquals(255, check.alpha)
        pixels(page, "preset-saved-en")

        host.applyFloatingStyle(snapshot.copy(textSizeSp = 14f, textColor = Color.RED, rotationDegrees = 0))
        assertTrue(presetButton("Vinyl").performClick())
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        advanceFrames(30)
        frame()
        assertTrue(tile.performClick())
        settle()
        assertTrue(presetButton("Preset 1").performClick())
        assertEquals(snapshot, host.floatingStyle())
        @Suppress("DEPRECATION")
        assertTrue(presetButton("Preset 1").createAccessibilityNodeInfo().isChecked)
        assertTrue(presetButton("New").isEnabled)
    }

    @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-mdpi")
    @Test fun newPresetKeepsOneSelectionOnNarrowScreensWithoutAnimations() {
        val (_, panel) = openVisiblePresetTile()
        withoutAnimations {
            val initial = host.floatingStyle()
            val create = presetButton("新建")
            create.isFocusableInTouchMode = true
            assertTrue(create.requestFocus())
            assertTrue(create.performClick())
            frame()
            val first = host.floatingStyle()
            assertEquals(initial.copy(presetName = first.presetName), first)
            assertTrue(presetButton("预设 1").isFocused)
            host.applyFloatingStyle(first.copy(textSizeSp = 33f))
            assertTrue(presetButton("新建").performClick())
            frame()
            val second = host.floatingStyle()
            assertNotEquals(first.presetName, second.presetName)
            val buttons = listOf("纯净", "黑胶", "推荐", "预设 1", "预设 2", "新建").map(::presetButton)
            assertEquals("预设 2", buttons.single { it.isSelected }.text)
            buttons.forEach { button ->
                val visible = Rect()
                assertTrue(button.getLocalVisibleRect(visible))
                assertEquals(button.width, visible.width())
                assertEquals(button.height, visible.height())
                assertTrue(button.height >= 48)
                assertEquals(1f, button.alpha)
                assertEquals(1f, button.scaleX)
                repeat(button.lineCount) { assertEquals(0, button.layout.getEllipsisCount(it)) }
            }
            pixels(page, "preset-saved-zh")
            assertTrue(presetButton("预设 1").performClick())
            assertEquals(first, host.floatingStyle())
            assertTrue(presetButton("预设 2").performClick())
            assertEquals(second, host.floatingStyle())
            assertSame(panel, scope.activeBubble)
        }
    }

    @Test fun newPresetSuppliesFontResetAndUndoKeepsOtherChanges() {
        host.applyFloatingStyle(host.floatingStyle().copy(fontFamily = FloatingLyricsFontFamily.SERIF))
        openVisiblePresetTile()
        assertTrue(presetButton("New").performClick())
        val saved = host.floatingStyle()
        val edited = saved.copy(fontFamily = FloatingLyricsFontFamily.SYSTEM_DEFAULT, textSizeSp = 37f)
        host.applyFloatingStyle(edited)
        scope.panelOpeners.getValue(FloatingPanelId.FONT).invoke()
        settle()
        val reset = control("floating.panel.reset")
        assertTrue(reset.isEnabled)
        assertTrue(reset.performClick())
        assertEquals(edited.copy(fontFamily = FloatingLyricsFontFamily.SERIF), host.floatingStyle())
        assertTrue(control("floating.panel.undo").performClick())
        assertEquals(edited, host.floatingStyle())
    }

    @Config(qualifiers = "es-rES-w320dp-h640dp-mdpi")
    @Test fun newPresetRevealsTheNextActionInPlaceAndAcceptsAnotherTap() {
        openVisiblePresetTile()
        val create = presetButton("Nuevo")
        pixels(page, "preset-before-save-es")
        val start = Rect(create.left, create.top, create.right, create.bottom)
        assertTrue(create.performClick())
        frame()
        val first = presetButton("Preajuste 1")
        assertEquals(start, Rect(first.left, first.top, first.right, first.bottom))
        advanceFrames(3)
        pixels(page, "preset-reveal-es")
        assertTrue("New action alpha was ${create.alpha}", create.alpha in 0.01f..0.99f)
        val next = Rect(create.left, create.top, create.right, create.bottom)
        assertFalse(Rect.intersects(start, next))
        assertTrue(create.performClick())
        settle()
        val second = presetButton("Preajuste 2")
        assertTrue(second.isSelected)
        assertFalse(first.isSelected)
        assertEquals(1f, create.alpha)
        assertTrue(create.isEnabled)
        listOf(first, second, create).forEach { button ->
            repeat(button.lineCount) { assertEquals(0, button.layout.getEllipsisCount(it)) }
        }
        pixels(page, "preset-saved-es")
    }

    @Test fun newPresetOnlyDeletesSavedOptionsAfterConfirmation() {
        openVisiblePresetTile()
        assertFalse(presetButton("Vinyl").isLongClickable)
        assertTrue(presetButton("New").performClick())
        settle()
        val saved = host.floatingStyle()
        fun answer(label: Int) {
            assertTrue(presetButton("Preset 1").performLongClick())
            settle()
            val dialog = requireNotNull(ShadowDialog.getLatestDialog())
            val button = all(requireNotNull(dialog.window).decorView).filterIsInstance<TextView>()
                .single { it.isClickable && it.text == host.getText(label) }
            assertTrue(button.performClick())
            settle()
        }
        answer(R.string.ui_cancel)
        assertTrue(presetButton("Preset 1").isSelected)
        answer(R.string.ui_delete)
        assertFalse(host.floatingPresets().any { it.key == saved.presetName })
        assertEquals(saved.copy(presetName = FloatingLyricsStyleStore.DEFAULT_PRESET), host.floatingStyle())
        assertTrue(presetButton("Vinyl").isSelected)
        assertTrue(presetButton("New").isEnabled)
    }

    @Test fun fastRepeatedSelectionKeepsFinalStateAndGeometry() {
        val options = options()
        val selected = options.single { it.isSelected }
        val next = options.first { !it.isSelected }
        val bounds = options.associateWith { Rect(it.left, it.top, it.right, it.bottom) }
        repeat(4) {
            next.performClick()
            advanceFrames(3)
            selected.performClick()
            advanceFrames(2)
        }
        next.performClick()
        settle()
        assertEquals(1, options.count { it.isSelected })
        assertTrue(next.isSelected)
        options.forEach { option ->
            assertEquals(bounds.getValue(option), Rect(option.left, option.top, option.right, option.bottom))
            assertEquals(1f, option.scaleX)
            assertEquals(1f, option.alpha)
            val tone = if (option.isSelected) AirTonalButtonTone.SELECTED else AirTonalButtonTone.DEFAULT
            assertEquals(
                host.airTonalButtonStyle(tone).fillColor,
                (option.background as GradientDrawable).color!!.defaultColor,
            )
        }
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        settle()
        assertNull(scope.activeBubble)
        assertTrue(page.isShown)
    }

    @Test fun colorSelectionWipesRightAndRetargetsOnRapidTaps() {
        scope.panelOpeners.getValue(FloatingPanelId.TEXT_COLOR).invoke()
        settle()
        val bubble = requireNotNull(scope.activeBubble)
        val swatches = all(bubble).filterIsInstance<FloatingColorSwatch>()
        val blue = swatches.single { it.contentDescription == host.getString(R.string.ui_blue) }
        val red = swatches.single { it.contentDescription == host.getString(R.string.ui_red) }
        val sample = control("floating.color.custom.sample")
        val sampleRow = control("floating.color.custom")
        val blueColor = Color.rgb(66, 165, 245)
        val redColor = Color.rgb(239, 83, 80)
        val middle = sample.height / 2 * sample.width
        val left = middle + sample.width / 4
        val right = middle + sample.width * 3 / 4
        blue.performClick()
        settle()
        val alpha = Color.alpha(host.floatingStyle().textColor)
        red.performClick()
        val firstMark = pixels(red)
        assertEquals(blueColor, pixels(sample)[middle + sample.width / 2])
        assertTrue(sampleRow.contentDescription.toString().endsWith("#EF5350"))
        advanceFrames(3)
        val middleMark = pixels(red)
        var sawSplit = false
        repeat(10) {
            val current = pixels(sample)
            sawSplit = sawSplit || (current[left] == redColor && current[right] == blueColor)
            advanceFrames(1)
        }
        assertTrue("The left side reveals the new color before the right", sawSplit)
        settle()
        val finalMark = pixels(red)
        val finalSample = pixels(sample)
        assertFalse("The selected mark must animate", firstMark.contentEquals(middleMark))
        assertFalse(middleMark.contentEquals(finalMark))
        assertEquals(redColor, finalSample[left])
        assertEquals(redColor, finalSample[right])
        repeat(3) {
            blue.performClick()
            advanceFrames(2)
            red.performClick()
            advanceFrames(2)
        }
        settle()
        assertTrue(red.isSelected)
        assertFalse(blue.isSelected)
        assertEquals(1, swatches.count { it.isSelected })
        assertTrue(finalMark.contentEquals(pixels(red)))
        assertTrue(finalSample.contentEquals(pixels(sample)))
        assertEquals(alpha, Color.alpha(host.floatingStyle().textColor))
    }

    @Test fun pinkAndRedWipeRightOnTouchFromEitherInitialColor() {
        val pink = Color.rgb(236, 64, 122)
        val red = Color.rgb(239, 83, 80)
        for ((from, to, label) in listOf(Triple(pink, red, R.string.ui_red), Triple(red, pink, R.string.ui_pink))) {
            host.applyFloatingTextColor(from, refreshPage = false)
            scope.panelOpeners.getValue(FloatingPanelId.TEXT_COLOR).invoke()
            settle()
            val sample = control("floating.color.custom.sample")
            val swatch = all(requireNotNull(scope.activeBubble)).filterIsInstance<FloatingColorSwatch>().single {
                it.contentDescription == host.getString(label)
            }
            val bounds = Rect(0, 0, swatch.width, swatch.height)
            (page as ViewGroup).offsetDescendantRectToMyCoords(swatch, bounds)
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try { assertTrue(page.dispatchTouchEvent(event)) } finally { event.recycle() }
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(to and 0xFFFFFF, host.floatingStyle().textColor and 0xFFFFFF)
            val middle = sample.height / 2 * sample.width
            val left = middle + sample.width / 4
            val right = middle + sample.width * 3 / 4
            assertEquals(from, pixels(sample)[middle + sample.width / 2])
            val edgeThreshold = minOf(ColorUtils.calculateLuminance(from), ColorUtils.calculateLuminance(to)) * .8
            var sawVisibleEdge = false
            repeat(12) {
                advanceFrames(1)
                val frame = pixels(sample)
                if (frame[left] == to && frame[right] == from) {
                    sawVisibleEdge = sawVisibleEdge || (left + 1 until right).any {
                        ColorUtils.calculateLuminance(frame[it]) < edgeThreshold
                    }
                }
            }
            assertTrue("Expected a visible rightward wipe from ${compactColorSummary(from)} to ${compactColorSummary(to)}", sawVisibleEdge)
            settle()
            assertEquals(to, pixels(sample)[middle + sample.width / 2])
        }
    }

    @Test fun paletteAndCustomColorsWipeLeftOnUndoAndReset() {
        val pink = Color.rgb(236, 64, 122)
        val red = Color.rgb(239, 83, 80)
        val custom = Color.rgb(18, 52, 86)
        val alpha = 173
        val initial = host.floatingStyle()
        val defaults = host.floatingStyleDefaults(initial.presetName)
        val defaultRgb = defaults.textColor or Color.BLACK
        for (previous in listOf(pink, custom)) {
            host.applyFloatingStyle(
                initial.copy(
                    textColor = if (previous == pink) {
                        Color.argb(alpha, 255, 255, 255)
                    } else Color.argb(alpha, 18, 52, 86),
                ),
            )
            scope.panelOpeners.getValue(FloatingPanelId.TEXT_COLOR).invoke()
            settle()
            val form = requireNotNull(scope.activeBubble)
            val sample = control("floating.color.custom.sample")
            val customRow = control("floating.color.custom")
            val reset = control("floating.panel.reset") as TextView
            val undo = control("floating.panel.undo")
            fun swatch(label: Int) = all(form).filterIsInstance<FloatingColorSwatch>().single {
                it.contentDescription == host.getString(label)
            }
            if (previous == pink) {
                swatch(R.string.ui_pink).performClick()
                settle()
            }
            swatch(R.string.ui_red).performClick()
            settle()
            val enabledInk = reset.currentTextColor

            fun assertStoredColor(rgb: Int) {
                assertEquals(rgb and 0xFFFFFF, host.floatingStyle().textColor and 0xFFFFFF)
                assertEquals(alpha, Color.alpha(host.floatingStyle().textColor))
                assertTrue(customRow.contentDescription.toString().endsWith(compactColorSummary(rgb)))
                assertSame(sample, control("floating.color.custom.sample"))
            }

            fun assertWipe(from: Int, to: Int) {
                assertStoredColor(to)
                val middle = sample.height / 2 * sample.width
                val left = middle + sample.width / 4
                val right = middle + sample.width * 3 / 4
                val start = pixels(sample)
                assertEquals("The first frame keeps the previous color", from, start[middle + sample.width / 2])
                var sawSplit = false
                repeat(10) {
                    advanceFrames(1)
                    val current = pixels(sample)
                    assertEquals("The moving color stays in the circle", Color.TRANSPARENT, current[0])
                    sawSplit = sawSplit || (current[left] == from && current[right] == to)
                }
                assertTrue("The right side must reveal the new color before the left", sawSplit)
                settle()
                assertEquals(to, pixels(sample)[left])
                assertEquals(to, pixels(sample)[right])
            }

            undo.performClick()
            assertTrue(reset.isEnabled)
            assertWipe(red, previous)
            if (previous == pink) assertTrue(swatch(R.string.ui_pink).isSelected)
            assertFalse(swatch(R.string.ui_red).isSelected)

            touch(reset, MotionEvent.ACTION_DOWN)
            advanceFrames(3)
            touch(reset, MotionEvent.ACTION_UP)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(reset.isEnabled)
            assertTrue(undo.isEnabled)
            val disabledInk = reset.currentTextColor
            assertEquals((Color.alpha(enabledInk) + 1) / 2, Color.alpha(disabledInk))
            val tint = requireNotNull(reset.compoundDrawableTintList)
            assertEquals(disabledInk, tint.getColorForState(reset.drawableState, Color.TRANSPARENT))
            assertWipe(previous, defaultRgb)
            assertEquals(1f, reset.alpha)
            assertEquals(disabledInk, reset.currentTextColor)
            reset.performClick()
            assertTrue(undo.isEnabled)
            assertStoredColor(defaultRgb)

            undo.performClick()
            assertTrue(reset.isEnabled)
            assertEquals(enabledInk, reset.currentTextColor)
            assertWipe(defaultRgb, previous)
            withoutAnimations {
                reset.performClick()
                assertStoredColor(defaultRgb)
                assertEquals(defaultRgb, pixels(sample)[sample.height / 2 * sample.width + sample.width / 2])
            }
        }
    }

    @Test fun rapidResetAndUndoPreserveTheOpenFormAndNestedNavigation() {
        host.applyFloatingStyle(
            host.floatingStyle().copy(
                textColor = Color.argb(173, 12, 34, 56),
                wordByWordHighlightColor = Color.argb(91, 71, 83, 109),
                backgroundEnabled = true, backgroundAlpha = 77, backgroundColor = Color.rgb(19, 29, 39),
                shadowColor = Color.argb(113, 31, 41, 51), shadowRadius = 9f,
            ),
        )
        val initial = host.floatingStyle()
        for (id in listOf(
            FloatingPanelId.TEXT_COLOR, FloatingPanelId.HIGHLIGHT_COLOR,
            FloatingPanelId.BACKGROUND, FloatingPanelId.SHADOW,
        )) {
            scope.panelOpeners.getValue(id).invoke()
            settle()
            val bubble = requireNotNull(scope.activeBubble)
            val form = all(bubble).filterIsInstance<FloatingColorPanelContent>().single()
            val header = all(bubble).filterIsInstance<SettingsPanelHeader>().single()
            val reset = control("floating.panel.reset")
            val undo = control("floating.panel.undo")
            repeat(2) { pageIndex ->
                if (pageIndex == 1) {
                    control("floating.color.custom").performClick()
                }
                repeat(2) {
                    reset.performClick()
                    assertTrue(undo.isEnabled)
                    undo.performClick()
                    undo.performClick()
                    assertFalse(undo.isEnabled)
                    assertEquals(initial, host.floatingStyle())
                    frame()
                    assertSame(form, all(bubble).filterIsInstance<FloatingColorPanelContent>().single())
                    assertSame(header, all(bubble).filterIsInstance<SettingsPanelHeader>().single())
                    assertEquals(1f, ReflectionHelpers.callInstanceMethod<Float>(form, "getTransitionAlpha"))
                    assertEquals(1f, bubble.alpha)
                    advanceFrames(1)
                }
                settle()
                if (pageIndex == 1) {
                    assertEquals(3, all(bubble).filterIsInstance<SeekBar>().count { it.isShown })
                    assertTrue(all(bubble).single { it.contentDescription == host.getString(R.string.ui_back) }.isShown)
                }
            }
        }
    }

    @Test fun valueEditorExpandsFromTheReadoutAndReversesMidEntry() {
        scope.panelOpeners.getValue(FloatingPanelId.WINDOW_LAYOUT).invoke()
        settle()
        val row = all(requireNotNull(scope.activeBubble)).filterIsInstance<SettingsSliderRow>().single {
            it.seekBar.contentDescription == host.getString(R.string.ui_rotation_angle)
        }
        val saved = host.floatingStyle()
        fun openEditor(): Pair<Dialog, NestedScrollView> {
            assertTrue(row.valueView.performClick())
            val dialog = requireNotNull(ShadowDialog.getLatestDialog())
            shadowOf(Looper.getMainLooper()).idle()
            val content = dialog.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            content.measure(
                View.MeasureSpec.makeMeasureSpec(page.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(page.height, View.MeasureSpec.EXACTLY),
            )
            content.layout(0, 0, page.width, page.height)
            content.viewTreeObserver.dispatchOnPreDraw()
            return dialog to all(content).filterIsInstance<NestedScrollView>().single()
        }
        fun clippedBounds(view: View): Rect {
            assertTrue("The moving card should be clipped to its outline", view.clipToOutline)
            val outline = Outline()
            view.outlineProvider.getOutline(view, outline)
            return Rect().also { assertTrue(outline.getRect(it)) }
        }

        val visibleReadout = Rect()
        assertTrue(row.valueView.getLocalVisibleRect(visibleReadout))
        assertEquals(row.valueView.width, visibleReadout.width())
        assertEquals(row.valueView.height, visibleReadout.height())
        val (dialog, card) = openEditor()
        val start = clippedBounds(card)
        val sourceLocation = IntArray(2).also(row.valueView::getLocationOnScreen)
        val cardCenter = floatArrayOf(start.exactCenterX(), start.exactCenterY())
        card.matrix.mapPoints(cardCenter)
        val parentLocation = IntArray(2).also((card.parent as View)::getLocationOnScreen)
        assertEquals(
            sourceLocation[0] + row.valueView.width / 2f,
            parentLocation[0] + card.left + cardCenter[0],
            2f,
        )
        assertEquals(
            sourceLocation[1] + row.valueView.height / 2f,
            parentLocation[1] + card.top + cardCenter[1],
            2f,
        )
        assertTrue(start.width() < card.width)
        advanceFrames(3)
        val opening = clippedBounds(card)
        assertTrue(opening.width() in (start.width() + 1) until card.width)
        val translationX = card.translationX
        val translationY = card.translationY

        dialog.cancel()
        assertEquals(opening, clippedBounds(card))
        assertEquals(translationX, card.translationX, 0f)
        assertEquals(translationY, card.translationY, 0f)
        advanceFrames(3)
        assertTrue(clippedBounds(card).width() < opening.width())
        settle()
        assertFalse(dialog.isShowing)
        assertEquals(saved, host.floatingStyle())

        withoutAnimations {
            val (instant, restingCard) = openEditor()
            assertFalse(restingCard.clipToOutline)
            assertEquals(0f, restingCard.translationX, 0f)
            assertEquals(0f, restingCard.translationY, 0f)
            assertEquals(1f, restingCard.alpha, 0f)
            instant.cancel()
            assertFalse(instant.isShowing)
        }
    }

    @Test fun rotationValueEntryValidatesSavesAndUndoesExactValue() {
        val initial = host.floatingStyle().copy(rotationDegrees = 12)
        host.applyFloatingStyle(initial)
        scope.panelOpeners.getValue(FloatingPanelId.WINDOW_LAYOUT).invoke()
        settle()

        val row = all(requireNotNull(scope.activeBubble)).filterIsInstance<SettingsSliderRow>().single {
            it.seekBar.contentDescription == host.getString(R.string.ui_rotation_angle)
        }
        val undo = control("floating.panel.undo")
        assertEquals(host.colorTextStrong, row.valueView.currentTextColor)
        assertEquals(0, row.valueView.paintFlags and Paint.UNDERLINE_TEXT_FLAG)
        assertNull(row.valueView.background)
        fun openValueEditor(): Dialog {
            assertTrue("The rotation value should open an editor", row.valueView.performClick())
            return requireNotNull(ShadowDialog.getLatestDialog()).also { assertTrue(it.isShowing) }
        }
        fun input(dialog: Dialog) = all(dialog.window!!.decorView).filterIsInstance<EditText>().single()
        fun action(dialog: Dialog, label: Int) = all(dialog.window!!.decorView)
            .filterIsInstance<TextView>().single { it.isClickable && it.text == host.getString(label) }

        val first = openValueEditor()
        val draft = input(first)
        assertEquals("12", draft.text.toString())
        assertEquals(0, draft.selectionStart)
        assertEquals(2, draft.selectionEnd)
        val range = "-180° – 180°"
        val warning = all(first.window!!.decorView).filterIsInstance<TextView>()
            .single { it.text.toString().contains("180°") }
        assertEquals(range, warning.text.toString())
        assertEquals(host.colorTextMuted, warning.currentTextColor)
        draft.setText("181")
        assertTrue(action(first, R.string.ui_apply).performClick())
        assertTrue(first.isShowing)
        assertNull("The platform error popup should stay closed", draft.error)
        assertEquals(range, warning.text.toString())
        val invalidInput = draft.createAccessibilityNodeInfo()
        assertTrue(invalidInput.isContentInvalid)
        assertEquals(range, invalidInput.error.toString())
        settle()
        assertTrue(warning.isShown)
        assertEquals(host.colorDanger, warning.currentTextColor)
        assertEquals(initial, host.floatingStyle())

        draft.setText("-7")
        assertFalse(draft.createAccessibilityNodeInfo().isContentInvalid)
        settle()
        assertEquals(range, warning.text.toString())
        assertEquals(host.colorTextMuted, warning.currentTextColor)
        assertTrue(action(first, R.string.ui_cancel).performClick())
        settle()
        assertFalse(first.isShowing)
        assertEquals("12°", row.valueView.text.toString())
        assertEquals(initial, host.floatingStyle())
        assertFalse(undo.isEnabled)

        val second = openValueEditor()
        input(second).apply {
            setText("-3")
            onEditorAction(EditorInfo.IME_ACTION_DONE)
        }
        assertEquals(-3, FloatingLyricsStyleStore.getStyle(activity).rotationDegrees)
        advanceFrames(3)
        assertTrue("The slider should move toward the applied value", row.seekBar.progress in 178..191)
        settle()
        assertFalse(second.isShowing)
        assertEquals(-3, FloatingLyricsStyleStore.getStyle(activity).rotationDegrees)
        assertEquals("-3°", row.valueView.text.toString())
        assertEquals(177, row.seekBar.progress)
        assertEquals(-3f, requireNotNull(scope.previewHandle).lyricTextView.rotation, 0f)

        assertTrue(undo.isEnabled)
        assertTrue(undo.performClick())
        settle()
        assertEquals(12, FloatingLyricsStyleStore.getStyle(activity).rotationDegrees)
        assertEquals("12°", row.valueView.text.toString())
        assertEquals(192, row.seekBar.progress)
        assertEquals(12f, requireNotNull(scope.previewHandle).lyricTextView.rotation, 0f)
    }

    @Test fun opacityDragCommitsOnceAndUndoCoordinatesTheSliderAndValueDuringInterruption() {
        val initial = host.floatingStyle().copy(textColor = Color.argb(opacityPercentToAlpha(85), 30, 40, 50))
        host.applyFloatingStyle(initial)
        scope.panelOpeners.getValue(FloatingPanelId.TEXT_OPACITY).invoke()
        settle()
        val row = all(requireNotNull(scope.activeBubble)).filterIsInstance<SettingsSliderRow>().single()
        val slider = row.seekBar
        val undo = control("floating.panel.undo")
        touch(slider, MotionEvent.ACTION_DOWN, .3f)
        touch(slider, MotionEvent.ACTION_MOVE, .7f)
        touch(slider, MotionEvent.ACTION_MOVE, .2f)
        assertEquals(initial, host.floatingStyle())
        assertEquals("${slider.progress}%", row.valueView.text.toString())
        assertFalse(undo.isEnabled)
        touch(slider, MotionEvent.ACTION_UP, .2f)

        val edited = slider.progress
        assertTrue(edited < 40)
        assertEquals(opacityPercentToAlpha(edited), Color.alpha(host.floatingStyle().textColor))
        assertTrue(undo.contentDescription.toString().contains("85%"))
        frame()
        val valueHint = all(undo).filterIsInstance<TextView>().single { it.text.toString() == "85%" }
        assertTrue(valueHint.isShown)
        assertTrue(valueHint.width > 0 && valueHint.height > 0)
        undo.performClick()
        undo.performClick()
        assertFalse(undo.isEnabled)
        assertEquals(initial, host.floatingStyle())
        advanceFrames(3)
        assertTrue(slider.progress in (edited + 1) until 85)
        assertEquals("${slider.progress}%", row.valueView.text.toString())

        touch(slider, MotionEvent.ACTION_DOWN, .5f)
        touch(slider, MotionEvent.ACTION_MOVE, .6f)
        touch(slider, MotionEvent.ACTION_CANCEL, .6f)
        assertEquals(initial, host.floatingStyle())
        assertEquals(85, slider.progress)
        assertFalse(undo.isEnabled)

        touch(slider, MotionEvent.ACTION_DOWN, .4f)
        touch(slider, MotionEvent.ACTION_UP, .4f)
        assertTrue(undo.isEnabled)
        withoutAnimations {
            undo.performClick()
            assertEquals(initial, host.floatingStyle())
            assertEquals(85, slider.progress)
            assertEquals("85%", row.valueView.text.toString())
        }
        touch(slider, MotionEvent.ACTION_DOWN, .3f)
        touch(slider, MotionEvent.ACTION_UP, .3f)
        val beforeReset = host.floatingStyle()
        val beforeResetProgress = slider.progress
        val reset = control("floating.panel.reset")
        val defaults = host.floatingStyleDefaults(initial.presetName)
        val defaultProgress = alphaToOpacityPercent(Color.alpha(defaults.textColor))
        reset.performClick()
        assertFalse(reset.isEnabled)
        assertTrue(undo.isEnabled)
        assertEquals(Color.alpha(defaults.textColor), Color.alpha(host.floatingStyle().textColor))
        assertEquals(beforeResetProgress, slider.progress)
        advanceFrames(3)
        assertTrue(slider.progress in (beforeResetProgress + 1) until defaultProgress)
        assertEquals("${slider.progress}%", row.valueView.text.toString())
        undo.performClick()
        scope.panelOpeners.getValue(FloatingPanelId.WINDOW_LAYOUT).invoke()
        settle()
        assertFalse(control("floating.panel.undo").isEnabled)
        assertEquals(beforeResetProgress, slider.progress)
        assertEquals(beforeReset, host.floatingStyle())
    }

    private fun control(tag: String): View = all(requireNotNull(scope.activeBubble)).single {
        it.getTag(R.id.interaction_anchor) == tag
    }

    @Config(qualifiers = "zh-rCN-w320dp-h640dp-mdpi")
    @Test fun wordAnimationAppearsWhenEnabledAndItsSelectionUpdatesTheSummary() {
        host.setHideUnsungWords(enabled = false)
        host.setWordByWordAnimationMode(WordByWordAnimationMode.CLASSIC)
        scope.panelOpeners.getValue(FloatingPanelId.WORD_BY_WORD).invoke()
        settle()

        val panel = requireNotNull(scope.activeBubble)
        val toggle = all(panel).filterIsInstance<SwitchCompat>().single { it.text == host.getText(R.string.ui_enable) }
        fun hideUnstartedToggle() = all(panel).filterIsInstance<SwitchCompat>()
            .singleOrNull { it.isShown && it.text.toString() == "隐藏未唱到的字" }
        val tile = all(page).single {
            it.getTag(R.id.interaction_anchor) == "panel:${FloatingPanelId.WORD_BY_WORD.name}"
        }
        fun styleLabel() = all(panel).filterIsInstance<TextView>()
            .singleOrNull { it.isShown && it.text.toString() == "样式" }
        fun assertSummary(label: Int) = assertTrue(
            all(tile).filterIsInstance<TextView>().any { it.text.toString() == host.getString(label) },
        )
        fun assertStyle(label: Int) {
            val row = requireNotNull(styleLabel()).parent as View
            assertTrue(all(row).filterIsInstance<TextView>().any { it.text == host.getText(label) })
        }

        assertEquals("启用", toggle.text)
        assertNull(styleLabel())
        assertNull(hideUnstartedToggle())
        assertSummary(R.string.ui_off)
        toggle.performClick()
        settle()
        assertStyle(R.string.ui_animation_classic)
        assertSummary(R.string.ui_animation_classic)
        assertTrue(popupChoices().isEmpty())
        val hideUnstarted = hideUnstartedToggle()
        assertNotNull("The word lyrics panel must offer a switch to hide unsung text", hideUnstarted)
        assertFalse(requireNotNull(hideUnstarted).isChecked)
        hideUnstarted.performClick()
        assertTrue(hideUnstarted.isChecked)

        val styleRow = requireNotNull(styleLabel()).parent as View
        assertTrue(styleRow.performClick())
        val reveal = awaitPopupReveal()
        val openingBounds = requireNotNull(reveal.clipBounds)
        assertTrue("Menu should expand from the end corner", openingBounds.left > 0)
        assertEquals(reveal.width, openingBounds.right)
        assertTrue(popupChoices().all { it.alpha == 0f })
        pixels(reveal, "word-style-menu-opening-zh")
        var staggered = false
        repeat(24) {
            advanceFrames(1)
            val choices = popupChoices()
            if (choices.first().alpha > choices.last().alpha) staggered = true
        }
        assertTrue("Options should appear in sequence", staggered)
        assertTrue(popupChoices().all { it.alpha == 1f })
        settle()
        assertNull(reveal.clipBounds)
        val options = popupChoices()
        assertEquals(
            listOf(host.getText(R.string.ui_animation_classic), host.getText(R.string.ui_animation_spicy), "弹出", "Six Seven"),
            options.map { it.text },
        )
        assertEquals(listOf(true, false, false, false), options.map { it.isChecked })
        options.forEach { option ->
            val bounds = Rect()
            assertTrue(option.getLocalVisibleRect(bounds))
            assertEquals(option.width, bounds.width())
            assertTrue(option.height >= host.dp(AirUiTokens.Layout.IconTouchSize))
            assertNotNull(option.compoundDrawablesRelative[0])
            assertNull(option.compoundDrawablesRelative[2])
            val textLayout = requireNotNull(option.layout)
            repeat(textLayout.lineCount) { line ->
                assertEquals(0, textLayout.getEllipsisCount(line))
            }
        }
        val menu = options.first().parent as View
        pixels(menu, "word-style-menu-zh")
        val rest = pixels(menu)
        assertArrayEquals("Two idle frames", rest, pixels(menu))
        fun point(action: Int, option: View) {
            val now = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(now, now, action, menu.width / 2f, option.y + option.height / 2f, 0)
            try {
                if (action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_EXIT) {
                    event.source = android.view.InputDevice.SOURCE_MOUSE
                    menu.dispatchGenericMotionEvent(event)
                } else {
                    menu.dispatchTouchEvent(event)
                }
            } finally {
                event.recycle()
            }
        }
        point(MotionEvent.ACTION_HOVER_MOVE, options.last())
        advanceFrames(10)
        val sample = (options.last().top + options.last().height / 2) * menu.width + options.last().right - 4
        assertFalse(rest[sample] == pixels(menu)[sample])
        assertTrue(options.first().isChecked)
        point(MotionEvent.ACTION_HOVER_EXIT, options.last())
        advanceFrames(10)
        assertArrayEquals(rest, pixels(menu))
        point(MotionEvent.ACTION_DOWN, options.first())
        point(MotionEvent.ACTION_MOVE, options.last())
        advanceFrames(10)
        assertFalse(rest[sample] == pixels(menu)[sample])
        point(MotionEvent.ACTION_CANCEL, options.last())
        settle()
        assertArrayEquals(rest, pixels(menu))

        options.single { it.text == host.getText(R.string.ui_animation_spicy) }.performClick()
        assertStyle(R.string.ui_animation_spicy)
        val collapse = awaitPopupReveal()
        pixels(collapse, "word-style-menu-closing-zh")
        settle()
        assertTrue(popupChoices().isEmpty())
        advanceFrames(5)
        assertFalse(menu.isAttachedToWindow)
        assertSummary(R.string.ui_animation_spicy)
        assertTrue(requireNotNull(hideUnstartedToggle()).isChecked)
        toggle.performClick()
        settle()
        assertNull(styleLabel())
        assertNull(hideUnstartedToggle())
        assertSummary(R.string.ui_off)

        toggle.performClick()
        settle()
        assertStyle(R.string.ui_animation_spicy)
        assertSummary(R.string.ui_animation_spicy)
        assertTrue(requireNotNull(hideUnstartedToggle()).isChecked)

        toggle.performClick()
        toggle.performClick()
        settle()
        assertStyle(R.string.ui_animation_spicy)
        pixels(page, "word-style-panel-zh")

        assertTrue(styleRow.performClick())
        val reopening = awaitPopupReveal()
        advanceFrames(2)
        val visibleHeight = requireNotNull(reopening.clipBounds).height()
        assertTrue(styleRow.performClick())
        advanceFrames(1)
        val retracting = awaitPopupReveal()
        assertTrue(requireNotNull(retracting.clipBounds).height() <= visibleHeight)
        assertTrue(styleRow.performClick())
        settle()
        assertEquals(4, popupChoices().size)
        val selected = popupChoices().single { it.isChecked }
        assertEquals(host.getText(R.string.ui_animation_spicy), selected.text)
        selected.performClick()
        settle()
        assertTrue(popupChoices().isEmpty())

        scope.panelOpeners.getValue(FloatingPanelId.SUMMARY).invoke()
        settle()
        assertTrue(
            all(requireNotNull(scope.activeBubble)).filterIsInstance<TextView>()
            .any { it.text.toString() == host.getString(R.string.ui_animation_spicy) },
        )
        scope.panelOpeners.getValue(FloatingPanelId.WORD_BY_WORD).invoke()
        settle()
        val reopenedPanel = requireNotNull(scope.activeBubble)
        val reopenedToggle = all(reopenedPanel).filterIsInstance<SwitchCompat>()
            .single { it.text.toString() == "隐藏未唱到的字" }
        assertTrue(reopenedToggle.isChecked)
        val reopenedStyleRow = all(reopenedPanel).filterIsInstance<TextView>()
            .single { it.isShown && it.text.toString() == "样式" }.parent as View
        assertTrue(reopenedStyleRow.performClick())
        settle()
        popupChoices().single { it.text.toString() == "弹出" }.performClick()
        settle()
        assertEquals("scale_pop_in", host.wordByWordAnimationMode().key)
        assertTrue(reopenedToggle.isChecked)
        assertTrue(all(tile).filterIsInstance<TextView>().any { it.text.toString() == "弹出" })

        assertTrue(reopenedStyleRow.performClick())
        settle()
        popupChoices().single { it.text.toString() == "Six Seven" }.performClick()
        settle()
        assertEquals("six_seven", host.wordByWordAnimationMode().key)
        assertTrue(reopenedToggle.isChecked)
        assertTrue(all(tile).filterIsInstance<TextView>().any { it.text.toString() == "Six Seven" })
        assertTrue(reopenedStyleRow.performClick())
        settle()
        val selectedStyle = popupChoices().single { it.isChecked }
        assertEquals("Six Seven", selectedStyle.text)
        selectedStyle.performClick()
        settle()
        assertTrue(popupChoices().isEmpty())
    }

    @Config(qualifiers = "en-rUS-w320dp-h640dp-mdpi")
    @Test fun wordAnimationControlsFitTheNarrowEnglishPanel() {
        host.setWordByWordLyricsEnabled(true)
        scope.panelOpeners.getValue(FloatingPanelId.WORD_BY_WORD).invoke()
        settle()

        val panel = requireNotNull(scope.activeBubble)
        val toggle = all(panel).filterIsInstance<SwitchCompat>()
            .single { it.text == host.getText(R.string.ui_hide_unsung_words) }
        val visible = Rect()
        assertTrue(toggle.getLocalVisibleRect(visible))
        assertEquals(toggle.width, visible.width())
        assertEquals(toggle.height, visible.height())
        val label = requireNotNull(toggle.layout)
        repeat(label.lineCount) { assertEquals(0, label.getEllipsisCount(it)) }
        pixels(page, "word-style-panel-en")

        val styleRow = all(panel).filterIsInstance<TextView>()
            .single { it.text == host.getText(R.string.ui_word_animation) }.parent as View
        assertTrue(styleRow.performClick())
        settle()
        val popIn = popupChoices().single { it.text.toString() == "Pop-in" }
        assertTrue(popIn.getLocalVisibleRect(visible))
        assertEquals(popIn.width, visible.width())
        assertEquals(popIn.height, visible.height())
        val popInLabel = requireNotNull(popIn.layout)
        repeat(popInLabel.lineCount) { assertEquals(0, popInLabel.getEllipsisCount(it)) }
        val sixSeven = popupChoices().single { it.text.toString() == "Six Seven" }
        assertTrue(sixSeven.getLocalVisibleRect(visible))
        assertEquals(sixSeven.width, visible.width())
        assertEquals(sixSeven.height, visible.height())
        assertEquals(0, requireNotNull(sixSeven.layout).getEllipsisCount(0))
        advanceFrames(6)
        assertTrue(popupChoices().all { it.alpha == 1f })
        pixels(popIn.parent as View, "word-style-menu-pop-in-en")
    }

    @Config(qualifiers = "en-rUS-w360dp-h640dp-night-mdpi")
    @Test fun interludeEffectMenuOffersTheExistingDotsEffect() {
        host.setInterludeAnimationEnabled(true)
        host.setInterludeMinimumIntervalSeconds(8)
        scope.panelOpeners.getValue(FloatingPanelId.INTERLUDE_ANIMATION).invoke()
        settle()

        val panel = requireNotNull(scope.activeBubble)
        val effectRow = all(panel).filterIsInstance<TextView>().single { it.text.toString() == "Effect" }.parent as View
        assertEquals("Enable", all(panel).filterIsInstance<SwitchCompat>().single().text)
        assertTrue(all(effectRow).filterIsInstance<TextView>().any { it.text.toString() == "Dots" })
        pixels(page, "interlude-effect-panel-en")
        assertTrue(effectRow.performClick())
        val reveal = awaitPopupReveal()
        pixels(reveal, "interlude-effect-menu-opening-en")
        settle()
        assertNull(reveal.clipBounds)
        val option = popupChoices().single()
        assertEquals("Dots", option.text)
        assertTrue(option.isChecked)
        assertNotNull(option.compoundDrawablesRelative[0])
        assertNull(option.compoundDrawablesRelative[2])
        pixels(option.parent as View, "interlude-effect-menu-en")

        option.performClick()
        settle()
        assertTrue(popupChoices().isEmpty())
        assertTrue(all(effectRow).filterIsInstance<TextView>().any { it.text.toString() == "Dots" })
        assertTrue(host.lyricsInterludeSettings().enabled)

        withoutAnimations {
            assertTrue(effectRow.performClick())
            advanceFrames(2)
            val choice = popupChoices().single()
            assertTrue(all(choice.rootView).none { it.clipBounds != null })
            assertTrue(choice.isChecked)
            val menu = choice.parent as View
            assertTrue(menu.alpha > 0f && menu.alpha < 1f)
            choice.performClick()
            advanceFrames(2)
            assertTrue(popupChoices().isEmpty())
            advanceFrames(10)
            assertFalse(menu.isAttachedToWindow)
        }
    }

    private fun awaitPopupReveal(): View {
        repeat(20) {
            val layer = WindowInspector.getGlobalWindowViews()
                .filter { it !== page.rootView }
                .flatMap(::all)
                .firstOrNull { view -> view.clipBounds?.height() in 1 until view.height }
            if (layer != null) return layer
            advanceFrames(1)
        }
        error("The menu did not draw an intermediate reveal frame")
    }

    private fun popupChoices(): List<CheckedTextView> = WindowInspector.getGlobalWindowViews()
        .filter { it !== page.rootView }
        .flatMap(::all)
        .filterIsInstance<CheckedTextView>()
        .filter { it.isShown && it.isClickable }

    @Test fun disabledAnimationsKeepPressAndSelectionImmediate() = withoutAnimations {
        val next = options().first { !it.isSelected }
        touch(next, MotionEvent.ACTION_DOWN)
        assertEquals(1f, next.scaleX)
        touch(next, MotionEvent.ACTION_UP)
        settle()
        assertTrue(next.isSelected)
        assertEquals(1f, next.scaleX)
        assertEquals(1f, next.alpha)
        assertEquals(
            host.airTonalButtonStyle(AirTonalButtonTone.SELECTED).fillColor,
            (next.background as GradientDrawable).color!!.defaultColor,
        )
        assertTrue(host.floatingPanelBackHandler!!.invoke())
        assertNull(scope.activeBubble)
    }

    @Test fun cancelledPressReturnsToRestWithoutChangingSelection() {
        val next = options().first { !it.isSelected }
        touch(next, MotionEvent.ACTION_DOWN)
        advanceFrames(5)
        touch(next, MotionEvent.ACTION_CANCEL)
        settle()
        assertFalse(next.isSelected)
        assertEquals(1f, next.scaleX)
        assertEquals(1f, next.alpha)
        assertEquals(1, options().count { it.isSelected })
    }
}
