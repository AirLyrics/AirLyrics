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
    private var currentWordByWordLines: List<WordByWordLine> = emptyList()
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
        val text = view.text as? Spanned
        val active = text != null && (
            text.getSpans(0, text.length, SpicyLyricsSpan::class.java).isNotEmpty() ||
                text.getSpans(0, text.length, SpicyLineSpan::class.java).isNotEmpty()
            )
        view.updateSpicyPlayback(if (active) spicyClock else null, playbackClock.isPlaying)
    }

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
        (textViewProvider() as? FloatingLyricsTextView)?.updateSpicyPlayback(null, false)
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
        emptyText: String
    ): ParsedLyricsAvailability = parseAndShow(lineLrc, translatedLrc, wordByWordLines) { emptyText }

    internal fun parseAndShow(
        lineLrc: String,
        translatedLrc: String? = null,
        wordByWordLines: List<WordByWordLine> = emptyList(),
        emptyText: () -> String
    ): ParsedLyricsAvailability {
        if (expireIfNeeded()) return ParsedLyricsAvailability.EMPTY
        currentPlainLines = LrcParser.parseWithTranslation(lineLrc, translatedLrc)
        currentWordByWordLines = wordByWordLines.filterNot { it.isBackground }
        backgroundLines = wordByWordLines.filter { it.isBackground }
        currentMessage = emptyText
        if (!hasRenderableLyrics()) {
            clearTimeline()
            setTextImmediately(emptyText())
            return ParsedLyricsAvailability.EMPTY
        }

        rebuildInterludes()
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

    private fun rebuildInterludes() {
        val plainLines = currentPlainLines.mapIndexedNotNull { index, line ->
            if (line.hasTimedLyricText()) InterludeLine(index, line.timeMs) else null
        }
        val wordOnly = currentPlainLines.isEmpty()
        val timedLines = if (wordOnly) {
            currentWordByWordLines.mapIndexedNotNull { index, line ->
                if (line.startMs >= 0L && wordByWordOriginalText(line).isNotBlank()) {
                    InterludeLine(index, line.startMs)
                } else null
            }
        } else plainLines

        val uniqueLines = timedLines.associateBy { it.timeMs }.values.sortedBy { it.timeMs }
        interludes = uniqueLines.mapIndexedNotNull { index, nextLine ->
            LyricsInterlude(uniqueLines.getOrNull(index - 1), nextLine, wordOnly).takeIf {
                it.intervalMs >= LyricsInterludeSettings.MIN_INTERVAL_SECONDS * 1_000L
            }
        }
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
            start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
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
                noTranslationText = ""
            )
        }
    }

    private fun hasRenderableLyrics(): Boolean {
        val hasLyricsText = currentPlainLines.any { it.hasTimedLyricText() }
        val hasWordByWordLyrics = currentWordByWordLines.any { line ->
            line.text.isNotBlank() || line.segments.any { it.text.isNotBlank() }
        }
        return hasLyricsText || hasWordByWordLyrics
    }

    private fun renderAtCurrentPosition(): CharSequence {
        val primary = renderPrimaryAtCurrentPosition()
        if (!wordByWordLyricsEnabledProvider() || contentModeProvider() == LyricsContentDisplayMode.TRANSLATION_ONLY) return primary
        val position = getEstimatedPositionMs()
        val activeBackground = backgroundLines.filter { position in it.startMs until it.endMs }
        if (activeBackground.isEmpty()) return primary
        return SpannableStringBuilder(primary).apply {
            activeBackground.forEach { line ->
                if (isNotEmpty()) append("\n")
                append(wordByWordLineSpan(line, line.text, position))
            }
        }
    }

    private fun LrcLine.hasTimedLyricText(): Boolean =
        !isMetadata && (text.isNotBlank() || hasTranslation())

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

    internal data class BluetoothFrame(val line: String?, val nextDelayMs: Long?)

    // Take one clock sample for both the current line and the deadline. The UI can animate
    // a preview or interlude, but those animations never schedule Bluetooth text changes.
    internal fun bluetoothFrame(playbackPositionMs: Long = playbackClock.estimatedPositionMs()): BluetoothFrame {
        if (access?.isExpired() == true) return BluetoothFrame(null, null)
        // Keep a negative offset signed until the first deadline. Clamping at zero
        // would show a zero-time lyric early or schedule a 1 ms retry throughout the intro.
        val positionMs = adjustedPosition(playbackPositionMs.coerceAtLeast(0L))
        val index = findCurrentPlainIndex(positionMs)
        val nextIndex = (LrcParser.findCurrentIndex(currentPlainLines, positionMs) ?: -1) + 1
        val nextPlain = currentPlainLines.getOrNull(nextIndex)?.timeMs
        val nextWord = if (index == null && isWordByWordActive()) {
            currentWordByWordLines.getOrNull((findCurrentWordByWordIndex(positionMs) ?: -1) + 1)?.startMs
        } else null
        val nextTimestamp = listOfNotNull(nextPlain, nextWord).minOrNull()
        return BluetoothFrame(
            line = currentBluetoothLyricAt(positionMs, index),
            nextDelayMs = nextTimestamp?.let { (it - positionMs).coerceAtLeast(1L) }
        )
    }

    /** A timed blank clears the title. Null means there is no current lyric to mirror. */
    private fun currentBluetoothLyricAt(positionMs: Long, index: Int?): String? {
        if (index != null) {
            val line = currentPlainLines[index]
            if (line.isMetadata) return null
            if (!line.hasTimedLyricText()) return ""

            // Use the primary text even when the overlay puts the translation first.
            val rendered = LyricsDisplayPolicy.render(
                contentModeProvider(), line.text, line.translation, scriptPreferenceProvider()
            )
            return rendered.primary.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        }

        // The overlay can preview a future line. Bluetooth waits for its actual start.
        val wordIndex = findCurrentWordByWordIndex(positionMs) ?: return null
        if (!isWordByWordActive() || contentModeProvider() == LyricsContentDisplayMode.TRANSLATION_ONLY) return null
        return wordByWordOriginalText(currentWordByWordLines[wordIndex]).takeIf { it.isNotBlank() }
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
            return spicyLineText(LineLyricsDisplayFormatter.formatWithTiming(
                plainLines = currentPlainLines,
                currentIndex = index,
                contentMode = contentModeProvider(),
                scriptPreference = scriptPreferenceProvider(),
                lineMode = lineModeProvider(),
                noTranslationText = noTranslationTextProvider(),
                durationMs = durationMsProvider()
            ), wordByWordHighlightColorProvider(), animated = usesSpicyLines())
        }
        return LineLyricsDisplayFormatter.format(
            plainLines = currentPlainLines,
            currentIndex = index,
            contentMode = contentModeProvider(),
            scriptPreference = scriptPreferenceProvider(),
            lineMode = lineModeProvider(),
            noTranslationText = noTranslationTextProvider()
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
                contentMode, original, translation, scriptPreferenceProvider()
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

    private fun findWordByWordLineForPlainLine(plainLine: LrcLine, positionMs: Long): WordByWordLine? {
        if (plainLine.isMetadata) return null
        if (currentWordByWordLines.isEmpty()) return null

        fun List<WordByWordLine>.bestCompatible(maxDistanceMs: Long): WordByWordLine? {
            return sortedBy { kotlin.math.abs(it.startMs - plainLine.timeMs) }
                .firstOrNull { candidate ->
                    kotlin.math.abs(candidate.startMs - plainLine.timeMs) <= maxDistanceMs &&
                        isTextCompatible(plainLine.text, wordByWordOriginalText(candidate))
                }
        }

        // Apple/other providers can normalize punctuation or split whitespace differently between
        // the line LRC and the word-timed payload. When both payloads carry the same line start,
        // the timestamp is the stronger identity than a long-text comparison. Keep a narrow
        // timestamp fallback so long lines do not lose karaoke rendering while still avoiding a
        // neighboring line accidentally matching.
        currentWordByWordLines
            .filter { kotlin.math.abs(it.startMs - plainLine.timeMs) <= 120L }
            .minByOrNull { kotlin.math.abs(it.startMs - plainLine.timeMs) }
            ?.takeIf { candidate ->
                isTextCompatible(plainLine.text, wordByWordOriginalText(candidate))
            }
            ?.let { return it }

        val aroundPosition = currentWordByWordLines
            .filter { positionMs in (it.startMs - 350L)..(it.endMs + 700L) }
            .bestCompatible(maxDistanceMs = 2_500L)
        if (aroundPosition != null) return aroundPosition

        return currentWordByWordLines.bestCompatible(maxDistanceMs = 1_500L)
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

    private fun wordByWordLineSpan(
        wordByWordLine: WordByWordLine,
        displayText: String,
        positionMs: Long,
        displaySegments: List<WordByWordSegment> = wordByWordLine.segments
    ): CharSequence {
        val text = displayText.trim()
        if (text.isBlank() || wordByWordLine.isLineOnly) return text

        val sourceText = displaySegments.joinToString("") { it.text }.trim()
        val segments = if (sourceText != text &&
            sourceText.filterNot { it.isWhitespace() } == text.filterNot { it.isWhitespace() }) {
            mapDisplaySegments(sourceText, text, displaySegments) ?: return text
        } else if (sourceText != text && (ChineseText.toSimplified(sourceText) != sourceText ||
                ChineseText.toSimplified(text) != text)) {
            if (displaySegments === wordByWordLine.segments &&
                sourceText != wordByWordOriginalText(wordByWordLine)) return text
            val mapped = if (displaySegments === wordByWordLine.translatedSegments) {
                conversionSegments(text, displaySegments)
            } else {
                mapDisplaySegments(sourceText, text, displaySegments)
            }
            mapped ?: return text
        } else {
            displaySegments
        }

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
            wordByWordLine, text, positionMs, segments, clearAtLineEnd = segments !== displaySegments
        )
        val span = SpannableString(text)
        if (progress.completedEnd > 0 || progress.hasActiveCharacter) {
            val highlightColor = wordByWordHighlightColorProvider()
            if (progress.completedEnd > 0) {
                span.setSpan(
                    ForegroundColorSpan(highlightColor),
                    0,
                    progress.completedEnd.coerceIn(0, text.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            if (progress.hasActiveCharacter) {
                val baseColor = textViewProvider()?.currentTextColor ?: Color.WHITE
                val transitioningColor = ColorUtils.blendARGB(
                    baseColor,
                    highlightColor,
                    progress.activeFraction
                )
                span.setSpan(
                    ForegroundColorSpan(transitioningColor),
                    progress.activeStart.coerceIn(0, text.length),
                    progress.activeEnd.coerceIn(0, text.length),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        if ((hideUnsungWords || glowStyleProvider().enabled) && textViewProvider() is FloatingLyricsTextView) {
            span.addWordAnimationSpans(
                wordByWordLine,
                text,
                wordByWordHighlightColorProvider(),
                WordByWordAnimationMode.CLASSIC,
                hideUnsungWords,
                segments,
            )
        }
        return span
    }

    private fun wordByWordOriginalText(wordByWordLine: WordByWordLine): String {
        return wordByWordLine.text
            .replace(" / ", "\n")
            .replace("／", "\n")
            .lines()
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            .orEmpty()
    }

    private fun normalizeWordByWordMatchText(text: String): String {
        return ChineseText.toSimplified(text).lowercase()
            .replace(Regex("""[^\p{L}\p{N}]"""), "")
            .trim()
    }

    private fun isTextCompatible(lrcText: String, wordByWordText: String): Boolean {
        val lrc = normalizeWordByWordMatchText(lrcText)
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
        if (!isWordByWordTick && sameLyrics &&
            sameSpicyLineSpans(textViewProvider()?.text ?: "", text)) return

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

    fun getEstimatedPositionMs(): Long = adjustedPosition(playbackClock.estimatedPositionMs()).coerceAtLeast(0L)

    private fun adjustedPosition(positionMs: Long): Long {
        return if (lyricsOffsetMs > 0L) {
            positionMs.coerceAtMost(Long.MAX_VALUE - lyricsOffsetMs) + lyricsOffsetMs
        } else {
            positionMs + lyricsOffsetMs
        }
    }
}
