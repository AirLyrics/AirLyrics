package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.lyrics.display.mapDisplaySegments
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser

internal object WordByWordBulkText {
    data class Result(val document: EditableWordByWordDocument?, val invalidLines: List<Int> = emptyList())

    private const val TIME_PATTERN = "\\d{2,}:\\d{2}\\.\\d{3}"
    private const val LINE_ONLY_TAG = "[line]"
    private val rowTag = Regex("^\\[(bg )?($TIME_PATTERN)-($TIME_PATTERN)]")
    private val segment = Regex("<($TIME_PATTERN)-($TIME_PATTERN)>((?:\\\\[\\\\<>nr]|[^\\\\<>\\r\\n])*+)")
    private val metadataTag = Regex("^\\[[A-Za-z][A-Za-z0-9_-]*:.*]$")
    private const val SOURCE_TIME_PATTERN = """\d+:\d{2}(?:[.:]\d{1,3})?"""
    val sourceTag = Regex(
        """(?<!\\)(?:\[(?:(?:bg )?$SOURCE_TIME_PATTERN(?:-$SOURCE_TIME_PATTERN)?|text|tr(?:-words|-lrc)?|meta)]|<$SOURCE_TIME_PATTERN(?:-$SOURCE_TIME_PATTERN)?>)""",
    )

    fun isCleared(text: CharSequence): Boolean = text.lineSequence().all {
        it.isBlank() || metadataTag.matches(it.trim())
    }

    fun hasLyrics(text: CharSequence): Boolean = text.lineSequence().any { raw ->
        val line = raw.trim()
        line.isNotEmpty() && !metadataTag.matches(line) && !line.startsWith("[meta]") &&
            !line.startsWith("[tr]") && !line.startsWith("[tr-") &&
            sourceTag.replace(line, "").removePrefix("[line]").isNotBlank()
    }

    private val nativeTags = listOf("[text]", "[tr]", "[tr-words]", "[tr-lrc]", "[meta]", "[bg ")

    fun lyrics(document: EditableWordByWordDocument): String = document.lines.joinToString("\n") { visibleLine(it) }

    private fun visibleLine(line: WordByWordLine) = line.text.replace('\n', ' ').replace('\r', ' ')

    private fun String.countNewlines(start: Int, end: Int): Int {
        require(start >= 0 && end in start..length)
        var count = 0
        for (index in start until end) {
            if (this[index] == '\n') count++
        }
        return count
    }

    fun applyEdit(
        source: EditableWordByWordDocument,
        previous: String,
        text: String,
        start: Int,
        removed: Int,
    ): EditableWordByWordDocument {
        if (text.isBlank()) return source.copy(lines = emptyList(), translatedLrc = null)
        val left = previous.lastIndexOf('\n', start - 1) + 1
        val right = previous.indexOf('\n', start).let { if (it == -1) previous.length else it }
        val end = start + removed
        if (end > right) {
            if ((previous.length - removed) == text.length) {
                val first = previous.countNewlines(0, start)
                val count = previous.countNewlines(start, end)
                val from = when {
                    start == left && previous[end - 1] == '\n' -> first
                    start == right && (end == previous.length || previous[end] == '\n') -> first + 1
                    else -> null
                }
                if (from != null && from + count <= source.lines.size) {
                    val kept = source.lines.filterIndexed { index, _ -> index !in from until from + count }
                    val result = source.copy(lines = kept)
                    if (lyrics(result) == text) return result
                }
            }
            return editLyrics(source, text).document ?: source
        }
        val value = text.substring(left, right + text.length - previous.length)
        if ('\n' in value || '\r' in value) return editLyrics(source, text).document ?: source
        val index = previous.countNewlines(0, left)
        val line = source.lines.getOrNull(index) ?: return source
        if (visibleLine(line) != previous.substring(left, right)) return editLyrics(source, text).document ?: source
        val updated = WordByWordTextEditor.editPlain(line, value, start - left, removed) ?: return source
        return source.copy(lines = source.lines.toMutableList().apply { this[index] = updated })
    }

    private val codeRow = Regex(rowTag.pattern, RegexOption.MULTILINE)

