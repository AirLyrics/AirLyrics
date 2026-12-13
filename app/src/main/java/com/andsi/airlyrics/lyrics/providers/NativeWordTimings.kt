package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.parser.LrcParser
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

private const val LINE_MATCH_TOLERANCE_MS = 120L

internal fun parseNativeWordTimings(
    rows: JSONArray,
    lineLrc: String,
    translatedLrc: String?,
): List<WordByWordLine> {
    if (rows.length() == 0) return emptyList()
    val originals = LrcParser.parse(lineLrc).filter { line -> !line.isMetadata && line.text.isNotBlank() }
    val translations = LrcParser.parse(translatedLrc.orEmpty()).groupBy { it.timeMs }
    val counts = originals.groupingBy { it.timeMs }.eachCount()
    val timesByText = originals.groupBy({ it.text }) { it.timeMs }
    val byText = (0 until rows.length()).asSequence()
        .mapNotNull { rows.optJSONObject(it)?.timedLine() }
        .groupByTo(mutableMapOf()) { it.text }
    val lines = originals.mapIndexed { index, original ->
        val time = original.timeMs
        val match = byText[original.text]?.let { candidates ->
            val row = candidates.firstOrNull { it.startMs == time }
                ?: candidates.singleOrNull { candidate ->
                    val distance = abs(candidate.startMs - time)
                    (distance <= LINE_MATCH_TOLERANCE_MS) && timesByText.getValue(original.text).none {
                        (it != time) && (abs(candidate.startMs - it) <= distance)
                    }
                }
            row?.also { candidates.remove(it) }
        }
        val translation = original.translation ?: if (counts[time] == 1) {
            translations[time]?.singleOrNull()?.text
        } else null
        val line = match ?: WordByWordLine(
            startMs = time,
            endMs = originals.getOrNull(index + 1)?.timeMs?.takeIf { it > time } ?: (time + 1),
            text = original.text,
            isLineOnly = true,
        )
        if (translation.isNullOrBlank()) line else line.copy(translatedText = translation)
    }
    return lines.takeIf { it.any { line -> !line.isLineOnly } }.orEmpty()
}

private fun JSONObject.timedLine(): WordByWordLine? {
    val text = (opt("text") as? String) ?: return null
    val start = optLong("start_ms", -1)
    val end = optLong("end_ms", -1)
    if (text.isBlank() || start < 0 || end <= start) return null
    val raw = optJSONArray("segments") ?: return null
    val segments = ArrayList<WordByWordSegment>(raw.length())
    var previousEnd = start
    for (i in 0 until raw.length()) {
        val segment = raw.optJSONObject(i) ?: return null
        val token = (segment.opt("text") as? String) ?: return null
        val from = segment.optLong("start_ms", -1)
        val to = segment.optLong("end_ms", -1)
        if (token.isBlank() || from < previousEnd || to <= from || to > end) return null
        segments += WordByWordSegment(token, from, to)
        previousEnd = to
    }
    if (segments.isNotEmpty() && segments.joinToString("") { it.text } != text) return null
    return WordByWordLine(start, end, text, segments, isLineOnly = segments.isEmpty())
}
