package com.andsi.airlyrics.app

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.SongIdentity
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class MainActivityLyricsFormatGuideTest {
    @Before
    fun setUp() {
        ShadowDialog.reset()
    }

    @After
    fun tearDown() {
        ShadowDialog.reset()
    }

    @Test
    fun formatGuide_showsLrcAndTtmlOnSeparatePages() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            activity.graph.lyricsWorkflow.showImportLyricsDialog(
                target = SONG,
                plainImportEnabled = true,
                wordByWordImportEnabled = true
            )
            val importDialog = requireNotNull(ShadowDialog.getLatestDialog())
            val guideChoice = requireNotNull(
                importDialog.findTextView {
                    it.isClickable && it.text.toString().contains(
                        activity.getString(R.string.ui_lyrics_format_guide)
                    )
                }
            )

            guideChoice.performClick()
            ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS)

            val guideDialog = requireNotNull(ShadowDialog.getLatestDialog())
            assertNotSame(importDialog, guideDialog)
            assertFalse(
                guideDialog.allText().contains(
                    activity.getString(R.string.ui_lyrics_format_guide)
                )
            )
            val lrcTab = requireNotNull(
                guideDialog.findTextView {
                    it.text.toString() == activity.getString(R.string.ui_lyrics_format_lrc_tab)
                }
            )
            val ttmlTab = requireNotNull(
                guideDialog.findTextView {
                    it.text.toString() == activity.getString(R.string.ui_lyrics_format_ttml_tab)
                }
            )

            assertTrue(lrcTab.isSelected)
            assertFalse(ttmlTab.isSelected)
            assertTrue(guideDialog.allText().contains("[00:12.34]<00:12.34>"))
            assertFalse(guideDialog.allText().contains("<p begin=\"00:12.340\""))

            ttmlTab.performClick()
            ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)

            assertFalse(lrcTab.isSelected)
            assertTrue(ttmlTab.isSelected)
            assertFalse(guideDialog.allText().contains("[00:12.34]<00:12.34>"))
            assertTrue(guideDialog.allText().contains("<p begin=\"00:12.340\""))
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "ja-rJP-w360dp-h720dp-mdpi")
    fun japaneseLocaleLoadsBothBundledFormatGuides() = withGuide { _, ttml, body ->
        fun japaneseGuide(name: String) = body.context.assets.open("help/$name.ja.md")
            .bufferedReader().use { it.readText().trim() }

        assertEquals(japaneseGuide("lyrics_format"), body.text.toString())
        assertTrue(ttml.performClick())
        frames(32)
        assertEquals(japaneseGuide("lyrics_format_ttml"), body.text.toString())
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w360dp-h720dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun formatTabsStretchAcrossTheGapAndReverseWithoutMovingHitTargets() = withGuide { lrc, ttml, body ->
        val tabs = lrc.parent as View
        val left = Rect().also(lrc::getHitRect)
        val right = Rect().also(ttml::getHitRect)
        val start = pixels(tabs)
        val middle = (tabs.height / 2) * tabs.width + (tabs.width / 2)
        val selected = start[left.centerY() * tabs.width + left.left + left.width() / 5]
        assertTrue("The resting divider should be visible", selected != start[middle])
        val scroll = body.parent as ScrollView
        scroll.scrollTo(0, body.height)
        assertTrue(scroll.scrollY > 0)

        assertTrue(ttml.performClick())
        assertTrue(ttml.isSelected)
        assertFalse(lrc.isSelected)
        frames(5)
        assertTrue(body.translationX < 0f)
        frames(9)
        val crossing = pixels(tabs)
        assertEquals("The same selected fill must cross the divider", selected, crossing[middle])
        assertEquals(left, Rect().also(lrc::getHitRect))
        assertEquals(right, Rect().also(ttml::getHitRect))
        assertTrue(lrc.performClick())
        assertArrayEquals(crossing, pixels(tabs))
        frames(32)
        assertArrayEquals(start, pixels(tabs))
        assertTrue(lrc.isSelected)
        assertTrue(body.text.contains("[00:12.34]<00:12.34>"))
        assertEquals(1f, body.alpha)
        assertEquals(0f, body.translationX)
        assertEquals(0, scroll.scrollY)

        assertTrue(ttml.performClick())
        frames(18)
        assertTrue(body.translationX > 0f)
        assertTrue(body.alpha in 0f..1f)
        frames(16)
        assertTrue(body.text.contains("<p begin=\"00:12.340\""))
        assertEquals(selected, pixels(tabs)[right.centerY() * tabs.width + right.left + right.width() / 5])
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rTW-w320dp-h640dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun reducedMotionSwitchesInPlaceAndRestoresTheSelectedPage() = withGuide { lrc, ttml, body ->
        val original = ValueAnimator.getDurationScale()
        fun setScale(value: Float) {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, value),
            )
        }
        try {
            setScale(0f)
            val tabs = lrc.parent as View
            val divider = (tabs.height / 2) * tabs.width + (tabs.width / 2)
            val start = pixels(tabs)
            assertTrue(ttml.performClick())
            frames(4)
            assertTrue("Text should fade in place", body.alpha > 0f && body.alpha < 1f)
            assertEquals(0f, body.translationX)
            assertEquals(start[divider], pixels(tabs)[divider])
            assertTrue(ttml.isSelected)
            frames(12)
            assertTrue(body.text.contains("<p begin=\"00:12.340\""))
            assertEquals(1f, body.alpha)
            assertTrue(lrc.performClick())
            frames(12)
            assertArrayEquals(start, pixels(tabs))
        } finally {
            setScale(original)
        }
    }

    private fun withGuide(check: (TextView, TextView, TextView) -> Unit) {
        val paused = ShadowChoreographer.isPaused()
        val delay = ShadowChoreographer.getFrameDelay()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
                val activity = controller.get()
                activity.graph.lyricsWorkflow.showImportLyricsDialog(
                    target = SONG, plainImportEnabled = true, wordByWordImportEnabled = true,
                )
                frames(32)
                val importDialog = requireNotNull(ShadowDialog.getLatestDialog())
                val choice = requireNotNull(
                    importDialog.findTextView {
                        it.isClickable && it.text.contains(activity.getString(R.string.ui_lyrics_format_guide))
                    },
                )
                assertTrue(choice.performClick())
                frames(32)
                val dialog = requireNotNull(ShadowDialog.getLatestDialog())
                fun tab(id: Int) = requireNotNull(dialog.findTextView { it.text == activity.getString(id) })
                val body = requireNotNull(dialog.findTextView { it.text.contains("[00:12.34]<00:12.34>") })
                check(tab(R.string.ui_lyrics_format_lrc_tab), tab(R.string.ui_lyrics_format_ttml_tab), body)
            }
        } finally {
            ShadowChoreographer.setFrameDelay(delay)
            ShadowChoreographer.setPaused(paused)
        }
    }

    private fun frames(count: Int) = repeat(count) {
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
    }

    private fun pixels(view: View): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return IntArray(view.width * view.height).also {
            bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height)
            bitmap.recycle()
        }
    }

    private fun Dialog.findTextView(predicate: (TextView) -> Boolean): TextView? {
        return window?.decorView?.findTextView(predicate)
    }

    private fun View.findTextView(predicate: (TextView) -> Boolean): TextView? {
        if (this is TextView && predicate(this)) return this
        if (this !is ViewGroup) return null
        for (index in 0 until childCount) {
            getChildAt(index).findTextView(predicate)?.let { return it }
        }
        return null
    }

    private fun Dialog.allText(): String {
        return window?.decorView?.allText().orEmpty().joinToString("\n")
    }

    private fun View.allText(): List<String> {
        val ownText = (this as? TextView)?.text?.toString()?.let(::listOf).orEmpty()
        if (this !is ViewGroup) return ownText
        return ownText + (0 until childCount).flatMap { getChildAt(it).allText() }
    }

    private companion object {
        val SONG = SongIdentity(
            title = "Format guide",
            artist = "AirLyrics",
            album = "",
            durationMs = 120_000L
        )
    }
}
