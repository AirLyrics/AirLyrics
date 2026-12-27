package com.andsi.airlyrics.core.text

import android.content.Context

/**
 * Script helpers for lyric display.
 *
 * Uses the OpenCC *tw2s* chain (Traditional Chinese, Taiwan standard → Simplified Chinese):
 *
 *  1. `TWVariantsRevPhrases` plus the inverse of `TWVariants`, so the traditional variant of the
 *     continuative particle (U+8457 -> U+7740) is converted while dictionary phrases such as the
 *      "famous/works" compounds stay untouched (the phrase wins the longest match);
 *  2. `TSPhrases` plus `TSCharacters`.
 *
 * Only the dictionaries are bundled, not the OpenCC engine: lyrics are short strings, so a
 * longest-match lookup over a few thousand entries is enough and keeps the APK small.
 */
object ChineseText {

    private const val ASSET_DIR = "opencc"

    private class Stage(
        val phrases: Map<String, String> = emptyMap(),
        // Values are strings: a few rare characters map to a supplementary code point (𫇭) which
        // does not fit in a single Char.
        val chars: Map<Char, String> = emptyMap(),
    ) {
        // UTF-16 lengths match substring offsets, including supplementary TSCharacters keys.
        val lengthsByFirst = HashMap<Char, IntArray>()

        init {
            for (key in phrases.keys) {
                val first = key.firstOrNull() ?: continue
                val lengths = lengthsByFirst[first]
                if (lengths == null) {
                    lengthsByFirst[first] = intArrayOf(key.length)
                } else if (key.length !in lengths) {
                    lengthsByFirst[first] = lengths + key.length
                }
            }
            lengthsByFirst.values.forEach { it.sortDescending() }
        }
    }

    @Volatile
    private var twStage = Stage()

