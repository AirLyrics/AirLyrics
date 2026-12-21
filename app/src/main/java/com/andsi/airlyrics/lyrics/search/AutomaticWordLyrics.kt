package com.andsi.airlyrics.lyrics.search

import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.core.model.WordLyricsSource
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.isLyricsNetworkFailure
import com.andsi.airlyrics.lyrics.providers.NeteaseLyricsResult
import com.andsi.airlyrics.lyrics.wordLookupStartBudget
import java.util.concurrent.CancellationException
import kotlin.time.TimeMark

internal fun ManualLyricsSearch.automaticWords(
    request: LyricsLookupRequest,
    line: NeteaseLyricsResult?,
    started: TimeMark,
    lineFailure: Throwable?,
): LyricsProviderResult? {
    val target = SongIdentity(request.title, request.artist, request.album, request.durationMs)
    if (target.title.isBlank() || target.artist.isBlank()) return null
    val keyword = "${target.title.trim()} ${target.artist.trim()}"
    val token = request.cancellationToken ?: LyricsLookupCancellationToken(target.storageKey(), 0)
    val known = line?.let {
        ManualWordRecording(
            WordLyricsSource.NETEASE, it.songId, SongIdentity(it.title, it.artist, it.album, it.durationMs),
        )
    }?.takeIf { (it.id.toLongOrNull() ?: 0L) > 0L && target.accepts(it.song) }

    fun canStart(): Boolean {
        token.throwIfCancellationRequested()
        return line == null || started.elapsedNow() < wordLookupStartBudget
    }

    var failure = lineFailure
    for (source in request.wordSources.distinct()) {
        if (lineFailure != null && source == WordLyricsSource.NETEASE) continue
        if (!canStart()) break
        try {
            val recording = known?.takeIf { it.source == source }
                ?: searchWordRecordings(source, target, page = 1, keyword = keyword, token = token).recordings.firstOrNull {
                    it.related && !it.requiresConfirmation && it.id.isNotBlank() && target.accepts(it.song)
                } ?: continue
            if (!canStart()) break
            val details = loadWordRecordingDetails(recording, token)
            val words = if (source == WordLyricsSource.KUGOU) {
                val option = details.options.firstOrNull {
                    !it.requiresConfirmation && it.id.isNotBlank() && it.accessKey.isNotBlank() && target.accepts(it.song)
                } ?: continue
                if (!canStart()) break
                loadWordOption(option, token).versions.firstOrNull { it.id == "${recording.id}:${option.id}" }
            } else {
                details.versions.firstOrNull { it.isWordTimed }
            }
            if (words != null && words.isWordTimed && !words.requiresConfirmation && target.accepts(words.song)) {
                return words.lyrics
            }
        } catch (error: Exception) {
            token.throwIfCancellationRequested()
            if (error is CancellationException) throw error
            if (failure?.isLyricsNetworkFailure() != true) failure = error
        }
    }
    if (line == null) failure?.let { throw it }
    return null
}

private fun SongIdentity.accepts(candidate: SongIdentity): Boolean =
    matchesTitleArtistAndDurationIfKnown(candidate) &&
        (album.isBlank() || candidate.album.isBlank() ||
            SongIdentity.normalizeText(album) == SongIdentity.normalizeText(candidate.album))
