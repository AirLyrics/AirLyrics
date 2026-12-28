package com.andsi.airlyrics.app.interaction

import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.EditableWordByWordDocument

internal object LrcTextWithoutTimes {
    private val prefix = Regex("""(?m)^(?:[ \t]*\[\d+:\d{2}(?:[.:]\d{1,3})?])+""")

    fun hide(source: String): String {
        val tags = prefix.toPattern().matcher(source)
        if (!tags.find()) return source
        return buildString(source.length) {
            var from = 0
            do {
                append(source, from, tags.start())
                from = tags.end()
            } while (tags.find())
            append(source, from, source.length)
        }
    }

    fun mapOffset(source: String, offset: Int, toCodes: Boolean): Int {
        var result = offset
        val tags = prefix.toPattern().matcher(source)
        while (tags.find()) {
            val start = tags.start()
            val length = tags.end() - start
            if (toCodes) {
                if (start > result) break
                result += length
            } else {
                if (start >= offset) break
                result -= minOf(length, offset - start)
            }
        }
        return result
    }

    fun edit(source: String, edited: String, start: Int, removed: Int): String {
        if (edited.isEmpty()) return edited
        val visible = hide(source)
        if (edited == visible) return source
        val end = start + removed
        val insertedEnd = edited.length - (visible.length - end)
        val replacement = edited.substring(start, insertedEnd)
        val from = mapOffset(source, start, toCodes = true)
        val to = if (removed == 0) from else mapOffset(source, end, toCodes = true)
        // Deleting entire lines keeps the next surviving line's own timestamp.
        if (replacement.isEmpty() && visible.getOrNull(end - 1) == '\n' &&
            (start == 0 || visible[start - 1] == '\n')
        ) {
            return source.removeRange(source.lastIndexOf('\n', from - 1) + 1, source.lastIndexOf('\n', to - 1) + 1)
        }
        val lineStart = source.lastIndexOf('\n', from - 1) + 1
        val replacesPrefix = (start == 0 || visible[start - 1] == '\n') && prefix.matchesAt(edited, start)
        val begin = if (replacesPrefix) lineStart else from
        if ('\n' !in replacement) return source.replaceRange(begin, to, replacement)
        val lines = source.substring(from, to).split('\n')
        val timed = buildString {
            replacement.split('\n').forEachIndexed { index, line ->
                if (index > 0) {
                    append('\n')
                    if (index < lines.size && !prefix.matchesAt(line, 0)) {
                        prefix.find(lines[index])?.let { append(it.value) }
                    }
                }
                append(line)
            }
        }
        return source.replaceRange(begin, to, timed)
    }
}

