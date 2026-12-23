package com.andsi.airlyrics.floating

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.media.PlaybackClock
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpicyLyricsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun line(text: String, duration: Long = 1500) = WordByWordLine(
        0, duration, text,
        listOf(WordByWordSegment(text, 0, duration)),
    )

    @Test fun graphemesAreNeverSplitAndEmphasisUsesOneSecondThreshold() {
        val text = "e\u0301👨‍👩‍👧‍👦好"
        val units = spicyTimings(line(text), text)
        assertEquals(listOf("e\u0301", "👨‍👩‍👧‍👦", "好"), units.map { text.substring(it.start, it.end) })
        assertEquals(1, spicyTimings(line("hello", 999), "hello").size)
        assertEquals(5, spicyTimings(line("hello", 1000), "hello").size)
        assertEquals(1250L, units.last().endMs)
    }

    @Test fun repeatedWordsMapForwardAndInvalidMappingFallsBack() {
        val line = WordByWordLine(
            0, 1000, "go go", listOf(
                WordByWordSegment("go", 0, 400), WordByWordSegment("go", 500, 1000),
            ),
        )
        assertEquals(listOf(0, 3), spicyTimings(line, line.text).map { it.start })
        assertTrue(spicyTimings(line, "go").isEmpty())
        assertTrue(spicyTimings(line("bad", 0), "bad").isEmpty())
        assertFalse(spicyTimings(line("مرحبا"), "مرحبا").single().motion)
    }

    @Test fun progressAndSpringAreStableAcrossFramesAndSeeking() {
        assertEquals(0f, spicyProgress(99, 100, 200))
        assertEquals(.5f, spicyProgress(150, 100, 200))
        assertEquals(1f, spicyProgress(201, 100, 200))
        val a = SpicySpring(.88, .64, .95f)
        val b = SpicySpring(.88, .64, .95f)
        repeat(60) { a.step(1.05f, 1.0 / 60) }
        repeat(120) { b.step(1.05f, 1.0 / 120) }
        assertEquals(a.value, b.value, .00001f)
        b.reset(.95f)
        assertEquals(.95f, b.value)
    }

    @Test fun settingRoundTripsAndUnknownValuesUseClassic() {
        assertEquals(WordByWordAnimationMode.CLASSIC, WordByWordAnimationMode.fromKey("future"))
        LyricsSettingsStore.setWordByWordAnimationMode(context, WordByWordAnimationMode.SPICY)
        assertEquals(WordByWordAnimationMode.SPICY, LyricsSettingsStore.getSettings(context).wordByWordAnimationMode)
        LyricsSettingsStore.setWordByWordAnimationMode(context, WordByWordAnimationMode.CLASSIC)
    }

    @Test fun framesChangeInkWithoutChangingTextOrLayout_andPauseIsStable() {
        val view = FloatingLyricsTextView(context).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(400, 150)
            textSize = 24f; setTextColor(Color.WHITE)
        }
        var now = 1L
        val playbackClock = PlaybackClock { now }
        val renderer = FloatingLyricsRenderer(
            textViewProvider = { view }, playbackClock = playbackClock,
            wordByWordLyricsEnabledProvider = { true },
            wordByWordAnimationModeProvider = { WordByWordAnimationMode.SPICY },
        )
        playbackClock.update(0, isPlaying = true)
        renderer.updateSpicyPlayback()
        renderer.parseAndShow("", wordByWordLines = listOf(line("Hello world")), emptyText = "")
        view.measure(exact(200), exact(150)); view.layout(0, 0, 200, 150)
        val originalText = view.text
        val originalLayout = view.layout
        val start = pixels(view)
        now = 751
        val mid = pixels(view)
        assertFalse(start.contentEquals(mid))
        renderer.tick()
        assertSame(originalText, view.text)
        assertSame(originalLayout, view.layout)
        playbackClock.update(750, isPlaying = false)
        renderer.updateSpicyPlayback()
        val paused = pixels(view)
        now = 1001
        assertArrayEquals(paused, pixels(view))
        playbackClock.update(0, isPlaying = false)
        renderer.updateSpicyPlayback()
        assertFalse(paused.contentEquals(pixels(view)))
    }

    @Test fun wrappedTextAndEllipsisStillDrawVisibleGlyphs() {
        for (ellipsis in listOf(false, true)) {
            val view = FloatingLyricsTextView(context).apply {
                textSize = 24f; setTextColor(Color.WHITE)
                if (ellipsis) { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
                val words = "A long lyric with emoji 🎵"
                text = SpannableString(words).apply {
                    for (timing in spicyTimings(line(words), words)) setSpan(SpicyLyricsSpan(timing, Color.CYAN), timing.start, timing.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                updateSpicyPlayback({ 700L }, playing = false)
                measure(exact(130), exact(200)); layout(0, 0, 130, 200)
            }
            assertTrue(pixels(view).any { Color.alpha(it) > 0 })
        }
    }

    @Test fun completedInkMatchesNativeTextIncludingJoiningScripts() {
        for (opacity in listOf(255, 128)) for (words in listOf("Hello world", "星光 e\u0301 🎵", "مرحبا بالعالم")) {
            val animated = FloatingLyricsTextView(context).apply {
                textSize = 24f; setTextColor(Color.argb(opacity, 255, 255, 255))
                text = SpannableString(words).apply {
                    for (timing in spicyTimings(line(words), words)) setSpan(
                        SpicyLyricsSpan(timing, Color.argb(opacity, 255, 255, 255)),
                        timing.start, timing.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                updateSpicyPlayback({ 2000L }, playing = false)
                measure(exact(400), exact(100)); layout(0, 0, 400, 100)
            }
            val native = FloatingLyricsTextView(context).apply {
                textSize = 24f; setTextColor(Color.argb(opacity, 255, 255, 255)); text = words
                setPadding(
                    animated.compoundPaddingLeft, animated.compoundPaddingTop,
                    animated.compoundPaddingRight, animated.compoundPaddingBottom,
                )
                measure(exact(400), exact(100)); layout(0, 0, 400, 100)
            }
            val expected = pixels(native)
            val actual = pixels(animated)
            val changed = expected.indices.count { expected[it] != actual[it] }
            assertTrue("Native shaping must be preserved for $words (different pixels: $changed)", changed < 20)
        }
    }

    @Test fun switchingModesWhilePlayingPreservesProgressAndRestoresClassicInk() {
        val view = FloatingLyricsTextView(context).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(400, 150)
            textSize = 24f; setTextColor(Color.WHITE)
        }
        var mode = WordByWordAnimationMode.CLASSIC
        var now = 10_000L
        val playbackClock = PlaybackClock { now }
        val renderer = FloatingLyricsRenderer(
            textViewProvider = { view }, playbackClock = playbackClock,
            wordByWordLyricsEnabledProvider = { true },
            wordByWordAnimationModeProvider = { mode },
        )
        playbackClock.update(500, isPlaying = true)
        renderer.updateSpicyPlayback()
        renderer.parseAndShow("", wordByWordLines = listOf(line("Hello world", 5000)), emptyText = "")
        fun layout() { view.measure(exact(400), exact(150)); view.layout(0, 0, 400, 150) }
        layout()
        val classic = pixels(view)
        mode = WordByWordAnimationMode.SPICY
        renderer.refresh()
        layout()
        val spicy = pixels(view)
        now += 500
        assertFalse(spicy.contentEquals(pixels(view)))
        mode = WordByWordAnimationMode.CLASSIC
        renderer.refresh()
        layout()
        val restored = pixels(view)
        assertFalse(classic.contentEquals(restored))
        playbackClock.update(500, isPlaying = false)
        renderer.updateSpicyPlayback()
        renderer.tick()
        layout()
        assertArrayEquals(classic, pixels(view))
    }

    @Test fun pixelHeightLimitUsedByOverlayDoesNotDisableSpicyDrawing() {
        var position = 0L
        val view = FloatingLyricsTextView(context).apply {
            textSize = 24f
            setTextColor(Color.WHITE)
            includeFontPadding = false
            maxHeight = 500
            text = SpannableString("Hello world").apply {
                for (timing in spicyTimings(line(toString()), toString())) {
                    setSpan(
                        SpicyLyricsSpan(timing, Color.CYAN), timing.start, timing.end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
            updateSpicyPlayback({ position }, playing = false)
            measure(exact(400), View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.AT_MOST))
            layout(0, 0, measuredWidth, measuredHeight)
        }
        assertEquals(-1, view.maxLines)
        val initial = pixels(view)
        position = 750
        assertFalse("Pixel height limits must not skip the animation runs", initial.contentEquals(pixels(view)))
        val spans = (view.text as Spanned).getSpans(0, view.text.length, SpicyLyricsSpan::class.java)
        assertTrue("Timed ink must be drawn by Spicy, not the static TextView pass", spans.all { it.hidden })
    }

    @Test fun sourceCurvesSeparateOrdinaryGlowFromLetterProximity() {
        val word = SpicyTiming(0, 4, 0, 800, emphasized = false, motion = true)
        val pose = SpicyLyricsCurves.Pose()
        SpicyLyricsCurves.targets(word, 120, pose)
        assertEquals(1f, pose.glow, .00001f)
        SpicyLyricsCurves.targets(word, 800, pose)
        assertEquals(0f, pose.glow, .00001f)
        assertEquals(1f, pose.scale, .00001f)
        val letters = spicyTimings(line("abcd", 2250), "abcd")
        val active = SpicyLyricsCurves.Pose()
        val previous = SpicyLyricsCurves.Pose()
        val future = SpicyLyricsCurves.Pose()
        SpicyLyricsCurves.targets(letters[1], 700, active)
        SpicyLyricsCurves.targets(letters[0], 700, previous)
        SpicyLyricsCurves.targets(letters[2], 700, future)
        assertTrue(previous.glow > 0f && previous.glow < active.glow)
        assertEquals(0f, future.glow)
        assertEquals(.95f, future.scale)
        SpicyLyricsCurves.targets(letters[0], 2000, previous)
        assertEquals(0f, previous.glow)
        assertEquals(kotlin.math.sqrt(.5f), SpicyLyricsCurves.fillProgress(letters[0], 250), .00001f)
    }

    @Test fun activeGlowDoesNotReplaceUserShadow() {
        var position = 0L
        val view = FloatingLyricsTextView(context).apply {
            textSize = 36f
            setTextColor(Color.WHITE)
            setShadowLayer(5f, 5f, 5f, Color.RED)
            text = SpannableString("Hey").apply {
                val timing = spicyTimings(line("Hey", 800), "Hey").single()
                setSpan(SpicyLyricsSpan(timing, Color.CYAN), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            updateSpicyPlayback({ position }, playing = false)
            measure(exact(300), exact(150)); layout(0, 0, 300, 150)
        }
        fun redPixels(image: IntArray) = image.count {
            Color.alpha(it) > 20 && Color.red(it) > Color.green(it) * 1.3f && Color.red(it) > Color.blue(it) * 1.3f
        }
        assertTrue("The user shadow must be visible before the glow starts", redPixels(pixels(view)) > 0)
        repeat(25) {
            position += 16
            android.os.SystemClock.sleep(16)
            pixels(view)
        }
        assertTrue("The red user shadow must survive the cyan dynamic glow", redPixels(pixels(view)) > 0)
    }

    @Test fun sixSevenLiftsTheCurrentWordAndDipsOnlyItsPredecessor() {
        val lyric = "M    M    M"
        val line = WordByWordLine(
            0, 3000, lyric, listOf(
                WordByWordSegment("M", 500, 1000),
                WordByWordSegment("    M", 1000, 1500),
                WordByWordSegment("    M", 1500, 2000),
            ),
        )
        for (hideUnsung in listOf(false, true)) {
            val view = FloatingLyricsTextView(context).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(400, 160)
                textSize = 40f
                setTextColor(Color.WHITE)
                setPadding(0, 20, 0, 20)
            }
            var now = 1L
            val clock = PlaybackClock { now }
            val renderer = FloatingLyricsRenderer(
                textViewProvider = { view },
                playbackClock = clock,
                wordByWordLyricsEnabledProvider = { true },
                wordByWordAnimationModeProvider = { WordByWordAnimationMode.fromKey("six_seven") },
                wordByWordHighlightColorProvider = { Color.WHITE },
                glowStyleProvider = { LyricsGlowStyle(enabled = false) },
                hideUnsungWordsProvider = { hideUnsung },
            )
            fun show(words: WordByWordLine) {
                clock.update(499, isPlaying = false)
                renderer.parseAndShow("[00:00.00]${words.text}", wordByWordLines = listOf(words), emptyText = "")
                view.measure(exact(400), exact(160))
                view.layout(0, 0, 400, 160)
            }

            show(line)
            val layout = view.layout
            val text = view.text

            fun frameAt(position: Long): IntArray {
                clock.update(position, isPlaying = false)
                renderer.tick()
                return pixels(view)
            }

            fun centers(frame: IntArray): List<Int?> {
                val edges = listOf(0, 3, 8, lyric.length).map {
                    view.compoundPaddingLeft + view.layout.getPrimaryHorizontal(it).toInt()
                }
                return edges.zipWithNext { left, right ->
                    fun ink(index: Int) = (index % view.width in left until right) && (Color.alpha(frame[index]) > 64)
                    val top = frame.indices.firstOrNull(::ink) ?: return@zipWithNext null
                    val bottom = frame.indices.last(::ink)
                    (top / view.width + bottom / view.width) / 2
                }
            }

            val rest = frameAt(2400)
            val resting = centers(rest).map { requireNotNull(it) }
            val waiting = if (hideUnsung) listOf(null, null, null) else resting
            assertEquals(waiting, centers(frameAt(499)))
            val first = centers(frameAt(620))
            assertTrue("The first word rises alone", requireNotNull(first[0]) < resting[0])
            assertEquals(waiting.drop(1), first.drop(1))

            val pair = frameAt(1120)
            val second = centers(pair)
            assertTrue("The previous word dips", requireNotNull(second[0]) > resting[0])
            assertTrue("The singing word rises", requireNotNull(second[1]) < resting[1])
            assertEquals(waiting[2], second[2])
            now += 1000
            assertArrayEquals("Pause freezes both words", pair, pixels(view))
            val separation = requireNotNull(second[0]) - requireNotNull(second[1])
            assertTrue("The two words should separate by at least 0.4 em", separation >= view.textSize * .40f)
            val rebound = centers(frameAt(1240))
            assertTrue("The previous word springs up", requireNotNull(rebound[0]) < resting[0])
            assertTrue("The current word springs down", requireNotNull(rebound[1]) > resting[1])
            assertEquals(waiting[2], rebound[2])
            val lastDip = centers(frameAt(1440))
            val lastGap = requireNotNull(lastDip[1]) - requireNotNull(lastDip[0])
            assertTrue("The last counter-swing must still be visible", lastGap >= view.textSize * .08f)
            assertEquals(waiting[2], lastDip[2])

            val third = centers(frameAt(1620))
            assertEquals(resting[0], third[0])
            assertTrue(requireNotNull(third[1]) > resting[1])
            assertTrue(requireNotNull(third[2]) < resting[2])
            assertArrayEquals("Seeking restores the same pose", pair, frameAt(1120))
            assertEquals(waiting, centers(frameAt(499)))
            assertSame(text, view.text)
            assertSame(layout, view.layout)

            val systemScale = ValueAnimator.getDurationScale()
            try {
                setSystemAnimationScale(0f)
                assertEquals(waiting, centers(frameAt(499)))
                assertArrayEquals("Disabled motion keeps all sung words level", rest, frameAt(1620))
            } finally {
                setSystemAnimationScale(systemScale)
            }

            val outOfOrder = line.copy(
                segments = listOf(
                    WordByWordSegment("M", 500, 1000),
                    WordByWordSegment("    M", 1500, 2000),
                    WordByWordSegment("    M", 1000, 1500),
                ),
            )
            show(outOfOrder)
            val reordered = centers(frameAt(1120))
            assertEquals("A later word cannot dip before its onset", waiting[1], reordered[1])
            assertTrue("Pair by singing order", requireNotNull(reordered[0]) > resting[0])
            assertTrue(requireNotNull(reordered[2]) < resting[2])

            show(
                line.copy(
                    text = "M    !    M", segments = listOf(
                        WordByWordSegment("M", 500, 1000),
                        WordByWordSegment("    !", 1000, 1500),
                        WordByWordSegment("    M", 1500, 2000),
                    ),
                ),
            )
            val punctuationRest = centers(frameAt(2400))
            assertEquals("A punctuation mark has no beat", punctuationRest[1], centers(frameAt(1120))[1])
            val afterMark = centers(frameAt(1620))
            assertTrue("The previous lyric still dips", requireNotNull(afterMark[0]) > resting[0])
            assertEquals(punctuationRest[1], afterMark[1])
        }
    }

    @Test fun scalePopInFollowsPlaybackWithOrWithoutHiddenWords() {
        for (hideUnsungWords in listOf(true, false)) {
            val lyric = "MMMM"
            val startMs = 500L
            val line = WordByWordLine(0, 2500, lyric, listOf(WordByWordSegment(lyric, startMs, 2500)))
            val view = FloatingLyricsTextView(context).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(400, 180)
                textSize = 50f
                setTextColor(Color.WHITE)
            }
            var now = 1L
            val clock = PlaybackClock { now }
            val renderer = FloatingLyricsRenderer(
                textViewProvider = { view },
                playbackClock = clock,
                wordByWordLyricsEnabledProvider = { true },
                wordByWordAnimationModeProvider = { WordByWordAnimationMode.fromKey("scale_pop_in") },
                wordByWordHighlightColorProvider = { Color.WHITE },
                glowStyleProvider = { LyricsGlowStyle(enabled = false) },
                hideUnsungWordsProvider = { hideUnsungWords },
            )
            clock.update(startMs - 1, isPlaying = false)
            renderer.parseAndShow("[00:00.00]$lyric", wordByWordLines = listOf(line), emptyText = "")
            view.measure(exact(400), exact(180))
            view.layout(0, 0, 400, 180)
            val text = view.text
            val layout = view.layout

            fun frameAt(positionMs: Long): IntArray {
                clock.update(positionMs, isPlaying = false)
                renderer.tick()
                assertSame(text, view.text)
                assertSame(layout, view.layout)
                return pixels(view)
            }

            fun inkHeight(frame: IntArray): Int {
                val top = frame.indexOfFirst { Color.alpha(it) > 64 }
                if (top == -1) return 0
                val bottom = frame.indexOfLast { Color.alpha(it) > 64 }
                return bottom / view.width - top / view.width + 1
            }

            val before = frameAt(startMs - 1)
            val start = frameAt(startMs)
            val growing = frameAt(startMs + 80)
            val peak = frameAt(startMs + 160)
            val rest = frameAt(startMs + 220)
            if (hideUnsungWords) {
                assertTrue("The unsung word must have no visible ink", before.all { Color.alpha(it) == 0 })
                assertTrue(
                    "The reveal must start at a clearly smaller size",
                    inkHeight(start) in 1 until inkHeight(rest) / 2,
                )
                assertTrue(inkHeight(growing) > inkHeight(start))
            } else {
                assertArrayEquals("The visible word must keep its size at the start", before, start)
                assertArrayEquals(start, rest)
            }
            assertTrue("The word must grow slightly past its resting size", inkHeight(peak) > inkHeight(rest))
            assertArrayEquals(rest, frameAt(2000))
            assertArrayEquals("Seeking back must restore the same frame", growing, frameAt(startMs + 80))
            now += 1000
            assertArrayEquals("A paused word must hold its size", growing, pixels(view))
            assertArrayEquals(before, frameAt(startMs - 1))

            val systemScale = ValueAnimator.getDurationScale()
            try {
                setSystemAnimationScale(0f)
                assertArrayEquals(before, frameAt(startMs - 1))
                assertArrayEquals("With animations off the word appears at its resting size", rest, frameAt(startMs))
            } finally {
                setSystemAnimationScale(systemScale)
            }
        }
    }

    private fun setSystemAnimationScale(scale: Float) {
        ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java,
            "setDurationScale",
            ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale),
        )
    }

    @Test fun hideUnsungWordsFollowsPlaybackEvenOnEllipsizedLines() {
        for (mode in WordByWordAnimationMode.entries) for (ellipsized in listOf(false, true)) {
            val lyric = "AA      MMMMMMMMMM"
            val line = WordByWordLine(
                500, 3500, lyric, listOf(
                    WordByWordSegment("AA", 500, 1100),
                    WordByWordSegment("      MMMMMMMMMM", 1500, 3500),
                ),
            )
            val view = FloatingLyricsTextView(context).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                textSize = 24f
                setTextColor(Color.WHITE)
                setShadowLayer(3f, 3f, 2f, Color.RED)
                if (ellipsized) {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            }
            val clock = PlaybackClock { 0L }
            var hideUnsungWords = false
            val renderer = FloatingLyricsRenderer(
                textViewProvider = { view },
                playbackClock = clock,
                wordByWordLyricsEnabledProvider = { true },
                wordByWordAnimationModeProvider = { mode },
                glowStyleProvider = { LyricsGlowStyle(enabled = mode == WordByWordAnimationMode.SPICY) },
                hideUnsungWordsProvider = { hideUnsungWords },
            )
            fun layoutLyrics() {
                val width = if (ellipsized) {
                    kotlin.math.ceil(view.paint.measureText("AA      MMM")).toInt() +
                        view.compoundPaddingLeft + view.compoundPaddingRight
                } else 500
                view.measure(exact(width), exact(150))
                view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            }
            fun inkAfter(offset: Int): Boolean {
                val x = view.compoundPaddingLeft + view.layout.getPrimaryHorizontal(offset).toInt()
                val image = pixels(view)
                return image.indices.any { it % view.width >= x && Color.alpha(image[it]) > 0 }
            }
            fun seek(positionMs: Long) {
                clock.update(positionMs, isPlaying = false)
                renderer.tick()
            }

            clock.update(700, isPlaying = false)
            renderer.parseAndShow("[00:00.50]$lyric", wordByWordLines = listOf(line), emptyText = "")
            layoutLyrics()
            if (ellipsized) assertTrue("The narrow $mode fixture must truncate the lyric", view.layout.getEllipsisCount(0) > 0)
            assertTrue("Unsung text is visible by default in $mode", inkAfter(lyric.indexOf('M')))
            val startOfSecond = view.compoundPaddingLeft + view.layout.getPrimaryHorizontal(lyric.indexOf('M'))

            hideUnsungWords = true
            clock.update(499, isPlaying = false)
            renderer.refresh(preserveTextAnimation = true)
            layoutLyrics()
            val layout = view.layout
            assertEquals(startOfSecond, view.compoundPaddingLeft + layout.getPrimaryHorizontal(lyric.indexOf('M')))
            assertTrue(
                "The first timed line starts without glyphs or shadows in $mode",
                pixels(view).all { Color.alpha(it) == 0 },
            )

            seek(700)
            assertTrue("The first segment must be visible in $mode", pixels(view).any { Color.alpha(it) > 0 })
            assertFalse("The second segment and its effects are hidden in $mode", inkAfter(lyric.indexOf('M')))
            seek(1500)
            val finalGlyphOffset = if (ellipsized || mode == WordByWordAnimationMode.SCALE_POP_IN) {
                lyric.indexOf('M')
            } else lyric.lastIndex
            assertTrue("The second segment is revealed at its start in $mode", inkAfter(finalGlyphOffset))
            if (!ellipsized && mode == WordByWordAnimationMode.SCALE_POP_IN) {
                seek(1500 + ScalePopIn.DURATION_MS)
                assertTrue("The entire segment is visible after the pop-in", inkAfter(lyric.lastIndex))
            }
            seek(1499)
            assertFalse("Seeking backward hides the segment again in $mode", inkAfter(lyric.indexOf('M')))
            assertSame(layout, view.layout)

            hideUnsungWords = false
            renderer.refresh(preserveTextAnimation = true)
            layoutLyrics()
            assertTrue("Turning off the setting restores upcoming text in $mode", inkAfter(lyric.indexOf('M')))
        }
    }

    private fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    private fun pixels(view: View): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return IntArray(view.width * view.height).also { bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height); bitmap.recycle() }
    }
}
