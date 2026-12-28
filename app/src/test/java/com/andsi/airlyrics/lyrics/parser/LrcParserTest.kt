package com.andsi.airlyrics.lyrics.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LrcParserTest {
    @Test
    fun parse_supportsMultipleTagsAndSortsByTime() {
        val lines = LrcParser.parse(
            """
            [00:20.00]second
            [00:10.00][00:12.50]shared
            [00:05.25]first
            """.trimIndent(),
        )

        assertEquals(listOf(5_250L, 10_000L, 12_500L, 20_000L), lines.map { it.timeMs })
        assertEquals(listOf("first", "shared", "shared", "second"), lines.map { it.text })
    }

    @Test
    fun parse_supportsCompactOneLineExports() {
        val lines = LrcParser.parse("[00:01.00]hello[00:02.50]world")

        assertEquals(2, lines.size)
        assertEquals(1_000L, lines[0].timeMs)
        assertEquals("hello", lines[0].text)
        assertEquals(2_500L, lines[1].timeMs)
        assertEquals("world", lines[1].text)
    }

    @Test
    fun parse_preservesTimedEmptyLines() {
        val lines = LrcParser.parse("[00:01.00]before\n[00:02.00] \n[00:03.00]")

        assertEquals(listOf(1_000L, 2_000L, 3_000L), lines.map { it.timeMs })
        assertEquals(listOf("before", "", ""), lines.map { it.text })
    }

    @Test
    fun parse_splitsStoredOriginalAndTranslation() {
        val lines = LrcParser.parse("[00:03.00]星が降らない街 / 星星不落的街道")

        assertEquals(1, lines.size)
        assertEquals("星が降らない街", lines[0].text)
        assertEquals("星星不落的街道", lines[0].translation)
        assertEquals(true, lines[0].hasTranslation())
    }

    @Test
    fun parse_keepsTimedCreditLinesAsLyricsWithoutSplittingSlash() {
        val lines = LrcParser.parse(
            """
            [00:00.00]作词 : 七条レタス
            [00:00.28]作曲 : 宇佐美宏 / 哈哇哇
            [00:00.56]はわわ
            """.trimIndent(),
        )

        assertEquals(3, lines.size)
        assertEquals(false, lines[0].isMetadata)
        assertEquals("作词 : 七条レタス", lines[0].text)
        assertNull(lines[0].translation)
        assertEquals(false, lines[1].isMetadata)
        assertEquals("作曲 : 宇佐美宏 / 哈哇哇", lines[1].text)
        assertNull(lines[1].translation)
        assertEquals(false, lines[2].isMetadata)
        assertEquals("はわわ", lines[2].text)
    }

    @Test
    fun parseWithTranslation_matchesNearbyTranslationWithoutDuplicatingOriginal() {
        val original = """
            [00:10.00]Original A
            [00:20.00]Original B
            [00:30.00]Same line
        """.trimIndent()
        val translated = """
            [00:10.40]翻译 A
            [00:20.49]翻译 B
            [00:30.00]Same line
        """.trimIndent()

        val lines = LrcParser.parseWithTranslation(original, translated)

        assertEquals("翻译 A", lines[0].translation)
        assertEquals("翻译 B", lines[1].translation)
        assertNull(lines[2].translation)
    }

    @Test
    fun parseWithTranslation_doesNotMatchFirstLyricTranslationToTimedCredits() {
        val original = """
            [00:00.00]作词 : 七条レタス
            [00:00.28]作曲 : 宇佐美宏 / 哈哇哇
            [00:00.56]はわわ
        """.trimIndent()
        val translated = "[00:00.56]哈哇哇"

        val lines = LrcParser.parseWithTranslation(original, translated)

        assertEquals(3, lines.size)
        assertNull(lines[0].translation)
        assertNull(lines[1].translation)
        assertEquals("哈哇哇", lines[2].translation)
    }

    @Test
    fun parseWithTranslation_prefersExactLaterLineOverEarlierNearbyLine() {
        val original = """
            [00:00.28]intro
            [00:00.56]はわわ
        """.trimIndent()
        val translated = "[00:00.56]哈哇哇"

        val lines = LrcParser.parseWithTranslation(original, translated)

        assertNull(lines[0].translation)
        assertEquals("哈哇哇", lines[1].translation)
    }

    @Test
    fun parseWithTranslation_doesNotMatchTimedEmptyLines() {
        val original = "[00:10.00]Original A\n[00:10.40]\n[00:20.00]Original B"
        val translated = "[00:10.00]\n[00:10.20]Translation A\n[00:20.20]Translation B"

        val lines = LrcParser.parseWithTranslation(original, translated)

        assertEquals("Translation A", lines[0].translation)
        assertEquals("", lines[1].text)
        assertNull(lines[1].translation)
        assertEquals("Translation B", lines[2].translation)
    }

    @Test
    fun parseWithTranslation_matchesEqualTracksInOrderAcrossLargeOffsets() {
        val original = "[00:00.00]Original A\n[00:01.00]Original B"
        val translated = "[00:00.60]翻译 A\n[00:01.40]翻译 B"

        val lines = LrcParser.parseWithTranslation(original, translated)

        assertEquals("翻译 A", lines[0].translation)
        assertEquals("翻译 B", lines[1].translation)
    }

    @Test
    fun parseWithTranslation_keepsUnequalTrackMatchesMonotonic() {
        val original =
            "[00:00.00]Original A\n[00:00.40]Original B\n[00:10.00]Original C"
        val translated = "[00:00.30]翻译 A\n[00:00.50]翻译 B"

        val lines = LrcParser.parseWithTranslation(original, translated)

        assertEquals("翻译 A", lines[0].translation)
        assertEquals("翻译 B", lines[1].translation)
        assertNull(lines[2].translation)
    }

    @Test
    fun parseWithTranslation_keepsNearbyRepeatedTranslationsInSourceOrder() {
        val original =
            "[00:00.00]A\n[00:01.00]B\n[00:05.00]C\n[00:10.00]D"
        val translated =
            "[00:00.00]翻译 A\n[00:00.90]翻译 B 1\n[00:00.99]翻译 B 2"

        val lines = LrcParser.parseWithTranslation(original, translated)

        assertEquals("翻译 A", lines[0].translation)
        assertEquals("翻译 B 1\n翻译 B 2", lines[1].translation)
        assertNull(lines[2].translation)
        assertNull(lines[3].translation)
    }

    @Test
    fun mergeOriginalAndTranslationForStorage_preservesTranslationOnlyRows() {
        val stored = LrcParser.mergeOriginalAndTranslationForStorage(
            lineLrc = "",
            translatedLrc = "[00:01.00]重复 / 重复 / 第二行",
        )
        val parsed = LrcParser.parse(stored)

        assertEquals("[00:01.00]/ 重复 / 重复 / 第二行", stored)
        assertEquals(1, parsed.size)
        assertEquals("", parsed.single().text)
        assertEquals("重复\n重复\n第二行", parsed.single().translation)
    }

    @Test
    fun normalizeForStorage_outputsStableOneLinePerLyricFormat() {
        val normalized = LrcParser.normalizeForStorage(
            """
            [ar:Artist]
            [00:02:5]two point five
            [00:01.00]one / 一
            """.trimIndent(),
        )

        assertEquals("[ar:Artist]\n[00:01.00]one / 一\n[00:02.50]two point five", normalized)
    }

    @Test
    fun normalizeForStorage_preservesTimedEmptyLines() {
        val normalized = LrcParser.normalizeForStorage(
            "[04:45.03]final lyric\n[04:48.92] ",
        )

        assertEquals("[04:45.03]final lyric\n[04:48.92]", normalized)
    }

    @Test
    fun normalizeForStorage_keepsTimedEmptyLineSeparateAtSameTimestamp() {
        val normalized = LrcParser.normalizeForStorage(
            "[00:10.00]\n[00:10.00]original\n[00:10.00]translation",
        )

        assertEquals(
            "[00:10.00]\n[00:10.00]original / translation",
            normalized,
        )
    }

    @Test
    fun normalizeForStorage_keepsTimedCreditLinesSeparateFromSameTimeLyrics() {
        val normalized = LrcParser.normalizeForStorage(
            """
            [00:00.00]作词 : 七条レタス
            [00:00.00]はわわ
            [00:00.00]哈哇哇
            """.trimIndent(),
        )

        assertEquals(
            "[00:00.00]作词 : 七条レタス\n[00:00.00]はわわ / 哈哇哇",
            normalized,
        )
    }

    @Test
    fun findCurrentIndex_returnsLastLineAtOrBeforePosition() {
        val lines = LrcParser.parse("[00:01.00]a\n[00:02.00]b\n[00:03.00]c")

        assertNull(LrcParser.findCurrentIndex(lines, 999L))
        assertEquals(0, LrcParser.findCurrentIndex(lines, 1_000L))
        assertEquals(1, LrcParser.findCurrentIndex(lines, 2_500L))
        assertEquals(2, LrcParser.findCurrentIndex(lines, 99_000L))
    }

    @Test
    fun parse_keepsMetadataTagsAsInitialDisplayLine() {
        val lines = LrcParser.parse(
            """
            [ar:Artist]

            [ti:Title]
            [00:01.00]hello
            """.trimIndent(),
        )

        assertEquals(2, lines.size)
        assertEquals(0L, lines[0].timeMs)
        assertEquals("[ar:Artist]\n[ti:Title]", lines[0].text)
        assertEquals(true, lines[0].isMetadata)
        assertEquals("hello", lines[1].text)
        assertEquals(0, LrcParser.findCurrentIndex(lines, 0L))
        assertEquals(1, LrcParser.findCurrentIndex(lines, 1_000L))
    }

    @Test
    fun parse_ignoresInvalidSecondValues() {
        val lines = LrcParser.parse(
            """
            [00:60.00]bad
            [01:00.00]good
            """.trimIndent(),
        )

        assertEquals(listOf("good"), lines.map { it.text })
    }

    @Test
    fun validateForStorage_reportsOnlyNonIgnorableInvalidLines() {
        val result = LrcParser.validateForStorage(
            """
            [ar:Artist]
            not timed
            [00:01.00]valid
            [bad]also invalid
            """.trimIndent(),
        )

        assertEquals(false, result.isValid)
        assertEquals(listOf(2, 4), result.invalidLineNumbers)
    }

    @Test
    fun validateForStorage_keepsMetadataIgnorableButRequiresLyricLine() {
        val metadataOnly = LrcParser.validateForStorage(
            """
            [ar:Artist]
            [ti:Title]
            """.trimIndent(),
        )
        val withLyric = LrcParser.validateForStorage(
            """
            [ar:Artist]
            [00:01.00]valid
            """.trimIndent(),
        )

        assertEquals(false, metadataOnly.isValid)
        assertEquals(emptyList<Int>(), metadataOnly.invalidLineNumbers)
        assertEquals(true, withLyric.isValid)
        assertEquals(emptyList<Int>(), withLyric.invalidLineNumbers)
    }

    @Test
    fun normalizeForStorage_mergesSameTimestampVariantsAsTranslation() {
        val cases = listOf(
            Triple(
                "multiple timestamps",
                """
                [00:10.00]君の背中
                [00:10.00]你的背影
                [00:20.00]次の原文
                [00:20.00]下一句翻译
                """.trimIndent(),
                "[00:10.00]君の背中 / 你的背影\n[00:20.00]次の原文 / 下一句翻译",
            ),
            Triple(
                "unsorted input",
                """
                [00:20.00]次の原文
                [00:10.00]君の背中
                [00:10.00]你的背影
                """.trimIndent(),
                "[00:10.00]君の背中 / 你的背影\n[00:20.00]次の原文",
            ),
            Triple(
                "compact export",
                "[00:10.00]君の背中[00:10.00]你的背影",
                "[00:10.00]君の背中 / 你的背影",
            ),
        )

        cases.forEach { (name, input, expected) ->
            assertEquals(name, expected, LrcParser.normalizeForStorage(input))
        }
    }

    @Test
    fun parse_keepsSameTimestampLinesSeparateForRuntimeCompatibility() {
        val lines = LrcParser.parse(
            """
            [00:10.00]君の背中
            [00:10.00]你的背影
            """.trimIndent(),
        )

        assertEquals(2, lines.size)
        assertEquals(listOf("君の背中", "你的背影"), lines.map { it.text })
        assertNull(lines[0].translation)
        assertNull(lines[1].translation)
    }

    @Test
    fun parseWithTranslation_equalEligibleCountsIgnoreMetadataBlanksAndDistance() {
        val rows = LrcParser.parseWithTranslation(
            "[ti:Song]\n[00:04]B\n[00:00]Composer: X\n[00:01]A\n[00:02]",
            "[00:52]Y\n[00:51]X\n[ar:Other]",
        )
        assertEquals(
            listOf(
                LrcLine(0, "[ti:Song]", isMetadata = true),
                LrcLine(0, "Composer: X"),
                LrcLine(1000, "A", "X"),
                LrcLine(2000, ""),
                LrcLine(4000, "B", "Y"),
            ),
            rows,
        )
    }

    @Test
    fun parseWithTranslation_tiedMatchPrefersLaterOriginalButTiedAttachmentPrefersFirst() {
        val boundary = LrcParser.parseWithTranslation("[00:01]A\n[00:02]B", "[00:01.500]X")
        assertEquals(listOf(LrcLine(1000, "A"), LrcLine(2000, "B", "X")), boundary)
        val outside = LrcParser.parseWithTranslation("[00:01]A\n[00:02.002]B", "[00:01.501]X")
        assertEquals(listOf(LrcLine(1000, "A", "X"), LrcLine(2002, "B")), outside)
        val same = LrcParser.parseWithTranslation("[00:01]A\n[00:01]B", "[00:01]X")
        assertEquals(listOf(LrcLine(1000, "A"), LrcLine(1000, "B", "X")), same)
    }

    @Test
    fun parseWithTranslation_keepsSecondChoiceEdgeNeededForMaximumMatchCount() {
        val rows = LrcParser.parseWithTranslation(
            "[00:05]C\n[00:01.400]B\n[00:01]A",
            "[00:01.500]Y\n[00:01.300]X",
        )
        assertEquals(listOf(LrcLine(1000, "A", "X"), LrcLine(1400, "B", "Y"), LrcLine(5000, "C")), rows)
    }

    @Test
    fun parseWithTranslation_attachesRemainingRowsByDistanceUsageAndSourceOrder() {
        val rows = LrcParser.parseWithTranslation(
            "[00:01]A\n[00:05]B",
            "[00:07.001]Far\n[00:03]Middle\n[00:01]X\n[00:07]Last",
        )
        assertEquals(listOf(LrcLine(1000, "A", "X"), LrcLine(5000, "B", "Middle\nLast")), rows)
    }

    @Test
    fun parseWithTranslation_sparsePairsAtBothTimestampLimitsKeepUnmatchedOriginal() {
        val rows = LrcParser.parseWithTranslation(
            "[99:59.999]B\n[00:00]A\n[30:00]Gap",
            "[99:59.499]Y\n[00:00.500]X",
        )
        assertEquals(listOf(LrcLine(0, "A", "X"), LrcLine(1_800_000, "Gap"), LrcLine(5_999_999, "B", "Y")), rows)
    }

    @Test
    fun cancellationDuringDualTrackParsingDoesNotPublishAPartialResultOrAffectRetry() {
        val original = List(120) { "[00:02.000]line$it" }.joinToString("\n")
        val other = List(119) { "[00:02.500]translation$it" }.joinToString("\n")
        val expected = LrcParser.parseWithTranslation(original, other)
        var checks = 0
        val cause = java.util.concurrent.CancellationException()
        val attempt = runCatching {
            LrcParser.parseWithTranslation(original, other) {
                if (++checks == 100) throw cause
            }
        }
        assertEquals(cause, attempt.exceptionOrNull())
        assertEquals(expected, LrcParser.parseWithTranslation(original, other) {})
    }

    @Test
    fun unmatchedTranslationsKeepInclusiveWindowAndPreferUnusedEquidistantLine() {
        val result = LrcParser.parseWithTranslation(
            "[00:06.000]second\n[00:02.000]first",
            "[00:08.001]discard\n[00:04.000]middle\n[00:00.000]beginning",
        )
        assertEquals(
            listOf(LrcLine(2000L, "first", "beginning"), LrcLine(6000L, "second", "middle")),
            result,
        )
    }
}
