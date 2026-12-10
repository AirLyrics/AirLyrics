package com.andsi.airlyrics.floating

import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.lyrics.LyricsSearchCoordinator
import com.andsi.airlyrics.core.model.SongIdentity
import android.os.SystemClock
import com.andsi.airlyrics.R
import com.andsi.airlyrics.i18n.lyrics.localizedUnisonAttributionTitle
import com.andsi.airlyrics.i18n.lyrics.localizedLyricsLookupMessage
import com.andsi.airlyrics.lyrics.LyricsChange
import com.andsi.airlyrics.lyrics.LyricsChangeKind
import com.andsi.airlyrics.lyrics.LyricsLookupException
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.lyricsAttribution
import com.andsi.airlyrics.media.displayText
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore

internal fun FloatingLyricsService.shouldSyncLyrics(): Boolean {
    return isWindowControllerReady() && windowController.isVisible
}

internal fun FloatingLyricsService.startLyricsSync() {
    syncHandler.removeCallbacks(syncRunnable)
    if (!shouldSyncLyrics()) return

    renderer.refresh()
    scheduleNextLyricsSync()
}

internal fun FloatingLyricsService.scheduleNextLyricsSync() {
    syncHandler.removeCallbacks(syncRunnable)
    if (shouldSyncLyrics()) syncHandler.postDelayed(syncRunnable, lyricsSyncIntervalMs())
}

internal fun FloatingLyricsService.stopLyricsSync() {
    syncHandler.removeCallbacks(syncRunnable)
}

internal fun FloatingLyricsService.lyricsSyncIntervalMs(): Long {
    return renderer.nextSyncDelayMs(if (renderer.isWordByWordActive()) 40L else 300L)
}

internal fun FloatingLyricsService.applyLyricsOffset(offsetMs: Long) {
    if (renderer.setLyricsOffset(offsetMs)) {
        renderer.refresh()
        scheduleNextLyricsSync()
    }
}

internal fun FloatingLyricsService.reloadCurrentLyrics() {
    if (currentMedia.isEmpty) {
        clearLyricsState { getString(R.string.ui_waiting_for_media_message) }
        return
    }

    val playbackLyricsKey = currentMedia.playbackLyricsKey()
    val lookupRequestKey = currentMedia.lyricsLookupRequestKey(
        nonce = "reload|${SystemClock.uptimeMillis()}"
    )
    lastPlaybackLyricsKey = playbackLyricsKey
    lastLookupSpotifyTrackId = currentMedia.spotifyTrackId
    activeLyricsLookupRequestKey = lookupRequestKey
    loadLyricsForSong(
        media = currentMedia,
        lookupRequestKey = lookupRequestKey
    )
}

internal fun FloatingLyricsService.handleLyricsChanged(change: LyricsChange) {
    if (currentMedia.isEmpty) return
    if (change.target?.let { !currentMedia.toSongIdentity().matchesTitleAndArtist(it) } == true) return

    val currentSong = currentMedia.toSongIdentity()
    automaticOnlineLookupSuppressedSong = when (change.kind) {
        LyricsChangeKind.LIBRARY_CHANGED -> return
        LyricsChangeKind.DELETED -> currentSong
        LyricsChangeKind.UPDATED -> automaticOnlineLookupSuppressedSong
            ?.takeUnless(currentSong::matchesTitleAndArtist)
    }
    reloadCurrentLyrics()
}

internal fun FloatingLyricsService.clearLyricsState(message: () -> String) {
    lastPlaybackLyricsKey = null
    lastLookupSpotifyTrackId = null
    automaticOnlineLookupSuppressedSong = null
    activeLyricsLookupRequestKey = null
    lyricsLookupRunner.cancelActive()
    renderer.clear()
    renderer.show(message)
    resetLyricsAvailability()
}

