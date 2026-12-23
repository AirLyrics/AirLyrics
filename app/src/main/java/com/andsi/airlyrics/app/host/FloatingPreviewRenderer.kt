package com.andsi.airlyrics.app.host

import android.animation.ValueAnimator
import android.icu.text.BreakIterator
import android.os.SystemClock
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.floating.FloatingLyricsTextView
import com.andsi.airlyrics.floating.INTERLUDE_COUNTDOWN_MS
import com.andsi.airlyrics.floating.INTERLUDE_DOTS
import com.andsi.airlyrics.floating.InterludeDotsSpan
import com.andsi.airlyrics.floating.InterludeLine
import com.andsi.airlyrics.floating.LyricsInterlude
import com.andsi.airlyrics.floating.LyricsTextAnimationTarget
import com.andsi.airlyrics.floating.ScalePopIn
import com.andsi.airlyrics.floating.SpicyLyricsSpan
import com.andsi.airlyrics.floating.SpicyLineSpan
import com.andsi.airlyrics.floating.SpicyLineTiming
import com.andsi.airlyrics.floating.addWordAnimationSpans
import com.andsi.airlyrics.floating.wordByWordHighlightProgress
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.ui.model.FloatingPreviewHighlightProgress
import com.andsi.airlyrics.ui.model.FloatingPreviewPlayback
import com.andsi.airlyrics.ui.pages.floating.FloatingPageTokens
import java.util.Locale

internal fun applyPreviewLyricsHighlight(
    text: SpannableStringBuilder,
    currentLine: String,
    start: Int,
    color: Int,
    mode: WordByWordAnimationMode = WordByWordAnimationMode.SPICY,
    hideUnsungWords: Boolean = false,
) {
    val words = if (hideUnsungWords || mode.highlightsWholeWord) previewWordRanges(currentLine)
    else Regex("\\S+").findAll(currentLine).map { it.range }.toList()
    var time = if (mode.highlightsWholeWord) 200L else 0L
    val segments = words.mapIndexed { index, range ->
        val word = currentLine.substring(range)
        if (mode == WordByWordAnimationMode.CLASSIC) {
            val fill = FloatingPageTokens.PREVIEW_CLASSIC_FILL_MS
            time = fill
            WordByWordSegment(
                word, fill * range.first / currentLine.length,
                fill * (range.last + 1) / currentLine.length,
            )
        } else {
            val duration = if (mode == WordByWordAnimationMode.SPICY && index == words.lastIndex) 1800L else 450L
            WordByWordSegment(word, time, time + duration).also { time += duration }
        }
    }
    val line = WordByWordLine(0L, time, currentLine, segments)
    text.addWordAnimationSpans(line, currentLine, color, mode, hideUnsungWords, offset = start)
}

private fun previewWordRanges(text: String): List<IntRange> = buildList {
    val words = BreakIterator.getWordInstance(Locale.ROOT).apply { setText(text) }
    var start = words.first()
    var end = words.next()
    while (end != BreakIterator.DONE) {
        if (text.substring(start, end).isNotBlank()) add(start until end)
        start = end
        end = words.next()
    }
}

internal fun applyPreviewLyricsLine(
    text: SpannableStringBuilder, start: Int, end: Int, lineOffset: Int, partIndex: Int, color: Int, animated: Boolean = true,
) {
    val startMs = lineOffset * 4_000L
    text.setSpan(
        SpicyLineSpan(SpicyLineTiming(lineOffset, partIndex, startMs, startMs + 4_000L), color, animated),
        start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
    )
}

