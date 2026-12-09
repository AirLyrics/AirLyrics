package com.andsi.airlyrics.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.SpannableString
import android.text.Spanned
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.media.PlaybackClock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import android.view.animation.LinearInterpolator
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingLyricsTextViewTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Robolectric otherwise advances vsync automatically until the animation ends.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After
    fun tearDown() {
        ShadowChoreographer.setPaused(false)
    }

    @Test
    fun transparentContentHidesAllGlyphsButKeepsBackground_thenAnimationRestoresGlyphs() {
        val backgroundColor = Color.rgb(20, 40, 60)
        val view = FloatingLyricsTextView(context).apply {
            text = "Lyrics"
            textSize = 24f
            setTextColor(Color.WHITE)
            background = ColorDrawable(backgroundColor)
            measure(exactly(160), exactly(64))
            layout(0, 0, measuredWidth, measuredHeight)
        }
        fun pixels() = renderPixels(view)
        val visible = pixels()
        assertTrue("Positive control must actually draw glyphs", visible.any { it != backgroundColor })

        view.setLyricsTextAlpha(0f)
        assertTrue("Transparent glyphs must leave only the bubble", pixels().all { it == backgroundColor })
        assertEquals(1f, view.alpha)
        assertEquals(0f, view.translationY)
        assertEquals(1f, view.scaleX)
        assertEquals(1f, view.scaleY)

        view.animateLyricsTextToRest(200, LinearInterpolator())
        repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
        val middle = pixels()
        assertTrue("Animation must reveal content before it finishes", middle.any { it != backgroundColor })
        assertTrue("Mid-animation content must differ from rest", !middle.contentEquals(visible))
        assertEquals(backgroundColor, middle[0])
        repeat(10) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
        assertArrayEquals("Animation must restore the original glyph rendering", visible, pixels())
    }

    @Test
    fun spicyLineAndWordInkFollowTextColorWithoutRelayout() {
        val spans = listOf(
            SpicyLineSpan(SpicyLineTiming(0, 0, 1_000L, 2_000L), Color.WHITE),
            SpicyLyricsSpan(SpicyTiming(0, 6, 1_000L, 2_000L, emphasized = false, motion = false), Color.WHITE),
        )
        for (span in spans) {
            val view = FloatingLyricsTextView(context).apply {
                textSize = 24f
                setTextColor(Color.RED)
                text = SpannableString("Lyrics").apply {
                    setSpan(span, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                updateSpicyPlayback({ 0L }, false)
                measure(exactly(240), exactly(96))
                layout(0, 0, measuredWidth, measuredHeight)
            }
            assertTrue(renderPixels(view).any { Color.alpha(it) > 32 && Color.red(it) > Color.blue(it) })
            view.setTextColor(Color.BLUE)
            assertTrue("Color changes should preserve the layout", !view.isLayoutRequested)
            val updated = renderPixels(view).filter { Color.alpha(it) > 32 }
            assertTrue("The new frame must contain visible blue lyrics",
                updated.isNotEmpty() && updated.all { Color.blue(it) > Color.red(it) })
        }
    }

    @Test
    fun classicHighlightReusesTheLineWhilePausedAndWhenSeekingWithinIt() {
        val view = FloatingLyricsTextView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            textSize = 24f
            setTextColor(Color.WHITE)
            background = ColorDrawable(Color.BLACK)
        }
        val clock = PlaybackClock { 0L }
        val renderer = FloatingLyricsRenderer(
            textViewProvider = { view },
            playbackClock = clock,
            lineModeProvider = { LyricsLineDisplayMode.CURRENT_ONLY },
            wordByWordLyricsEnabledProvider = { true },
            wordByWordHighlightColorProvider = { Color.RED },
        )
        val line = WordByWordLine(1_000L, 3_000L, "Sing again", listOf(
            WordByWordSegment("Sing", 1_000L, 2_000L),
            WordByWordSegment("again", 2_000L, 3_000L),
        ))
        clock.update(positionMs = 1_500L, isPlaying = false)
        renderer.parseAndShow(
            lineLrc = "[00:01.00]Sing again\n[00:04.00]Next line",
            wordByWordLines = listOf(line),
            emptyText = "",
        )
        view.measure(exactly(240), View.MeasureSpec.makeMeasureSpec(96, View.MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        assertEquals("Sing again", view.text.toString())
        val layout = requireNotNull(view.layout)
        val pausedPixels = renderPixels(view)
        assertTrue(pausedPixels.any { Color.red(it) > Color.green(it) })

        var replacements = 0
        repeat(25) {
            val text = view.text
            renderer.tick()
            if (view.text !== text) replacements++
        }
        assertEquals("A paused highlight should not replace the text", 0, replacements)
        assertArrayEquals(pausedPixels, renderPixels(view))

        clock.update(positionMs = 2_500L, isPlaying = false)
        renderer.tick()
        assertSame(layout, view.layout)
        assertFalse(view.isLayoutRequested)
        val soughtPixels = renderPixels(view)
        assertTrue(soughtPixels.count { Color.red(it) > Color.green(it) } >
            pausedPixels.count { Color.red(it) > Color.green(it) })

        clock.update(positionMs = 4_000L, isPlaying = false)
        renderer.tick()
        assertEquals("Next line", view.text.toString())
    }

    @Test
    fun interludeDotsLightUpInSequenceWithinTheSameLayout() {
        val view = FloatingLyricsTextView(context).apply {
            textSize = 24f
            setTextColor(Color.WHITE)
            background = ColorDrawable(Color.BLACK)
        }
        val clock = PlaybackClock { 0L }
        val renderer = FloatingLyricsRenderer(
            textViewProvider = { view },
            playbackClock = clock,
        ) { LyricsInterludeSettings(enabled = true, minimumIntervalSeconds = 7) }

        clock.update(positionMs = 5_250L, isPlaying = false)
        renderer.parseAndShow("[00:01.00]First\n[00:08.00]Second", emptyText = "empty")
        view.measure(exactly(160), exactly(64))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        fun brightPixels() = renderPixels(view).count { Color.red(it) > 180 }
        val first = brightPixels()

        clock.update(positionMs = 6_250L, isPlaying = false)
        renderer.tick()
        val second = brightPixels()

        clock.update(positionMs = 7_250L, isPlaying = false)
        renderer.tick()
        val third = brightPixels()

        assertTrue("The first dot must render when it occupies the whole line", first > 0)
        assertTrue(second > first)
        assertTrue(third > second)
        assertTrue(!view.isLayoutRequested)
    }

    @Test
    fun introDotsStartWithPlaybackAndShareTheTimeBeforeTheFirstLyric() {
        val view = FloatingLyricsTextView(context).apply {
            textSize = 24f
            setTextColor(Color.WHITE)
            background = ColorDrawable(Color.BLACK)
        }
        val clock = PlaybackClock { 0L }
        val renderer = FloatingLyricsRenderer(
            textViewProvider = { view },
            playbackClock = clock,
        ) { LyricsInterludeSettings(enabled = true) }

        clock.update(positionMs = 0L, isPlaying = true)
        renderer.parseAndShow("[00:08.999]Short intro", emptyText = "empty")
        assertEquals("Short intro", view.text.toString())

        renderer.parseAndShow("[ti:Song]\n[00:01.00]\n[00:09.00]First lyric", emptyText = "empty")
        assertEquals("•••", view.text.toString())
        view.layoutParams = ViewGroup.LayoutParams(160, 64)
        view.measure(exactly(160), exactly(64))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)

        fun brightPixelsAt(positionMs: Long): Int {
            clock.update(positionMs, isPlaying = true)
            renderer.tick()
            return renderPixels(view).count { Color.red(it) > 180 }
        }

        val first = brightPixelsAt(250L)
        assertTrue(first > 0)
        assertEquals(first, brightPixelsAt(2_999L))
        assertEquals(1L, renderer.nextSyncDelayMs(300L))

        val second = brightPixelsAt(3_250L)
        assertTrue(second > first)
        assertEquals(second, brightPixelsAt(5_999L))
        assertEquals(1L, renderer.nextSyncDelayMs(300L))

        val third = brightPixelsAt(6_250L)
        assertTrue(third > second)
        assertEquals(third, brightPixelsAt(8_999L))
        assertEquals(1L, renderer.nextSyncDelayMs(300L))

        clock.update(positionMs = 9_000L, isPlaying = true)
        renderer.tick()
        assertEquals("First lyric", view.text.toString())
    }

    private fun renderPixels(view: View): IntArray {
        val width = view.width
        val height = view.height
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            view.draw(Canvas(bitmap))
            IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun exactly(size: Int): Int {
        return View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    }
}
