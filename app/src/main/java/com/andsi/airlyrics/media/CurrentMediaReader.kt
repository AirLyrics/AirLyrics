package com.andsi.airlyrics.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import com.andsi.airlyrics.core.model.SpotifyTrackId
import com.andsi.airlyrics.media.bluetooth.BluetoothLyricsSession
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.media.model.MediaSnapshotSequencer

object CurrentMediaReader {
    internal data class ControllerCandidate<T>(
        val value: T,
        val packageName: String,
        val hasMetadata: Boolean,
        val hasPlaybackState: Boolean,
        val hasMediaTitle: Boolean,
        val isPlaying: Boolean
    )

    fun getActiveControllers(context: Context): List<MediaController> {
        return try {
            val mediaSessionManager =
                context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val component = ComponentName(context, MediaNotificationListenerService::class.java)
            inputControllers(context, mediaSessionManager.getActiveSessions(component))
        } catch (_: Exception) {
            emptyList()
        }
    }

    // The proxy publishes lyrics as titles. Feeding those titles back into lookup would loop.
    internal fun inputControllers(context: Context, controllers: List<MediaController>) =
        controllers.filterNot { BluetoothLyricsSession.isOutput(context, it) }

    fun readSelectedCurrentMedia(context: Context, selectedPackage: String?): CurrentMediaInfo? {
        if (selectedPackage.isNullOrBlank()) return null

        return selectedController(getActiveControllers(context), selectedPackage)
            ?.toCurrentMediaInfo()
    }

    fun selectedController(
        controllers: List<MediaController>,
        selectedPackage: String?
    ): MediaController? {
        if (selectedPackage.isNullOrBlank()) return null
        val matches = controllers.filter { it.packageName == selectedPackage }
        return selectedCandidate(matches.map { it.toCandidate() }, selectedPackage)?.value
    }

    fun selectedControllersByPackage(
        controllers: List<MediaController>
    ): Map<String, MediaController> {
        return controllers
            .filter { it.packageName.isNotBlank() }
            .groupBy { it.packageName }
            .mapNotNull { (packageName, packageControllers) ->
                selectedController(packageControllers, packageName)?.let { packageName to it }
            }
            .toMap()
    }

    fun bestController(
        controllers: List<MediaController>,
        selectedPackage: String?
    ): MediaController? {
        return bestCandidate(controllers.map { it.toCandidate() }, selectedPackage)?.value
    }

    fun currentMediaFromController(
        controller: MediaController,
        state: PlaybackState? = controller.playbackState
    ): CurrentMediaInfo? {
        return controller.toCurrentMediaInfo(state)
    }

    private fun MediaController.toCandidate(): ControllerCandidate<MediaController> {
        val data = metadata
        val playback = playbackState
        return ControllerCandidate(
            value = this,
            packageName = packageName,
            hasMetadata = data != null,
            hasPlaybackState = playback != null,
            hasMediaTitle = !resolveMediaSongMetadata(packageName, data).title.isNullOrBlank(),
            isPlaying = playback?.state == PlaybackState.STATE_PLAYING
        )
    }

    internal fun <T> selectedCandidate(
        candidates: List<ControllerCandidate<T>>,
        selectedPackage: String?
    ): ControllerCandidate<T>? {
        if (selectedPackage.isNullOrBlank()) return null

        val selectedCandidates = candidates.filter {
            it.packageName == selectedPackage &&
                (it.hasMetadata || it.hasPlaybackState)
        }

        return selectedCandidates.firstOrNull { it.hasMediaTitle && it.isPlaying }
            ?: selectedCandidates.firstOrNull { it.hasMediaTitle }
            ?: selectedCandidates.firstOrNull { it.isPlaying }
            ?: selectedCandidates.firstOrNull { it.hasMetadata }
            ?: selectedCandidates.firstOrNull()
    }

    internal fun <T> bestCandidate(
        candidates: List<ControllerCandidate<T>>,
        selectedPackage: String?
    ): ControllerCandidate<T>? {
        val usableCandidates = candidates.filter { it.hasMetadata || it.hasPlaybackState }
        return selectedCandidate(usableCandidates, selectedPackage)
            ?: usableCandidates.firstOrNull { it.hasMediaTitle && it.isPlaying }
            ?: usableCandidates.firstOrNull { it.hasMediaTitle }
            ?: usableCandidates.firstOrNull { it.isPlaying }
            ?: usableCandidates.firstOrNull { it.hasMetadata }
            ?: usableCandidates.firstOrNull()
    }

    fun MediaController.toCurrentMediaInfo(state: PlaybackState? = playbackState): CurrentMediaInfo? {
        val metadata = this.metadata ?: return null
        var ruleFallback = false
        val song = resolveMediaSongMetadata(packageName, metadata) { ruleFallback = true }
        val title = song.title.orEmpty().trim()
        if (title.isBlank()) return null

        val artist = song.artist.orEmpty()
        return CurrentMediaInfo(
            sourcePackage = this.packageName,
            isRuleFallback = ruleFallback,
            title = title,
            artist = artist,
            album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
            isPlaying = state?.state == PlaybackState.STATE_PLAYING,
            positionMs = estimatedPositionMs(state),
            snapshotSequence = MediaSnapshotSequencer.next(),
            spotifyTrackId = SpotifyTrackId.fromMediaSession(
                packageName,
                metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)
            )
        )
    }

    fun estimatedPositionMs(state: PlaybackState?): Long {
        return estimatedPositionMs(state, SystemClock.elapsedRealtime())
    }

    internal fun estimatedPositionMs(state: PlaybackState?, elapsedRealtimeMs: Long): Long {
        if (state == null || state.position == PlaybackState.PLAYBACK_POSITION_UNKNOWN) {
            return 0L
        }

        val basePositionMs = state.position.coerceAtLeast(0L)
        if (state.state != PlaybackState.STATE_PLAYING || state.lastPositionUpdateTime <= 0L) {
            return basePositionMs
        }

        val elapsedMs = (elapsedRealtimeMs - state.lastPositionUpdateTime)
            .coerceAtLeast(0L)
        val speed = state.playbackSpeed.takeIf { it > 0f } ?: 1f
        return (basePositionMs + (elapsedMs * speed).toLong()).coerceAtLeast(0L)
    }
}