internal fun updatePreviewLyricsText(
    view: TextView,
    text: CharSequence,
    shouldRepeat: () -> Boolean = { true },
): Long {
    view.text = text
    val defaultCycleMs = FloatingPageTokens.PREVIEW_CLASSIC_CYCLE_MS
    if (view !is FloatingLyricsTextView) return defaultCycleMs
    val spans = (view.text as? Spanned)?.getSpans(0, view.text.length, SpicyLyricsSpan::class.java).orEmpty()
    val endMs = spans.maxOfOrNull { span ->
        if (span.mode == WordByWordAnimationMode.SCALE_POP_IN) {
            maxOf(span.timing.endMs, span.timing.groupStartMs + ScalePopIn.DURATION_MS)
        } else span.timing.endMs
    } ?: 0L
    val lineSpans = (view.text as? Spanned)?.getSpans(0, view.text.length, SpicyLineSpan::class.java).orEmpty()
    val lineEnd = lineSpans.firstOrNull { it.timing.startMs == 0L }?.timing?.endMs ?: 0L
    val clock = when {
        lineEnd > 0 -> FloatingPreviewPlaybackClock(lineEnd + 800, lineEnd - 1, shouldRepeat)
        endMs > 0 -> FloatingPreviewPlaybackClock(endMs + 1000, shouldRepeat = shouldRepeat)
        else -> null
    }
    val classic = spans.any { it.haloOnly }
    view.onPreviewVisibilityChanged = clock?.let { it::setVisible }
    clock?.setVisible(view.previewEffectsVisible)
    view.updateSpicyPlayback(clock?.let { it::position }, !classic)
    return if (classic) defaultCycleMs else clock?.cycleMs ?: defaultCycleMs
}

internal class FloatingPreviewPlaybackController(
    override val view: FloatingLyricsTextView,
    initialLyrics: CharSequence,
    private val onPlaybackChanged: () -> Unit,
) : FloatingPreviewPlayback {
    private sealed interface Phase {
        data object LyricsOnly : Phase
        data object InterludeReady : Phase
        data class Interlude(val startedAtMs: Long) : Phase
        data class Lyrics(val startedAtMs: Long) : Phase
    }

    private var phase: Phase = Phase.LyricsOnly
    private var visible = false
    private var lyricsCycleMs = updatePreviewLyricsText(view, initialLyrics) { !loopsWithInterlude }

    override val showingInterlude: Boolean get() = (phase == Phase.InterludeReady) || (phase is Phase.Interlude)
    override val loopsWithInterlude: Boolean get() = phase != Phase.LyricsOnly

    private val dots = SpannableString(INTERLUDE_DOTS).apply {
        setSpan(
            InterludeDotsSpan(view, PREVIEW_INTERLUDE, ::interludePositionMs) { visible && (phase is Phase.Interlude) },
            0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }

    private val nextBoundary = Runnable {
        if (!visible) return@Runnable
        val now = SystemClock.uptimeMillis()
        when (val current = phase) {
            is Phase.Interlude -> {
                if (now - current.startedAtMs >= INTERLUDE_COUNTDOWN_MS) {
                    enter(Phase.Lyrics(now))
                    onPlaybackChanged()
                } else {
                    view.invalidate()
                    scheduleNextBoundary()
                }
            }
            is Phase.Lyrics -> {
                enter(Phase.Interlude(now))
                onPlaybackChanged()
            }
            else -> Unit
        }
    }

    override fun updateLyrics(text: CharSequence) {
        lyricsCycleMs = updatePreviewLyricsText(view, text) { !loopsWithInterlude }
        scheduleNextBoundary()
    }

    override fun syncVisibility(visible: Boolean, interludeEnabled: Boolean, collapsing: Boolean) {
        val wasVisible = this.visible
        this.visible = visible
        when {
            !interludeEnabled -> enter(Phase.LyricsOnly)
            visible -> {
                if ((phase == Phase.LyricsOnly) || (phase == Phase.InterludeReady)) {
                    enter(Phase.Interlude(SystemClock.uptimeMillis()))
                } else if (!wasVisible) {
                    scheduleNextBoundary()
                }
            }
            collapsing -> view.removeCallbacks(nextBoundary)
            else -> enter(Phase.InterludeReady)
        }
        view.syncPreviewVisibility(visible && !showingInterlude)
    }

    private fun enter(next: Phase) {
        if (phase == next) return
        phase = next
        view.setPreviewInterlude(dots.takeIf { showingInterlude })
        scheduleNextBoundary()
    }

    private fun interludePositionMs(): Long =
        (phase as? Phase.Interlude)?.let { SystemClock.uptimeMillis() - it.startedAtMs } ?: 0L

    private fun scheduleNextBoundary() {
        view.removeCallbacks(nextBoundary)
        if (!visible) return
        val delayMs = when (val current = phase) {
            is Phase.Interlude -> {
                val position = interludePositionMs()
                PREVIEW_INTERLUDE.nextBoundaryMs(position) - position
            }
            is Phase.Lyrics -> lyricsCycleMs - (SystemClock.uptimeMillis() - current.startedAtMs)
            else -> return
        }
        view.postDelayed(nextBoundary, delayMs.coerceAtLeast(0L))
    }

    private companion object {
        val PREVIEW_INTERLUDE = LyricsInterlude(
            previousLine = null,
            nextLine = InterludeLine(0, INTERLUDE_COUNTDOWN_MS),
            wordOnly = false,
        )
    }
}

/** Restart preview time when it returns, rather than catching up on hidden frames. */
internal class FloatingPreviewPlaybackClock(
    val cycleMs: Long,
    private val holdAtMs: Long = Long.MAX_VALUE,
    private val shouldRepeat: () -> Boolean = { true },
    private val uptime: () -> Long = SystemClock::uptimeMillis,
) {
    private var visible = false
    private var started = 0L

    fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value
        started = uptime()
    }

    fun position(): Long {
        if (!visible) return 0L
        val elapsed = (uptime() - started).coerceAtLeast(0L)
        val position = if (shouldRepeat()) elapsed % cycleMs else elapsed.coerceAtMost(cycleMs - 1)
        return position.coerceAtMost(holdAtMs)
    }
}

