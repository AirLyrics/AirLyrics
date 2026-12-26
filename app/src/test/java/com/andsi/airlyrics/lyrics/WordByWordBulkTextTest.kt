package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WordByWordBulkTextTest {
    @Test fun mixedDocumentCanBeEditedAndSavedWithoutLosingLineTimingOrTranslation() {
        val original = EditableWordByWordDocument.parse(
            """
                [
                  {"startMs":1000,"endMs":2000,"text":"Hi","tokens":[{"startMs":1000,"endMs":1800,"text":"Hi"}]},
                  {"startMs":2201,"endMs":3003,"text":"A < B","translatedText":"小于","lineOnly":true,"tokens":[]}
                ]
            """.trimIndent(),
        )
        assertEquals(emptyList<Int>(), original.invalidLines())
        val text = WordByWordBulkText.format(original).replace("A ", "C ")
        val edited = requireNotNull(WordByWordBulkText.parse(text).document)
        assertEquals(listOf(original.lines.first(), original.lines.last().copy(text = "C < B")), edited.lines)
        assertEquals("[00:01.00]Hi\n[00:02.201]C < B", edited.originalLrc)
        assertEquals(edited, EditableWordByWordDocument.parse(edited.serialize()))
    }

    @Test fun pastingCopiedMixedLyricsPreservesStandaloneTextAndSameTimeTranslation() {
        val lines = listOf(
            WordByWordLine(1000, 2000, "Hi", listOf(WordByWordSegment("Hi", 1000, 2000))),
            WordByWordLine(2201, 3000, "A < B", isLineOnly = true),
            WordByWordLine(3000, 4000, "Bye", listOf(WordByWordSegment("Bye", 3000, 4000))),
        )
        val copied = WordByWordLrcParser.wordByWordLinesToWordByWordLrc(lines)
        val pasted = requireNotNull(WordByWordBulkText.parse("$copied\n[00:01.00]你好").document)
        assertEquals(lines, pasted.lines)
        assertEquals("[00:01.000]你好", pasted.translatedLrc)
    }

    @Test fun ordinaryRowsStillRequireWordsAndExplicitLineTimingRequiresText() {
        val (document, invalidLines) = WordByWordBulkText.parse(
            "[00:01.000-00:02.000]untimed\n[00:02.000-00:03.000][line] ",
        )
        assertNull(document)
        assertEquals(listOf(1, 2), invalidLines)
    }

    @Test fun rangeFormatPreservesGapsOverlapsBackgroundAndTranslations() {
        val foreground = WordByWordLine(
            startMs = 900,
            endMs = 4200,
            text = "Displayed line",
            segments = listOf(
                WordByWordSegment("A < B ", 1001, 2000),
                WordByWordSegment("C\\D", 1800, 2100),
                WordByWordSegment("\n後ろ", 2800, 3800),
            ),
            translatedText = "第一行\n第二行",
            translatedSegments = listOf(WordByWordSegment("第一行", 920, 2020)),
        )
        val background = WordByWordLine(
            startMs = foreground.startMs,
            endMs = 2400,
            text = "Ah",
            segments = listOf(WordByWordSegment("Ah", 950, 2100)),
            isBackground = true,
        )
        val document = EditableWordByWordDocument(
            listOf(foreground, background),
            listOf("[ar:Artist]", "[al:A\\B]"),
            "[00:00.900]Separate translation\r\n[00:04.200]次の行",
        )

        assertEquals(document, WordByWordBulkText.parse(WordByWordBulkText.format(document)).document)
    }

    @Test fun legacyLineCanBePastedAndMalformedNativeLineIsReportedAtItsSourcePosition() {
        val legacy = "[ar:Artist]\n[00:01.000]<00:01.000>Hello <00:02.000>world<00:03.000>"
        assertEquals("Hello world", WordByWordBulkText.parse(legacy).document?.lines?.single()?.text)

        val malformed = "[ar:Artist]\n\n[00:01.000-00:03.000]<00:01.000-00:04.000>overruns"
        val (document, invalidLines) = WordByWordBulkText.parse(malformed)
        assertNull(document)
        assertEquals(listOf(3), invalidLines)
    }

    @Test fun deletingWholeRowsAndReplacingAcrossRowsKeepSurvivingTimingsAndTranslation() {
        val lines = listOf("one", "two", "three").mapIndexed { i, text ->
            WordByWordLine(i * 1000L, (i + 1) * 1000L, text, isLineOnly = true)
        }
        val doc = EditableWordByWordDocument(lines, translatedLrc = "[00:00.00]first")
        fun edit(text: String, start: Int, removed: Int) =
            WordByWordBulkText.applyEdit(doc, "one\ntwo\nthree", text, start, removed)

        assertEquals(doc.copy(lines = listOf(lines[0], lines[2])), edit("one\nthree", 4, 4))
        assertEquals(doc.copy(lines = listOf(lines[0])), edit("one", 3, 10))
        assertEquals(
            doc.copy(lines = listOf(lines[0].copy(text = "onX"), lines[1].copy(text = "Ywo"), lines[2])),
            edit("onX\nYwo\nthree", 2, 3),
        )
    }
}