internal class EditableLrcDocument private constructor(
    val rows: MutableList<Row>,
    private val lineBreak: String,
    private var wordDocument: EditableWordByWordDocument? = null,
) {
    internal class Row(
        var raw: String,
        var ending: String,
        var timestamp: String?,
        var lyric: String,
        var wordLine: WordByWordLine? = null,
    ) {
        val isTimed: Boolean get() = timestamp != null
        val isVisible: Boolean get() = isTimed || raw.isNotBlank()
    }

    val isWordByWord: Boolean get() = wordDocument != null

    fun serialize(): String = wordDocument?.copy(lines = rows.mapNotNull { it.wordLine })?.serialize()
        ?: buildString { rows.forEach { append(it.raw); append(it.ending) } }

    fun updateWord(row: Row, line: WordByWordLine) {
        val previous = row.wordLine
        val translations = wordDocument?.translatedLrc
        if (previous != null && !previous.isBackground && previous.startMs != line.startMs && translations != null) {
            val track = from(translations)
            val keepPreviousTime = rows.any {
                it !== row && it.wordLine?.let { other -> !other.isBackground && other.startMs == previous.startMs } == true
            }
            val tag = "[${EditableWordByWordDocument.formatTime(line.startMs)}]"
            track.rows.filter {
                it.timestamp?.removeSurrounding("[", "]")?.let(EditableWordByWordDocument::parseTime) == previous.startMs
            }.forEach { translation ->
                val index = track.rows.indexOf(translation)
                if (keepPreviousTime) track.insertAfter(index, tag, translation.lyric)
                else track.update(index, tag, translation.lyric)
            }
            wordDocument = wordDocument?.copy(translatedLrc = track.serialize())
        }
        row.wordLine = line
        row.timestamp = "[${EditableWordByWordDocument.formatTime(line.startMs)}]"
        row.lyric = line.text
    }

    fun update(index: Int, timestamp: String, lyric: String) {
        rows[index].apply {
            this.timestamp = timestamp
            this.lyric = lyric
            raw = timestamp + lyric
        }
    }

    fun insertAfter(index: Int, timestamp: String, lyric: String): Row {
        val preceding = rows[index]
        val newEnding = preceding.ending
        if (newEnding.isEmpty()) preceding.ending = lineBreak
        return Row(timestamp + lyric, newEnding, timestamp, lyric).also { rows.add(index + 1, it) }
    }

    fun append(timestamp: String, lyric: String): Row {
        if (rows.isNotEmpty()) return insertAfter(rows.lastIndex, timestamp, lyric)
        return Row(timestamp + lyric, "", timestamp, lyric).also(rows::add)
    }

    fun removeAt(index: Int) {
        val removed = rows.removeAt(index)
        val removedLastRow = index == rows.size
        if (removedLastRow && removed.ending.isEmpty()) rows.lastOrNull()?.ending = ""
    }

    companion object {
        private val timedRow = Regex("""^[ \t]*(\[\d{1,2}:\d{2}(?:[.:]\d{1,3})?])(.*)$""")
        private val lineBreaks = Regex("\r\n|\n|\r")

        fun from(text: String): EditableLrcDocument {
            val rows = mutableListOf<Row>()
            var start = 0
            var preferredBreak = "\n"
            lineBreaks.findAll(text).forEach { breakMatch ->
                if (rows.isEmpty()) preferredBreak = breakMatch.value
                rows += row(text.substring(start, breakMatch.range.first), breakMatch.value)
                start = breakMatch.range.last + 1
            }
            if (start < text.length) rows += row(text.substring(start), "")
            return EditableLrcDocument(rows, preferredBreak)
        }

        fun fromWords(text: String): EditableLrcDocument {
            val document = EditableWordByWordDocument.parse(text)
            return EditableLrcDocument(
                document.lines.map { line ->
                    Row("", "", "[${EditableWordByWordDocument.formatTime(line.startMs)}]", line.text, line)
                }.toMutableList(),
                "\n",
                document,
            )
        }

        fun normalizedTimestamp(input: String): String? {
            val tag = timeTagInput(input)
            return tag.takeIf { LrcParser.validateTimeTag(it) == LrcParser.TimeTagValidation.VALID }
        }

        fun timeTagInput(input: String): String {
            val value = input.trim()
            return if (value.startsWith('[') || value.endsWith(']')) value else "[$value]"
        }

        fun normalizedLyric(input: String): String {
            val lines = input.replace("\r\n", "\n").replace('\r', '\n')
            if ('\n' !in lines) return input
            return lines.split('\n')
                .map(String::trim)
                .filter(String::isNotEmpty)
                .joinToString(" / ")
        }

        fun canStoreAsOneRow(timestamp: String, lyric: String): Boolean =
            LrcParser.parse(timestamp + lyric).size == 1 &&
                LrcParser.validateForStorage(timestamp + lyric).invalidLineNumbers.isEmpty()

        private fun row(raw: String, ending: String): Row {
            val match = timedRow.matchEntire(raw)
            val tag = match?.groupValues?.get(1)
                ?.takeIf { LrcParser.parse(raw).size == 1 }
            return Row(raw, ending, tag, if (tag == null) raw else match.groupValues[2])
        }
    }
}
