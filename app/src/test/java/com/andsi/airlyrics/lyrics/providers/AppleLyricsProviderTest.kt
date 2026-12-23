package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.core.text.ChineseText
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleLyricsProviderTest {
    @After
    fun resetDictionaries() = ChineseText.resetForTest()

    @Test
    fun nativePayloadDecodesAllTimedTranslationsAndTheFirstBackgroundWord() {
        ChineseText.resetForTest()
        ChineseText.loadFromDirectory(File("src/main/assets/opencc"))
        val json = requireNotNull(javaClass.getResource("/apple/rainbow-native.json")).readText()
        val lines = requireNotNull(AppleLyricsProvider.parse(json, "", "", "", 0L)).wordByWordLines

        assertEquals(39, lines.size)
        for ((startMs, _, _, _, _, translatedText, translatedSegments) in lines) {
            assertTrue("Missing translation at $startMs", translatedText.isNotBlank())
            assertEquals(
                "Translated tokens at $startMs",
                translatedText,
                translatedSegments.joinToString("", transform = WordByWordSegment::text),
            )
        }
        val echo = lines.single { it.startMs == 141_705L }
        assertEquals("看不見妳的笑 我怎麼睡得著 (睡得著)", echo.text)
        assertEquals("看不见你的笑我怎么睡得著 (睡得著)", echo.translatedText)
        assertEquals(
            listOf(
                WordByWordSegment("(睡得", 146_208, 147_935),
                WordByWordSegment("著)", 147_935, 148_824),
            ),
            echo.segments.takeLast(2),
        )
        assertEquals(
            listOf(
                WordByWordSegment(" (睡得", 146_208, 147_935),
                WordByWordSegment("著)", 147_935, 148_824),
            ),
            echo.translatedSegments.takeLast(2),
        )
    }

    @Test
    fun wordByWordLrcKeepsOverlappingEchoTogetherAfterTheMainLyric() {
        val json = requireNotNull(javaClass.getResource("/apple/rainbow-native.json")).readText()
        val result = requireNotNull(AppleLyricsProvider.parse(json, "", "", "", 0L))
        val echoLine = result.wordByWordLines.single { it.startMs == 141_705L }

        val exported = WordByWordLrcParser.wordByWordLinesToWordByWordLrc(listOf(echoLine))

        assertEquals(
            "[02:21.705]<02:21.705>看<02:22.202>不見<02:23.018>妳的<02:23.834>笑 我" +
                "<02:24.602>怎麼<02:25.434>睡得<02:26.234>著<02:27.836>\n" +
                "[02:26.208]<02:26.208>(睡得<02:27.935>著)<02:28.824>",
            exported,
        )
        assertTrue(WordByWordLrcParser.validateForStorage(exported).isValid)
    }

    private fun translationsFor(
        starts: List<Long>,
        translatedLrc: String,
        fields: List<String> = List(starts.size) { "" },
        originalStarts: List<Long> = starts,
    ): List<String> {
        val words = starts.mapIndexed { index, start ->
            """{"start_ms":$start,"end_ms":${start + 500},"text":"line$index",
                "segments":[{"text":"line$index","start_ms":$start,"end_ms":${start + 500}}]${fields[index]}}"""
        }.joinToString(",")
        val originalLrc = originalStarts.joinToString("\n") { start ->
            "[00:${(start / 1000).toString().padStart(2, '0')}.${(start % 1000).toString().padStart(3, '0')}]original"
        }
        val json = org.json.JSONObject().put("ok", true).put("lrc", originalLrc)
            .put("translated_lrc", translatedLrc).put("word_by_word", org.json.JSONArray("[$words]"))
        return AppleLyricsProvider.parse(json.toString(), "", "", "", 0)!!
            .wordByWordLines.map { it.translatedText }
    }

    @Test
    fun equalCountsDoNotPairShiftedTranslations() {
        assertEquals(
            listOf("", "second"), translationsFor(
                listOf(1000, 2000), "[00:02.00]second\n[00:03.00]third",
                originalStarts = listOf(1000, 2000, 3000),
            ),
        )
    }

    @Test
    fun explicitTranslationAndNullOverrideLegacyFallback() {
        assertEquals(
            listOf("", "direct"), translationsFor(
                listOf(1000, 2000), "[00:01.00]wrong\n[00:02.00]wrong",
                listOf(",\"translated_text\":null", ",\"translated_text\":\"direct\""),
            ),
        )
    }

    @Test
    fun legacyUniqueTimesAllowOnlyTenMillisecondTruncation() {
        assertEquals(
            listOf("first", "second", ""), translationsFor(
                listOf(1009, 2000, 3000), "[00:01.00]first\n[00:02.00]second\n[00:02.99]outside",
            ),
        )
    }

    @Test
    fun duplicateTimesAndTruncationCollisionsStayEmpty() {
        assertEquals(listOf(""), translationsFor(listOf(1000), "[00:01.00]a\n[00:01.00]b"))
        for (starts in listOf(listOf(1000L, 1000L), listOf(1001L, 1009L))) {
            assertEquals(listOf("", ""), translationsFor(starts, "[00:01.00]single"))
        }
        assertEquals(
            listOf(""), translationsFor(
                listOf(1001), "[00:01.00]single", originalStarts = listOf(1001, 1009),
            ),
        )
    }

    @Test
    fun failedNativeResponsesPreserveClassificationAndMessage() {
        for (nativeType in listOf("NotFound", "NetworkError", "ParseError", "NativeError", "NeedCredential", "RateLimited", "Unexpected", "")) {
            val response = org.json.JSONObject().put("ok", false).put("error", "original message")
            if (nativeType.isNotEmpty()) response.put("error_type", nativeType)
            val parsed = runCatching { AppleLyricsProvider.parse(response.toString(), "", "", "", 0) }
            if (nativeType == "NotFound") {
                assertTrue(parsed.isSuccess)
                assertEquals(null, parsed.getOrThrow())
            } else {
                val error = parsed.exceptionOrNull() as com.andsi.airlyrics.lyrics.LyricsLookupException
                val expected = if (nativeType in listOf("Unexpected", "")) "NativeError" else nativeType
                assertEquals(expected, error.errorType.name)
                assertEquals("original message", error.detailMessage)
            }
        }
    }

    @Test
    fun translatedLrc_isAttachedToEachWordByWordLine() {
        ChineseText.installTableForTest(mapOf('蘇' to '苏', '說' to '说'))
        val json = """
            {
              "ok": true,
              "title": "苏三说",
              "artist": "陶喆",
              "duration_ms": 261826,
              "lrc": "[00:15.44]蘇三說\n[00:25.37]Susan\n",
              "translated_lrc": "[00:15.44]苏三说\n[00:25.37]Susan\n",
              "word_by_word": [
                {"start_ms": 15440, "end_ms": 25370, "text": "蘇三說",
                 "segments": [{"text": "蘇", "start_ms": 15440, "end_ms": 18000},
                              {"text": "三說", "start_ms": 18000, "end_ms": 25370}]}
              ]
            }
        """.trimIndent()

        val result = AppleLyricsProvider.parse(json, "苏三说", "陶喆", "", 261826)

        assertEquals("苏三说", result?.wordByWordLines?.single()?.translatedText)
        val segments = result?.wordByWordLines?.single()?.translatedSegments.orEmpty()
        assertEquals("苏三说", segments.joinToString("") { it.text })
        assertEquals(15440L, segments.first().startMs)
        assertEquals(25370L, segments.last().endMs)
        assertTrue(segments.all { it.endMs > it.startMs })
    }

    @Test
    fun translatedLrc_leavesUnverifiedTimeDriftEmpty() {
        ChineseText.installTableForTest(mapOf('愛' to '爱', '你' to '你', '越' to '越', '久' to '久', '我' to '我', '被' to '被', '動' to '动'))
        val json = """
            {
              "ok": true, "title": "被動", "artist": "伍佰", "duration_ms": 240000,
              "lrc": "[01:10.06]愛你越久我越被動\n",
              "translated_lrc": "[01:10.46]爱你越久我越被动\n",
              "word_by_word": [
                {"start_ms": 70060, "end_ms": 72340, "text": "愛你越久我越被動",
                 "segments": [{"text": "愛", "start_ms": 70060, "end_ms": 70620},
                              {"text": "你", "start_ms": 70620, "end_ms": 71030},
                              {"text": "越久我越", "start_ms": 71030, "end_ms": 71860},
                              {"text": "被動", "start_ms": 71860, "end_ms": 72340}]}
              ]
            }
        """.trimIndent()

        val line = AppleLyricsProvider.parse(json, "被動", "伍佰", "", 240000)
            ?.wordByWordLines?.single()

        assertEquals("", line?.translatedText)
        assertTrue(line?.translatedSegments.orEmpty().isEmpty())
    }

    @Test
    fun pureScriptConversion_ignoresAnExtraSpaceInTheTranslation() {
        ChineseText.installTableForTest(mapOf('愛' to '爱', '越' to '越', '被' to '被', '動' to '动'))
        val json = """
            {
              "ok": true, "title": "被動", "artist": "伍佰", "duration_ms": 240000,
              "lrc": "[01:10.06]愛你越久我越被動\n",
              "translated_lrc": "[01:10.06]爱你 越久我越被动\n",
              "word_by_word": [
                {"start_ms": 70060, "end_ms": 72340, "text": "愛你越久我越被動",
                 "segments": [{"text": "愛", "start_ms": 70060, "end_ms": 70620},
                              {"text": "你", "start_ms": 70620, "end_ms": 71030},
                              {"text": "越久我越", "start_ms": 71030, "end_ms": 71860},
                              {"text": "被動", "start_ms": 71860, "end_ms": 72340}]}
              ]
            }
        """.trimIndent()

        val line = AppleLyricsProvider.parse(json, "被動", "伍佰", "", 240000)
            ?.wordByWordLines?.single()

        assertEquals("爱你越久我越被动", line?.translatedSegments?.joinToString("") { it.text })
        assertEquals(70060L, line?.translatedSegments?.first()?.startMs)
        assertEquals(72340L, line?.translatedSegments?.last()?.endMs)
    }

    @Test
    fun repeatedLineReusesTheTranslationCarriedByItsOtherOccurrence() {
        ChineseText.installTableForTest(
            mapOf('說' to '说', '們' to '们', '賴' to '赖', '礙' to '碍'),
        )
        val words = """
            [{"start_ms":1000,"end_ms":3000,"text":"妳說依賴是我們的阻礙",
              "segments":[{"text":"妳說依賴是我們的阻礙","start_ms":1000,"end_ms":3000}],
              "translated_text":"你说依赖是我们的阻碍"},
             {"start_ms":5000,"end_ms":7000,"text":"妳說依賴是我們的阻礙的阻礙)",
              "segments":[{"text":"妳說依賴是我們的阻礙的阻礙)","start_ms":5000,"end_ms":7000}]}]
        """.trimIndent()
        val json = org.json.JSONObject().put("ok", true)
            .put("lrc", "[00:01.00]original\n[00:05.00]original")
            .put("translated_lrc", "[00:01.00]你说依赖是我们的阻碍")
            .put("word_by_word", org.json.JSONArray(words))
        val lines = AppleLyricsProvider.parse(json.toString(), "", "", "", 0)!!.wordByWordLines
        assertEquals("你说依赖是我们的阻碍", lines[1].translatedText)
        assertTrue(lines[1].translatedSegments.isNotEmpty())
    }
}
