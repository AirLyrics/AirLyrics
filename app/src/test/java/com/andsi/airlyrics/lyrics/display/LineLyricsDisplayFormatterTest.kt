package com.andsi.airlyrics.lyrics.display

import com.andsi.airlyrics.lyrics.parser.LrcLine
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Test

class LineLyricsDisplayFormatterTest {
    private val plainLines = listOf(
        LrcLine(timeMs = 1_000L, text = "first", translation = "第一句"),
        LrcLine(timeMs = 2_000L, text = "second", translation = "第二句"),
        LrcLine(timeMs = 3_000L, text = "third", translation = null),
    )

    @Test
    fun timedRangesSkipEqualTimestampsAndKeepExplicitBlankEnds() {
        val lines = listOf(
            LrcLine(1000, "Again", "再一次"), LrcLine(1000, "Same time"),
            LrcLine(2000, ""), LrcLine(3000, "Last"),
        )
        val rendered = LineLyricsDisplayFormatter.formatWithTiming(
            lines, 0,
            LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
            lineMode = LyricsLineDisplayMode.CURRENT_AND_NEXT,
        )
        assertEquals(
            listOf("Again", "再一次", "Same time"),
            rendered.ranges.map { rendered.text.substring(it.start, it.end) },
        )
        assertEquals(listOf(2000L, 2000L, 2000L), rendered.ranges.map { it.endMs })
        val last = LineLyricsDisplayFormatter.formatWithTiming(
            lines, 3,
            LyricsContentDisplayMode.ORIGINAL_ONLY, lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
        )
        assertEquals(8000L, last.ranges.single().endMs)
        val missingTranslation = LineLyricsDisplayFormatter.formatWithTiming(
            lines, 3,
            LyricsContentDisplayMode.TRANSLATION_ONLY, lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
        )
        assertEquals(emptyList<PlainLyricsTextRange>(), missingTranslation.ranges)
    }

    @Test
    fun format_returnsEmptyTextForInvalidIndexes() {
        assertEquals(
            "",
            LineLyricsDisplayFormatter.format(
                plainLines = plainLines,
                currentIndex = -1,
                contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
                lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
            ),
        )
        assertEquals(
            "",
            LineLyricsDisplayFormatter.format(
                plainLines = plainLines,
                currentIndex = plainLines.size,
                contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
                lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
            ),
        )
    }

    @Test
    fun format_contentModesRenderCurrentLineAndTranslationFallback() {
        assertEquals(
            "第一句\nfirst\n第二句\nsecond\nthird",
            LineLyricsDisplayFormatter.format(
                plainLines = plainLines,
                currentIndex = 1,
                contentMode = LyricsContentDisplayMode.fromKey("translation_with_original"),
                lineMode = LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT,
            ),
        )
        assertEquals(
            "second\n第二句",
            LineLyricsDisplayFormatter.format(
                plainLines = plainLines,
                currentIndex = 1,
                contentMode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
                lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
            ),
        )
        assertEquals(
            "暂无翻译",
            LineLyricsDisplayFormatter.format(
                plainLines = plainLines,
                currentIndex = 2,
                contentMode = LyricsContentDisplayMode.TRANSLATION_ONLY,
                lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
                noTranslationText = "暂无翻译",
            ),
        )
    }

    @Test
    fun format_metadataLinesRenderRegardlessOfContentMode() {
        val rendered = LineLyricsDisplayFormatter.format(
            plainLines = listOf(
                LrcLine(
                    timeMs = 0L,
                    text = "[ar:Artist]\n[ti:Title]",
                    isMetadata = true,
                ),
            ),
            currentIndex = 0,
            contentMode = LyricsContentDisplayMode.TRANSLATION_ONLY,
            lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
            noTranslationText = "暂无翻译",
        )

        assertEquals("[ar:Artist]\n[ti:Title]", rendered)
    }

    @Test
    fun format_lineModesPreserveNeighborOrderAndSkipOutOfBoundsIndexes() {
        val middleRendered = LineLyricsDisplayFormatter.format(
            plainLines = plainLines,
            currentIndex = 1,
            contentMode = LyricsContentDisplayMode.ORIGINAL_ONLY,
            lineMode = LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT,
        )
        val firstRendered = LineLyricsDisplayFormatter.format(
            plainLines = plainLines,
            currentIndex = 0,
            contentMode = LyricsContentDisplayMode.ORIGINAL_ONLY,
            lineMode = LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT,
        )
        val lastRendered = LineLyricsDisplayFormatter.format(
            plainLines = plainLines,
            currentIndex = 2,
            contentMode = LyricsContentDisplayMode.ORIGINAL_ONLY,
            lineMode = LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT,
        )
        val previousAndCurrentRendered = LineLyricsDisplayFormatter.format(
            plainLines = plainLines,
            currentIndex = 1,
            contentMode = LyricsContentDisplayMode.ORIGINAL_ONLY,
            lineMode = LyricsLineDisplayMode.PREVIOUS_AND_CURRENT,
        )

        assertEquals("first\nsecond\nthird", middleRendered)
        assertEquals("first\nsecond", firstRendered)
        assertEquals("second\nthird", lastRendered)
        assertEquals("first\nsecond", previousAndCurrentRendered)
    }
}