internal fun FloatingLyricsService.loadLyricsForSong(
    media: CurrentMediaInfo,
    lookupRequestKey: LyricsLookupRequestKey,
) {
    val suppressAutomaticOnlineLookup = isAutomaticOnlineLookupSuppressed(media)
    val lookupSettings = LyricsSettingsStore.getSettings(this).let { settings ->
        if (suppressAutomaticOnlineLookup) {
            settings.copy(autoSearchOnline = false)
        } else {
            settings
        }
    }
    if (LyricsSearchCoordinator.manualMode(media.toSongIdentity()) != null) {
        showManualLyricsSearch(media.toSongIdentity())
        return
    }
    renderer.show {
        "${getString(R.string.ui_loading)}\n${media.displayText}"
    }
    markLyricsLoading(media.playbackLyricsKey())

    lyricsLookupRunner.submit(
        requestKey = lookupRequestKey.value,
        lookup = { token -> lookupLyricsForMedia(media, lookupSettings, token) },
        callback = { completedLookupRequestKey, result ->
            if (activeLyricsLookupRequestKey == LyricsLookupRequestKey(completedLookupRequestKey)) {
                activeLyricsLookupRequestKey = null
                applyLyricsResult(result = result, media = media)
            }
        }
    )
}

internal fun FloatingLyricsService.applyLyricsResult(
    result: Result<LyricsProviderResult?>,
    media: CurrentMediaInfo
) {
    val lyricsResult = result.getOrNull()
    if (lyricsResult?.isUntimed == true) {
        showUntimedLyricsStatus(media, lyricsResult.access)
        return
    }
    val lineLrc = lyricsResult?.lineLrc
    val attribution = lyricsAttribution(lyricsResult?.unisonOrigin, lyricsResult?.access) { localizedUnisonAttributionTitle() }
    renderer.setLyricsAccess(lyricsResult?.access, attribution)

    if (lineLrc != null) {
        renderer.setLyricsOffset(LyricsOffsetStore.getOffsetMs(this, media.toSongIdentity()))
        val availability = renderer.parseAndShow(
            lineLrc = lineLrc,
            translatedLrc = lyricsResult.translatedLrc,
            wordByWordLines = lyricsResult.wordByWordLines,
            emptyText = { getString(R.string.ui_parsed_lyrics_are_empty) + "\n" + media.displayText }
        )
        if (availability == ParsedLyricsAvailability.AVAILABLE) {
            markLyricsAvailable(media.playbackLyricsKey())
        } else {
            markLyricsUnavailable(media.playbackLyricsKey())
        }
        scheduleNextLyricsSync()
        return
    }

    renderer.clear()
    renderer.show { lookupFailureText(result.exceptionOrNull(), media) }
    markLyricsUnavailable(media.playbackLyricsKey())
}

private fun FloatingLyricsService.showUntimedLyricsStatus(
    media: CurrentMediaInfo,
    access: com.andsi.airlyrics.lyrics.LyricsAccess? = null
) {
    stopLyricsSync()
    renderer.clear()
    renderer.setLyricsAccess(access)
    renderer.show { "${media.displayText}\n${getString(R.string.ui_untimed_lyrics_unavailable)}" }
    markLyricsUnavailable(media.playbackLyricsKey())
}

internal fun FloatingLyricsService.lookupFailureText(error: Throwable?, media: CurrentMediaInfo): String {
    val lookupError = error as? LyricsLookupException
    return if (lookupError != null) {
        "${media.displayText}\n${localizedLyricsLookupMessage(lookupError)}"
    } else {
        notFoundText(media)
    }
}

internal fun FloatingLyricsService.notFoundText(media: CurrentMediaInfo): String {
    return if (isAutomaticOnlineLookupSuppressed(media)) {
        "${media.displayText}\n${getString(R.string.ui_lyrics_removed_auto_search_paused)}"
    } else if (!LyricsSettingsStore.isAutoSearchOnlineEnabled(this)) {
        "${getString(R.string.ui_using_local_lyrics_only)}\n${media.displayText}\n${getString(R.string.ui_local_file_not_found)}"
    } else {
        "${media.displayText}\n${getString(R.string.ui_lyrics_not_found)}"
    }
}

internal fun FloatingLyricsService.isAutomaticOnlineLookupSuppressed(
    media: CurrentMediaInfo
): Boolean {
    return automaticOnlineLookupSuppressedSong
        ?.matchesTitleAndArtist(media.toSongIdentity()) == true
}

internal fun FloatingLyricsService.showManualLyricsSearch(song: SongIdentity) {
    val mode = LyricsSearchCoordinator.manualMode(song) ?: return
    lyricsLookupRunner.cancelActive()
    activeLyricsLookupRequestKey = null
    renderer.show {
        getString(if (mode == LyricsSearchMode.International)
            R.string.ui_searching_international_title else R.string.ui_searching_online_again) + "\n" + currentMedia.displayText
    }
    markLyricsLoading(currentMedia.playbackLyricsKey())
}
