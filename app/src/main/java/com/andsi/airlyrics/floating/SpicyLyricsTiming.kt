package com.andsi.airlyrics.floating

import android.icu.text.BreakIterator
import android.text.Spannable
import android.text.Spanned
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import java.util.Locale

private const val EMPHASIS_END_LEAD_MS = 250L

/** UTF-16 ranges; character splitting always follows ICU extended grapheme boundaries. */
internal data class SpicyTiming(
    val start: Int, val end: Int, val startMs: Long, val endMs: Long,
    val emphasized: Boolean, val motion: Boolean,
    val groupStartMs: Long = startMs, val groupEndMs: Long = endMs,
    val letterIndex: Int = 0, val letterCount: Int = 1,
    val sixSeven: SixSeven? = null,
)

internal fun spicyTimings(
    line: WordByWordLine,
    text: String,
    displaySegments: List<WordByWordSegment> = line.segments,
    mode: WordByWordAnimationMode = WordByWordAnimationMode.SPICY,
): List<SpicyTiming> {
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
    val result = mutableListOf<SpicyTiming>()
    var cursor = 0
    for ((segmentText, startMs, endMs) in displaySegments) {
        val word = segmentText.trim()
        if (word.isEmpty()) continue
        val start = text.indexOf(word, cursor)
        if (start < 0 || endMs <= startMs) return emptyList()
        val end = start + word.length
        if (!iterator.isBoundary(start) || !iterator.isBoundary(end)) return emptyList()
        cursor = end
        // Keep joining scripts and bidirectional runs intact, including their shaping context.
        val motion = word.codePoints().allMatch {
            val script = Character.UnicodeScript.of(it)
            script == Character.UnicodeScript.LATIN || script == Character.UnicodeScript.HAN ||
                script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA ||
                script == Character.UnicodeScript.HANGUL || script == Character.UnicodeScript.COMMON ||
                script == Character.UnicodeScript.INHERITED
        }
        if (mode != WordByWordAnimationMode.SPICY || !motion || endMs - startMs < 1000L) {
            val movable = motion && (mode != WordByWordAnimationMode.SIX_SEVEN ||
                word.codePoints().anyMatch(Character::isLetterOrDigit))
            result += SpicyTiming(start, end, startMs, endMs, emphasized = false, motion = movable)
            continue
        }
        val boundaries = mutableListOf(start)
        var next = iterator.following(start)
        while (next != BreakIterator.DONE && next <= end) {
            boundaries += next
            next = iterator.next()
        }
        if (boundaries.size > 2) {
            val count = boundaries.lastIndex
            val emphasisEndMs = endMs - EMPHASIS_END_LEAD_MS
            val emphasisDuration = emphasisEndMs - startMs
            for (i in 0 until count) {
                result += SpicyTiming(
                    boundaries[i], boundaries[i + 1],
                    startMs + emphasisDuration * i / count,
                    startMs + emphasisDuration * (i + 1) / count, emphasized = true, motion = true,
                    groupStartMs = startMs, groupEndMs = emphasisEndMs,
                    letterIndex = i, letterCount = count,
                )
            }
        } else {
            result += SpicyTiming(start, end, startMs, endMs, emphasized = false, motion = true)
        }
    }
    if (mode == WordByWordAnimationMode.SIX_SEVEN) result.pairSixSevenWords()
    return result
}

private fun MutableList<SpicyTiming>.pairSixSevenWords() {
    sortBy(SpicyTiming::startMs)
    var next: SixSeven? = null
    for (index in indices.reversed()) {
        val word = this[index]
        if (!word.motion) continue
        val followingBeat = next?.lift
        if (word.startMs != followingBeat?.startMs) {
            val endMs = minOf(word.endMs, followingBeat?.startMs ?: word.endMs)
            next = SixSeven(SixSeven.Beat(word.startMs, endMs), followingBeat)
        }
        this[index] = word.copy(sixSeven = next)
    }
}

internal fun Spannable.addWordAnimationSpans(
    line: WordByWordLine,
    displayText: String,
    highlight: Int,
    mode: WordByWordAnimationMode,
    hideUnsungWords: Boolean,
    segments: List<WordByWordSegment> = line.segments,
    offset: Int = 0,
): Boolean = addWordAnimationSpans(spicyTimings(line, displayText, segments, mode), highlight, mode, hideUnsungWords, offset)

internal fun Spannable.addWordAnimationSpans(
    timings: List<SpicyTiming>,
    highlight: Int,
    mode: WordByWordAnimationMode,
    hideUnsungWords: Boolean,
    offset: Int = 0,
): Boolean {
    for (timing in timings) {
        setSpan(
            SpicyLyricsSpan(timing, highlight, mode, hideUnsungWords),
            offset + timing.start,
            offset + timing.end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    return timings.isNotEmpty()
}

internal fun spicyProgress(positionMs: Long, startMs: Long, endMs: Long): Float =
    ((positionMs - startMs).toDouble() / (endMs - startMs).coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)

internal class SpicySpring(private val frequency: Double, private val damping: Double, var value: Float) {
    private var velocity = 0.0
    fun reset(target: Float) { value = target; velocity = 0.0 }
    fun step(target: Float, seconds: Double): Float {
        val omega = frequency * 2 * Math.PI
        val damped = omega * kotlin.math.sqrt(1 - damping * damping)
        val displacement = value - target
        val decay = kotlin.math.exp(-damping * omega * seconds)
        val sin = kotlin.math.sin(damped * seconds)
        val cos = kotlin.math.cos(damped * seconds)
        val b = (velocity + damping * omega * displacement) / damped
        value = (target + decay * (displacement * cos + b * sin)).toFloat()
        velocity = decay * (velocity * cos - (damping * omega * b + damped * displacement) * sin)
        return value
    }
}
