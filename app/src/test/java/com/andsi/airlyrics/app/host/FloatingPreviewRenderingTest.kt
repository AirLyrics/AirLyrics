package com.andsi.airlyrics.app.host

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.view.Gravity
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.floating.FloatingLyricsTextView
import com.andsi.airlyrics.floating.SpicyLineSpan
import com.andsi.airlyrics.floating.SpicyLyricsSpan
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.abs
import kotlin.math.ceil

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingPreviewRenderingTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun tuningGlowKeepsPreviewWrappingAndHeightFixed() {
        val view = preview(
            SpannableStringBuilder("A preview lyric with enough words to wrap").apply {
                applyPreviewLyricsHighlight(this, toString(), 0, Color.CYAN)
            },
        )
        fun geometry(): List<Int> {
            measure(view)
            return listOf(view.measuredHeight, view.compoundPaddingLeft, view.compoundPaddingTop, view.lineCount)
        }
        val initial = geometry()
        for (spread in listOf(50, 100, LyricsGlowStyle.MAX_SPREAD_PERCENT)) {
            for (enabled in listOf(false, true)) {
                view.updateLyricsGlow(LyricsGlowStyle(enabled, 200, spread))
                assertEquals(initial, geometry())
            }
        }
    }

    @Test
    fun scrollingOutAndReturningRestartsWordAndLineEffectsLikeFolding() {
        for (lineMode in listOf(false, true)) {
            val text = SpannableStringBuilder("Preview lyric")
            if (lineMode) applyPreviewLyricsLine(text, 0, text.length, 0, 0, Color.CYAN)
            else applyPreviewLyricsHighlight(text, text.toString(), 0, Color.CYAN)
            val view = preview(text)
            view.syncPreviewVisibility(true)
            val first = pixels(view)
            ShadowSystemClock.advanceBy(Duration.ofMillis(800))
            assertFalse("Positive control: playback must advance", first.contentEquals(pixels(view)))

            view.syncPreviewVisibility(false)
            val spans = view.text as Spanned
            assertTrue(spans.getSpans(0, spans.length, SpicyLyricsSpan::class.java).none { it.hidden })
            assertTrue(spans.getSpans(0, spans.length, SpicyLineSpan::class.java).none { it.hidden })
            val hidden = pixels(view)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
            assertArrayEquals("Hidden previews must stay static", hidden, pixels(view))

            view.syncPreviewVisibility(true)
            assertArrayEquals("Returning must start at the first frame", first, pixels(view))
        }
    }

    @Test
    fun softWrappedWordPreviewKeepsInkAndShadowAtNativePositionsWhenResized() {
        val firstRow = "これは歌詞プレビューの一行"
        val lyrics = firstRow + "です"
        val animated = preview(
            SpannableStringBuilder(lyrics).apply {
                applyPreviewLyricsHighlight(this, lyrics, 0, Color.WHITE)
            },
        )
        val native = preview(lyrics)
        for (view in listOf(animated, native)) {
            view.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            view.setShadowLayer(2f, 4f, 2f, Color.RED)
        }
        animated.syncPreviewVisibility(visible = true)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1800))

        val narrow = ceil(animated.paint.measureText(firstRow)).toInt() + 1 +
            animated.compoundPaddingLeft + animated.compoundPaddingRight
        for (width in listOf(narrow, narrow * 2, narrow)) {
            measure(animated, width)
            measure(native, width)
            assertEquals(if (width == narrow) firstRow.length else lyrics.length, animated.layout.getLineEnd(0))

            val (nativeInk, nativeShadow) = firstRowRightEdges(native)
            val (animatedInk, animatedShadow) = firstRowRightEdges(animated)
            assertTrue("Native ink must be visible", nativeInk >= 0)
            assertTrue("Native shadow must extend beyond the ink", nativeShadow > nativeInk)
            assertTrue("Ink at width $width ended at $animatedInk instead of $nativeInk", abs(animatedInk - nativeInk) <= 1)
            assertTrue("Shadow at width $width ended at $animatedShadow instead of $nativeShadow", abs(animatedShadow - nativeShadow) <= 2)
        }
    }

    @Test
    fun hidingUnsungWordsRevealsAnUnspacedPreviewInBothStyles() {
        val lyric = "これは歌詞プレビューの一行です"
        for (mode in listOf(WordByWordAnimationMode.SPICY, WordByWordAnimationMode.CLASSIC)) {
            val view = preview(
                SpannableStringBuilder(lyric).apply {
                    applyPreviewLyricsHighlight(this, lyric, 0, Color.CYAN, mode, hideUnsungWords = true)
                },
            )
            view.syncPreviewVisibility(true)
            var position = 0L
            view.updateSpicyPlayback({ position }, playing = false)
            measure(view, 500)
            val firstInk = firstRowRightEdges(view).first
            position = 10_000L
            val finalInk = firstRowRightEdges(view).first
            assertTrue("The preview should start with only part of the lyric visible", firstInk in 0 until finalInk)
        }
    }

    @Test
    fun sixSevenPreviewMovesThroughAnUnspacedLyricWithOrWithoutHidingWords() {
        val lyric = "これは歌詞プレビューの一行です"
        for (hideUnsung in listOf(false, true)) {
            val view = preview(
                SpannableStringBuilder(lyric).apply {
                    applyPreviewLyricsHighlight(
                        this, lyric, 0, Color.CYAN,
                        WordByWordAnimationMode.SIX_SEVEN, hideUnsung,
                    )
                },
            )
            measure(view, 500)
            view.updateLyricsGlow(LyricsGlowStyle(enabled = false))
            view.setTextColor(Color.WHITE)
            view.syncPreviewVisibility(true)

            fun sungEdge(): Int {
                val ink = pixels(view)
                var edge = -1
                for (index in ink.indices) {
                    if (ink[index] == Color.CYAN) edge = maxOf(edge, index % view.width)
                }
                return edge
            }
            val initial = pixels(view)
            assertEquals(hideUnsung, initial.all { Color.alpha(it) == 0 })
            ShadowSystemClock.advanceBy(Duration.ofMillis(350))
            val first = sungEdge()
            ShadowSystemClock.advanceBy(Duration.ofMillis(450))
            val second = sungEdge()
            assertTrue("The next word should join the first in the preview", first in 0 until second)
            val right = view.compoundPaddingLeft + view.layout.getLineRight(0)
            assertTrue("The last word should still be waiting", second < right - 1)
        }
    }

    @Test
    fun scalePopInPreviewRevealsAnUnspacedLyricThenHoldsBeforeLooping() {
        val lyric = "これは歌詞プレビューの一行です"
        val text = SpannableStringBuilder(lyric).apply {
            applyPreviewLyricsHighlight(
                this, lyric, 0, Color.WHITE, WordByWordAnimationMode.SCALE_POP_IN,
                hideUnsungWords = true,
            )
        }
        val view = FloatingLyricsTextView(context, preview = true).apply {
            textSize = 24f
            setTextColor(Color.WHITE)
            updateLyricsGlow(LyricsGlowStyle(enabled = false))
        }
        val cycleMs = updatePreviewLyricsText(view, text)
        view.syncPreviewVisibility(true)
        measure(view, 500)

        val before = pixels(view)
        assertTrue(before.all { Color.alpha(it) == 0 })
        ShadowSystemClock.advanceBy(Duration.ofMillis(350))
        val earlyInk = firstRowRightEdges(view).first
        ShadowSystemClock.advanceBy(Duration.ofMillis(cycleMs - 850))
        val ending = pixels(view)
        assertTrue(
            "Only part of the lyric should be visible early in the cycle",
            earlyInk in 0 until firstRowRightEdges(view).first,
        )
        ShadowSystemClock.advanceBy(Duration.ofMillis(499))
        assertArrayEquals("The complete lyric must hold before the next cycle", ending, pixels(view))
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        assertArrayEquals(before, pixels(view))
    }

    @Test
    fun glowInkCannotPaintOutsideTheViewDuringFade() {
        val view = preview(
            SpannableStringBuilder("Glow").apply {
                applyPreviewLyricsHighlight(this, toString(), 0, Color.CYAN)
            },
        )
        view.syncPreviewVisibility(true)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_000))
        view.setLyricsTextAlpha(0.5f)
        val width = view.width + 120
        val height = view.height + 120
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply { translate(60f, 60f); view.draw(this) }
            var inkInside = false
            for (y in 0 until height) for (x in 0 until width) {
                val alpha = Color.alpha(bitmap.getPixel(x, y))
                if (x in 60 until 60 + view.width && y in 60 until 60 + view.height) {
                    inkInside = inkInside || alpha > 0
                } else assertEquals("Ink escaped view bounds at ($x, $y)", 0, alpha)
            }
            assertTrue("Positive control: glyphs must be rendered", inkInside)
        } finally {
            bitmap.recycle()
        }
    }

    private fun preview(text: CharSequence) = FloatingLyricsTextView(context, preview = true).apply {
        textSize = 24f
        setTextColor(Color.WHITE)
        updatePreviewLyricsText(this, text)
        measure(this)
    }

    private fun measure(view: View, width: Int = 300) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun firstRowRightEdges(view: FloatingLyricsTextView): Pair<Int, Int> {
        val image = pixels(view)
        val bottom = view.extendedPaddingTop + view.layout.getLineBottom(0)
        var ink = -1
        var shadow = -1
        for (index in 0 until bottom * view.width) {
            val pixel = image[index]
            if (Color.alpha(pixel) < 24) continue
            val x = index % view.width
            if (Color.green(pixel) > 128) ink = maxOf(ink, x)
            else if (Color.red(pixel) > 128) shadow = maxOf(shadow, x)
        }
        return ink to shadow
    }

    private fun pixels(view: View): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        return try {
            view.draw(Canvas(bitmap))
            IntArray(view.width * view.height).also {
                bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height)
            }
        } finally {
            bitmap.recycle()
        }
    }
}
