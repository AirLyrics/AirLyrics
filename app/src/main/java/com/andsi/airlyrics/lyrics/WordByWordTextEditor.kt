package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.lyrics.display.mapDisplaySegments
import com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser

internal object WordByWordTextEditor {
    fun rawLine(line: WordByWordLine): String {
        if (line.isLineOnly) return line.text
        return buildString {
            line.segments.forEachIndexed { index, (text, startMs, endMs) ->
                append("<${EditableWordByWordDocument.formatTime(startMs)}>$text")
                if (line.segments.getOrNull(index + 1)?.startMs != endMs) {
                    append("<${EditableWordByWordDocument.formatTime(endMs)}>")
                }
            }
        }
    }

    fun editPlain(line: WordByWordLine, text: String, start: Int, removed: Int): WordByWordLine? {
        if (text.isBlank() || ('\n' in text) || ('\r' in text)) return null
        if (line.isLineOnly) return line.copy(text = text)
        if (line.text == text) return line
        val joined = line.segments.joinToString("") { it.text }
        val words = if (joined == line.text) line.segments
            else mapDisplaySegments(joined, line.text, line.segments) ?: return null
        val old = line.text.substring(start, start + removed)
        val replacement = text.substring(start, text.length - (line.text.length - start - removed))
        val prefix = old.commonPrefixWith(replacement).length
        val suffix = old.drop(prefix).commonSuffixWith(replacement.drop(prefix)).length
        val from = start + prefix
        val to = start + removed - suffix
        val added = replacement.substring(prefix, replacement.length - suffix)
        var offset = 0
        var consumed = 0
        val updated = words.mapNotNull { word ->
            val left = offset
            offset += word.text.length
            if (offset <= from && offset < line.text.length) return@mapNotNull word
            if (left >= to && left > from) return@mapNotNull word
            val before = word.text.take((from - left).coerceAtLeast(0))
            val after = word.text.takeLast((offset - to).coerceAtLeast(0))
            val end = if (offset >= to) added.length else {
                val count = word.text.codePointCount(before.length, word.text.length)
                added.offsetByCodePoints(consumed, minOf(count, added.codePointCount(consumed, added.length)))
            }
            val value = before + added.substring(consumed, end) + after
            consumed = end
            if (value.isBlank()) null else word.copy(text = value)
        }
        if (updated.isEmpty() || updated.joinToString("") { it.text } != text) return null
        return line.copy(text = text, segments = updated)
    }

    fun plainOffset(raw: String, offset: Int): Int {
        val end = offset.coerceIn(0, raw.length)
        return end - timingMarkers.findAll(raw).sumOf { tag ->
            (end - tag.range.first).coerceIn(0, tag.value.length)
        }
    }

    fun rawOffset(raw: String, offset: Int): Int {
        var position = offset.coerceAtLeast(0)
        for (tag in timingMarkers.findAll(raw)) {
            if (tag.range.first > position || tag.range.last == raw.lastIndex) break
            position += tag.value.length
        }
        return position.coerceAtMost(raw.length)
    }

    private val timingMarkers = Regex("""^\[[0-9.:]+]|<[^<>]*>""")

    fun parseRawLine(source: WordByWordLine, raw: String): WordByWordLine? {
        if ('\n' in raw || '\r' in raw) return null
        if (source.isLineOnly && !WordByWordLrcParser.hasWordTiming(raw)) {
            return if (raw.isBlank()) null else source.copy(text = raw)
        }
        var content = raw.trim()
        var lineStart: Long? = null
        if (content.startsWith("[")) {
            val end = content.indexOf(']')
            if (end < 0) return null
            lineStart = EditableWordByWordDocument.parseTime(content.substring(1, end)) ?: return null
            content = content.substring(end + 1)
        }
        val tags = timeTags.findAll(content).toList()
        if (tags.size < 2 || tags.first().range.first != 0 || tags.last().range.last != content.lastIndex) return null
        val times = tags.map { EditableWordByWordDocument.parseTime(it.groupValues[1]) ?: return null }
        val segments = mutableListOf<WordByWordSegment>()
        var followsWord = false
        tags.zipWithNext().forEachIndexed { index, (tag, next) ->
            val text = content.substring(tag.range.last + 1, next.range.first)
            // Consecutive tags preserve silence or overlapping word endings; they are not empty words.
            if (text.isEmpty()) {
                if (!followsWord || index == tags.lastIndex - 1) return null
                followsWord = false
                return@forEachIndexed
            }
            followsWord = true
            if (text.isBlank() || '<' in text || '>' in text || times[index + 1] <= times[index]) return null
            segments += WordByWordSegment(text, times[index], times[index + 1])
        }
        if (segments.isEmpty()) return null
        val updated = withSegments(source, segments, lineStart)
        return updated.takeIf { EditableWordByWordDocument(listOf(it)).invalidLines().isEmpty() }
    }

    fun withSegments(
        source: WordByWordLine,
        segments: List<WordByWordSegment>,
        lineStart: Long? = null,
    ): WordByWordLine {
        if (segments.isEmpty()) {
            return if (source.isLineOnly) source else source.copy(text = "", segments = emptyList())
        }
        val firstStart = segments.first().startMs
        val leading = source.segments.firstOrNull()?.startMs?.minus(source.startMs) ?: 0L
        val start = lineStart ?: (firstStart - leading).coerceIn(0, firstStart)
        val lastEnd = segments.maxOf { it.endMs }
        val trailing = source.endMs - (source.segments.maxOfOrNull { it.endMs } ?: source.endMs)
        val end = maxOf(lastEnd, lastEnd + trailing)
        val shift = start - source.startMs
        val translated = source.translatedSegments.map {
            it.copy(startMs = it.startMs + shift, endMs = it.endMs + shift)
        }
        return source.copy(
            startMs = start,
            endMs = maxOf(end, translated.maxOfOrNull { it.endMs } ?: end),
            text = if (segments == source.segments) source.text else segments.joinToString("") { it.text },
            segments = segments,
            translatedSegments = translated,
            isLineOnly = false,
        )
    }

    private val timeTags = Regex("<([^<>]*)>")
}
