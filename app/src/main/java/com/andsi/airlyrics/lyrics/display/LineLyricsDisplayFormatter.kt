package com.andsi.airlyrics.lyrics.display

import com.andsi.airlyrics.lyrics.parser.LrcLine
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.text.LyricsDisplayPolicy
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode

data class PlainLyricsTextRange(
    val start: Int,
    val end: Int,
    val lineIndex: Int,
    val partIndex: Int,
    val startMs: Long,
    val endMs: Long,
)

data class FormattedPlainLyrics(val text: String, val ranges: List<PlainLyricsTextRange>)

object LineLyricsDisplayFormatter {
    private const val NO_TRANSLATION_TEXT = "No translation for this lyric"
    private const val LAST_LINE_MS = 5_000L

    fun format(
        plainLines: List<LrcLine>,
        currentIndex: Int,
        contentMode: LyricsContentDisplayMode,
        scriptPreference: LyricsScriptPreference = LyricsScriptPreference.default,
        lineMode: LyricsLineDisplayMode,
        noTranslationText: String = NO_TRANSLATION_TEXT,
    ): String = render(
        plainLines, currentIndex, contentMode, scriptPreference, lineMode, noTranslationText,
        durationMs = 0L, ranges = null,
    )

    fun formatWithTiming(
        plainLines: List<LrcLine>,
        currentIndex: Int,
        contentMode: LyricsContentDisplayMode,
        scriptPreference: LyricsScriptPreference = LyricsScriptPreference.default,
        lineMode: LyricsLineDisplayMode,
        noTranslationText: String = NO_TRANSLATION_TEXT,
        durationMs: Long = 0L,
    ): FormattedPlainLyrics {
        val ranges = mutableListOf<PlainLyricsTextRange>()
        val text = render(
            plainLines, currentIndex, contentMode, scriptPreference, lineMode, noTranslationText,
            durationMs, ranges,
        )
        return FormattedPlainLyrics(text, ranges)
    }

    private fun render(
        plainLines: List<LrcLine>,
        currentIndex: Int,
        contentMode: LyricsContentDisplayMode,
        scriptPreference: LyricsScriptPreference,
        lineMode: LyricsLineDisplayMode,
        noTranslationText: String,
        durationMs: Long,
        ranges: MutableList<PlainLyricsTextRange>?,
    ): String {
        if (currentIndex !in plainLines.indices) return ""
        val text = StringBuilder()
        for (index in lineMode.indexesAround(currentIndex)) {
            if (index !in plainLines.indices) continue
            val line = plainLines[index]
            val rendered = if (line.isMetadata) {
                LyricsDisplayPolicy.Rendered(line.text.trim())
            } else {
                LyricsDisplayPolicy.render(contentMode, line.text, line.translation, scriptPreference)
            }
            val endMs = if (ranges != null && !line.isMetadata) {
                endTime(plainLines, index, line.timeMs, durationMs)
            } else 0L
            rendered.forEachDisplayPart { partIndex, part ->
                if (text.isNotEmpty()) text.append('\n')
                val start = text.length
                text.append(part)
                if (ranges != null && !line.isMetadata) {
                    ranges += PlainLyricsTextRange(start, text.length, index, partIndex, line.timeMs, endMs)
                }
            }
        }
        if (text.isEmpty() && contentMode == LyricsContentDisplayMode.TRANSLATION_ONLY) {
            text.append(noTranslationText)
        }
        return text.toString()
    }

    private fun endTime(lines: List<LrcLine>, index: Int, startMs: Long, durationMs: Long): Long {
        // Equal timestamps share their end. Explicit blank timestamps still end a line.
        for (next in index + 1 until lines.size) {
            val line = lines[next]
            if (!line.isMetadata && line.timeMs > startMs) return line.timeMs
        }
        return if (durationMs > startMs) durationMs else startMs + LAST_LINE_MS
    }

    private fun LyricsLineDisplayMode.indexesAround(currentIndex: Int): List<Int> = when (this) {
        LyricsLineDisplayMode.CURRENT_ONLY -> listOf(currentIndex)
        LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(currentIndex - 1, currentIndex)
        LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(currentIndex, currentIndex + 1)
        LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(currentIndex - 1, currentIndex, currentIndex + 1)
    }
}
