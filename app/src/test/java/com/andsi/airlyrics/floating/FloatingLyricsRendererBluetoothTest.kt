package com.andsi.airlyrics.floating

import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsAttribution
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.text.ChineseText
import com.andsi.airlyrics.lyrics.LyricsAccess
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.parser.TtmlParseResult
import com.andsi.airlyrics.lyrics.parser.TtmlParser
import com.andsi.airlyrics.lyrics.parser.toParsedWordByWordLyrics
import com.andsi.airlyrics.media.PlaybackClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FloatingLyricsRendererBluetoothTest {
    private var uptime = 0L
    private val clock = PlaybackClock { uptime }
    private var mode = LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION
    private var script = LyricsScriptPreference.NONE
    private val view by lazy { TextView(ApplicationProvider.getApplicationContext()) }
    private val renderer by lazy {
        FloatingLyricsRenderer(
            textViewProvider = { view },
            playbackClock = clock,
            contentModeProvider = { mode },
            scriptPreferenceProvider = { script },
            lineModeProvider = { LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT },
            interludeSettingsProvider = { LyricsInterludeSettings(enabled = true, minimumIntervalSeconds = 7) },
            wordByWordLyricsEnabledProvider = { true },
            hideUnsungWordsProvider = { true },
        )
    }

    private fun at(positionMs: Long): String? {
        clock.update(positionMs, isPlaying = false)
        return renderer.bluetoothFrame().line
    }

    @Test
    fun followsExactTimestampsAcrossOffsetsPauseAndSeeks() {
        renderer.parseAndShow("[00:01.234]First\n[00:02.345]Second", emptyText = "Empty")
        renderer.setLyricsOffset(100)
        clock.update(1_133L, isPlaying = true)
        assertNull(renderer.bluetoothFrame().line)
        uptime++
        assertEquals("First", renderer.bluetoothFrame().line)
        clock.pause()
        uptime += 10_000L
        assertEquals("First", renderer.bluetoothFrame().line)
        assertEquals("Second", at(2_245))
        assertEquals("First", at(2_244))
        clock.update(4_000L, isPlaying = true)
        assertEquals("Second", renderer.bluetoothFrame().line)
        clock.update(1_200L, isPlaying = true)
        assertEquals("First", renderer.bluetoothFrame().line)
        renderer.setLyricsOffset(-100)
        assertNull(at(1_333))
        assertEquals("First", at(1_334))
    }

    @Test
    fun waitsForTheWholeNegativeOffsetEvenAtTheFirstMillisecond() {
        renderer.parseAndShow("[00:00.000]First\n[00:00.001]Second", emptyText = "Empty")
        renderer.setLyricsOffset(-5_000)
        assertNull(renderer.bluetoothFrame(0).line)
        assertEquals(5_000L, renderer.bluetoothFrame(0).nextDelayMs)
        assertEquals(1L, renderer.bluetoothFrame(4_999).nextDelayMs)
        assertEquals("First", renderer.bluetoothFrame(5_000).line)
        assertEquals(1L, renderer.bluetoothFrame(5_000).nextDelayMs)
        assertEquals("Second", renderer.bluetoothFrame(5_001).line)
        assertNull(renderer.bluetoothFrame(5_001).nextDelayMs)
        assertEquals(0L, renderer.getEstimatedPositionMs())
    }

    @Test
    fun ignoresMetadataAndCountdownButHonorsExplicitBlankTimestamps() {
        renderer.parseAndShow(
            "[ti:Title]\n[00:01.00]Lead\n[00:01.00]\n[00:20.00]Next\n[00:23.00]",
            emptyText = "Empty",
        )
        assertNull(at(999))
        assertEquals("Lead", at(1_000))
        assertEquals("Lead", at(19_999))
        renderer.tick()
        assertTrue(view.text.contains("•••"))
        assertEquals("Lead", renderer.bluetoothFrame().line)
        assertEquals("Next", at(20_000))
        assertEquals("", at(23_000))
    }

    @Test
    fun selectsOnePrimaryLineAndNeverReturnsTheMissingTranslationMessage() {
        renderer.parseAndShow("[00:01]Previous\n[00:02]Lead / 訳 / 注釈\n[00:03]Next", emptyText = "Empty")
        assertEquals("Lead", at(2_000))
        mode = LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL
        assertEquals("Lead", renderer.bluetoothFrame().line)
        mode = LyricsContentDisplayMode.TRANSLATION_ONLY
        assertEquals("訳", renderer.bluetoothFrame().line)
        assertNull(at(3_000))
    }

    @Test
    fun usesTheSameScriptPreferenceAsTheOverlay() {
        ChineseText.installTableForTest(mapOf('蘇' to '苏', '說' to '说'))
        try {
            renderer.parseAndShow("[00:01]蘇三說", translatedLrc = "[00:01]苏三说", emptyText = "Empty")
            script = LyricsScriptPreference.SIMPLIFIED
            assertEquals("苏三说", at(1_000))
            script = LyricsScriptPreference.TRADITIONAL
            assertEquals("蘇三說", renderer.bluetoothFrame().line)
        } finally {
            ChineseText.resetForTest()
        }
    }

    @Test
    fun returnsTheWholeParsedLineWithoutRubyOrWordProgress() {
        val parsed = TtmlParser.parse(
            """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:tts="http://www.w3.org/ns/ttml#styling">
                <body><p begin="1s" end="3s">
                    <span begin="1s" end="2s" tts:ruby="container"><span tts:ruby="base">漢</span><span tts:ruby="text">かん</span></span>
                    <span begin="2s" end="3s">字</span>
                </p></body>
            </tt>
            """.trimIndent()
        ) as TtmlParseResult.Success
        val lyrics = parsed.document.toParsedWordByWordLyrics()
        renderer.parseAndShow(lyrics.lineLrc, wordByWordLines = lyrics.wordByWordLines, emptyText = "Empty")
        assertEquals("漢字", at(1_000))
        assertEquals("漢字", at(2_500))
    }

    @Test
    fun followsWordOnlyStartsAndIgnoresBackgroundVoices() {
        val lead = WordByWordLine(1_000, 2_000, "Lead", listOf(WordByWordSegment("Lead", 1_000, 2_000)))
        renderer.parseAndShow(
            lineLrc = "",
            wordByWordLines = listOf(
                lead,
                lead.copy(startMs = 1_200, text = "Backing", isBackground = true),
                WordByWordLine(8_000, 9_000, "Next", listOf(WordByWordSegment("Next", 8_000, 9_000))),
            ),
            emptyText = "Empty",
        )
        assertNull(at(999))
        assertEquals(1L, renderer.bluetoothFrame().nextDelayMs)
        assertEquals("Lead", at(1_200))
        assertEquals(6_800L, renderer.bluetoothFrame().nextDelayMs)
        assertEquals("Lead", at(7_999))
        assertEquals("Next", at(8_000))
        assertNull(renderer.bluetoothFrame().nextDelayMs)
    }

    @Test
    fun excludesStatusAndAttributionAndChecksExpiryBeforeTheNextTick() {
        assertNull(renderer.bluetoothFrame().line)
        renderer.parseAndShow("Untimed text", emptyText = "No timestamps")
        assertNull(renderer.bluetoothFrame().line)
        val access = LyricsAccess(0L, Long.MAX_VALUE, "key", LyricsAttribution("Provider"))
        renderer.setLyricsAccess(access)
        renderer.parseAndShow("[00:00]Lead", emptyText = "Empty")
        assertTrue(view.text.contains("Provider"))
        assertEquals("Lead", renderer.bluetoothFrame().line)
        renderer.setLyricsAccess(access.copy(expiresAtMs = 1L))
        assertNull(renderer.bluetoothFrame().line)
        renderer.show("Loading")
        assertNull(renderer.bluetoothFrame().line)
        renderer.clear()
        assertNull(renderer.bluetoothFrame().line)
    }
}
