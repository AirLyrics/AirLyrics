package com.andsi.airlyrics.ui.pages.floating

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.layout.WindowLayoutSpec
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.state.findInteractionScroll
import com.andsi.airlyrics.ui.theme.colorTextMuted
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class FloatingPreviewCardTest {
    private var activityController: ActivityController<MainActivity>? = null

    @After
    fun tearDown() {
        activityController?.close()
        activityController = null
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("app_theme", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun enablingInterludeCyclesWithTheLyricsPreview() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            RuntimeEnvironment.setQualifiers("en-rUS-w390dp-h720dp-mdpi")
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
                .also { activityController = it }.get()
            val host = activity.graph.uiHost
            host.windowLayout = WindowLayoutSpec(390f, 720f, 1f)
            host.setFloatingPreviewExpanded(true)
            host.setInterludeAnimationEnabled(false)
            host.setInterludeMinimumIntervalSeconds(15)
            host.setLyricsContentDisplayMode(LyricsContentDisplayMode.ORIGINAL_ONLY)
            host.setLyricsLineDisplayMode(LyricsLineDisplayMode.CURRENT_ONLY)
            host.setLyricsSwitchAnimationMode(LyricsSwitchAnimationMode.SPICY)
            host.setWordByWordLyricsEnabled(false)
            val scope = FloatingPageScope(host)
            val page = scope.createView()
            activity.setContentView(page)

            fun layoutPage() {
                page.measure(
                    View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                )
                page.layout(0, 0, 390, 720)
                page.viewTreeObserver.dispatchOnGlobalLayout()
            }

            val looper = shadowOf(Looper.getMainLooper())
            layoutPage()
            looper.idleFor(Duration.ofMillis(16))
            layoutPage()
            val preview = requireNotNull(scope.previewHandle)
            val body = preview.bodyView
            val visibleRect = android.graphics.Rect()
            body.getLocalVisibleRect(visibleRect)
            assertTrue(
                "Preview should be visible. Expanded ${preview.isExpanded()}, fraction ${preview.expansionFraction()}, " +
                    "attached ${body.isAttachedToWindow}, shown ${body.isShown}, window ${body.windowVisibility}, " +
                    "size ${body.width}x${body.height}, visible ${visibleRect.toShortString()}",
                preview.isPreviewVisible(),
            )
            val lyrics = host.getString(R.string.ui_this_is_a_lyric_preview)
            assertEquals(lyrics, visiblePreviewText(preview))

            scope.restoringPanel = true
            scope.panelOpeners.getValue(FloatingPanelId.INTERLUDE_ANIMATION).invoke()
            val switches = arrayListOf<View>()
            requireNotNull(scope.activeBubble).findViewsWithText(
                switches, host.getText(R.string.ui_enable), View.FIND_VIEWS_WITH_TEXT,
            )
            val toggle = switches.filterIsInstance<SwitchCompat>().single()
            toggle.performClick()
            layoutPage()
            assertEquals("•••", visiblePreviewText(preview))

            looper.idleFor(Duration.ofMillis(1_000))
            scope.refreshFloatingPreview()
            layoutPage()
            looper.idleFor(Duration.ofMillis(1_999))
            assertEquals("•••", visiblePreviewText(preview))
            looper.idleFor(Duration.ofMillis(1))
            assertEquals(lyrics, visiblePreviewText(preview))

            layoutPage()
            looper.idleFor(Duration.ofMillis(4_799))
            assertEquals(lyrics, visiblePreviewText(preview))
            looper.idleFor(Duration.ofMillis(1))
            assertEquals("•••", visiblePreviewText(preview))
            looper.idleFor(Duration.ofSeconds(3))
            assertEquals(lyrics, visiblePreviewText(preview))

            toggle.performClick()
            toggle.performClick()
            assertEquals("•••", visiblePreviewText(preview))
            looper.idleFor(Duration.ofMillis(1_000))
            toggle.performClick()
            assertEquals(lyrics, visiblePreviewText(preview))
            looper.idleFor(Duration.ofSeconds(3))
            assertEquals(lyrics, visiblePreviewText(preview))
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun expandingInterludePreviewStartsWithDotsAndKeepsItsHeightThroughTheHandoff() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            RuntimeEnvironment.setQualifiers("en-rUS-w390dp-h720dp-mdpi")
            val activity = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
                .also { activityController = it }.get()
            val host = activity.graph.uiHost
            host.windowLayout = WindowLayoutSpec(390f, 720f, 1f)
            host.setFloatingPreviewExpanded(false)
            host.setInterludeAnimationEnabled(true)
            host.setLyricsLineDisplayMode(LyricsLineDisplayMode.CURRENT_ONLY)
            host.setLyricsContentDisplayMode(LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION)
            host.setLyricsSwitchAnimationMode(LyricsSwitchAnimationMode.NONE)
            host.setWordByWordLyricsEnabled(false)
            val scope = FloatingPageScope(host)
            val page = scope.createView()
            activity.setContentView(page)
            val preview = requireNotNull(scope.previewHandle)

            fun layoutPage() {
                page.measure(
                    View.MeasureSpec.makeMeasureSpec(390, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                )
                page.layout(0, 0, 390, 720)
                page.viewTreeObserver.dispatchOnGlobalLayout()
            }

            val looper = shadowOf(Looper.getMainLooper())
            fun advanceFrames(count: Int) {
                repeat(count) { looper.idleFor(Duration.ofMillis(16)) }
                layoutPage()
            }

            layoutPage()
            advanceFrames(20)
            val toggle = (preview.cardView as LinearLayout).getChildAt(1) as ImageButton
            toggle.isFocusable = false
            toggle.performClick()
            layoutPage()
            advanceFrames(4)
            val fraction = preview.expansionFraction()
            assertTrue(
                "The preview should be partway open at fraction $fraction",
                fraction in (0.01f..0.99f),
            )
            assertEquals(
                "The first visible content should already be the countdown",
                "•••",
                visiblePreviewText(preview),
            )

            advanceFrames(20)
            assertTrue(preview.isPreviewVisible())
            assertEquals("•••", visiblePreviewText(preview))
            val countdownHeight = preview.bodyView.height

            looper.idleFor(Duration.ofSeconds(3))
            layoutPage()
            val lyrics = visiblePreviewText(preview)
            assertTrue(lyrics.contains(host.getString(R.string.ui_this_is_a_lyric_preview)))
            assertTrue(lyrics.contains(host.getString(R.string.ui_this_is_a_lyric_preview_translation)))
            assertEquals("Lyrics and dots should occupy the same preview area", countdownHeight, preview.bodyView.height)
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun visiblePreviewText(preview: FloatingPreviewCardHandle): String =
        preview.lyricTextView.createAccessibilityNodeInfo().text.toString()

    @Test
    fun shortWindowCollapseRetainsStyledTextAndDoesNotChangeSavedExpansion() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
            .also { activityController = it }.get()
        val host = activity.graph.uiHost
        host.windowLayout = WindowLayoutSpec(640f, 300f, 1f)
        var writes = 0
        val full = android.text.SpannableString("Original\nTranslation").apply {
            setSpan(android.text.style.ForegroundColorSpan(Color.RED), 0, 8, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val handle = host.createFloatingPreviewCard(
            isExpanded = { true }, setExpanded = { writes++ }, style = { host.floatingStyle() },
            isWordByWordLyricsEnabled = { false }, plainPreviewText = { full }, wordByWordPreviewText = { full },
        )
        fun measure() {
            handle.cardView.measure(
                View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
        }
        measure()
        assertFalse(handle.isExpanded())
        assertEquals(View.GONE, handle.bodyView.visibility)
        val toggle = (handle.cardView as LinearLayout).getChildAt(1)
        toggle.performClick()
        measure()
        assertEquals(View.VISIBLE, handle.bodyView.visibility)
        assertEquals(full.toString(), handle.lyricTextView.text.toString())
        assertEquals(1, (handle.lyricTextView.text as android.text.Spanned).getSpans(0, 8, android.text.style.ForegroundColorSpan::class.java).size)
        toggle.performClick()
        handle.updateText("Updated\nNew translation")
        measure()
        assertEquals(View.GONE, handle.bodyView.visibility)
        host.windowLayout = host.windowLayout.copy(heightDp = 700f)
        measure()
        assertEquals(View.VISIBLE, handle.bodyView.visibility)
        assertEquals("Updated\nNew translation", handle.lyricTextView.text.toString())
        assertEquals(0, writes)
    }

    @Test
    fun toggleUsesAppChromeColorWhenPreviewTextIsWhiteInLightTheme() {
        val app = RuntimeEnvironment.getApplication()
        ThemeSettingsStore.setDark(app, enabled = false)
        val activity = Robolectric.buildActivity(MainActivity::class.java)
            .setup()
            .also { activityController = it }
            .get()
        val host = activity.graph.uiHost
        val previewStyle = host.floatingStyle().copy(textColor = Color.WHITE)

        val handle = host.createFloatingPreviewCard(
            isExpanded = { true },
            setExpanded = {},
            style = { previewStyle },
            isWordByWordLyricsEnabled = { false },
            plainPreviewText = { "Preview" },
            wordByWordPreviewText = { "Preview" },
        )
        val toggle = (handle.cardView as LinearLayout).getChildAt(1) as ImageButton

        assertEquals(Color.WHITE, handle.lyricTextView.currentTextColor)
        assertEquals(host.colorTextMuted, toggle.imageTintList?.defaultColor)
        assertNotEquals(previewStyle.textColor, toggle.imageTintList?.defaultColor)
    }

    @Test
    fun expandedPreviewKeepsTranslationVisibleAfterMultilineOriginal() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
            .also { activityController = it }.get()
        val host = activity.graph.uiHost
        host.windowLayout = WindowLayoutSpec(640f, 700f, 1f)
        val full = "これは歌詞プレビューの一行\nです\nThis is a lyric preview"
        val handle = host.createFloatingPreviewCard(
            isExpanded = { true },
            setExpanded = {},
            style = { host.floatingStyle() },
            isWordByWordLyricsEnabled = { false },
            plainPreviewText = { full },
            wordByWordPreviewText = { full },
        )
        val width = View.MeasureSpec.makeMeasureSpec(180, View.MeasureSpec.EXACTLY)
        val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        handle.cardView.measure(width, height)
        handle.cardView.layout(0, 0, 180, handle.cardView.measuredHeight)

        val textLayout = checkNotNull(handle.lyricTextView.layout)
        val translationLine = textLayout.getLineForOffset(full.indexOf("This is"))
        assertTrue(
            "translationLine=$translationLine lineCount=${textLayout.lineCount} " +
                "viewWidth=${handle.lyricTextView.width} layoutWidth=${textLayout.width} " +
                "text=${handle.lyricTextView.text}",
            translationLine >= 2,
        )
        assertEquals(0, textLayout.getEllipsisCount(translationLine))
    }

    @Test
    fun angledPreviewFitsInTheSpaceUsedAtZeroDegrees() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup()
            .also { activityController = it }.get()
        val host = activity.graph.uiHost
        host.windowLayout = WindowLayoutSpec(360f, 640f, 1f)
        val lyrics = "Original preview line\nTranslation preview"
        val handle = host.createFloatingPreviewCard(
            isExpanded = { true },
            setExpanded = {},
            style = { host.floatingStyle() },
            isWordByWordLyricsEnabled = { false },
            plainPreviewText = { lyrics },
            wordByWordPreviewText = { lyrics },
        )
        fun layout() {
            handle.cardView.measure(
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.AT_MOST),
            )
            handle.cardView.layout(0, 0, 360, handle.cardView.measuredHeight)
        }

        layout()
        val height = handle.bodyView.height
        assertTrue(height > 0)
        handle.setRotationDegrees(45)
        layout()
        assertEquals("The rotated preview must fit above the settings controls", height, handle.bodyView.height)
        assertTrue(handle.lyricTextView.scaleX < 1f)
        assertEquals(lyrics, handle.lyricTextView.text.toString())
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun foldRetargetsFromTheVisibleFrameAndPreservesTheSettingsViewport() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            for ((locale, size) in listOf("en-rUS" to (390 to 720), "zh-rCN" to (320 to 420))) {
                val (width, height) = size
                RuntimeEnvironment.setQualifiers("$locale-w${width}dp-h${height}dp-mdpi")
                ThemeSettingsStore.setDark(RuntimeEnvironment.getApplication(), locale == "en-rUS")
                Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
                    val activity = controller.get()
                    val host = activity.graph.uiHost
                    host.windowLayout = WindowLayoutSpec(width.toFloat(), height.toFloat(), 1f)
                    host.setFloatingPreviewExpanded(false)
                    host.setLyricsSwitchAnimationMode(LyricsSwitchAnimationMode.NONE)
                    host.setWordByWordLyricsEnabled(false)
                    val scope = FloatingPageScope(host)
                    val page = scope.createView()
                    activity.setContentView(page)

                    fun layoutPage() {
                        page.measure(
                            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                        )
                        page.layout(0, 0, width, height)
                        page.viewTreeObserver.dispatchOnGlobalLayout()
                    }

                    fun advanceFrames(count: Int) {
                        repeat(count) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
                        layoutPage()
                    }

                    layoutPage()
                    advanceFrames(20)
                    val preview = requireNotNull(scope.previewHandle)
                    val toggle = (preview.cardView as LinearLayout).getChildAt(1) as ImageButton
                    // performClick does not enter touch mode the way tapping the screen does.
                    toggle.isFocusable = false
                    val settings = page.findInteractionScroll() as ScrollView
                    val content = settings.getChildAt(0)
                    fun contentTop() = content.y - settings.scrollY
                    settings.scrollTo(0, host.dp(400))
                    val scrollY = settings.scrollY
                    val collapsedTop = contentTop()

                    toggle.performClick()
                    layoutPage()
                    assertEquals(locale, collapsedTop, contentTop(), 0.01f)
                    advanceFrames(4)
                    val openingFraction = preview.expansionFraction()
                    assertTrue("Opening fraction $openingFraction", openingFraction in 0.01f..0.99f)
                    assertTrue(contentTop() > collapsedTop)
                    assertTrue(preview.bodyView.alpha < openingFraction)
                    val openingAlpha = preview.bodyView.alpha
                    assertEquals(scrollY, settings.scrollY)

                    val openingTop = contentTop()
                    val openingAngle = toggle.rotation
                    toggle.performClick()
                    assertEquals(openingFraction, preview.expansionFraction(), 0.001f)
                    assertEquals(openingTop, contentTop(), 0.01f)
                    assertEquals(openingAngle, toggle.rotation, 0.01f)
                    assertEquals(openingAlpha, preview.bodyView.alpha, 0.001f)
                    advanceFrames(2)
                    val closingFraction = preview.expansionFraction()
                    assertTrue(closingFraction < openingFraction)

                    toggle.performClick()
                    assertEquals(closingFraction, preview.expansionFraction(), 0.001f)
                    advanceFrames(20)
                    assertEquals(1f, preview.expansionFraction())
                    assertEquals(0f, content.translationY, 0.01f)
                    assertEquals(scrollY, settings.scrollY)

                    settings.scrollTo(0, content.height)
                    fun contentBottom() = contentTop() + content.height
                    assertEquals(settings.height.toFloat(), contentBottom(), 0.01f)
                    toggle.performClick()
                    advanceFrames(4)
                    assertTrue(preview.expansionFraction() in 0.01f..0.99f)
                    assertEquals(settings.height.toFloat(), contentBottom(), 0.01f)
                    advanceFrames(20)
                    assertEquals(View.GONE, preview.bodyView.visibility)
                    assertEquals(0, settings.paddingTop)
                    assertEquals(settings.height.toFloat(), contentBottom(), 0.01f)

                    withoutAnimations {
                        toggle.performClick()
                        layoutPage()
                        assertEquals(1f, preview.expansionFraction())
                        assertEquals(-90f, toggle.rotation, 0.01f)
                        assertEquals(0f, content.translationY, 0.01f)
                    }
                }
            }
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun withoutAnimations(block: () -> Unit) {
        val scale = ValueAnimator.getDurationScale()
        fun setDurationScale(value: Float) {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, value),
            )
        }
        try {
            setDurationScale(0f)
            block()
        } finally {
            setDurationScale(scale)
        }
    }
}
