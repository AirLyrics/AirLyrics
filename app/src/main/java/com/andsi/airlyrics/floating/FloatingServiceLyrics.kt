package com.andsi.airlyrics.floating

import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.lyrics.LyricsSearchCoordinator
import com.andsi.airlyrics.core.model.SongIdentity
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.andsi.airlyrics.lyrics.isLyricsNetworkFailure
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

internal class LyricsNetworkRetry : ConnectivityManager.NetworkCallback() {
    private var manager: ConnectivityManager? = null
    private var online = false
    private var pending: (() -> Unit)? = null
    var recoveries = 0L
        private set

    fun start(service: FloatingLyricsService) {
        val connectivity = service.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            online = connectivity.getNetworkCapabilities(connectivity.activeNetwork).isOnline()
            connectivity.registerDefaultNetworkCallback(this, service.syncHandler)
            manager = connectivity
        }
    }

    fun stop() {
        cancel()
        runCatching { manager?.unregisterNetworkCallback(this) }
        manager = null
    }

    fun cancel() {
        pending = null
    }

    fun afterRecovery(start: Long, retry: () -> Unit) {
        if (manager == null) return
        if (online && (recoveries != start)) retry() else pending = retry
    }

    override fun onLost(network: Network) {
        online = false
    }

    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
        val wasOnline = online
        online = networkCapabilities.isOnline()
        if (wasOnline || !online) return
        recoveries++
        val retry = pending
        cancel()
        retry?.invoke()
    }

    private fun NetworkCapabilities?.isOnline() =
        this != null && hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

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

internal fun FloatingLyricsService.reloadCurrentLyrics(isNetworkRetry: Boolean = false) {
    cancelRuleFallback()
    if (currentMedia.isEmpty) {
        clearLyricsState { getString(R.string.ui_waiting_for_media_message) }
        return
    }

    val playbackLyricsKey = currentMedia.playbackLyricsKey()
    val lookupRequestKey = currentMedia.lyricsLookupRequestKey(
        nonce = "reload|${SystemClock.uptimeMillis()}",
    )
    lastPlaybackLyricsKey = playbackLyricsKey
    lastLookupSpotifyTrackId = currentMedia.spotifyTrackId
    activeLyricsLookupRequestKey = lookupRequestKey
    loadLyricsForSong(
        media = currentMedia,
        lookupRequestKey = lookupRequestKey,
        isNetworkRetry = isNetworkRetry,
    )
}

internal fun FloatingLyricsService.handleLyricsChanged(change: LyricsChange) {
    if (currentMedia.isEmpty) return
    if (change.target?.let { !currentMedia.toSongIdentity().matchesRecording(it) } == true) return

    val currentSong = currentMedia.toSongIdentity()
    automaticOnlineLookupSuppressedSong = when (change.kind) {
        LyricsChangeKind.LIBRARY_CHANGED -> return
        LyricsChangeKind.DELETED -> currentSong
        LyricsChangeKind.UPDATED -> automaticOnlineLookupSuppressedSong
            ?.takeUnless(currentSong::matchesRecording)
    }
    reloadCurrentLyrics()
}

internal fun FloatingLyricsService.clearLyricsState(message: () -> String) {
    networkRetry.cancel()
    lastPlaybackLyricsKey = null
    lastLookupSpotifyTrackId = null
    automaticOnlineLookupSuppressedSong = null
    activeLyricsLookupRequestKey = null
    lyricsLookupRunner.cancelActive()
    renderer.clear()
    renderer.show(message)
    resetLyricsAvailability()
}

private class PlaybackLyrics(val result: LyricsProviderResult, val prepared: PreparedLyrics?)