    fun mapOffset(plain: String, codes: String, offset: Int, toCodes: Boolean): Int {
        val rows = codeRow.findAll(codes).map { it.range }.toList()
        if (rows.isEmpty()) return offset.coerceIn(0, if (toCodes) codes.length else plain.length)
        val index = if (toCodes) plain.countNewlines(0, offset.coerceAtMost(plain.length)).coerceAtMost(rows.lastIndex)
            else rows.indexOfLast { it.first <= offset }.coerceAtLeast(0)
        var plainStart = 0
        repeat(index) { plainStart = plain.indexOf('\n', plainStart) + 1 }
        val plainEnd = plain.indexOf('\n', plainStart).let { if (it == -1) plain.length else it }
        val row = rows[index]
        val end = codes.indexOf('\n', row.first).let { if (it == -1) codes.length else it }
        val display = codes.startsWith("[text]", end + 1)
        var raw = when {
            display -> end + 1 + "[text]".length
            codes.startsWith(LINE_ONLY_TAG, row.last + 1) -> row.last + 1 + LINE_ONLY_TAG.length
            else -> row.last + 1
        }
        val limit = if (display) codes.indexOf('\n', raw).let { if (it == -1) codes.length else it } else end
        var lyric = plainStart
        while (raw < limit && lyric < plainEnd) {
            if (!display && codes[raw] == '<') {
                val close = codes.indexOf('>', raw)
                if (close in raw until limit) {
                    raw = close + 1
                    continue
                }
            }
            if (toCodes && lyric >= offset) return raw
            if (!toCodes && raw >= offset) return lyric
            raw += if (codes[raw] == '\\') 2 else 1
            lyric++
        }
        return if (toCodes) raw.coerceAtMost(limit) else lyric
    }

    fun editLyrics(source: EditableWordByWordDocument, text: String): Result {
        if (source.lines.isEmpty() && text.isEmpty()) return Result(source)
        val lyrics = text.lines()
        if (lyrics.size != source.lines.size) {
            val firstChange = source.lines.indices.firstOrNull { visibleLine(source.lines[it]) != lyrics.getOrNull(it) }
                ?: source.lines.size
            return Result(null, listOf((firstChange + 1).coerceAtMost(lyrics.size)))
        }
        val invalid = mutableListOf<Int>()
        val lines = source.lines.mapIndexed { index, line ->
            val value = lyrics[index]
            when {
                value == visibleLine(line) -> line
                value.isBlank() -> null
                line.isLineOnly -> line.copy(text = value)
                else -> replaceLyrics(line, value)
            } ?: run {
                invalid += index + 1
                line
            }
        }
        return if (invalid.isEmpty()) Result(source.copy(lines = lines)) else Result(null, invalid)
    }

    private fun replaceLyrics(line: WordByWordLine, value: String): WordByWordLine? {
        val original = line.text
        val joined = line.segments.joinToString("") { it.text }
        val segments = if (joined == original) line.segments
            else mapDisplaySegments(joined, original, line.segments) ?: return null
        val words = if (original.codePointCount(0, original.length) == value.codePointCount(0, value.length)) {
            var offset = 0
            segments.map { word ->
                val end = value.offsetByCodePoints(offset, word.text.codePointCount(0, word.text.length))
                val replacement = value.substring(offset, end)
                offset = end
                word.copy(text = replacement)
            }
        } else {
            val prefix = original.commonPrefixWith(value).length
            val suffix = original.drop(prefix).commonSuffixWith(value.drop(prefix)).length
            var offset = 0
            segments.map { word ->
                val start = offset
                offset += word.text.length
                when {
                    (offset <= prefix) && (offset < original.length) -> word
                    (start >= original.length - suffix) && (start > prefix) -> word
                    (start <= prefix) && (offset >= original.length - suffix) ->
                        word.copy(text = value.substring(start, value.length - (original.length - offset)))
                    else -> return null
                }
            }
        }
        if (words.any { it.text.isBlank() }) return null
        return line.copy(text = value, segments = words)
    }