internal fun hasAnimatedPreviewLyricsHighlight(view: TextView): Boolean {
    val text = view.text as? Spanned ?: return false
    return text.getSpans(0, text.length, SpicyLyricsSpan::class.java).any { !it.haloOnly } ||
        text.getSpans(0, text.length, SpicyLineSpan::class.java).any { it.animated }
}

internal fun animatePreviewLyricsText(view: TextView, durationMs: Long) {
    val target = view as? LyricsTextAnimationTarget
    view.animate().cancel()
    target?.cancelLyricsTextAnimation()

    val animate = durationMs > 0L && ValueAnimator.areAnimatorsEnabled()
    val alpha = if (animate) 0f else 1f
    if (target != null) {
        view.alpha = 1f
        target.setLyricsTextAlpha(alpha)
        if (animate) target.animateLyricsTextToRest(durationMs, DecelerateInterpolator())
    } else {
        view.alpha = alpha
        if (animate) {
            view.animate()
                .alpha(1f)
                .setDuration(durationMs)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }
}

internal fun createClassicPreviewProgress(lineText: String): (Long) -> FloatingPreviewHighlightProgress {
    val fillDurationMs = FloatingPageTokens.PREVIEW_CLASSIC_FILL_MS
    val line = WordByWordLine(
        startMs = 0L,
        endMs = fillDurationMs,
        text = lineText,
        segments = listOf(WordByWordSegment(lineText, 0L, fillDurationMs)),
    )
    return { positionMs ->
        val progress = wordByWordHighlightProgress(line, lineText, positionMs)
        FloatingPreviewHighlightProgress(
            completedEnd = progress.completedEnd,
            activeStart = progress.activeStart,
            activeEnd = progress.activeEnd,
            activeFraction = progress.activeFraction,
            hasActiveCharacter = progress.hasActiveCharacter,
        )
    }
}
