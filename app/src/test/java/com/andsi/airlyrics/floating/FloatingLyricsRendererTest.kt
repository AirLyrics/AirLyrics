package com.andsi.airlyrics.floating

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.text.style.URLSpan
import com.andsi.airlyrics.core.model.LyricsAttribution
import com.andsi.airlyrics.core.model.LyricsCredit
import com.andsi.airlyrics.lyrics.LyricsAccess
import com.andsi.airlyrics.media.PlaybackClock
import android.graphics.Color
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.text.ChineseText
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class FloatingLyricsRendererTest {
    private val playbackClock = PlaybackClock { 10_000L }
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun scriptMappedTokens_preserveWaitingAndOriginalTiming() {
        ChineseText.installTableForTest(mapOf('愛' to '爱', '說' to '说'))
        val view = TextView(context)
        val renderer = renderer(textView = view, wordByWordEnabled = true)
        renderer.parseAndShow(
            lineLrc = "[00:01.00]爱说",
            wordByWordLines = listOf(
                WordByWordLine(
                    1_000L, 12_000L, "愛說", listOf(
                        WordByWordSegment("愛", 8_000L, 9_000L),
                        WordByWordSegment("說", 10_000L, 11_000L),
                    ),
                ),
            ), emptyText = "empty",
        )
        for (position in listOf(3_000L, 7_999L, 8_000L, 12_001L)) {
            playbackClock.update(position, isPlaying = false)
            renderer.tick()
            assertEquals("爱说", view.text.toString())
            assertTrue("position=$position", view.text.highlightSpans().isEmpty())
        }
        playbackClock.update(8_500L, isPlaying = false)
        renderer.tick()
        val span = view.text.highlightSpans().single()
        assertEquals(0, (view.text as Spanned).getSpanStart(span))
        assertEquals(1, (view.text as Spanned).getSpanEnd(span))
    }

    @Test
    fun scriptMapping_usesWholePhrasesAndValidUnicodeBoundaries() {
        ChineseText.installTableForTest(
            mapOf('著' to '着', '愛' to '爱'),
            phrases = mapOf("著作" to "著作", "愛愛" to "爱爱", "甲乙" to "丙"),
        )
        val cases = listOf(
            Triple("著作爱", listOf("著", "作", "愛"), true),
            Triple("爱，爱😀", listOf("愛", "，", "愛", "😀"), true),
            Triple("丙爱", listOf("甲", "乙", "愛"), false),
            Triple("爱说", listOf("愛"), false),
            Triple("爱😀", listOf("愛", "\uD83D", "\uDE00"), false),
            Triple("爱爱", listOf("愛", "愛"), true),
        )
        for ((display, tokens, reliable) in cases) {
            val view = TextView(context)
            val renderer = renderer(textView = view, wordByWordEnabled = true)
            playbackClock.update(1_500L, isPlaying = false)
            renderer.parseAndShow(
                lineLrc = "[00:01.00]$display",
                wordByWordLines = listOf(
                    WordByWordLine(
                        1_000L, 5_000L,
                        tokens.joinToString(""), tokens.mapIndexed { index, token ->
                            WordByWordSegment(token, 1_000L + (index * 1_000L), 2_000L + (index * 1_000L))
                        },
                    ),
                ), emptyText = "empty",
            )
            assertEquals(display, view.text.toString())
            assertEquals(display, reliable, view.text.highlightSpans().isNotEmpty())
        }
    }

    @Test
    fun spicyUsesMappedScriptTiming() {
        ChineseText.installTableForTest(mapOf('愛' to '爱', '說' to '说'))
        try {
            val view = FloatingLyricsTextView(context)
            val renderer = FloatingLyricsRenderer(
                textViewProvider = { view },
                playbackClock = playbackClock,
                wordByWordLyricsEnabledProvider = { true },
                wordByWordAnimationModeProvider = { WordByWordAnimationMode.SPICY },
            )
            playbackClock.update(8_500L, isPlaying = false)
            renderer.parseAndShow(
                "[00:01.00]爱说", wordByWordLines = listOf(
                    WordByWordLine(
                        1_000L, 12_000L, "愛說", listOf(
                            WordByWordSegment("愛", 8_000L, 9_000L),
                            WordByWordSegment("說", 10_000L, 11_000L),
                        ),
                    ),
                ), emptyText = "",
            )
            val text = view.text as Spanned
            val spans = text.getSpans(0, text.length, SpicyLyricsSpan::class.java)
            assertEquals("爱说", text.toString())
            assertEquals(listOf(8_000L, 10_000L), spans.map { it.timing.startMs })
            assertEquals(listOf(0, 1), spans.map { text.getSpanStart(it) })
        } finally {
            ChineseText.resetForTest()
        }
    }

    @Test
    fun spicyTranslationUsesItsOwnTiming() {
        val view = FloatingLyricsTextView(context)
        var contentMode = LyricsContentDisplayMode.TRANSLATION_ONLY
        val renderer = FloatingLyricsRenderer(
            textViewProvider = { view },
            playbackClock = playbackClock,
            contentModeProvider = { contentMode },
            wordByWordLyricsEnabledProvider = { true },
            wordByWordAnimationModeProvider = { WordByWordAnimationMode.SPICY },
        )
        playbackClock.update(1_500L, isPlaying = false)
        renderer.parseAndShow(
            "[00:01.00]Hello", translatedLrc = "[00:01.00]你好",
            wordByWordLines = listOf(
                WordByWordLine(
                    1_000L, 5_000L, "Hello",
                    listOf(WordByWordSegment("Hello", 1_000L, 1_800L)),
                    translatedText = "你好",
                    translatedSegments = listOf(WordByWordSegment("你好", 3_000L, 3_800L)),
                ),
            ), emptyText = "",
        )

        fun timings(expected: String): List<Pair<Long, Long>> {
            val text = view.text as Spanned
            assertEquals(expected, text.toString())
            return text.getSpans(0, text.length, SpicyLyricsSpan::class.java)
                .sortedBy(text::getSpanStart)
                .map { it.timing.startMs to it.timing.endMs }
        }

        assertEquals(listOf(3_000L to 3_800L), timings("你好"))
        contentMode = LyricsContentDisplayMode.fromKey("translation_with_original")
        renderer.tick()
        assertEquals(listOf(3_000L to 3_800L, 1_000L to 1_800L), timings("你好\nHello"))
    }

    @Test
    fun spicyCacheSeparatesIdenticalOriginalAndTranslationTextWithDifferentTiming() {
        val view = FloatingLyricsTextView(context)
        val renderer = FloatingLyricsRenderer(
            textViewProvider = { view },
            playbackClock = playbackClock,
            wordByWordLyricsEnabledProvider = { true },
            wordByWordAnimationModeProvider = { WordByWordAnimationMode.SPICY },
        )
        val line = WordByWordLine(
            1_000L, 5_000L, "Hello",
            listOf(WordByWordSegment("Hello", 1_000L, 1_800L)),
            translatedText = "Hello",
            translatedSegments = listOf(WordByWordSegment("Hello", 3_000L, 3_800L)),
        )
        playbackClock.update(1_500L, isPlaying = false)
        renderer.parseAndShow("[00:01.00]Hello", wordByWordLines = listOf(line), emptyText = "")
        // Exercise the render cache directly: the LRC parser deduplicates identical translations.
        val render = FloatingLyricsRenderer::class.java.getDeclaredMethod(
            "wordByWordLineSpan", WordByWordLine::class.java, String::class.java,
            Long::class.javaPrimitiveType, List::class.java,
        ).apply { isAccessible = true }
        fun timing(segments: List<WordByWordSegment>): SpicyTiming {
            val text = render.invoke(renderer, line, "Hello", 1_500L, segments) as Spanned
            return text.getSpans(0, text.length, SpicyLyricsSpan::class.java).single().timing
        }
        assertEquals(1_000L, timing(line.segments).startMs)
        assertEquals(3_000L, timing(line.translatedSegments).startMs)
        assertEquals(1_000L, timing(line.segments).startMs)
    }

    @Test
    fun setLyricsOffset_reportsChangesAndNeverReturnsANegativePosition() {
        val renderer = renderer()
        playbackClock.update(positionMs = 1_000L, isPlaying = false)

        assertTrue(renderer.setLyricsOffset(500L))
        assertEquals(1_500L, renderer.getEstimatedPositionMs())
        assertFalse(renderer.setLyricsOffset(500L))

        assertTrue(renderer.setLyricsOffset(-2_000L))
        assertEquals(0L, renderer.getEstimatedPositionMs())
    }

    @Test
    fun parseAndTick_renderConfiguredPlainContentAndNeighborLines() {
        val textView = TextView(context)
        val renderer = renderer(
            textView = textView,
            contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            lineMode = LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT,
        )
        renderer.parseAndShow(
            lineLrc = "[00:01.00]first\n[00:02.00]second\n[00:03.00]third",
            translatedLrc = "[00:01.00]第一句\n[00:02.00]第二句\n[00:03.00]第三句",
            emptyText = "empty",
        )

        playbackClock.update(positionMs = 2_100L, isPlaying = false)
        renderer.tick()

        assertEquals("first\n第一句\nsecond\n第二句\nthird\n第三句", textView.text.toString())
    }

    @Test
    fun interludeCountdown_comparesDistinctLyricStartsAndKeepsNeighborLines() {
        val view = TextView(context)
        var settings = LyricsInterludeSettings(enabled = true, minimumIntervalSeconds = 7)
        val renderer = renderer(textView = view, lineMode = LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT) { settings }
        playbackClock.update(positionMs = 4_999L, isPlaying = false)
        renderer.parseAndShow(
            lineLrc = """
                [ti:Song]
                [00:01.000]First
                [00:07.999]Middle
                [00:07.999]Middle
                [00:10.000]
                [00:14.999]Next
            """.trimIndent(),
            emptyText = "empty",
        )

        assertFalse(view.text.contains("•••"))

        settings = settings.copy(minimumIntervalSeconds = 5)
        renderer.refresh()
        assertEquals("First\n•••\nMiddle", view.text.toString())

        settings = settings.copy(minimumIntervalSeconds = 7)
        playbackClock.update(positionMs = 11_998L, isPlaying = false)
        renderer.tick()
        assertFalse(view.text.contains("•••"))

        playbackClock.update(positionMs = 11_999L, isPlaying = false)
        renderer.tick()
        assertEquals("Middle\n•••\nNext", view.text.toString())

        playbackClock.update(positionMs = 14_999L, isPlaying = false)
        renderer.tick()
        assertEquals("Next", view.text.toString())
    }

    @Test
    fun interludeSync_usesTheSameOffsetAtEntryAndBetweenDots() {
        val renderer = renderer { LyricsInterludeSettings(enabled = true, minimumIntervalSeconds = 7) }
        renderer.setLyricsOffset(10L)
        renderer.parseAndShow("[00:01.00]First\n[00:08.00]Second", emptyText = "empty")

        playbackClock.update(positionMs = 4_989L, isPlaying = true)
        assertEquals(1L, renderer.nextSyncDelayMs(300L))

        playbackClock.update(positionMs = 5_989L, isPlaying = true)
        assertEquals(1L, renderer.nextSyncDelayMs(300L))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun interludeDots_riseAndBrightenThroughEachCountdownStep() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            var requestedFrames = 0
            val view = object : TextView(controller.get()) {
                override fun postInvalidateOnAnimation() {
                    requestedFrames++
                    super.postInvalidateOnAnimation()
                }
            }
            controller.get().setContentView(view)
            controller.visible()
            val renderer = renderer(textView = view) { LyricsInterludeSettings(enabled = true) }
            playbackClock.update(0L, isPlaying = true)
            renderer.parseAndShow("[00:09.00]First lyric", emptyText = "empty")

            fun frameAt(positionMs: Long): List<DrawnDot> {
                playbackClock.update(positionMs, isPlaying = true)
                renderer.tick()
                return view.drawnDots()
            }

            val opening = frameAt(0L)
            assertEquals(3, opening.size)
            val baseline = opening.map { it.y }
            assertEquals(1, baseline.distinct().size)

            for ((index, stepMs) in listOf(0L, 3_000L, 6_000L).withIndex()) {
                val start = frameAt(stepMs)
                assertEquals(baseline, start.map { it.y })
                val early = frameAt(stepMs + 600L)[index]
                val framesBeforeMiddle = requestedFrames
                val middle = frameAt(stepMs + 1_500L)
                val middleDot = middle[index]
                assertTrue(
                    "The dot should keep rising and brightening through its turn. Early $early, middle $middleDot",
                    (middleDot.y < early.y) && (middleDot.alpha > early.alpha),
                )
                assertTrue(
                    "The dot should already be rising while it is still dim",
                    (early.y < start[index].y) && (early.alpha > start[index].alpha),
                )
                assertEquals(
                    "Other dots should stay at their current height and brightness",
                    start.filterIndexed { dot, _ -> dot != index },
                    middle.filterIndexed { dot, _ -> dot != index },
                )
                assertTrue("The active dot should request more frames at its midpoint", requestedFrames > framesBeforeMiddle)

                val framesBeforePause = requestedFrames
                playbackClock.pause()
                assertEquals(middle, view.drawnDots())
                assertEquals("Pausing should stop requesting animation frames", framesBeforePause, requestedFrames)

                val late = frameAt(stepMs + 2_250L)[index]
                assertTrue(
                    "The dot should continue its gradual lift and fill",
                    (late.y < middleDot.y) && (late.alpha > middleDot.alpha),
                )
                val landing = frameAt(stepMs + 2_999L)[index]
                assertEquals("The dot should settle at the end of its turn", baseline[index], landing.y, 0.01f)
                assertTrue("The dot should end fully lit", landing.alpha > late.alpha)
            }

            playbackClock.update(9_000L, isPlaying = true)
            renderer.tick()
            assertEquals("First lyric", view.text.toString())
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun interludeDots_drawLargerCirclesAndStayLevelWhenSystemAnimationsAreOff() {
        val view = TextView(context)
        val renderer = renderer(textView = view) { LyricsInterludeSettings(enabled = true) }
        val scale = ValueAnimator.getDurationScale()
        try {
            setAnimationScale(0f)
            renderer.parseAndShow("[00:09.00]First lyric", emptyText = "empty")
            val opening = view.drawnDots()
            assertEquals(3, opening.size)
            assertTrue(
                "Dot diameter should be at least a third of the text size",
                opening.all { (2f * it.radius) >= (view.textSize / 3f) },
            )
            for (index in 1 until opening.size) {
                val left = opening[index - 1]
                val right = opening[index]
                assertTrue("Adjacent dots should stay separate", left.x + left.radius < right.x - right.radius)
            }
            assertTrue(
                "The last dot should fit in the measured span",
                opening.last().x + opening.last().radius <= view.layout.getLineRight(0),
            )

            playbackClock.update(3_250L, isPlaying = false)
            renderer.tick()
            val later = view.drawnDots()
            assertEquals(opening.map { it.y }, later.map { it.y })
            assertTrue("Countdown should still light up the next dot", later[1].alpha > opening[1].alpha)
            assertEquals(opening[2].alpha, later[2].alpha)
        } finally {
            setAnimationScale(scale)
        }
    }

    @Test
    fun translationOnly_doesNotLeakWordByWordOriginalText() {
        val textView = TextView(context)
        val renderer = renderer(
            textView = textView,
            contentMode = LyricsContentDisplayMode.TRANSLATION_ONLY,
            wordByWordEnabled = true,
        )
        playbackClock.update(positionMs = 1_500L, isPlaying = false)

        renderer.parseAndShow(
            lineLrc = "[00:01.00]Hello",
            translatedLrc = "[00:01.00]你好",
            wordByWordLines = listOf(timedLine("Hello")),
            emptyText = "empty",
        )

        assertTrue(renderer.isWordByWordActive())
        assertEquals("你好", textView.text.toString())
        assertTrue(textView.text.highlightSpans().isEmpty())
    }

    @Test
    fun mixedLyricsKeepTheLineWithoutSimulatedWordProgress() {
        val view = TextView(context)
        val renderer = renderer(textView = view, wordByWordEnabled = true)
        playbackClock.update(positionMs = 3_500L, isPlaying = false)
        renderer.parseAndShow(
            lineLrc = "[00:01.00]Hello\n[00:03.00]Wait",
            translatedLrc = null,
            wordByWordLines = listOf(timedLine("Hello"), WordByWordLine(3000, 4000, "Wait", isLineOnly = true)),
            emptyText = "empty",
        )
        assertEquals("Wait", view.text.toString())
        assertTrue(view.text.highlightSpans().none { it.foregroundColor == Color.MAGENTA })
    }

    @Test
    fun matchingWordByWordLine_highlightsOnlyCurrentOriginalAndKeepsTranslation() {
        val textView = TextView(context).apply { setTextColor(Color.WHITE) }
        val renderer = renderer(
            textView = textView,
            contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            wordByWordEnabled = true,
            highlightColor = Color.MAGENTA,
        )
        playbackClock.update(positionMs = 1_500L, isPlaying = false)

        renderer.parseAndShow(
            lineLrc = "[00:01.00]Hello",
            translatedLrc = "[00:01.00]你好",
            wordByWordLines = listOf(timedLine("Hello")),
            emptyText = "empty",
        )

        assertEquals("Hello\n你好", textView.text.toString())
        val text = textView.text as Spanned
        val completedSpan = text.highlightSpans()
            .first { it.foregroundColor == Color.MAGENTA }
        assertEquals(0, text.getSpanStart(completedSpan))
        assertEquals(2, text.getSpanEnd(completedSpan))
        assertTrue(text.highlightSpans().all { text.getSpanEnd(it) <= "Hello".length })
    }

    @Test
    fun translatedDuplicatePair_highlightsTheSimplifiedLine() {
        ChineseText.installTableForTest(mapOf('蘇' to '苏', '說' to '说'))
        val textView = TextView(context).apply { setTextColor(Color.WHITE) }
        val renderer = renderer(
            textView = textView,
            contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            wordByWordEnabled = true,
            highlightColor = Color.MAGENTA,
        )
        playbackClock.update(positionMs = 1_500L, isPlaying = false)

        val translated = "苏三说"
        val line = WordByWordLine(
            startMs = 1_000L,
            endMs = 2_000L,
            text = "蘇三說",
            segments = listOf(WordByWordSegment("蘇三說", 1_000L, 2_000L)),
            translatedText = translated,
            translatedSegments = translated.mapIndexed { index, character ->
                val start = 1_000L + 1_000L * index / translated.length
                WordByWordSegment(character.toString(), start, start + 333L)
            },
        )

        renderer.parseAndShow(
            lineLrc = "[00:01.00]蘇三說",
            translatedLrc = "[00:01.00]苏三说",
            wordByWordLines = listOf(line),
            emptyText = "empty",
        )

        assertEquals("苏三说", textView.text.toString())
        val text = textView.text as Spanned
        val spans = text.highlightSpans()
        assertTrue(spans.isNotEmpty())
        assertTrue(spans.all { text.getSpanEnd(it) <= translated.length })
    }

    @Test
    fun twoLineMode_highlightsTheTranslationLine() {
        ChineseText.installTableForTest(mapOf('蘇' to '苏', '說' to '说'))
        val textView = TextView(context).apply { setTextColor(Color.WHITE) }
        val renderer = renderer(
            textView = textView,
            contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            wordByWordEnabled = true,
            highlightColor = Color.MAGENTA,
            scriptPreference = LyricsScriptPreference.NONE,
        )
        playbackClock.update(positionMs = 1_500L, isPlaying = false)

        val translated = "苏三说"
        val line = WordByWordLine(
            startMs = 1_000L,
            endMs = 2_000L,
            text = "蘇三說",
            segments = listOf(WordByWordSegment("蘇三說", 1_000L, 2_000L)),
            translatedText = translated,
            translatedSegments = translated.mapIndexed { index, character ->
                val start = 1_000L + 1_000L * index / translated.length
                WordByWordSegment(character.toString(), start, start + 333L)
            },
        )

        renderer.parseAndShow(
            lineLrc = "[00:01.00]蘇三說",
            translatedLrc = "[00:01.00]苏三说",
            wordByWordLines = listOf(line),
            emptyText = "empty",
        )

        assertEquals("蘇三說\n苏三说", textView.text.toString())
        val text = textView.text as Spanned
        val lineStart = "蘇三說".length + 1
        assertTrue(text.highlightSpans().any { text.getSpanStart(it) >= lineStart })
    }

    @Test
    fun aLineWithoutTranslation_staysTraditional() {
        ChineseText.installTableForTest(mapOf('蘇' to '苏', '說' to '说'))
        val textView = TextView(context).apply { setTextColor(Color.WHITE) }
        val renderer = renderer(
            textView = textView,
            contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            wordByWordEnabled = true,
            highlightColor = Color.MAGENTA,
        )
        playbackClock.update(positionMs = 1_500L, isPlaying = false)

        val line = WordByWordLine(
            startMs = 1_000L,
            endMs = 2_000L,
            text = "蘇三說",
            segments = listOf(
                WordByWordSegment("蘇", 1_000L, 1_333L),
                WordByWordSegment("三", 1_333L, 1_666L),
                WordByWordSegment("說", 1_666L, 2_000L),
            ),
        )

        renderer.parseAndShow(
            lineLrc = "[00:01.00]蘇三說",
            translatedLrc = null,
            wordByWordLines = listOf(line),
            emptyText = "empty",
        )

        assertEquals("蘇三說", textView.text.toString())
    }

    @Test
    fun mismatchedWordByWordLine_fallsBackToUnhighlightedPlainLyrics() {
        val textView = TextView(context)
        val renderer = renderer(textView = textView, wordByWordEnabled = true)
        playbackClock.update(positionMs = 1_500L, isPlaying = false)

        renderer.parseAndShow(
            lineLrc = "[00:01.00]Hello",
            wordByWordLines = listOf(timedLine("Unrelated words")),
            emptyText = "empty",
        )

        assertEquals("Hello", textView.text.toString())
        assertTrue(textView.text.highlightSpans().isEmpty())
    }

    @Test
    fun wordByWordOnlyPayload_stillRendersWhenPlainLrcHasNoTimedLines() {
        val textView = TextView(context)
        val renderer = renderer(textView = textView, wordByWordEnabled = true)
        playbackClock.update(positionMs = 1_500L, isPlaying = false)

        renderer.parseAndShow(
            lineLrc = "not a timed lyric",
            wordByWordLines = listOf(timedLine("Standalone")),
            emptyText = "empty",
        )

        assertEquals("Standalone", textView.text.toString())
        assertTrue(textView.text.highlightSpans().isNotEmpty())
    }

    @Test
    fun parseAndShow_reportsWhetherParsedContentContainsUsableLyrics() {
        val view = TextView(context)
        val renderer = renderer(textView = view, wordByWordEnabled = true)

        assertEquals(
            ParsedLyricsAvailability.EMPTY,
            renderer.parseAndShow("[ar:Artist]", emptyText = "empty"),
        )
        renderer.tick()
        assertEquals("empty", view.text.toString())
        renderer.refresh()
        assertEquals("empty", view.text.toString())
        assertEquals(
            ParsedLyricsAvailability.AVAILABLE,
            renderer.parseAndShow(
                lineLrc = "",
                translatedLrc = "[00:01.00]translation",
                emptyText = "empty",
            ),
        )
        assertEquals(
            ParsedLyricsAvailability.AVAILABLE,
            renderer.parseAndShow(
                lineLrc = "not timed",
                wordByWordLines = listOf(timedLine("Standalone")),
                emptyText = "empty",
            ),
        )
    }

    @Test
    fun seekingAcrossAnExplicitBlankAndBackToTheIntroKeepsTheActiveLine() {
        val view = TextView(context)
        val lyrics = "[00:01.00]First\n[00:02.00]\n[00:03.00]Last"
        val renderer = renderer(textView = view, wordByWordEnabled = true)
        playbackClock.update(positionMs = 3_100L, isPlaying = false)
        renderer.parseAndShow(lyrics, wordByWordLines = listOf(timedLine("First")), emptyText = "empty")
        assertEquals("Last", view.text.toString())
        playbackClock.update(positionMs = 2_100L, isPlaying = false)
        renderer.tick()
        assertEquals("", view.text.toString())
        renderer.refresh()
        assertEquals("", view.text.toString())
        playbackClock.update(positionMs = 0L, isPlaying = false)
        renderer.tick()
        assertEquals("First", view.text.toString())
    }

    @Test
    fun statusMessage_survivesTextViewReplacementUntilClear() {
        var currentView: TextView? = TextView(context)
        val renderer = FloatingLyricsRenderer(textViewProvider = { currentView }, playbackClock = playbackClock)

        renderer.show("lyrics unavailable")
        val restoredMessageView = TextView(context)
        currentView = restoredMessageView
        renderer.refresh()

        assertEquals("lyrics unavailable", restoredMessageView.text.toString())

        renderer.clear()
        val clearedView = TextView(context)
        currentView = clearedView
        renderer.refresh()

        assertEquals("", clearedView.text.toString())
    }

    @Test
    fun refreshAndClear_preservePlaybackPositionAndOffsetForReplacementLyrics() {
        val textView = TextView(context)
        val renderer = renderer(textView = textView)
        playbackClock.update(positionMs = 1_500L, isPlaying = false)
        renderer.parseAndShow("[00:01.00]line", emptyText = "empty")
        assertEquals("line", textView.text.toString())

        renderer.show("manual")
        renderer.refresh()
        assertEquals("manual", textView.text.toString())

        renderer.setLyricsOffset(500L)
        renderer.clear()
        assertEquals(2_000L, renderer.getEstimatedPositionMs())
        assertFalse(renderer.isWordByWordActive())
        assertEquals(1f, textView.alpha)
        assertEquals(0f, textView.translationY)
        assertEquals(1f, textView.scaleX)
        assertEquals(1f, textView.scaleY)

        renderer.parseAndShow("[00:01.00]early\n[00:02.00]replacement", emptyText = "empty")
        assertEquals("replacement", textView.text.toString())
    }

    @Test
    fun softFadeLineSwitch_keepsFloatingBubbleTransformAtRest() {
        val textView = RecordingAnimationView(context)
        val renderer = renderer(
            textView = textView,
            switchAnimationMode = LyricsSwitchAnimationMode.FADE,
        )
        playbackClock.update(positionMs = 1_100L, isPlaying = false)
        renderer.parseAndShow(
            lineLrc = "[00:01.00]first\n[00:02.00]second",
            emptyText = "empty",
        )

        playbackClock.update(positionMs = 2_100L, isPlaying = false)
        renderer.tick()

        assertEquals("second", textView.text.toString())
        assertEquals(1, textView.animationDurations.size)
        assertTrue(textView.animationDurations.single() > 0L)
        assertEquals(0f, textView.contentAlpha)
        assertEquals(1f, textView.alpha)
        assertEquals(0f, textView.translationY)
        assertEquals(1f, textView.scaleX)
        assertEquals(1f, textView.scaleY)
    }

    @Test fun displaysLinkedAttributionAndClearsExpiredPayload() {
        val view = TextView(context)
        val renderer = renderer(textView = view)
        val access = LyricsAccess(
            0, Long.MAX_VALUE, "key",
            LyricsAttribution("Spicy Lyrics", listOf(LyricsCredit("Maker", "https://example.com/maker"))),
        )
        renderer.setLyricsAccess(access)
        renderer.parseAndShow("[00:01.00]Test", emptyText = "empty")
        assertEquals("Test\nSpicy Lyrics · Maker", view.text.toString())
        assertEquals("https://example.com/maker", (view.text as Spanned).getSpans(0, view.text.length, URLSpan::class.java).single().url)
        renderer.setLyricsAccess(access.copy(expiresAtMs = 1))
        renderer.tick()
        assertFalse(view.text.contains("Test"))
        assertFalse(view.text.contains("Maker"))
        renderer.refresh()
        assertFalse(view.text.contains("Test"))
    }
    @Test fun unisonCreditLinksAreClearedWhenTheSameLineReloadsFromAnotherSource() {
        val view = TextView(context)
        val renderer = renderer(textView = view)
        val songUrl = "https://unison.betterlyrics.org/song/testVideoId"
        val curatorUrl = "https://unison.betterlyrics.org/curator/contributor"
        val attribution = LyricsAttribution(
            provider = "Lyrics from Unison",
            credits = listOf(LyricsCredit("Contributor", curatorUrl)),
            providerUrl = songUrl,
        )
        renderer.setLyricsAccess(null, attribution)
        renderer.parseAndShow("[00:01.00]Test", emptyText = "empty")
        val credited = view.text as Spanned
        assertEquals("Test\nLyrics from Unison · Contributor", credited.toString())
        assertEquals(
            setOf(songUrl, curatorUrl),
            credited.getSpans(0, credited.length, URLSpan::class.java).map { it.url }.toSet(),
        )

        renderer.setLyricsAccess(null)
        renderer.parseAndShow("[00:01.00]Test", emptyText = "empty")
        assertEquals("Test", view.text.toString())
    }

    @Test fun backgroundDoesNotReplaceLeadOrBecomeTranslation() {
        val view = TextView(context)
        val renderer = renderer(textView = view, wordByWordEnabled = true)
        playbackClock.update(1500, isPlaying = false)
        renderer.parseAndShow(
            "[00:01.00]Lead", wordByWordLines = listOf(
                WordByWordLine(1000, 3000, "Lead", listOf(WordByWordSegment("Lead", 1000, 3000))),
                WordByWordLine(1200, 2000, "Background", listOf(WordByWordSegment("Background", 1200, 2000)), isBackground = true),
            ), emptyText = "empty",
        )
        assertTrue(view.text.contains("Lead"))
        assertTrue(view.text.contains("Background"))
        playbackClock.update(2200, isPlaying = false)
        renderer.tick()
        assertTrue(view.text.contains("Lead"))
        assertFalse(view.text.contains("Background"))
    }

    private data class DrawnDot(val x: Float, val y: Float, val radius: Float, val alpha: Int)

    @Test
    fun identicalWordsUseFirstEqualDistanceThenPreferThePlaybackWindowAfterAnIncompatibleNearest() {
        val view = TextView(context)
        val renderer = renderer(textView = view, wordByWordEnabled = true)
        fun words(start: Long, text: String = "abcd") = WordByWordLine(
            start, start + 1000, text, listOf(WordByWordSegment(text, start, start + 1000)),
        )
        fun completedAt(position: Long): Int {
            playbackClock.update(position, false)
            renderer.tick()
            assertEquals("abcd", view.text.toString())
            val text = view.text as Spanned
            return text.getSpanEnd(text.highlightSpans().single { it.foregroundColor == Color.MAGENTA })
        }

        playbackClock.update(2400, false)
        renderer.parseAndShow("[00:02.00]abcd", wordByWordLines = listOf(words(1900), words(2100)), emptyText = "")
        assertEquals(2, completedAt(2400))
        renderer.parseAndShow(
            "[00:02.00]abcd",
            wordByWordLines = listOf(words(2000, "xxxx"), words(2100), words(3000)),
            emptyText = "",
        )
        assertEquals(3, completedAt(3900))
        assertEquals(1, completedAt(2350))
        assertEquals(4, completedAt(6000))
    }

    private fun TextView.drawnDots(): List<DrawnDot> {
        measure(
            View.MeasureSpec.makeMeasureSpec(96, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        layout(0, 0, measuredWidth, measuredHeight)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val dots = mutableListOf<DrawnDot>()
        try {
            draw(
                object : Canvas(bitmap) {
                    override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) {
                        dots += DrawnDot(cx, cy, radius, paint.alpha)
                    }
                },
            )
        } finally {
            bitmap.recycle()
        }
        return dots
    }

    private fun setAnimationScale(scale: Float) {
        ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java, "setDurationScale",
            ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale),
        )
    }

    private class RecordingAnimationView(context: Context) : TextView(context), LyricsTextAnimationTarget {
        var contentAlpha = 1f
        val animationDurations = mutableListOf<Long>()

        override fun cancelLyricsTextAnimation() = Unit
        override fun setLyricsTextAlpha(alpha: Float) {
            contentAlpha = alpha
        }
        override fun animateLyricsTextToRest(durationMs: Long, interpolator: TimeInterpolator) {
            animationDurations += durationMs
        }
    }

    private fun renderer(
        textView: TextView? = null,
        contentMode: LyricsContentDisplayMode = LyricsContentDisplayMode.ORIGINAL_ONLY,
        lineMode: LyricsLineDisplayMode = LyricsLineDisplayMode.CURRENT_ONLY,
        switchAnimationMode: LyricsSwitchAnimationMode = LyricsSwitchAnimationMode.NONE,
        wordByWordEnabled: Boolean = false,
        highlightColor: Int = Color.MAGENTA,
        scriptPreference: LyricsScriptPreference = LyricsScriptPreference.SIMPLIFIED,
        interludeSettings: () -> LyricsInterludeSettings = { LyricsInterludeSettings() },
    ): FloatingLyricsRenderer {
        return FloatingLyricsRenderer(
            textViewProvider = { textView },
            playbackClock = playbackClock,
            contentModeProvider = { contentMode },
            lineModeProvider = { lineMode },
            switchAnimationModeProvider = { switchAnimationMode },
            wordByWordLyricsEnabledProvider = { wordByWordEnabled },
            wordByWordHighlightColorProvider = { highlightColor },
            scriptPreferenceProvider = { scriptPreference },
            noTranslationTextProvider = { "no translation" },
            interludeSettingsProvider = interludeSettings,
        )
    }

    private fun timedLine(text: String): WordByWordLine {
        return WordByWordLine(
            startMs = 1_000L,
            endMs = 2_000L,
            text = text,
            segments = listOf(WordByWordSegment(text, 1_000L, 2_000L)),
        )
    }

    private fun CharSequence.highlightSpans(): Array<ForegroundColorSpan> {
        return (this as? Spanned)
            ?.getSpans(0, length, ForegroundColorSpan::class.java)
            ?: emptyArray()
    }

    @Test
    fun candidateBoundsTiesAndFallbackSurviveSeekOffsetAndReplacement() {
        val view = TextView(context)
        val renderer = renderer(textView = view, wordByWordEnabled = true)
        fun words(start: Long, duration: Long = 1000L, text: String = "abcd") = WordByWordLine(
            start, start + duration, text, listOf(WordByWordSegment(text, start, start + duration)),
        )
        fun load(vararg lines: WordByWordLine) {
            renderer.parseAndShow("[00:05.00]abcd", wordByWordLines = lines.toList(), emptyText = "")
        }
        fun completed(position: Long): Int {
            playbackClock.update(position, false)
            renderer.tick()
            assertEquals("abcd", view.text.toString())
            val span = view.text.highlightSpans().singleOrNull { it.foregroundColor == Color.MAGENTA }
            return if (span == null) 0 else (view.text as Spanned).getSpanEnd(span)
        }

        playbackClock.update(5500, false)
        load(words(2500, 4000))
        assertEquals(3, completed(5500))
        load(words(2499, 4000))
        assertEquals(0, completed(5500))
        load(words(7500))
        assertEquals(2, completed(8000))
        assertEquals(4, completed(9200))
        assertEquals(0, completed(9201))
        load(words(7501))
        assertEquals(0, completed(8000))
        load(words(6500))
        assertEquals(4, completed(9500))
        load(words(6501))
        assertEquals(0, completed(9500))
        load(words(4880), words(7000))
        assertEquals(4, completed(7500))
        load(words(4879), words(7000))
        assertEquals(2, completed(7500))
        assertEquals(4, completed(6649))
        assertEquals(0, completed(6650))
        renderer.setLyricsOffset(850)
        assertEquals(2, completed(6650))
        renderer.setLyricsOffset(0)
        renderer.clear()
        load(words(5000, text = "xxxx"), words(5000), words(5000, 2000))
        assertEquals(2, completed(5500))
        load(words(5100), words(4900), words(9000))
        assertEquals(1, completed(5500))
        load(words(Long.MIN_VALUE + 5000), words(5000), words(Long.MAX_VALUE - 1000))
        assertEquals(4, completed(5500))
        load(words(5000))
        assertEquals(2, completed(5500))
    }

    @Test
    fun sameWordsRecheckTimingHighlightAndMutableSpanMembership() {
        val view = FloatingLyricsTextView(context)
        var color = Color.GREEN
        val renderer = FloatingLyricsRenderer(
            { view },
            playbackClock,
            wordByWordLyricsEnabledProvider = { true },
            wordByWordAnimationModeProvider = { WordByWordAnimationMode.SPICY },
            wordByWordHighlightColorProvider = { color },
        )
        playbackClock.update(1200L, false)
        fun load(start: Long) {
            val segments = listOf(WordByWordSegment("a", start, start + 300), WordByWordSegment("b", start + 300, start + 600))
            renderer.parseAndShow(
                "[00:01.00]a b",
                wordByWordLines = listOf(WordByWordLine(1000, 2000, "a b", segments)),
                emptyText = "",
            )
        }
        fun spans() = (view.text as Spanned).getSpans(0, view.text.length, SpicyLyricsSpan::class.java)

        load(1000)
        renderer.tick()
        assertEquals(1000L, spans().first().timing.startMs)
        color = Color.RED
        renderer.tick()
        assertTrue(spans().all { it.highlight == color })
        view.setText(view.text, TextView.BufferType.SPANNABLE)
        val mutable = view.text as android.text.Spannable
        spans().forEach(mutable::removeSpan)
        renderer.updateSpicyPlayback()
        val plain = view.compoundPaddingLeft
        renderer.tick()
        assertTrue(view.compoundPaddingLeft > plain)
        assertEquals(2, spans().size)
        renderer.clear()
        load(1100)
        renderer.tick()
        assertEquals(1100L, spans().first().timing.startMs)
    }

    @Test
    fun classicTimingsFollowSegmentEditsAndDoNotShareMutableDrawingState() {
        val view = FloatingLyricsTextView(context)
        val renderer = FloatingLyricsRenderer({ view }, playbackClock, wordByWordLyricsEnabledProvider = { true })
        val segments = mutableListOf(WordByWordSegment("a", 1000, 1300), WordByWordSegment("b", 1300, 1600))
        playbackClock.update(1150L, false)
        renderer.parseAndShow(
            "[00:01.00]ab",
            wordByWordLines = listOf(WordByWordLine(1000, 1600, "ab", segments)),
            emptyText = "",
        )
        fun first() = (view.text as Spanned).getSpans(0, 2, SpicyLyricsSpan::class.java).first()
        val old = first()
        old.hidden = true
        renderer.refresh(preserveTextAnimation = true)
        assertFalse(first().hidden)
        assertEquals(old.timing, first().timing)
        segments[0] = segments[0].copy(endMs = 1200)
        renderer.tick()
        assertEquals(1200L, first().timing.endMs)
        assertEquals(1300L, old.timing.endMs)
    }

    @Test
    fun duplicateStartUsesLastNeighborAndEmptyReloadClearsWordOnlyCountdown() {
        val view = TextView(context)
        val renderer = renderer(
            textView = view,
            lineMode = LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT,
            wordByWordEnabled = true,
        ) { LyricsInterludeSettings(enabled = true, minimumIntervalSeconds = 5) }
        playbackClock.update(6_000L, false)
        val lrc = "[00:01.00]first\n[00:08.00]other\n[00:08.00]last"
        renderer.parseAndShow(lrc, emptyText = "empty")
        assertEquals("first\n•••\nlast", view.text.toString())
        fun word(start: Long, text: String) =
            WordByWordLine(start, start + 500, text, listOf(WordByWordSegment(text, start, start + 500)))
        val words = listOf(word(1000, "lead"), word(8000, "other"), word(8000, "end"))
        renderer.parseAndShow("", wordByWordLines = words, emptyText = "empty")
        assertEquals("lead\n•••\nend", view.text.toString())
        assertEquals(ParsedLyricsAvailability.EMPTY, renderer.parseAndShow("", emptyText = "empty"))
        renderer.tick()
        renderer.refresh()
        assertEquals("empty", view.text.toString())
    }
}