    @Volatile
    private var tsStage = Stage()

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        load { path -> context.assets.open(path) }
    }

    internal fun resetForTest() {
        synchronized(this) {
            loaded = false
            twStage = Stage()
            tsStage = Stage()
        }
    }

    internal fun loadFromDirectory(directory: java.io.File) {
        load { path -> java.io.File(directory, path.substringAfterLast('/')).inputStream() }
    }

    private fun load(open: (String) -> java.io.InputStream) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val twVariants = runCatching { readPairs(open("$ASSET_DIR/TWVariants.txt")) }
                .getOrDefault(emptyList())
            val inverted = buildMap {
                // TWVariants maps the simplified form to the traditional variant; t2s needs the
                // reverse direction.
                twVariants.forEach { (source, target) ->
                    if (source.length == 1 && target.isNotEmpty() && target[0] !in this) {
                        put(target[0], source)
                    }
                }
            }
            val twPhrases = runCatching {
                readPairs(open("$ASSET_DIR/TWVariantsRevPhrases.txt"))
            }.getOrDefault(emptyList()).toMap()
            twStage = Stage(phrases = twPhrases, chars = inverted)

            val tsCharacterPairs = runCatching {
                readPairs(open("$ASSET_DIR/TSCharacters.txt"))
            }.getOrDefault(emptyList()).filter { it.second.isNotEmpty() }
            val tsPhrases = runCatching {
                readPairs(open("$ASSET_DIR/TSPhrases.txt"))
            }.getOrDefault(emptyList()).toMap() + tsCharacterPairs.filter { it.first.length > 1 }
            tsStage = Stage(
                phrases = tsPhrases,
                chars = tsCharacterPairs
                    .filter { it.first.length == 1 }
                    .associateBy(keySelector = { it.first[0] }) { it.second },
            )
            loaded = true
        }
    }

    internal fun installTableForTest(
        entries: Map<Char, Char>,
        variants: Map<Char, Char> = emptyMap(),
        variantPhrases: Map<String, String> = emptyMap(),
        phrases: Map<String, String> = emptyMap(),
    ) {
        synchronized(this) {
            tsStage = Stage(chars = entries.mapValues { it.value.toString() }, phrases = phrases)
            twStage = Stage(chars = variants.mapValues { it.value.toString() }, phrases = variantPhrases)
            loaded = true
        }
    }

    fun toSimplified(text: String): String {
        if (text.isEmpty() || !loaded) return text
        return convert(convert(text, twStage), tsStage)
    }

    /** Source UTF-16 boundaries mapped through both full-text, phrase-aware stages.
     * Interior boundaries of length-changing replacements are deliberately unavailable.
     */
    internal fun simplifiedBoundaries(text: String): Pair<String, IntArray> {
        val first = IntArray(text.length + 1) { -1 }
        val intermediate = convert(text, twStage, first)
        val second = IntArray(intermediate.length + 1) { -1 }
        val result = convert(intermediate, tsStage, second)
        return result to IntArray(first.size) { index ->
            first[index].takeIf { it >= 0 }?.let { second[it] } ?: -1
        }
    }

    /**
     * True when [translation] is just [original] rewritten in simplified characters.
     *
     * Whitespace and punctuation are ignored: translators routinely swap full-width punctuation,
     * and that must not turn a script conversion into a "real" translation.
     */
    fun isScriptConversion(original: String, translation: String): Boolean {
        if (original.isBlank() || translation.isBlank()) return false
        val left = comparisonForm(original)
        val right = comparisonForm(translation)
        return left.isNotEmpty() && right.isNotEmpty() && left == right
    }

    /**
     * Drops a repeated tail that singers add for emphasis, so it cannot make a script duplicate
     * look like a real translation: "…睡得著(睡得著)", "…還是會繞會繞", "…是一種解藥解藥".
     *
     * Only the comparison uses this — the displayed line keeps everything the artist sang.
     */
    internal fun stripPerformanceRepeat(text: String): String {
        var value = text.trim()
        // A bracket anywhere is evidence of an echo; it also allows a one-character repeat
        // ("…睡得着着)") that would otherwise read as an ordinary word ("想想").
        val hadBracket = value.any { it == '(' || it == ')' || it == '\uFF08' || it == '\uFF09' }
        // A parenthetical echo can lose its opening bracket when the parser only keeps the sung
        // span ("…的阻礙的阻礙)"), so drop complete groups first, then stray closers.
        // A line that is nothing but a parenthetical annotation ("(一步兩步…牽手)") must not be
        // emptied: only strip a trailing group that follows some other text.
        value = value.replace(Regex("(?<=.)\\s*[（(][^（）()]{1,24}[）)]\\s*$"), "").trim()
        value = value.trimEnd(')', '）', ' ', '\u3000').trim()
        // Spaces inside the echo must not hide the repeat. Detect on a compact copy, but return
        // the original text when there is no echo: callers use its length for timing.
        val compact = value.replace(Regex("\\s+"), "")
        val length = compact.length
        val minimumRepeatLength = if (hadBracket) 1 else 2
        for (repeatLength in (length / 2) downTo minimumRepeatLength) {
            val tail = compact.substring(length - repeatLength)
            if (compact.regionMatches(length - 2 * repeatLength, tail, 0, repeatLength)) {
                return compact.substring(0, length - repeatLength)
            }
            if (length - 2 * repeatLength - 1 >= 0) {
                val particle = compact[length - repeatLength - 1]
                if ((particle.code == 0x7684 || particle.code == 0x5730 || particle.code == 0x5F97) &&
                    compact.regionMatches(length - 2 * repeatLength - 1, tail, 0, repeatLength)
                ) {
                    return compact.substring(0, length - repeatLength - 1)
                }
            }
        }
        return value
    }

    fun normalizedForm(text: String): String {
        var value = comparable(toSimplified(text))
        repeat(2) {
            val next = comparable(toSimplified(value))
            if (next == value) return value
            value = next
        }
        return value
    }

    fun comparisonForm(text: String): String {
        var value = comparable(toSimplified(stripPerformanceRepeat(text)))
        // Some simplified characters have their own mapping (么 -> 幺), so a single pass is not a
        // fixed point: converting a line and a segment that was already simplified could land on
        // different characters. Converge both sides the same way.
        repeat(2) {
            val next = comparable(toSimplified(value))
            if (next == value) return value
            value = next
        }
        return value
    }

    private fun comparable(text: String): String {
        val stripped = buildString(text.length) {
            text.forEach { character ->
                // Apple occasionally wraps a line with bidi marks (LRM/RLM/embedding controls).
                // They are invisible but break character-by-character comparison.
                if (Character.getType(character) == Character.FORMAT.toInt()) return@forEach
                if (
                    character.isWhitespace() ||
                    character in "\uFF0C\u3002\uFF01\uFF1F\u3001\uFF1B\uFF1A,.!?;:\u00B7\u2026\u2014\uFF08\uFF09()\u3010\u3011[]"
                ) return@forEach
                append(foldComparisonVariant(character))
            }
        }
        return stripped
    }

    private fun foldComparisonVariant(character: Char): Char = when (character.code) {
        0x59B3 -> 0x4F60.toChar()
        0x7942 -> 0x4ED6.toChar()
        0x7260 -> 0x5B83.toChar()
        0x8457 -> 0x7740.toChar()   // 著 -> 着 (lyric usage; tw2s only covers a few phrases)
        0x8367 -> 0x8424.toChar()   // 荧 -> 萤 (荧幕/萤幕 are the same word in different standards)
        else -> character
    }

    private fun convert(text: String, stage: Stage, boundaries: IntArray? = null): String {
        val builder = StringBuilder(text.length)
        fun appendMapped(start: Int, end: Int, replacement: String) {
            if (boundaries == null) {
                builder.append(replacement)
                return
            }
            val outputStart = builder.length
            boundaries[start] = outputStart
            if (text.codePointCount(start, end) == replacement.codePointCount(0, replacement.length)) {
                var source = start
                var target = 0
                while (source < end) {
                    source += Character.charCount(text.codePointAt(source))
                    target += Character.charCount(replacement.codePointAt(target))
                    boundaries[source] = outputStart + target
                }
            }
            builder.append(replacement)
            boundaries[end] = builder.length
        }
        boundaries?.set(0, 0)
        var index = 0
        scan@ while (index < text.length) {
            val character = text[index]
            val lengths = stage.lengthsByFirst[character]
            if (lengths != null) {
                for (length in lengths) {
                    if (length > text.length - index) continue
                    val replacement = stage.phrases[text.substring(index, index + length)] ?: continue
                    // Single-unit phrases take precedence over the plain character table.
                    val width = if (length == 1) Character.charCount(text.codePointAt(index)) else length
                    appendMapped(index, index + width, replacement)
                    index += width
                    continue@scan
                }
            }
            val end = index + Character.charCount(text.codePointAt(index))
            val replacement = stage.chars[character]
            if (replacement == null) {
                builder.append(text, index, end)
                boundaries?.set(end, builder.length)
            } else {
                appendMapped(index, end, replacement)
            }
            index = end
        }
        return builder.toString()
    }

    private fun readPairs(input: java.io.InputStream): List<Pair<String, String>> =
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.filter { it.isNotEmpty() && !it.startsWith('#') }
                .mapNotNull { line ->
                    val parts = line.split('\t')
                    if (parts.size < 2) return@mapNotNull null
                    val target = parts[1].trim().split(' ').firstOrNull().orEmpty()
                    if (parts[0].isEmpty() || target.isEmpty()) null else parts[0] to target
                }
                .toList()
        }

    fun containsTraditional(text: String): Boolean = toSimplified(text) != text

    fun traditionalCharacterCount(text: String): Int = text.count { character ->
        isHan(character) && toSimplified(character.toString()) != character.toString()
    }

    private fun isHan(character: Char): Boolean {
        val code = character.code
        return code in 0x3400..0x4DBF || code in 0x4E00..0x9FFF || code in 0xF900..0xFAFF
    }
}
