package com.andsi.airlyrics.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordLyricsCorrectionTest {
    private val line = WordByWordLine(
        900, 3000, "Hello world",
        listOf(WordByWordSegment("Hello", 1000, 1850), WordByWordSegment("world", 2000, 2800)),
        translatedText = "你好", isBackground = true,
    )
    private val source = EditableWordByWordDocument(listOf(line), listOf("[ar:Demo]"), "[00:00.900]你好")

    @Test fun correctionKeepsGapsAndSpacesMissingFromTokens() {
        val updated = line.copy(
            text = "Hello everyone",
            segments = listOf(line.segments.first(), line.segments.last().copy(text = " everyone")),
        )
        assertEquals(source.copy(lines = listOf(updated)), WordByWordBulkText.editLyrics(source, "Hello everyone").document)
    }

    @Test fun changeAcrossWordsKeepsOverlappingTimesWithoutSplittingSupplementaryCharacters() {
        val words = listOf(WordByWordSegment("你", 1000, 1900), WordByWordSegment("好", 1800, 2900))
        val original = source.copy(lines = listOf(line.copy(text = "你好", segments = words)))
        val (edited) = WordByWordBulkText.editLyrics(original, "🌙光")
        assertEquals(listOf(words.first().copy(text = "🌙"), words.last().copy(text = "光")), edited?.lines?.single()?.segments)
    }

    @Test fun removingATimedWordCannotSilentlyDropItsTiming() {
        val original = source.copy(lines = listOf(line.copy(text = "Helloworld")))
        val result = WordByWordBulkText.editLyrics(original, "Hello")
        assertNull(result.document)
        assertEquals(listOf(1), result.invalidLines)
    }

    @Test fun deletionAcrossMultipleTokensStaysInTheEditor() {
        val words = listOf(
            WordByWordSegment("Hello", 1000, 1800),
            WordByWordSegment("there", 1800, 2000),
            WordByWordSegment("!", 2100, 2200),
        )
        val original = source.copy(lines = listOf(line.copy(text = "Hellothere!", segments = words)))
        val result = WordByWordBulkText.editLyrics(original, "!")
        assertNull(result.document)
        assertEquals(listOf(1), result.invalidLines)
    }

    @Test fun deletingTheFirstOfTwoIdenticalWordsAfterPastingSeveralLinesKeepsTheSecondTime() {
        val words = listOf(
            WordByWordSegment("沿", 1000, 1200),
            WordByWordSegment("长", 1200, 1500),
            WordByWordSegment("长", 1600, 1800),
        )
        val repeated = line.copy(text = "沿长长", segments = words)
        val original = source.copy(lines = listOf(line, repeated))
        val before = WordByWordBulkText.lyrics(original)
        val pasted = "Hello world\n顺长长"
        val changed = WordByWordBulkText.applyEdit(original, before, pasted, 0, before.length)
        val result = WordByWordBulkText.applyEdit(changed, pasted, "Hello world\n顺长", pasted.indexOf('长'), 1)
        assertEquals(listOf(words.first().copy(text = "顺"), words.last()), result.lines.last().segments)
        assertEquals(line, result.lines.first())
    }

    @Test fun deletingWholeRowsWithHiddenTimesRetainsTheSelectedOccurrence() {
        val plain = WordByWordLine(4000, 5000, line.text, isLineOnly = true)
        val original = EditableWordByWordDocument(listOf(line, plain))
        val before = WordByWordBulkText.lyrics(original)
        val remove = line.text.length + 1
        assertEquals(listOf(plain), WordByWordBulkText.applyEdit(original, before, line.text, 0, remove).lines)
        assertEquals(listOf(line), WordByWordBulkText.applyEdit(original, before, line.text, line.text.length, remove).lines)
    }

    @Test fun emptyTimelineCanBeOpenedAndClosedWithoutAddingRows() {
        val empty = EditableWordByWordDocument(emptyList())
        assertEquals(empty, WordByWordBulkText.editLyrics(empty, "").document)
    }
}
