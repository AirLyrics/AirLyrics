package com.andsi.airlyrics.floating

import android.graphics.Color
import android.text.NoCopySpan
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.AbsoluteSizeSpan
import com.andsi.airlyrics.core.model.LyricsAttribution
import com.andsi.airlyrics.core.model.displayText
import com.andsi.airlyrics.lyrics.LyricsAccess
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.display.LineLyricsDisplayFormatter
import com.andsi.airlyrics.lyrics.display.conversionSegments
import com.andsi.airlyrics.lyrics.display.mapDisplaySegments
import com.andsi.airlyrics.lyrics.parser.LrcLine
import com.andsi.airlyrics.core.text.ChineseText
import com.andsi.airlyrics.core.text.LyricsDisplayPolicy
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.media.PlaybackClock
import kotlin.math.roundToInt

internal enum class ParsedLyricsAvailability {
    AVAILABLE,
    EMPTY
}

internal class FloatingLyricsRenderer(
    private val textViewProvider: () -> TextView?,
    private val playbackClock: PlaybackClock,
    private val contentModeProvider: () -> LyricsContentDisplayMode = { LyricsContentDisplayMode.default },
    private val scriptPreferenceProvider: () -> LyricsScriptPreference = { LyricsScriptPreference.default },
    private val lineModeProvider: () -> LyricsLineDisplayMode = { LyricsLineDisplayMode.default },
    private val switchAnimationModeProvider: () -> LyricsSwitchAnimationMode = { LyricsSwitchAnimationMode.default },
    private val wordByWordLyricsEnabledProvider: () -> Boolean = { false },
    private val wordByWordHighlightColorProvider: () -> Int = { Color.rgb(120, 220, 255) },
    private val noTranslationTextProvider: () -> String = { "No translation for this lyric" },
    private val wordByWordAnimationModeProvider: () -> WordByWordAnimationMode = { WordByWordAnimationMode.CLASSIC },
    private val durationMsProvider: () -> Long = { 0L },
    private val glowStyleProvider: () -> LyricsGlowStyle = { LyricsGlowStyle() },
    private val hideUnsungWordsProvider: () -> Boolean = { false },
    private val interludeSettingsProvider: () -> LyricsInterludeSettings = { LyricsInterludeSettings() },
) {
    private var access: LyricsAccess? = null
    private var attribution: LyricsAttribution? = null

    private val expiryHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val expiryCheck = Runnable { expireIfNeeded() }

    fun setLyricsAccess(value: LyricsAccess?, attribution: LyricsAttribution? = value?.attribution) {
        expiryHandler.removeCallbacks(expiryCheck)
        access = value
        if (this.attribution != attribution) lastRenderedText = null
        this.attribution = attribution
        value?.let { expiryHandler.postDelayed(expiryCheck, (it.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0)) }
    }

    private fun expireIfNeeded(): Boolean {
        if (access?.isExpired() != true) return false
        clear()
        show { textViewProvider()?.context?.getString(com.andsi.airlyrics.R.string.ui_lyrics_expired).orEmpty() }
        return true
    }

    private fun credited(text: CharSequence): CharSequence {
        val credit = attribution ?: return text
        val view = textViewProvider() ?: return text
        return SpannableStringBuilder(text).apply {
            append("\n")
            val start = length
            append(credit.displayText())
            val size = ((11 * view.resources.configuration.fontScale).toInt().coerceAtLeast(10) / 2f).roundToInt()
            setSpan(AbsoluteSizeSpan(size, true), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(view.currentTextColor, 90)), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private var currentPlainLines: List<LrcLine> = emptyList()
    private var backgroundLines: List<WordByWordLine> = emptyList()
    private var canSearchLeadByTime = false
    private var currentWordByWordLines: List<WordByWordLine> = emptyList()
        set(value) {
            field = value
            classicTiming = null
            spacedSegments = null
            canSearchLeadByTime = value.isNotEmpty() && value.indices.all { index ->
                val line = value[index]
                line.startMs >= 0 && line.endMs >= line.startMs && line.endMs <= Long.MAX_VALUE - 700L &&
                    (index == 0 || value[index - 1].startMs <= line.startMs)
            }
        }
    private var interludes: List<LyricsInterlude> = emptyList()
    private var displayedInterlude: LyricsInterlude? = null
    private var lyricsOffsetMs: Long = 0L
    private var currentMessage: (() -> String)? = null
    private var lastRenderedText: String? = null

    private object RecolorableLyrics : NoCopySpan

    private data class WordAnimationCacheKey(
        val line: WordByWordLine,
        val text: String,
        val segments: List<WordByWordSegment>,
        val color: Int,
        val hideUnsungWords: Boolean,
        val mode: WordByWordAnimationMode,
    )
    private val wordAnimationTextCache = object : LinkedHashMap<WordAnimationCacheKey, CharSequence>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WordAnimationCacheKey, CharSequence>?) = size > 8
    }
    private class ClassicTiming(
        val line: WordByWordLine,
        val text: String,
        val segments: List<WordByWordSegment>,
        val timings: List<SpicyTiming>,
    )

    private var classicTiming: ClassicTiming? = null
    private val spicyClock: () -> Long = { getEstimatedPositionMs() }

    private fun wordAnimationModeForView(): WordByWordAnimationMode =
        if (textViewProvider() is FloatingLyricsTextView && isWordByWordActive()) wordByWordAnimationModeProvider()
        else WordByWordAnimationMode.CLASSIC

    private fun usesSpicyLines() = !isWordByWordActive() &&
        switchAnimationModeProvider() == LyricsSwitchAnimationMode.SPICY &&
        textViewProvider() is FloatingLyricsTextView

    private fun usesLineEffects() = !isWordByWordActive() && textViewProvider() is FloatingLyricsTextView &&
        (switchAnimationModeProvider() == LyricsSwitchAnimationMode.SPICY || glowStyleProvider().enabled)

    fun updateSpicyPlayback() {
        val view = textViewProvider() as? FloatingLyricsTextView ?: return
        view.updateLyricsGlow(glowStyleProvider())
        val active = view.hasSpicyPlaybackSpans()
        view.updateSpicyPlayback(if (active) spicyClock else null, playbackClock.isPlaying)
    }

    internal fun needsContinuousSync(): Boolean = playbackClock.isPlaying || access != null

    internal fun nextSyncDelayMs(maxDelayMs: Long): Long {
        if (!playbackClock.isPlaying) return maxDelayMs
        val position = getEstimatedPositionMs()
        val index = LrcParser.findCurrentIndex(currentPlainLines, position) ?: -1
        val nextLineDelay = currentPlainLines.getOrNull(index + 1)?.let { it.timeMs - position } ?: maxDelayMs
        val nextInterludeDelay = interludeAtPosition(position)?.let {
            it.nextBoundaryMs(position) - position
        } ?: maxDelayMs
        return minOf(nextLineDelay, nextInterludeDelay).coerceIn(1L, maxDelayMs)
    }

    fun clear() {
        wordAnimationTextCache.clear()
        (textViewProvider() as? FloatingLyricsTextView)?.updateSpicyPlayback(null, playing = false)
        setLyricsAccess(null)
        clearTimeline()
        currentMessage = null
        lastRenderedText = null
        resetTextAnimationState()
    }

    private fun clearTimeline() {
        currentPlainLines = emptyList()
        currentWordByWordLines = emptyList()
        backgroundLines = emptyList()
        interludes = emptyList()
        displayedInterlude = null
    }

    fun show(text: String) = show { text }

    fun show(text: () -> String) {
        setLyricsAccess(null)
        clearTimeline()
        currentMessage = text
        setTextImmediately(text())
    }

    fun setLyricsOffset(offsetMs: Long): Boolean {
        if (lyricsOffsetMs == offsetMs) return false
        lyricsOffsetMs = offsetMs
        return true
    }

    internal fun parseAndShow(
        lineLrc: String,
        translatedLrc: String? = null,
        wordByWordLines: List<WordByWordLine> = emptyList(),
        emptyText: String,
    ): ParsedLyricsAvailability = parseAndShow(lineLrc, translatedLrc, wordByWordLines) { emptyText }

    internal fun parseAndShow(
        lineLrc: String,
        translatedLrc: String? = null,
        wordByWordLines: List<WordByWordLine> = emptyList(),
        emptyText: () -> String,
    ): ParsedLyricsAvailability {
        if (expireIfNeeded()) return ParsedLyricsAvailability.EMPTY
        return showPrepared(prepareLyrics(lineLrc, translatedLrc, wordByWordLines), emptyText)
    }

    internal fun showPrepared(prepared: PreparedLyrics, emptyText: () -> String): ParsedLyricsAvailability {
        currentMessage = emptyText
        if (!prepared.renderable) {
            clearTimeline()
            setTextImmediately(emptyText())
            return ParsedLyricsAvailability.EMPTY
        }

        currentPlainLines = prepared.plain
        currentWordByWordLines = prepared.lead
        backgroundLines = prepared.background
        interludes = prepared.interludes
        if (!renderInterlude(force = true)) setTextImmediately(renderAtCurrentPosition())
        return ParsedLyricsAvailability.AVAILABLE
    }

    fun tick() {
        if (expireIfNeeded()) return
        if (currentPlainLines.isEmpty() && currentWordByWordLines.isEmpty()) return

        if (renderInterlude()) return
        setTextWithOptionalAnimation(renderAtCurrentPosition())
    }

    fun isWordByWordActive(): Boolean {
        return wordByWordLyricsEnabledProvider() && currentWordByWordLines.any { line ->
            line.segments.any { it.text.isNotBlank() && it.endMs > it.startMs }
        }
    }

    fun refresh(preserveTextAnimation: Boolean = false) {
        if (!preserveTextAnimation) wordAnimationTextCache.clear()
        if (expireIfNeeded() || renderInterlude(force = true)) return
        val text = if (currentPlainLines.isEmpty() && currentWordByWordLines.isEmpty()) {
            currentMessage?.invoke() ?: return
        } else {
            renderAtCurrentPosition()
        }
        setTextImmediately(text, preserveTextAnimation)
    }

    private fun interludeAtPosition(positionMs: Long): LyricsInterlude? {
        if (interludes.isEmpty()) return null
        val settings = interludeSettingsProvider()
        if (!settings.enabled) return null

        val index = interludes.binarySearch { it.nextLine.timeMs.compareTo(positionMs) }
        val interlude = interludes.getOrNull(if (index < 0) -index - 1 else index + 1) ?: return null
        return interlude.takeIf {
            positionMs >= it.intervalStartMs &&
                it.intervalMs >= settings.minimumIntervalSeconds * 1_000L &&
                (!it.wordOnly || isWordByWordActive())
        }
    }

    private fun renderInterlude(force: Boolean = false): Boolean {
        val positionMs = getEstimatedPositionMs()
        val interlude = interludeAtPosition(positionMs) ?: return false
        if (positionMs < interlude.countdownStartMs) return false
        val view = textViewProvider() ?: return false

        if (!force && displayedInterlude == interlude) {
            view.invalidate()
            return true
        }

        val mode = lineModeProvider()
        val text = SpannableStringBuilder()
        val previousLine = interlude.previousLine
        if (previousLine != null &&
            (mode == LyricsLineDisplayMode.PREVIOUS_AND_CURRENT || mode == LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT)
        ) {
            val previous = interludeNeighborText(previousLine.index, interlude.wordOnly)
            if (previous.isNotBlank()) text.append(previous).append('\n')
        }
        val start = text.length
        text.append(INTERLUDE_DOTS)
        text.setSpan(
            InterludeDotsSpan(view, interlude, ::getEstimatedPositionMs) {
                playbackClock.isPlaying
            },
            start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        if (mode == LyricsLineDisplayMode.CURRENT_AND_NEXT ||
            mode == LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT
        ) {
            val next = interludeNeighborText(interlude.nextLine.index, interlude.wordOnly)
            if (next.isNotBlank()) text.append('\n').append(next)
        }
        setTextImmediately(text)
        displayedInterlude = interlude
        return true
    }

    private fun interludeNeighborText(index: Int, wordOnly: Boolean): String {
        val contentMode = contentModeProvider()
        return if (wordOnly) {
            if (contentMode == LyricsContentDisplayMode.TRANSLATION_ONLY) ""
            else wordByWordOriginalText(currentWordByWordLines[index])
        } else {
            LineLyricsDisplayFormatter.format(
                plainLines = currentPlainLines,
                currentIndex = index,
                contentMode = contentMode,
                scriptPreference = scriptPreferenceProvider(),
                lineMode = LyricsLineDisplayMode.CURRENT_ONLY,
                noTranslationText = "",
            )
        }
    }

    private fun renderAtCurrentPosition(): CharSequence {
        val primary = renderPrimaryAtCurrentPosition()
        if (backgroundLines.isEmpty()) return primary
        if (!wordByWordLyricsEnabledProvider() || contentModeProvider() == LyricsContentDisplayMode.TRANSLATION_ONLY) return primary
        val position = getEstimatedPositionMs()
        var combined: SpannableStringBuilder? = null
        for (line in backgroundLines) {
            if (position < line.startMs || position >= line.endMs) continue
            if (combined == null) combined = SpannableStringBuilder(primary)
            if (combined.isNotEmpty()) combined.append("\n")
            combined.append(wordByWordLineSpan(line, line.text, position))
        }
        return combined ?: primary
    }

    private fun findCurrentPlainIndex(positionMs: Long): Int? {
        val index = LrcParser.findCurrentIndex(currentPlainLines, positionMs) ?: return null
        val line = currentPlainLines[index]
        if (line.isMetadata || line.hasTimedLyricText()) return index
        for (previous in (index - 1) downTo 0) {
            val candidate = currentPlainLines[previous]
            if (candidate.timeMs != line.timeMs) break
            if (candidate.hasTimedLyricText()) return previous
        }
        return index
    }

    private fun renderPrimaryAtCurrentPosition(): CharSequence {
        val positionMs = getEstimatedPositionMs()
        val currentIndex = findCurrentPlainIndex(positionMs)

        if (currentIndex != null) {
            if (isWordByWordActive()) {
                renderTextAtIndexWithWordByWord(currentIndex, positionMs)
                    .takeIf { it.isNotBlankText() }
                    ?.let { return it }
            }
            return renderPlainTextAtIndex(currentIndex)
        }

        if (isWordByWordActive()) {
            val wordByWordIndex = findCurrentWordByWordIndex(positionMs)
            if (wordByWordIndex != null) {
                renderWordByWordOnlyAtIndex(wordByWordIndex, positionMs)
                    .takeIf { it.isNotBlankText() }
                    ?.let { return it }
            } else if (hideUnsungWordsProvider()) {
                return if (currentPlainLines.isEmpty()) renderWordByWordOnlyAtIndex(0, positionMs)
                else renderTextAtIndexWithWordByWord(0, positionMs)
            }
        }

        return if (currentPlainLines.isNotEmpty()) renderPlainTextAtIndex(0)
        else currentMessage?.invoke().orEmpty()
    }

    private fun renderPlainTextAtIndex(index: Int): CharSequence {
        if (usesLineEffects()) {
            return spicyLineText(
                LineLyricsDisplayFormatter.formatWithTiming(
                    plainLines = currentPlainLines,
                    currentIndex = index,
                    contentMode = contentModeProvider(),
                    scriptPreference = scriptPreferenceProvider(),
                    lineMode = lineModeProvider(),
                    noTranslationText = noTranslationTextProvider(),
                    durationMs = durationMsProvider(),
                ),
                wordByWordHighlightColorProvider(),
                animated = usesSpicyLines(),
            )
        }
        return LineLyricsDisplayFormatter.format(
            plainLines = currentPlainLines,
            currentIndex = index,
            contentMode = contentModeProvider(),
            scriptPreference = scriptPreferenceProvider(),
            lineMode = lineModeProvider(),
            noTranslationText = noTranslationTextProvider(),
        )
    }

    private fun renderTextAtIndexWithWordByWord(currentIndex: Int, positionMs: Long): CharSequence {
        if (currentPlainLines.isEmpty() || currentIndex !in currentPlainLines.indices) return ""

        val indexes = visiblePlainLineIndexes(currentIndex)
        if (indexes.isEmpty()) return ""

        val renderedLines = mutableListOf<CharSequence>()
        val contentMode = contentModeProvider()

        indexes.forEach { index ->
            val line = currentPlainLines[index]
            val original = line.text.trim()
            val translation = line.translation.orEmpty().trim()
            if (line.isMetadata) {
                if (original.isNotBlank()) renderedLines += original
                return@forEach
            }

            val isCurrent = index == currentIndex
            val wordByWordLine = if (isCurrent) findWordByWordLineForPlainLine(line, positionMs) else null

            val rendered = LyricsDisplayPolicy.render(
                contentMode, original, translation, scriptPreferenceProvider(),
            )
            val showsTranslationOnly = contentMode == LyricsContentDisplayMode.TRANSLATION_ONLY ||
                (rendered.secondary == null && rendered.primary != original)
            rendered.forEachDisplayPart { partIndex, part ->
                val isTranslation = partIndex == 1 || showsTranslationOnly
                renderedLines += when {
                    wordByWordLine == null -> part
                    !isTranslation -> wordByWordLineSpan(wordByWordLine, part, positionMs)
                    wordByWordLine.translatedSegments.isEmpty() -> part
                    else -> wordByWordLineSpan(wordByWordLine, part, positionMs, wordByWordLine.translatedSegments)
                }
            }
        }

        if (renderedLines.isEmpty()) {
            return if (contentMode == LyricsContentDisplayMode.TRANSLATION_ONLY) {
                noTranslationTextProvider()
            } else {
                ""
            }
        }

        return SpannableStringBuilder().apply {
            renderedLines.forEachIndexed { renderedIndex, renderedLine ->
                if (renderedIndex > 0) append('\n')
                append(renderedLine)
            }
        }
    }

    private fun visiblePlainLineIndexes(currentIndex: Int): List<Int> {
        val indexes = when (lineModeProvider()) {
            LyricsLineDisplayMode.CURRENT_ONLY -> listOf(currentIndex)
            LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(currentIndex - 1, currentIndex)
            LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(currentIndex, currentIndex + 1)
            LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(currentIndex - 1, currentIndex, currentIndex + 1)
        }
        return indexes.filter { it in currentPlainLines.indices }
    }

    private fun firstLeadAtOrAfter(timeMs: Long): Int {
        var low = 0
        var high = currentWordByWordLines.size
        while (low < high) {
            val mid = low + (high - low) / 2
            if (currentWordByWordLines[mid].startMs < timeMs) low = mid + 1 else high = mid
        }
        return low
    }

    private fun findWordByWordLineForPlainLine(plainLine: LrcLine, positionMs: Long): WordByWordLine? {
        if (plainLine.isMetadata) return null
        if (currentWordByWordLines.isEmpty()) return null

        fun distance(line: WordByWordLine) = kotlin.math.abs(line.startMs - plainLine.timeMs)
        fun inWindow(line: WordByWordLine) = positionMs in (line.startMs - 350L)..(line.endMs + 700L)
        // Preserve input order and the original distance arithmetic for irregular timelines.
        val lines = currentWordByWordLines
        val bounded = canSearchLeadByTime && plainLine.timeMs in 0L..(Long.MAX_VALUE - 2_501L)
        val first = if (bounded) firstLeadAtOrAfter(plainLine.timeMs - 2_500L) else 0
        val end = if (bounded) firstLeadAtOrAfter(plainLine.timeMs + 2_501L) else lines.size
        if (first >= end) return null

        // Only the nearest timestamp gets the first attempt, even if another nearby text matches.
        var nearest = lines[first]
        var nearestDistance = distance(nearest)
        for (index in first + 1 until end) {
            val line = lines[index]
            val delta = distance(line)
            if (delta < nearestDistance) {
                nearest = line
                nearestDistance = delta
            }
        }
        if (nearestDistance > 2_500L) return null

        var normalizedPlain: String? = null
        fun compatible(line: WordByWordLine): Boolean {
            val plain = normalizedPlain ?: normalizeWordByWordMatchText(plainLine.text).also { normalizedPlain = it }
            val original = wordByWordOriginalText(line)
            return if (original == plainLine.text) plain.isNotBlank() else isTextCompatible(plain, original)
        }

        val triedNearest = nearestDistance <= 120L || inWindow(nearest)
        if (triedNearest && compatible(nearest)) return nearest

        fun bestCompatible(maxDistanceMs: Long, aroundPosition: Boolean): WordByWordLine? {
            var best: WordByWordLine? = null
            var bestDistance = maxDistanceMs + 1
            for (index in first until end) {
                val line = lines[index]
                if (triedNearest && line === nearest) continue
                val delta = distance(line)
                if (delta >= bestDistance) continue
                if (aroundPosition && !inWindow(line)) continue
                if (!compatible(line)) continue
                best = line
                bestDistance = delta
            }
            return best
        }

        return bestCompatible(2_500L, aroundPosition = true)
            ?: bestCompatible(1_500L, aroundPosition = false)
    }

    private fun renderWordByWordOnlyAtIndex(index: Int, positionMs: Long): CharSequence {
        if (contentModeProvider() == LyricsContentDisplayMode.TRANSLATION_ONLY) {
            return noTranslationTextProvider()
        }

        val renderedLines = visibleWordByWordIndexes(index).mapNotNull { visibleIndex ->
            val wordByWordLine = currentWordByWordLines.getOrNull(visibleIndex) ?: return@mapNotNull null
            val original = wordByWordOriginalText(wordByWordLine)
            if (original.isBlank()) {
                null
            } else if (visibleIndex == index) {
                wordByWordLineSpan(wordByWordLine, original, positionMs)
            } else {
                original
            }
        }

        if (renderedLines.isEmpty()) return ""

        return SpannableStringBuilder().apply {
            renderedLines.forEachIndexed { renderedIndex, renderedLine ->
                if (renderedIndex > 0) append('\n')
                append(renderedLine)
            }
        }
    }

    private fun visibleWordByWordIndexes(currentIndex: Int): List<Int> {
        val indexes = when (lineModeProvider()) {
            LyricsLineDisplayMode.CURRENT_ONLY -> listOf(currentIndex)
            LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(currentIndex - 1, currentIndex)
            LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(currentIndex, currentIndex + 1)
            LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(currentIndex - 1, currentIndex, currentIndex + 1)
        }
        return indexes.filter { it in currentWordByWordLines.indices }
    }

    private class SpacedSegments(
        val text: String,
        val source: List<WordByWordSegment>,
        val mapped: List<WordByWordSegment>,
    )

    private var spacedSegments: SpacedSegments? = null

    private fun displaySegmentsFor(
        line: WordByWordLine,
        text: String,
        segments: List<WordByWordSegment>,
    ): List<WordByWordSegment>? {
        // Avoid joining exact tokens. Keep script conversions dependent on the current dictionary.
        var cursor = 0
        for (segment in segments) {
            if (!text.startsWith(segment.text, cursor)) {
                cursor = -1
                break
            }
            cursor += segment.text.length
        }
        if (cursor == text.length) return segments
        val cached = spacedSegments
        if (cached != null && text == cached.text && cached.source == segments) return cached.mapped

        val source = segments.joinToString("") { it.text }.trim()
        if (source == text) return segments
        if (source.filterNot { it.isWhitespace() } == text.filterNot { it.isWhitespace() }) {
            val mapped = mapDisplaySegments(source, text, segments) ?: return null
            spacedSegments = SpacedSegments(text, segments.toList(), mapped)
            return mapped
        }
        if (ChineseText.toSimplified(source) == source && ChineseText.toSimplified(text) == text) return segments
        if (segments === line.segments && source != wordByWordOriginalText(line)) return null
        return if (segments === line.translatedSegments) conversionSegments(text, segments)
        else mapDisplaySegments(source, text, segments)
    }

    private fun wordByWordLineSpan(
        wordByWordLine: WordByWordLine,
        displayText: String,
        positionMs: Long,
        displaySegments: List<WordByWordSegment> = wordByWordLine.segments,
    ): CharSequence {
        val text = displayText.trim()
        if (text.isBlank() || wordByWordLine.isLineOnly) return text

        val segments = displaySegmentsFor(wordByWordLine, text, displaySegments) ?: return text

        val hideUnsungWords = hideUnsungWordsProvider()
        val mode = wordAnimationModeForView()
        if (mode != WordByWordAnimationMode.CLASSIC) {
            val color = wordByWordHighlightColorProvider()
            val key = WordAnimationCacheKey(wordByWordLine, text, segments, color, hideUnsungWords, mode)
            wordAnimationTextCache[key]?.let { return it }
            val animated = SpannableString(text)
            if (animated.addWordAnimationSpans(wordByWordLine, text, color, mode, hideUnsungWords, segments)) {
                wordAnimationTextCache[key] = animated
                return animated
            }
        }
        val progress = wordByWordHighlightProgress(
            wordByWordLine, text, positionMs, segments, clearAtLineEnd = segments !== displaySegments,
        )
        val span = SpannableString(text)
        if (progress.completedEnd > 0 || progress.hasActiveCharacter) {
            val highlightColor = wordByWordHighlightColorProvider()
            if (progress.completedEnd > 0) {
                span.setSpan(
                    ForegroundColorSpan(highlightColor),
                    0,
                    progress.completedEnd.coerceIn(0, text.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }

            if (progress.hasActiveCharacter) {
                val baseColor = textViewProvider()?.currentTextColor ?: Color.WHITE
                val transitioningColor = ColorUtils.blendARGB(
                    baseColor,
                    highlightColor,
                    progress.activeFraction,
                )
                span.setSpan(
                    ForegroundColorSpan(transitioningColor),
                    progress.activeStart.coerceIn(0, text.length),
                    progress.activeEnd.coerceIn(0, text.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        if ((hideUnsungWords || glowStyleProvider().enabled) && textViewProvider() is FloatingLyricsTextView) {
            val highlight = wordByWordHighlightColorProvider()
            val timings = classicTimings(wordByWordLine, text, segments)
            span.addWordAnimationSpans(timings, highlight, WordByWordAnimationMode.CLASSIC, hideUnsungWords)
        }
        return span
    }

    // Only timing data is static. Drawing state belongs to each fresh span.
    private fun classicTimings(line: WordByWordLine, text: String, segments: List<WordByWordSegment>): List<SpicyTiming> {
        val cached = classicTiming
        if (cached != null && cached.line === line && cached.text == text && cached.segments == segments) {
            return cached.timings
        }
        val timings = spicyTimings(line, text, segments, WordByWordAnimationMode.CLASSIC)
        if (!line.isBackground && segments === line.segments) {
            classicTiming = ClassicTiming(line, text, segments.toList(), timings)
        }
        return timings
    }

    private fun normalizeWordByWordMatchText(text: String): String {
        return ChineseText.toSimplified(text).lowercase()
            .replace(nonWordCharacters, "")
            .trim()
    }

    private fun isTextCompatible(lrc: String, wordByWordText: String): Boolean {
        val wordByWordLyrics = normalizeWordByWordMatchText(wordByWordText)
        if (lrc.isBlank() || wordByWordLyrics.isBlank()) return false
        if (lrc == wordByWordLyrics) return true
        if (lrc.length >= 2 && wordByWordLyrics.length >= 2 && (lrc.contains(wordByWordLyrics) || wordByWordLyrics.contains(lrc))) {
            return true
        }

        val shorter = if (lrc.length <= wordByWordLyrics.length) lrc else wordByWordLyrics
        val longer = if (lrc.length <= wordByWordLyrics.length) wordByWordLyrics else lrc
        val minCommonLength = when {
            shorter.length >= 12 -> 8
            shorter.length >= 6 -> 4
            else -> return false
        }

        return (0..(shorter.length - minCommonLength)).any { start ->
            longer.contains(shorter.substring(start, start + minCommonLength))
        }
    }

    private fun findCurrentWordByWordIndex(positionMs: Long): Int? {
        if (currentWordByWordLines.isEmpty()) return null

        var left = 0
        var right = currentWordByWordLines.lastIndex
        var result: Int? = null

        while (left <= right) {
            val mid = (left + right) / 2
            val line = currentWordByWordLines[mid]

            if (line.startMs <= positionMs) {
                result = mid
                left = mid + 1
            } else {
                right = mid - 1
            }
        }

        return result
    }

    private fun setTextImmediately(text: CharSequence, preserveTextAnimation: Boolean = false) {
        val view = textViewProvider() ?: return
        val textKey = text.toString()
        if (!preserveTextAnimation || lastRenderedText != textKey || displayedInterlude != null) {
            resetTextAnimationState(view)
        }
        val renderedText = credited(text)
        val recolorable = text is Spanned && text.isNotEmpty() && isWordByWordActive() && text.hasRecolorableStyles()
        // Only the lyric prefix changes color. Keep the attribution and its links outside that range.
        val bufferType = if (recolorable) TextView.BufferType.SPANNABLE else TextView.BufferType.NORMAL
        view.setText(renderedText, bufferType)
        if (recolorable) {
            (view.text as? Spannable)?.setSpan(RecolorableLyrics, 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        lastRenderedText = textKey
        displayedInterlude = null
        updateSpicyPlayback()
    }

    private fun setTextWithOptionalAnimation(text: CharSequence) {
        val textKey = text.toString()
        val isWordByWordTick = isWordByWordActive()
        val sameLyrics = displayedInterlude == null && textKey == lastRenderedText
        if (sameLyrics && text.isEmpty()) return
        if (usesSpicyLines()) {
            val view = textViewProvider()!!
            if (!sameLyrics || !sameSpicyLineSpans(view.text, text)) setTextImmediately(text)
            else updateSpicyPlayback()
            return
        }
        if (
            !isWordByWordTick && sameLyrics &&
            sameSpicyLineSpans(textViewProvider()?.text ?: "", text)
        ) return

        if (sameLyrics && wordAnimationModeForView() != WordByWordAnimationMode.CLASSIC) {
            val view = textViewProvider()!!
            val old = view.text as? Spanned
            val next = text as? Spanned
            val oldSpans = old?.getSpans(0, old.length, SpicyLyricsSpan::class.java).orEmpty()
            val nextSpans = next?.getSpans(0, next.length, SpicyLyricsSpan::class.java).orEmpty()
            if (old != null && next != null && oldSpans.isNotEmpty() &&
                sameSpans(old, oldSpans, next, nextSpans, ::sameWordAnimationSpan)
            ) {
                updateSpicyPlayback()
                return
            }
        }
        if (isWordByWordTick && sameLyrics && updateHighlightColors(text)) {
            updateSpicyPlayback()
            return
        }

        val mode = switchAnimationModeProvider()
        if (isWordByWordTick || lastRenderedText == null) {
            setTextImmediately(text)
            return
        }

        when (mode) {
            LyricsSwitchAnimationMode.NONE, LyricsSwitchAnimationMode.SPICY -> setTextImmediately(text)
            LyricsSwitchAnimationMode.FADE -> fadeInText(text, textKey)
        }
    }

    private fun updateHighlightColors(text: CharSequence): Boolean {
        val next = text as? Spanned ?: return false
        val current = textViewProvider()?.text as? Spannable ?: return false
        if (current.getSpanEnd(RecolorableLyrics) != next.length ||
            !TextUtils.regionMatches(current, 0, next, 0, next.length) || !next.hasRecolorableStyles()
        ) return false

        val currentHalos = current.getSpans(0, current.length, SpicyLyricsSpan::class.java)
        val nextHalos = next.getSpans(0, next.length, SpicyLyricsSpan::class.java)
        if (!sameSpans(current, currentHalos, next, nextHalos, ::sameWordAnimationSpan)) return false

        val currentColors = current.getSpans(0, next.length, ForegroundColorSpan::class.java)
        val nextColors = next.getSpans(0, next.length, ForegroundColorSpan::class.java)
        if (!sameSpans(current, currentColors, next, nextColors) { a, b -> a.foregroundColor == b.foregroundColor }) {
            currentColors.forEach(current::removeSpan)
            for (span in nextColors) {
                current.setSpan(span, next.getSpanStart(span), next.getSpanEnd(span), next.getSpanFlags(span))
            }
        }
        return true
    }

    private fun Spanned.hasRecolorableStyles(): Boolean =
        getSpans(0, length, Any::class.java).all { it is ForegroundColorSpan || (it is SpicyLyricsSpan && it.haloOnly) }

    private fun sameWordAnimationSpan(a: SpicyLyricsSpan, b: SpicyLyricsSpan): Boolean =
        a.timing == b.timing && a.highlight == b.highlight &&
            a.mode == b.mode && a.hideUnsungWords == b.hideUnsungWords

    private inline fun <T : Any> sameSpans(
        current: Spanned,
        currentSpans: Array<out T>,
        next: Spanned,
        nextSpans: Array<out T>,
        sameStyle: (T, T) -> Boolean,
    ): Boolean = currentSpans.size == nextSpans.size && currentSpans.indices.all { index ->
        val old = currentSpans[index]
        val new = nextSpans[index]
        sameStyle(old, new) &&
            current.getSpanStart(old) == next.getSpanStart(new) &&
            current.getSpanEnd(old) == next.getSpanEnd(new) &&
            current.getSpanFlags(old) == next.getSpanFlags(new)
    }

    private fun sameSpicyLineSpans(oldText: CharSequence, nextText: CharSequence): Boolean {
        val old = oldText as? Spanned
        val next = nextText as? Spanned
        val oldSpans = old?.getSpans(0, old.length, SpicyLineSpan::class.java).orEmpty()
        val nextSpans = next?.getSpans(0, next.length, SpicyLineSpan::class.java).orEmpty()
        return oldSpans.size == nextSpans.size && oldSpans.indices.all {
            oldSpans[it].timing == nextSpans[it].timing &&
                oldSpans[it].animated == nextSpans[it].animated &&
                oldSpans[it].highlight == nextSpans[it].highlight &&
                old!!.getSpanStart(oldSpans[it]) == next!!.getSpanStart(nextSpans[it]) &&
                old.getSpanEnd(oldSpans[it]) == next.getSpanEnd(nextSpans[it])
        }
    }

    private fun fadeInText(text: CharSequence, textKey: String) {
        val view = textViewProvider() ?: return
        cancelTextAnimation(view)
        view.setText(credited(text), TextView.BufferType.NORMAL)
        lastRenderedText = textKey
        displayedInterlude = null
        updateSpicyPlayback()
        setTextAnimationAlpha(view, 0f)
        animateTextToRest(view)
    }

    private fun resetTextAnimationState() {
        textViewProvider()?.let(::resetTextAnimationState)
    }

    private fun resetTextAnimationState(view: TextView) {
        cancelTextAnimation(view)
        setTextAnimationAlpha(view, AirUiTokens.Motion.RestAlpha)
    }

    private fun cancelTextAnimation(view: TextView) {
        view.animate().cancel()
        (view as? LyricsTextAnimationTarget)?.cancelLyricsTextAnimation()
    }

    private fun setTextAnimationAlpha(view: TextView, alpha: Float) {
        val textTarget = view as? LyricsTextAnimationTarget
        if (textTarget != null) {
            // The TextView is also the WindowManager root. Keep its background and hit area fixed.
            view.alpha = AirUiTokens.Motion.RestAlpha
            textTarget.setLyricsTextAlpha(alpha)
        } else {
            view.alpha = alpha
        }
    }

    private fun animateTextToRest(view: TextView) {
        val interpolator = DecelerateInterpolator()
        val textTarget = view as? LyricsTextAnimationTarget
        if (textTarget != null) {
            textTarget.animateLyricsTextToRest(AirUiTokens.Layout.LyricsFadeMs, interpolator)
        } else {
            view.animate()
                .alpha(AirUiTokens.Motion.RestAlpha)
                .setDuration(AirUiTokens.Layout.LyricsFadeMs)
                .setInterpolator(interpolator)
                .start()
        }
    }

    private fun CharSequence.isNotBlankText(): Boolean = toString().isNotBlank()

    fun getEstimatedPositionMs(): Long {
        val positionMs = playbackClock.estimatedPositionMs()
        return if (lyricsOffsetMs > 0L) {
            positionMs.coerceAtMost(Long.MAX_VALUE - lyricsOffsetMs) + lyricsOffsetMs
        } else {
            (positionMs + lyricsOffsetMs).coerceAtLeast(0L)
        }
    }
}

private val nonWordCharacters = Regex("""[^\p{L}\p{N}]""")

internal class PreparedLyrics(
    val plain: List<LrcLine>,
    val lead: List<WordByWordLine>,
    val background: List<WordByWordLine>,
    val renderable: Boolean,
    val interludes: List<LyricsInterlude>,
)

internal fun prepareLyrics(
    lineLrc: String,
    translatedLrc: String?,
    wordByWordLines: List<WordByWordLine>,
    checkCancelled: (() -> Unit)? = null,
): PreparedLyrics {
    val plain = LrcParser.parseWithTranslation(lineLrc, translatedLrc, checkCancelled)
    val (background, lead) = wordByWordLines.partition {
        checkCancelled?.invoke()
        it.isBackground
    }
    val renderable = plain.any { it.hasTimedLyricText() } || lead.any { line ->
        line.text.isNotBlank() || line.segments.any { it.text.isNotBlank() }
    }
    val interludes = if (renderable) buildInterludes(plain, lead, checkCancelled) else emptyList()
    return PreparedLyrics(plain, lead, background, renderable, interludes)
}

private fun buildInterludes(
    plain: List<LrcLine>,
    lead: List<WordByWordLine>,
    checkCancelled: (() -> Unit)?,
): List<LyricsInterlude> {
    val plainLines = plain.mapIndexedNotNull { index, line ->
        checkCancelled?.invoke()
        if (line.hasTimedLyricText()) InterludeLine(index, line.timeMs) else null
    }
    val wordOnly = plain.isEmpty()
    val timedLines = if (wordOnly) {
        lead.mapIndexedNotNull { index, line ->
            checkCancelled?.invoke()
            if (line.startMs >= 0L && wordByWordOriginalText(line).isNotBlank()) {
                InterludeLine(index, line.startMs)
            } else null
        }
    } else plainLines

    val uniqueLines = timedLines.associateBy {
        checkCancelled?.invoke()
        it.timeMs
    }.values.sortedBy { it.timeMs }
    return uniqueLines.mapIndexedNotNull { index, nextLine ->
        checkCancelled?.invoke()
        LyricsInterlude(uniqueLines.getOrNull(index - 1), nextLine, wordOnly).takeIf {
            it.intervalMs >= LyricsInterludeSettings.MIN_INTERVAL_SECONDS * 1_000L
        }
    }
}

private fun LrcLine.hasTimedLyricText(): Boolean =
    !isMetadata && (text.isNotBlank() || hasTranslation())

private fun wordByWordOriginalText(wordByWordLine: WordByWordLine): String {
    val text = wordByWordLine.text
    if ('\n' !in text && '\r' !in text && '／' !in text && " / " !in text) return text.trim()
    return text
        .replace(" / ", "\n")
        .replace("／", "\n")
        .lines()
        .firstOrNull { it.isNotBlank() }
        ?.trim()
        .orEmpty()
}