    fun format(document: EditableWordByWordDocument): String = buildList {
        document.metadata.forEach { tag ->
            val canUseTag = metadataTag.matches(tag) && ('\\' !in tag) && ('\r' !in tag) && ('\n' !in tag)
            add(if (canUseTag) tag else "[meta]" + escape(tag))
        }
        document.lines.forEach { line ->
            val background = if (line.isBackground) "bg " else ""
            val header = "[$background${range(line.startMs, line.endMs)}]"
            if (line.isLineOnly) {
                add(header + LINE_ONLY_TAG + escape(line.text))
            } else {
                add(header + formatSegments(line.segments))
                if (line.text != line.segments.joinToString("") { it.text }) add("[text]" + escape(line.text))
            }
            if (line.translatedText.isNotEmpty()) add("[tr]" + escape(line.translatedText))
            if (line.translatedSegments.isNotEmpty()) add("[tr-words]" + formatSegments(line.translatedSegments))
        }
        document.translatedLrc?.let { add("[tr-lrc]" + escape(it)) }
    }.joinToString("\n")

    private val explicitTime = Regex("""(?m)^\s*\[(?:bg )?\d+:\d{2}""")
    fun hasExplicitTime(text: String): Boolean = explicitTime.containsMatchIn(text)

    private val timingSyntax = Regex("""\[(?:bg )?\d+:|<[^>]*>|\[(?:line|tr|tr-words|tr-lrc|text|meta)]""")

    fun hasTimingSyntax(text: String): Boolean = timingSyntax.containsMatchIn(text)

    fun parseEdit(text: String): Result {
        if (!WordByWordLrcParser.hasWordTiming(text) && text.lineSequence().none { rowTag.containsMatchIn(it) }) {
            val validation = LrcParser.validateForStorage(text)
            if (validation.isValid) {
                val lines = LrcParser.parse(text).filterNot { it.isMetadata || it.text.isBlank() }
                val rows = lines.mapIndexed { index, line ->
                    val end = lines.getOrNull(index + 1)?.timeMs ?: (line.timeMs + 1)
                    WordByWordLine(
                        line.timeMs, end.coerceAtLeast(line.timeMs + 1), line.text,
                        isLineOnly = true, translatedText = line.translation.orEmpty(),
                    )
                }
                return Result(EditableWordByWordDocument(rows, text.lines().filter { metadataTag.matches(it.trim()) }))
            }
        }
        return parse(text, allowImplicitLineTiming = true)
    }

