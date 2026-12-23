package com.andsi.airlyrics.app

import com.andsi.airlyrics.testutil.descendants
import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.BackEventCompat
import com.andsi.airlyrics.ui.components.AdaptiveGridLayout
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import java.io.File
import com.andsi.airlyrics.R
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.layout.AdaptiveWindowLayout
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.components.showAirDialog
import com.andsi.airlyrics.ui.model.ConfirmationAction
import com.andsi.airlyrics.ui.state.confirmOperation
import com.andsi.airlyrics.ui.pages.settings.showLanguageDialog
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class MainActivityWindowLayoutTest {
    @Config(sdk = [34], qualifiers = "en-rUS-w412dp-h820dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun bottomDropTracksTouchAndCommitsOnlyOnRelease() = withFrameClock {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            advanceFrames(4)
            val host = controller.get().graph.uiHost
            val row = requireNotNull(host.tabRow)
            val bar = row.parent as View
            val highlight = requireNotNull(host.tabHighlight)
            fun center(page: Page): Float {
                val slot = host.tabViews.getValue(page).parent as View
                return row.left + slot.left + (slot.width / 2f)
            }
            val media = center(Page.MEDIA)
            val floating = center(Page.FLOATING)
            val settings = center(Page.SETTINGS)
            val y = row.top + (row.height / 2f)
            var down = 0L
            fun touch(action: Int, x: Float) {
                val now = android.os.SystemClock.uptimeMillis()
                if (action == MotionEvent.ACTION_DOWN) down = now
                val event = MotionEvent.obtain(down, now, action, x, y, 0)
                try {
                    bar.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
            fun dropCenter(): Float {
                val line = (y.toInt() - highlight.top) * highlight.width
                val image = pixels(highlight)
                val xs = (0 until highlight.width).filter { image[line + it] != 0 }
                return highlight.left + ((xs.first() + xs.last() + 1) / 2f)
            }
            val original = pixels(highlight)
            touch(MotionEvent.ACTION_DOWN, floating)
            touch(MotionEvent.ACTION_MOVE, settings)
            touch(MotionEvent.ACTION_UP, settings)
            advanceFrames(30)
            assertEquals(Page.MEDIA, host.currentPage)
            assertArrayEquals(original, pixels(highlight))

            touch(MotionEvent.ACTION_DOWN, media)
            touch(MotionEvent.ACTION_MOVE, media + 37f)
            assertEquals(media + 37f, dropCenter(), 1f)
            touch(MotionEvent.ACTION_MOVE, settings)
            advanceFrames(3)
            assertEquals(Page.MEDIA, host.currentPage)
            touch(MotionEvent.ACTION_CANCEL, settings)
            advanceFrames(30)
            assertEquals(Page.MEDIA, host.currentPage)
            assertArrayEquals(original, pixels(highlight))

            touch(MotionEvent.ACTION_DOWN, media)
            touch(MotionEvent.ACTION_MOVE, settings)
            touch(MotionEvent.ACTION_MOVE, floating + 15f)
            assertEquals(floating + 15f, dropCenter(), 1f)
            assertEquals(Page.MEDIA, host.currentPage)
            touch(MotionEvent.ACTION_UP, floating + 15f)
            advanceFrames(30)
            assertEquals(Page.FLOATING, host.currentPage)
            assertEquals(floating, dropCenter(), 1f)
            val quick = host.quickFloatingDesiredVisible
            touch(MotionEvent.ACTION_DOWN, floating)
            touch(MotionEvent.ACTION_MOVE, media)
            touch(MotionEvent.ACTION_MOVE, floating)
            touch(MotionEvent.ACTION_UP, floating)
            advanceFrames(30)
            assertEquals(quick, host.quickFloatingDesiredVisible)
            assertEquals(Page.FLOATING, host.currentPage)
            touch(MotionEvent.ACTION_DOWN, settings)
            touch(MotionEvent.ACTION_UP, settings)
            advanceFrames(10)
            assertEquals(Page.SETTINGS, host.currentPage)
            val moving = dropCenter()
            touch(MotionEvent.ACTION_DOWN, moving)
            touch(MotionEvent.ACTION_MOVE, moving - 35f)
            advanceFrames(30)
            assertEquals(moving - 35f, dropCenter(), 1f)
            assertEquals(Page.SETTINGS, host.currentPage)
            touch(MotionEvent.ACTION_MOVE, media)
            touch(MotionEvent.ACTION_UP, media)
            advanceFrames(30)
            assertEquals(Page.MEDIA, host.currentPage)
            assertArrayEquals(original, pixels(highlight))

            val scale = ValueAnimator.getDurationScale()
            try {
                setAnimationScale(0f)
                touch(MotionEvent.ACTION_DOWN, media)
                touch(MotionEvent.ACTION_MOVE, settings)
                assertArrayEquals(original, pixels(highlight))
                assertEquals(Page.MEDIA, host.currentPage)
                touch(MotionEvent.ACTION_UP, settings)
                advanceFrames(14)
                assertEquals(Page.SETTINGS, host.currentPage)
                assertTrue(dropCenter() > floating)
            } finally {
                setAnimationScale(scale)
            }
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w412dp-h820dp-mdpi")
    @Test fun reducedMotionTabSwitchUsesOnlyOpacity() = withFrameClock {
        val originalScale = ValueAnimator.getDurationScale()
        try {
            setAnimationScale(0f)
            Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
                advanceFrames(3)
                val host = controller.get().graph.uiHost
                val content = requireNotNull(host.contentContainer)
                assertTrue(content.width > 0)
                val outgoing = content.getChildAt(0)

                assertTrue((host.tabViews.getValue(Page.SETTINGS).parent as View).performClick())
                advanceFrames(3)

                val incoming = content.getChildAt(content.childCount - 1)
                assertEquals(Page.SETTINGS, host.currentPage)
                assertNotSame(outgoing, incoming)
                assertEquals(0f, incoming.translationX, 0f)
                assertEquals(0f, incoming.translationY, 0f)
                assertEquals(1f, incoming.scaleX, 0f)
                assertEquals(1f, incoming.scaleY, 0f)
                assertTrue(
                    "The new page should be fading into place, alpha=${incoming.alpha}",
                    incoming.alpha in 0.01f..0.99f,
                )

                advanceFrames(10)
                assertEquals(1, content.childCount)
                assertSame(incoming, content.getChildAt(0))
                assertEquals(1f, incoming.alpha, 0f)
            }
        } finally {
            setAnimationScale(originalScale)
        }
    }

    @Config(sdk = [34], qualifiers = "zh-rTW-w1240dp-h775dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun railClickReversesFromCurrentFrameWithFixedTargets() = withFrameClock {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            advanceFrames(3)
            val activity = controller.get()
            val host = activity.graph.uiHost
            assertTrue(host.isDarkTheme())
            val content = requireNotNull(host.contentContainer)
            var outgoingDetached = 0
            content.getChildAt(0).addOnAttachStateChangeListener(
                object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = Unit

                    override fun onViewDetachedFromWindow(v: View) {
                        outgoingDetached++
                    }
                },
            )
            val highlight = requireNotNull(host.tabHighlight)
            val slots = host.tabViews.mapValues { (_, label) -> label.parent as View }
            val hitBounds = slots.mapValues { (_, slot) -> Rect().also(slot::getHitRect) }
            assertEquals(LinearLayout.VERTICAL, host.tabRow?.orientation)
            val original = pixels(highlight)

            assertTrue(slots.getValue(Page.SETTINGS).performClick())
            advanceFrames(10)
            val approaching = pixels(highlight)
            assertFalse(original.contentEquals(approaching))
            assertEquals(0, outgoingDetached)
            assertEquals(1, content.childCount)
            assertEquals(hitBounds, slots.mapValues { (_, slot) -> Rect().also(slot::getHitRect) })

            assertTrue(slots.getValue(Page.MEDIA).performClick())
            ShadowLooper.idleMainLooper()
            activity.window.decorView.viewTreeObserver.dispatchOnPreDraw()
            assertEquals(Page.MEDIA, host.currentPage)
            assertArrayEquals(approaching, pixels(highlight))

            advanceFrames(30)
            assertArrayEquals(original, pixels(highlight))
            assertEquals(1, outgoingDetached)
            assertEquals(1, content.childCount)
            assertEquals(1f, content.getChildAt(0).alpha, 0f)
            assertEquals(0f, content.getChildAt(0).translationY, 0f)
            val root = descendants(activity.window.decorView).filterIsInstance<AdaptiveWindowLayout>().single()
            capture(root, "zh-TW-night", "${root.width}x${root.height}", "media")
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w412dp-h820dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun settingsCardOpensAndPredictiveBackCanCancelOrCommit() = withFrameClock {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            advanceFrames(3)
            val activity = controller.get()
            val host = activity.graph.uiHost
            val content = requireNotNull(host.contentContainer)
            val back = activity.onBackPressedDispatcher
            assertTrue((host.tabViews.getValue(Page.SETTINGS).parent as View).performClick())
            advanceFrames(36)
            fun category(): View {
                val label = descendants(content).filterIsInstance<TextView>()
                    .single { it.text == activity.getString(R.string.ui_system) }
                return generateSequence(label as View) { it.parent as? View }.first(View::isClickable)
            }
            val home = content.getChildAt(0)
            capture(content, "en", "phone", "settings-start")
            assertTrue(category().performClick())
            advanceFrames(4)
            assertEquals(SettingsSubPage.SYSTEM, host.settingsSubPage)
            assertEquals("Both pages should participate without a touch shield", 2, content.childCount)
            val detail = content.getChildAt(1)
            assertEquals(0f, detail.translationX)
            assertEquals(1f, detail.scaleX)
            assertTrue(home.isAttachedToWindow)
            advanceFrames(35)
            assertSame(detail, content.getChildAt(0))
            assertEquals(1, content.childCount)
            val opened = pixels(content)
            capture(content, "en", "phone", "settings-end")
            fun drag() {
                back.dispatchOnBackStarted(BackEventCompat(0f, 300f, 0f, BackEventCompat.EDGE_LEFT))
                advanceFrames(2)
                assertArrayEquals("Starting back must preserve the page", opened, pixels(content))
                back.dispatchOnBackProgressed(BackEventCompat(80f, 300f, 0.25f, BackEventCompat.EDGE_LEFT))
                advanceFrames(1)
                capture(content, "en", "phone", "settings-back-label")
                back.dispatchOnBackProgressed(BackEventCompat(160f, 300f, 0.6f, BackEventCompat.EDGE_LEFT))
                advanceFrames(1)
                assertFalse("Back progress must change the visible card", opened.contentEquals(pixels(content)))
                capture(content, "en", "phone", "settings-back-60")
                back.dispatchOnBackProgressed(BackEventCompat(300f, 300f, 0.9f, BackEventCompat.EDGE_LEFT))
                advanceFrames(1)
                capture(content, "en", "phone", "settings-back-90")
                assertEquals(SettingsSubPage.SYSTEM, host.settingsSubPage)
            }
            drag()
            back.dispatchOnBackProgressed(BackEventCompat(150f, 300f, 0.5f, BackEventCompat.EDGE_LEFT))
            advanceFrames(1)
            val halfway = pixels(content)
            back.dispatchOnBackCancelled()
            assertArrayEquals("Cancellation should start from the dragged frame", halfway, pixels(content))
            advanceFrames(36)
            assertEquals(1, content.childCount)
            assertSame(detail, content.getChildAt(0))
            assertArrayEquals(opened, pixels(content))
            drag()
            val released = pixels(content)
            back.onBackPressed()
            assertArrayEquals("Commit should preserve the released frame", released, pixels(content))
            advanceFrames(36)
            assertEquals(SettingsSubPage.HOME, host.settingsSubPage)
            assertEquals(1, content.childCount)
            assertTrue(category().isShown)
            assertTrue(category().performClick())
            advanceFrames(3)
            back.onBackPressed()
            advanceFrames(36)
            assertEquals(SettingsSubPage.HOME, host.settingsSubPage)
            assertEquals(1, content.childCount)
            assertTrue(category().isShown)
        }
    }

    @Config(sdk = [34], qualifiers = "zh-rTW-w1240dp-h775dp-night-mdpi")
    @Test fun settingsCardReducedMotionFadesInPlace() = withFrameClock {
        val original = ValueAnimator.getDurationScale()
        try {
            setAnimationScale(0f)
            Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
                advanceFrames(3)
                val host = controller.get().graph.uiHost
                val content = requireNotNull(host.contentContainer)
                assertTrue((host.tabViews.getValue(Page.SETTINGS).parent as View).performClick())
                advanceFrames(16)
                val label = descendants(content).filterIsInstance<TextView>()
                    .single { it.text == host.getString(R.string.ui_lyrics) }
                assertTrue(generateSequence(label as View) { it.parent as? View }.first(View::isClickable).performClick())
                advanceFrames(4)
                val lyrics = content.getChildAt(content.childCount - 1)
                assertTrue("Reduced motion should only fade", lyrics.alpha > 0f && lyrics.alpha < 1f)
                assertEquals(0f, lyrics.translationX)
                assertEquals(0f, lyrics.translationY)
                assertEquals(1f, lyrics.scaleX)
                advanceFrames(14)
                assertEquals(1, content.childCount)
                assertEquals(1f, lyrics.alpha)
            }
        } finally {
            setAnimationScale(original)
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h480dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun settingsCardReturnsToScrolledAboutEntry() = withFrameClock {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            advanceFrames(3)
            val host = controller.get().graph.uiHost
            val content = requireNotNull(host.contentContainer)
            assertTrue((host.tabViews.getValue(Page.SETTINGS).parent as View).performClick())
            advanceFrames(36)
            fun title(id: Int) = descendants(content).filterIsInstance<TextView>()
                .single { it.text == host.getString(id) }
            fun clickLabel(id: Int) {
                val button = generateSequence(title(id) as View) { it.parent as? View }.first(View::isClickable)
                assertTrue(button.performClick())
            }
            val scroll = descendants(content).filterIsInstance<ScrollView>().single()
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            advanceFrames(2)
            assertTrue(scroll.scrollY > 0)
            val before = location(title(R.string.ui_about))
            clickLabel(R.string.ui_about)
            advanceFrames(4)
            assertEquals(2, content.childCount)
            advanceFrames(35)
            assertEquals(SettingsSubPage.ABOUT, host.settingsSubPage)
            clickLabel(R.string.ui_settings)
            advanceFrames(4)
            assertEquals(2, content.childCount)
            advanceFrames(35)
            assertEquals(1, content.childCount)
            assertEquals(SettingsSubPage.HOME, host.settingsSubPage)
            assertArrayEquals(before, location(title(R.string.ui_about)))
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w840dp-h720dp-mdpi")
    @Test fun settingsCardKeyboardFocusFollowsTheHeadingAndReturnsToTheEntry() = withFrameClock {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            advanceFrames(3)
            val host = controller.get().graph.uiHost
            val content = requireNotNull(host.contentContainer)
            assertTrue((host.tabViews.getValue(Page.SETTINGS).parent as View).performClick())
            advanceFrames(36)
            fun control(id: Int): View {
                val label = descendants(content).filterIsInstance<TextView>().single { it.text == host.getString(id) }
                return generateSequence(label as View) { it.parent as? View }.first(View::isClickable)
            }
            fun enter() {
                content.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                content.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                advanceFrames(22)
                assertEquals(1, content.childCount)
            }
            val card = control(R.string.ui_system)
            assertTrue(card.requestFocusFromTouch())
            enter()
            assertEquals(SettingsSubPage.SYSTEM, host.settingsSubPage)
            assertTrue("Focus should move to Back", control(R.string.ui_settings).hasFocus())
            enter()
            assertEquals(SettingsSubPage.HOME, host.settingsSubPage)
            assertTrue("Focus should return to System", control(R.string.ui_system).hasFocus())
        }
    }

    private fun withFrameClock(test: () -> Unit) {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            test()
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun advanceFrames(count: Int) {
        repeat(count) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    }

    private fun pixels(view: View): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return IntArray(view.width * view.height).also {
            bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height)
            bitmap.recycle()
        }
    }

    private fun setAnimationScale(scale: Float) {
        ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java,
            "setDurationScale",
            ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale),
        )
    }

    @Config(qualifiers = "en-rUS-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun mainPagesReflowAcrossPhoneTabletAndSplitWindows() = verifyMainPages("en")

    @Config(qualifiers = "zh-rTW-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun mainPagesReflowWithTraditionalChineseLabels() = verifyMainPages("zh-TW")

    private fun verifyMainPages(locale: String) {
        val windows = listOf(
            Window(1240, 775, rail = 104, tiles = 4),
            Window(800, 1024, rail = 0, tiles = 3),
            Window(412, 820, rail = 0, tiles = 2),
            Window(844, 390, rail = 84, tiles = 3),
            Window(550, 720, rail = 0, tiles = 2),
            Window(1500, 900, rail = 104, tiles = 4),
        )
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            val graph = activity.graph
            val host = graph.uiHost
            val root = descendants(activity.window.decorView).filterIsInstance<AdaptiveWindowLayout>().single()
            val content = requireNotNull(host.contentContainer)
            host.setFloatingPreviewExpanded(true)
            for ((width, height, rail, tiles) in windows) {
                val size = "${width}x$height"
                val horizontalInset = if (height == 390) host.dp(18) else 0
                fun layout() {
                    root.setPadding(horizontalInset, host.dp(24), horizontalInset, host.dp(16))
                    layout(root, host.dp(width), host.dp(height))
                }
                fun open(page: Page): View {
                    assertTrue((host.tabViews.getValue(page).parent as View).performClick())
                    ShadowLooper.idleMainLooper()
                    graph.mainViewRenderer.finishPageTransition()
                    layout()
                    return content.getChildAt(0)
                }

                val media = open(Page.MEDIA)
                val nav = root.getChildAt(1)
                if (rail > 0) {
                    assertEquals(size, LinearLayout.VERTICAL, host.tabRow!!.orientation)
                    assertEquals(size, host.dp(rail), nav.width)
                    assertEquals(size, nav.height, (nav as ScrollView).getChildAt(0).height)
                    assertEquals(size, root.paddingTop, nav.top)
                    assertEquals(size, root.height - root.paddingBottom, nav.bottom)
                    assertEquals(size, nav.right, content.left)
                    val slot = host.tabViews.getValue(Page.MEDIA).parent as View
                    val highlight = requireNotNull(host.tabHighlight)
                    val indicator = Bitmap.createBitmap(highlight.width, highlight.height, Bitmap.Config.ARGB_8888)
                    highlight.draw(Canvas(indicator))
                    val center = location(slot)
                    val origin = location(highlight)
                    val pixel = indicator.getPixel(center[0] - origin[0] + slot.width / 2, center[1] - origin[1] + slot.height / 2)
                    indicator.recycle()
                    assertTrue("$size selected tab is outside its highlight", pixel ushr 24 > 0)
                } else {
                    assertEquals(size, LinearLayout.HORIZONTAL, host.tabRow!!.orientation)
                    assertEquals(size, content.bottom, nav.top)
                    assertEquals(size, root.height - root.paddingBottom, nav.bottom)
                }
                val current = anchor(media, "media.current")
                val leading = location(current)
                val titleTop = location(anchor(media, "media.heading"))[1]
                val pageWidth = current.width
                assertEquals(size, minOf(content.width, host.dp(1160)) - host.dp(if (rail == 104) 48 else 40), pageWidth)
                assertEquals(size, pageWidth, anchor(media, "media.heading").width)
                capture(root, locale, size, "media")

                val floating = open(Page.FLOATING)
                val preview = anchor(floating, "floating.preview")
                val grid = anchor(floating, "panel:TEXT_SIZE").parent as AdaptiveGridLayout
                assertEquals(size, leading[0], location(preview)[0])
                assertEquals(size, pageWidth, preview.width)
                assertEquals(size, tiles, grid.columns)
                assertTrue(size, location(grid)[1] > location(preview)[1])
                capture(root, locale, size, "floating")

                val settings = open(Page.SETTINGS)
                val title = descendants(settings).filterIsInstance<TextView>()
                    .single { it.text.toString() == activity.getString(R.string.ui_settings) }
                assertEquals(size, leading[0], location(title)[0])
                assertEquals(size, titleTop.toFloat(), location(title)[1].toFloat(), host.dp(8).toFloat())
                capture(root, locale, size, "settings")
                val lyricsCategory = descendants(settings).filterIsInstance<TextView>()
                    .single { it.text.toString() == activity.getString(R.string.ui_lyrics) }
                val systemCategory = descendants(settings).filterIsInstance<TextView>()
                    .single { it.text.toString() == activity.getString(R.string.ui_system) }
                val category = generateSequence(lyricsCategory as View) { it.parent as? View }.first(View::isClickable)
                if (rail == 104) {
                    assertTrue(size, location(systemCategory)[0] > location(lyricsCategory)[0])
                } else {
                    assertEquals(size, location(lyricsCategory)[0], location(systemCategory)[0])
                    assertTrue(size, location(systemCategory)[1] > location(lyricsCategory)[1])
                }
                assertTrue(category.performClick())
                ShadowLooper.idleMainLooper()
                graph.mainViewRenderer.finishPageTransition()
                layout()
                assertEquals(SettingsSubPage.LYRICS, graph.state.settingsSubPage)
                val lyrics = content.getChildAt(0)
                val heading = anchor(lyrics, "lyrics.settings.heading")
                val currentLyrics = location(anchor(lyrics, "lyrics.settings.current"))
                val recent = location(anchor(lyrics, "lyrics.settings.recent"))
                val strategy = location(anchor(lyrics, "lyrics.settings.search"))
                val directory = location(anchor(lyrics, "lyrics.settings.directory"))
                assertEquals(size, pageWidth, heading.width)
                assertEquals(size, leading[0], currentLyrics[0])
                assertEquals(size, currentLyrics[0], recent[0])
                assertEquals(size, 1, descendants(lyrics).filterIsInstance<ScrollView>().size)
                if (rail == 104) {
                    assertTrue(size, strategy[0] > currentLyrics[0])
                    assertEquals(size, currentLyrics[1], strategy[1])
                    assertTrue(size, recent[1] > currentLyrics[1])
                } else {
                    assertEquals(size, currentLyrics[0], strategy[0])
                    assertTrue(size, strategy[1] > currentLyrics[1] && recent[1] > directory[1])
                }
                capture(root, locale, size, "lyrics")
                activity.onBackPressedDispatcher.onBackPressed()
                ShadowLooper.idleMainLooper()
                assertEquals(SettingsSubPage.HOME, graph.state.settingsSubPage)
            }
        }
    }

    private data class Window(val width: Int, val height: Int, val rail: Int, val tiles: Int)

    private fun anchor(root: View, key: String): View =
        descendants(root).single { it.getTag(R.id.interaction_anchor) == key }

    private fun location(view: View): IntArray = IntArray(2).also(view::getLocationInWindow)

    private fun layout(view: View, width: Int, height: Int) {
        view.measure(exact(width), exact(height))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        view.viewTreeObserver.dispatchOnGlobalLayout()
    }

    private fun capture(view: View, locale: String, size: String, page: String) {
        val directory = System.getenv("AIRLYRICS_LAYOUT_PREVIEW_DIR") ?: return
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(directory, "airlyrics-92-$locale-$size-$page.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    @Test fun continuousResizeReflowsExistingCardsAndPreservesActivePanel() {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            activity.graph.viewModel.selectPage(Page.FLOATING)
            activity.graph.uiInvalidator.rebuildCurrentPage(animateContent = false, animateTabs = false)
            val root = descendants(activity.window.decorView).filterIsInstance<AdaptiveWindowLayout>().single()
            val host = activity.graph.uiHost
            fun resize(width: Int, height: Int) = layout(root, host.dp(width), host.dp(height))
            resize(360, 720)
            val tile = descendants(root).single { it.getTag(R.id.interaction_anchor) == "panel:TEXT_SIZE" }
            tile.performClick()
            val panelId = activity.graph.viewModel.interactions.panel
            val grid = tile.parent as AdaptiveGridLayout
            for ((width, height, columns) in listOf(
                Triple(640, 360, 2), Triple(1000, 600, 3), Triple(1200, 360, 4), Triple(550, 720, 2), Triple(360, 720, 2),
            )) {
                resize(width, height)
                assertSame(tile, anchor(root, "panel:TEXT_SIZE"))
                assertEquals(panelId, activity.graph.viewModel.interactions.panel)
                assertEquals(columns, grid.columns)
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun resizingBelowPinnedHeaderKeepsTheSameTextAnchor() {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            val host = activity.graph.uiHost
            val preview = TextView(activity).apply {
                text = "Preview"
                minimumHeight = host.dp(48)
            }
            val source = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                repeat(12) { index ->
                    addView(
                        TextView(activity).apply {
                            text = "Card $index " + "wrapping content ".repeat(20)
                            textSize = 20f
                        },
                        LinearLayout.LayoutParams(-1, -2),
                    )
                }
            }
            val page = ResponsivePage(
                host, source, "resizeTest",
                pinnedHeader = ResponsivePage.Header(preview, isExpanded = { true }),
            )
            activity.setContentView(page)
            fun resize(width: Int) {
                host.windowLayout = com.andsi.airlyrics.ui.layout.WindowLayoutSpec(width.toFloat(), 300f, 1f)
                page.measure(exact(host.dp(width)), exact(host.dp(300)))
                page.layout(0, 0, page.measuredWidth, page.measuredHeight)
                page.viewTreeObserver.dispatchOnGlobalLayout()
            }
            resize(360)
            val scroll = descendants(page).filterIsInstance<ScrollView>().single()
            val anchor = (scroll.getChildAt(0) as ViewGroup).getChildAt(3)
            assertTrue(scroll.paddingTop > 0)
            scroll.scrollTo(0, anchor.top + host.dp(10))
            host.interactionUi.capture()
            val before = host.interactions.read("resizeTest")!!
            assertEquals(anchor.getTag(R.id.interaction_anchor), before.getString("anchor"))
            val previousY = scroll.scrollY
            resize(500)
            host.interactionUi.capture()
            val after = host.interactions.read("resizeTest")!!
            assertEquals(before.getString("anchor"), after.getString("anchor"))
            assertEquals(before.getFloat("offset"), after.getFloat("offset"), 1f)
            assertNotEquals(previousY, scroll.scrollY)
            assertEquals(host.dp(10), scroll.scrollY - anchor.top)
        }
    }

    @Test fun landscapeConfigurationActuallyChangesLayoutAndRestoresConfirmation() {
        RuntimeEnvironment.setQualifiers("w360dp-h720dp-port")
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            controller.get().graph.uiHost.confirmOperation(ConfirmationAction.DeleteAll, "Delete", "All lyrics", "Delete")
            val request = controller.get().graph.viewModel.interactions.read("confirmation")!!.getString("id")
            RuntimeEnvironment.setQualifiers("w1000dp-h600dp-land")
            controller.recreate()
            ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
            val activity = controller.get()
            assertEquals(Configuration.ORIENTATION_LANDSCAPE, activity.resources.configuration.orientation)
            assertEquals(request, activity.graph.viewModel.interactions.read("confirmation")!!.getString("id"))
            assertEquals(request, activity.graph.uiHost.activeConfirmationId)
            assertTrue(ShadowDialog.getLatestDialog().isShowing)
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w412dp-h820dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun languageChangeKeepsWindowAndTranslatesSystemPage() = withFrameClock {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            val host = activity.graph.uiHost
            val window = activity.window.decorView
            assertTrue((host.tabViews.getValue(Page.SETTINGS).parent as View).performClick())
            advanceFrames(36)
            fun label(id: Int) = descendants(window).filterIsInstance<TextView>()
                .single { it.text == activity.getString(id) }
            val category = label(R.string.ui_system)
            generateSequence(category as View) { it.parent as? View }.first(View::isClickable).performClick()
            advanceFrames(36)
            val language = label(R.string.ui_language)
            val oldLabel = language.text
            generateSequence(language as View) { it.parent as? View }.first(View::isClickable).performClick()
            val dialog = ShadowDialog.getLatestDialog()
            val panel = descendants(dialog.window!!.decorView).filterIsInstance<androidx.core.widget.NestedScrollView>().first()
            advanceFrames(4)
            val openingY = panel.translationY
            advanceFrames(32)
            assertTrue(openingY < panel.translationY)
            assertEquals(0f, panel.translationY, 0.01f)
            val english = activity.getString(R.string.ui_english)
            val choice = descendants(dialog.window!!.decorView).single { row ->
                row.isClickable && descendants(row).filterIsInstance<TextView>().map { it.text.toString() }.toList() == listOf(english)
            }
            choice.performClick()
            advanceFrames(4)
            assertTrue("Opening $openingY, closing ${panel.translationY}", panel.translationY > openingY)
            assertTrue(panel.translationY < 0f)
            advanceFrames(15)
            assertTrue(language.alpha > 0f && language.alpha < 1f)
            advanceFrames(25)
            assertFalse(dialog.isShowing)
            assertTrue(descendants(window).filterIsInstance<TextView>().any { it.text == english })

            assertEquals(1f, language.alpha, 0f)
            generateSequence(language as View) { it.parent as? View }.first(View::isClickable).performClick()
            advanceFrames(36)
            val picker = ShadowDialog.getLatestDialog()
            val chinese = activity.getString(R.string.ui_chinese_simplified)
            val option = descendants(picker.window!!.decorView).single { row ->
                row.isClickable && descendants(row).filterIsInstance<TextView>().map { it.text.toString() }.toList() == listOf(chinese)
            }
            option.performClick()
            advanceFrames(40)
            assertFalse(picker.isShowing)
            assertTrue(language.alpha < 1f)
            assertFalse(descendants(window).filterIsInstance<TextView>().any { it.text == chinese })

            val content = host.contentContainer
            val tab = host.tabViews.getValue(Page.SETTINGS)
            controller.configurationChange(
                Configuration(activity.resources.configuration).apply {
                    setLocale(java.util.Locale.SIMPLIFIED_CHINESE)
                    screenLayout = screenLayout xor Configuration.SCREENLAYOUT_LONG_MASK
                },
            )
            assertSame(window, controller.get().window.decorView)
            assertSame(content, host.contentContainer)
            assertSame(tab, host.tabViews.getValue(Page.SETTINGS))
            assertEquals(SettingsSubPage.SYSTEM, host.settingsSubPage)
            val translated = label(R.string.ui_language)
            assertNotEquals(oldLabel, translated.text)
            advanceFrames(4)
            assertTrue(translated.alpha > 0f && translated.alpha < 1f)
            assertTrue(tab.alpha > 0f && tab.alpha < 1f)
            assertEquals(1f, requireNotNull(content).alpha, 0f)
            advanceFrames(24)
            assertEquals(1f, translated.alpha, 0f)
            assertEquals(1f, tab.alpha, 0f)

            controller.configurationChange(
                Configuration(activity.resources.configuration).apply {
                    setLocale(java.util.Locale.TAIWAN)
                },
            )
            advanceFrames(4)
            val interrupted = label(R.string.ui_language)
            assertTrue(interrupted.alpha < 1f)
            activity.onBackPressedDispatcher.onBackPressed()
            advanceFrames(2)
            assertEquals(1f, interrupted.alpha, 0f)
            advanceFrames(36)
            val system = label(R.string.ui_system)
            generateSequence(system as View) { it.parent as? View }.first(View::isClickable).performClick()
            advanceFrames(36)

            val scale = ValueAnimator.getDurationScale()
            try {
                setAnimationScale(0f)
                controller.configurationChange(
                    Configuration(activity.resources.configuration).apply {
                        setLocale(java.util.Locale.US)
                    },
                )
                assertEquals(oldLabel, label(R.string.ui_language).text)
                assertEquals(1f, label(R.string.ui_language).alpha, 0f)
                assertEquals(1f, tab.alpha, 0f)
            } finally {
                setAnimationScale(scale)
            }
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w412dp-h820dp-mdpi")
    @Test fun languageCloseButtonDismissesWithoutChangingSelection() {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val host = controller.get().graph.uiHost
            val original = host.languageSettingsState().currentMode
            showLanguageDialog(host)
            advanceFrames(32)
            val dialog = ShadowDialog.getLatestDialog()
            val close = descendants(dialog.window!!.decorView).single {
                it.isClickable && it.contentDescription == host.getString(R.string.ui_close)
            }
            assertTrue(close.performClick())
            advanceFrames(32)
            assertFalse(dialog.isShowing)
            assertEquals(original, host.languageSettingsState().currentMode)
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w412dp-h820dp-mdpi")
    @Test fun languageOptionAnimatesOnPressAndRecoversOnCancel() {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            showLanguageDialog(controller.get().graph.uiHost)
            advanceFrames(32)
            val dialog = ShadowDialog.getLatestDialog()
            val row = descendants(dialog.window!!.decorView).single { it.isClickable && it.isSelected }
            val down = android.os.SystemClock.uptimeMillis()
            fun touch(action: Int) {
                val event = MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, 8f, 8f, 0)
                row.dispatchTouchEvent(event)
                event.recycle()
            }
            touch(MotionEvent.ACTION_DOWN)
            advanceFrames(4)
            assertTrue(row.scaleX in 0f..<1f)
            touch(MotionEvent.ACTION_CANCEL)
            advanceFrames(24)
            assertEquals(1f, row.scaleX, 0.001f)
            assertTrue(dialog.isShowing)
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS")
    @Test fun languageDialogShowsSystemLanguageAndSelectsOnlyTheExplicitChoice() {
        val app = RuntimeEnvironment.getApplication()
        val store = com.andsi.airlyrics.i18n.LanguageSettingsStore
        val previous = store.getMode(app)
        fun awaitDismissal(dialog: android.app.Dialog) {
            val main = shadowOf(Looper.getMainLooper())
            val deadline = android.os.SystemClock.uptimeMillis() + TimeUnit.SECONDS.toMillis(1)
            while (dialog.isShowing && android.os.SystemClock.uptimeMillis() < deadline) {
                main.idleFor(Duration.ofMillis(16))
            }
            assertFalse(dialog.isShowing)
        }

        try {
            store.setMode(app, store.MODE_ES)
            Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
                val host = controller.get().graph.uiHost
                showLanguageDialog(host)
                val dialog = ShadowDialog.getLatestDialog()
                val rows = descendants(dialog.window!!.decorView).filter { it.isClickable }.toList()
                fun labels(row: View) = descendants(row).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                val system = host.getString(R.string.ui_follow_system)
                assertTrue(rows.any { labels(it) == listOf(system, host.getString(R.string.ui_english)) })
                val selected = rows.single { it.isSelected }
                assertEquals(listOf(host.getString(R.string.ui_spanish)), labels(selected))
                selected.performClick()
                awaitDismissal(dialog)
                assertEquals(store.MODE_ES, store.getMode(app))

                showLanguageDialog(host)
                val reopened = ShadowDialog.getLatestDialog()
                val followSystem = descendants(reopened.window!!.decorView).single {
                    it.isClickable && labels(it) == listOf(system, host.getString(R.string.ui_english))
                }
                followSystem.performClick()
                awaitDismissal(reopened)
                assertEquals(store.MODE_SYSTEM, store.getMode(app))
            }
        } finally {
            store.setMode(app, previous)
        }
    }

    @Test fun languageDialogRestoresAndUserDismissDoesNotReopenIt() {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            showLanguageDialog(controller.get().graph.uiHost)
            val previous = ShadowDialog.getLatestDialog()
            controller.recreate()
            ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
            assertFalse(previous.isShowing)
            assertNotNull(controller.get().graph.viewModel.interactions.read("aux.language"))
            ShadowDialog.getLatestDialog().dismiss()
            ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
            controller.recreate()
            assertNull(controller.get().graph.viewModel.interactions.read("aux.language"))
        }
    }

    @Test fun dialogContentHonorsMaximumWidthInWideWindow() {
        RuntimeEnvironment.setQualifiers("w1200dp-h800dp-land")
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val host = controller.get().graph.uiHost
            val dialog = host.showAirDialog("Title", "Body", maxWidthDp = 560)
            ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
            val scroll = descendants(dialog.window!!.decorView).filterIsInstance<androidx.core.widget.NestedScrollView>().first()
            assertTrue(scroll.width <= host.dp(560))
            assertTrue(scroll.width > 0)
        }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
}