private fun LyricsProviderResult.forPlayback(checkCancelled: () -> Unit): PlaybackLyrics {
    // Restricted content must pass the renderer's access check before parsing.
    if (isUntimed || access != null) return PlaybackLyrics(this, null)
    val prepared = try {
        prepareLyrics(lineLrc, translatedLrc, wordByWordLines, checkCancelled)
    } catch (cancelled: java.util.concurrent.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        // Only lookup errors can trigger a network retry.
        throw IllegalStateException("Could not prepare playback lyrics", error)
    }
    return PlaybackLyrics(this, prepared)
}

internal fun FloatingLyricsService.loadLyricsForSong(
    media: CurrentMediaInfo,
    lookupRequestKey: LyricsLookupRequestKey,
    isNetworkRetry: Boolean = false,
) {
    networkRetry.cancel()
    val recoveriesAtStart = networkRetry.recoveries
    val suppressAutomaticOnlineLookup = isAutomaticOnlineLookupSuppressed(media)
    val lookupSettings = LyricsSettingsStore.getSettings(this).let { settings ->
        if (suppressAutomaticOnlineLookup) {
            settings.copy(autoSearchOnline = false, lyricsSearchSources = emptyList())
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
        lookup = { token ->
            lookupLyricsForMedia(media, lookupSettings, token).map { it?.forPlayback(token::throwIfCancellationRequested) }
        },
        callback = { completedLookupRequestKey, result ->
            if (activeLyricsLookupRequestKey == LyricsLookupRequestKey(completedLookupRequestKey)) {
                activeLyricsLookupRequestKey = null
                applyLyricsResult(result.map { it?.result }, media, result.getOrNull()?.prepared)
                if (!isNetworkRetry && lookupSettings.autoSearchOnline &&
                    result.exceptionOrNull()?.isLyricsNetworkFailure() == true
                ) {
                    networkRetry.afterRecovery(recoveriesAtStart) {
                        retryLyricsIfStillPlaying(media.playbackLyricsKey())
                    }
                }
            }
        },
    )
}

private fun FloatingLyricsService.retryLyricsIfStillPlaying(key: PlaybackLyricsKey) {
    if (!currentMedia.isPlaying || currentMedia.playbackLyricsKey() != key) return
    if (isAutomaticOnlineLookupSuppressed(currentMedia)) return
    if (!LyricsSettingsStore.isAutoSearchOnlineEnabled(this)) return
    reloadCurrentLyrics(isNetworkRetry = true)
}

internal fun FloatingLyricsService.applyLyricsResult(
    result: Result<LyricsProviderResult?>,
    media: CurrentMediaInfo,
) = applyLyricsResult(result, media, null)

private fun FloatingLyricsService.applyLyricsResult(
    result: Result<LyricsProviderResult?>,
    media: CurrentMediaInfo,
    prepared: PreparedLyrics?,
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
        renderer.setLyricsOffset(LyricsOffsetStore.getOffsetMs(this, media.toSongIdentity(), media.sourcePackage))
        val emptyText = { getString(R.string.ui_parsed_lyrics_are_empty) + "\n" + media.displayText }
        val availability = if (prepared != null) {
            renderer.showPrepared(prepared, emptyText)
        } else {
            renderer.parseAndShow(lineLrc, lyricsResult.translatedLrc, lyricsResult.wordByWordLines, emptyText)
        }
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
    access: com.andsi.airlyrics.lyrics.LyricsAccess? = null,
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
    media: CurrentMediaInfo,
): Boolean {
    return automaticOnlineLookupSuppressedSong
        ?.matchesRecording(media.toSongIdentity()) == true
}

internal fun FloatingLyricsService.showManualLyricsSearch(song: SongIdentity) {
    val mode = LyricsSearchCoordinator.manualMode(song) ?: return
    networkRetry.cancel()
    lyricsLookupRunner.cancelActive()
    activeLyricsLookupRequestKey = null
    renderer.show {
        getString(
            if (mode == LyricsSearchMode.International)
            R.string.ui_searching_international_title else R.string.ui_searching_online_again,
        ) + "\n" + currentMedia.displayText
    }
    markLyricsLoading(currentMedia.playbackLyricsKey())
}