    fun parse(text: String, allowImplicitLineTiming: Boolean = false): Result {
        val source = text.lines()
        val native = source.any { line -> rowTag.containsMatchIn(line) || nativeTags.any(line::startsWith) }
        if (!native && source.any { it.isNotBlank() && !metadataTag.matches(it.trim()) }) {
            val validation = WordByWordLrcParser.validateForStorage(text)
            if (!validation.isValid) return Result(null, validation.invalidLineNumbers)
            val document = EditableWordByWordDocument.parse(text)
            return if (document.lines.isNotEmpty() && document.invalidLines().isEmpty()) Result(document)
                else Result(null, document.invalidLines())
        }

        val rows = mutableListOf<WordByWordLine>()
        val rowNumbers = mutableListOf<Int>()
        val metadata = mutableListOf<String>()
        val invalid = mutableSetOf<Int>()
        val attached = mutableSetOf<String>()
        var activeRow = -1
        var translatedLrc: String? = null

        source.forEachIndexed { index, line ->
            val number = index + 1
            val tag = rowTag.find(line)
            when {
                line.isBlank() -> Unit
                tag != null -> {
                    activeRow = -1
                    attached.clear()
                    val start = parseTime(tag.groupValues[2])
                    val end = parseTime(tag.groupValues[3])
                    val body = line.substring(tag.range.last + 1)
                    val isLineOnly = body.startsWith(LINE_ONLY_TAG)
                        || (allowImplicitLineTiming && '<' !in body && '>' !in body)
                    val words = if (isLineOnly) emptyList() else parseSegments(body)
                    val rowText = if (isLineOnly) unescape(body.removePrefix(LINE_ONLY_TAG))
                        else words?.joinToString("") { it.text }
                    if ((start == null) || (end == null) || (words == null) || rowText.isNullOrBlank()) {
                        invalid += number
                    } else {
                        rows += WordByWordLine(
                            startMs = start,
                            endMs = end,
                            text = rowText,
                            segments = words,
                            isLineOnly = isLineOnly,
                            isBackground = tag.groupValues[1].isNotEmpty(),
                        )
                        rowNumbers += number
                        activeRow = rows.lastIndex
                    }
                }
                line.startsWith("[meta]") -> {
                    val value = unescape(line.substring(6))
                    if (value.isNullOrBlank()) invalid += number else metadata += value
                    activeRow = -1
                }
                metadataTag.matches(line) -> {
                    metadata += line.trim()
                    activeRow = -1
                }
                line.startsWith("[tr-lrc]") -> {
                    val value = unescape(line.substring(8))
                    if ((value == null) || (translatedLrc != null)) invalid += number else translatedLrc = value
                    activeRow = -1
                }
                else -> {
                    val marker = line.substringBefore(']') + "]"
                    val row = rows.getOrNull(activeRow)
                    if ((row == null) || !attached.add(marker)) {
                        invalid += number
                        return@forEachIndexed
                    }
                    val value = line.drop(marker.length)
                    val updated = when (marker) {
                        "[text]" -> unescape(value)?.takeIf { !row.isLineOnly && it.isNotBlank() }
                            ?.let { row.copy(text = it) }
                        "[tr]" -> unescape(value)?.let { row.copy(translatedText = it) }
                        "[tr-words]" -> parseSegments(value)?.takeIf { words ->
                            val latestEnd = row.endMs + 1
                            words.all { (it.startMs >= row.startMs) && (it.endMs <= latestEnd) }
                        }?.let { row.copy(translatedSegments = it) }
                        else -> null
                    }
                    if (updated == null) invalid += number else rows[activeRow] = updated
                }
            }
        }

        val document = EditableWordByWordDocument(rows, metadata, translatedLrc)
        document.invalidLines().forEach { invalid += rowNumbers[it - 1] }
        return if (invalid.isEmpty()) Result(document.copy(lines = rows.sortedBy { it.startMs })) else Result(null, invalid.sorted())
    }

    private fun formatSegments(segments: List<WordByWordSegment>): String =
        segments.joinToString("") { "<${range(it.startMs, it.endMs)}>${escape(it.text)}" }

    private fun range(start: Long, end: Long): String =
        "${EditableWordByWordDocument.formatTime(start)}-${EditableWordByWordDocument.formatTime(end)}"

    private fun parseTime(value: String): Long? {
        val minutes = value.substringBefore(':').toLongOrNull() ?: return null
        val seconds = value.substringAfter(':').substringBefore('.').toLong()
        val millis = value.substringAfter('.').toLong()
        val maxMinutes = (Long.MAX_VALUE - 60_050) / 60_000
        if ((seconds >= 60) || (minutes > maxMinutes)) return null
        return (minutes * 60_000) + (seconds * 1_000) + millis
    }

    private fun parseSegments(value: String): List<WordByWordSegment>? {
        val words = mutableListOf<WordByWordSegment>()
        var offset = 0
        for (match in segment.findAll(value)) {
            if (match.range.first != offset) return null
            val start = parseTime(match.groupValues[1]) ?: return null
            val end = parseTime(match.groupValues[2]) ?: return null
            val text = unescape(match.groupValues[3]) ?: return null
            if (text.isBlank() || (start >= end)) return null
            words += WordByWordSegment(text, start, end)
            offset = match.range.last + 1
        }
        return words.takeIf { it.isNotEmpty() && (offset == value.length) }
    }

    private fun escape(text: String): String = buildString {
        text.forEach { character ->
            when (character) {
                '\\', '<', '>' -> append('\\').append(character)
                '\r' -> append("\\r")
                '\n' -> append("\\n")
                else -> append(character)
            }
        }
    }

    private fun unescape(text: String): String? = buildString {
        var index = 0
        while (index < text.length) {
            val character = text[index++]
            if (character != '\\') {
                append(character)
                continue
            }
            if (index == text.length) return null
            when (val escaped = text[index++]) {
                '\\', '<', '>' -> append(escaped)
                'r' -> append('\r')
                'n' -> append('\n')
                else -> return null
            }
        }
    }
}
