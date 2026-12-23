package com.andsi.airlyrics.media.bluetooth

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRouting
import android.media.AudioTrack
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import com.andsi.airlyrics.media.model.CurrentMediaInfo

/** The owner checks the actual audio route before publishing any song information. */
@MainThread
internal class BluetoothLyricsSession(
    context: Context,
    private val onRouteChanged: () -> Unit,
) : AutoCloseable {
    private val app = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    private var audio: AudioTrack? = null
    private var proxy: MediaSession? = null
    private var sourceToken: MediaSession.Token? = null
    private var metadata: BluetoothLyricsMetadata? = null
    private var playback: PlaybackState? = null
    private var itemId = 0L
    val isPublished: Boolean get() = proxy?.isActive == true

    private val routeListener = AudioRouting.OnRoutingChangedListener { routing ->
        // Discard callbacks queued before close() or a track replacement.
        if (routing === audio) {
            releaseSession()
            onRouteChanged()
        }
    }

    fun startAudio(restart: Boolean = false): Boolean {
        try {
            val current = audio
            if (current != null && current.isRunning()) {
                if (restart) {
                    // Signal a fresh playback start without replacing the session or its controls.
                    current.pause()
                    current.play()
                    check(current.isRunning())
                }
                return true
            }
            close()
            // Static PCM loops in the audio system. No focus request, volume or route changes.
            val frames = 16_000
            val silence = ByteArray(frames * Short.SIZE_BYTES)
            val format = AudioFormat.Builder()
                .setSampleRate(frames)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(silence.size)
                .build()
            audio = track
            // MODE_STATIC is not initialized until the first successful write.
            check(track.write(silence, 0, silence.size) == silence.size)
            check(track.setLoopPoints(0, frames, -1) == AudioTrack.SUCCESS)
            track.addOnRoutingChangedListener(routeListener, mainHandler)
            track.play()
            check(track.isRunning())
            return true
        } catch (_: RuntimeException) {
            close()
            return false
        }
    }

    private fun AudioTrack.isRunning() =
        state == AudioTrack.STATE_INITIALIZED && playState == AudioTrack.PLAYSTATE_PLAYING

    fun routedDevices(): List<AudioDeviceInfo> {
        val track = audio ?: return emptyList()
        return try {
            check(track.isRunning())
            if (Build.VERSION.SDK_INT >= 36) {
                track.routedDevices
            } else {
                listOfNotNull(track.routedDevice)
            }
        } catch (_: RuntimeException) {
            close()
            emptyList()
        }
    }

    fun publish(
        controller: MediaController,
        media: CurrentMediaInfo,
        lyric: String?,
        sourceState: PlaybackState? = controller.playbackState,
    ) {
        try {
            if (audio?.isRunning() != true || controller.packageName != media.sourcePackage ||
                media.sourcePackage == app.packageName || media.isEmpty
            ) {
                close()
                return
            }
            if (sourceToken != controller.sessionToken) releaseSession()
            val session = proxy ?: createSession(controller)
            val next = BluetoothLyricsMetadata.from(media, lyric)
            if (next != metadata) {
                itemId++
                session.setMetadata(next.asMetadata(itemId))
                session.setQueue(listOf(next.asQueueItem(itemId)))
                metadata = next
            }
            val state = bluetoothPlaybackState(media, sourceState, itemId)
            if (!state.matches(playback)) {
                session.setPlaybackState(state)
                playback = state
            }
            if (!session.isActive) session.isActive = true
        } catch (_: RuntimeException) {
            // A disappearing controller or failed framework call must not leave stale lyrics.
            close()
        }
    }

    private fun createSession(controller: MediaController): MediaSession {
        val session = MediaSession(app, "AirLyrics Bluetooth")
        proxy = session
        sourceToken = controller.sessionToken
        session.setExtras(Bundle().apply { putBoolean(PROXY_MARKER, true) })
        session.setPlaybackToLocal(attributes)
        session.setCallback(BluetoothLyricsCallback(controller) { proxy === session }, mainHandler)
        return session
    }

    private fun releaseSession() {
        val session = proxy ?: return
        proxy = null
        sourceToken = null
        metadata = null
        playback = null
        runCatching { session.isActive = false }
        runCatching { session.setCallback(null) }
        runCatching { session.release() }
    }

    override fun close() {
        releaseSession()
        val track = audio ?: return
        audio = null
        runCatching { track.removeOnRoutingChangedListener(routeListener) }
        runCatching { if (track.isRunning()) track.stop() }
        runCatching { track.release() }
    }

    companion object {
        internal const val PROXY_MARKER = "bluetoothLyricsOutput"

        fun isOutput(context: Context, controller: MediaController): Boolean =
            controller.packageName == context.packageName && runCatching {
                controller.extras?.getBoolean(PROXY_MARKER) == true
            }.getOrDefault(true)
    }
}

/** A seek, pause or position tick alone does not make a new AVRCP track. */
internal data class BluetoothLyricsMetadata(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
) {
    companion object {
        fun from(media: CurrentMediaInfo, lyric: String?) = BluetoothLyricsMetadata(
            title = lyric.orEmpty(),
            artist = listOf(media.title, media.artist).filter { it.isNotBlank() }.joinToString("・"),
            album = media.album,
            durationMs = media.durationMs.coerceAtLeast(0),
        )
    }

    fun asMetadata(id: Long): MediaMetadata = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, id.toString())
        .putString(MediaMetadata.METADATA_KEY_TITLE, title)
        .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
        .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
        .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, artist)
        .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
        .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        .build()

    // MediaMetadata.description can substitute the artist for an intentionally empty title.
    fun asQueueItem(id: Long) = MediaSession.QueueItem(
        MediaDescription.Builder()
            .setMediaId(id.toString())
            .setTitle(title)
            .setSubtitle(artist)
            .setDescription(album)
            // Android's Bluetooth stack compares the queue item with the active metadata.
            .setExtras(Bundle().apply { putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs) })
            .build(),
        id,
    )
}

internal fun bluetoothPlaybackState(
    media: CurrentMediaInfo,
    source: PlaybackState?,
    itemId: Long,
): PlaybackState {
    val supported = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
    val speed = if (media.isPlaying) source?.playbackSpeed?.takeIf { it > 0f } ?: 1f else 0f
    return PlaybackState.Builder()
        .setActiveQueueItemId(itemId)
        .setActions((source?.actions ?: 0L) and supported)
        .setState(
            if (media.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
            media.positionMs.coerceAtLeast(0),
            speed,
        )
        .build()
}

private fun PlaybackState.matches(other: PlaybackState?) =
    other != null && state == other.state && position == other.position &&
        playbackSpeed == other.playbackSpeed && actions == other.actions &&
        activeQueueItemId == other.activeQueueItemId

/** Let the platform decode media keys. Global key dispatch would send them back to us. */
internal class BluetoothLyricsCallback(
    private val controller: MediaController,
    private val isCurrent: () -> Boolean,
) : MediaSession.Callback() {
    private inline fun forward(command: MediaController.TransportControls.() -> Unit) {
        if (isCurrent()) runCatching { controller.transportControls.command() }
    }

    override fun onPlay() = forward { play() }
    override fun onPause() = forward { pause() }
    override fun onSkipToNext() = forward { skipToNext() }
    override fun onSkipToPrevious() = forward { skipToPrevious() }
    override fun onSeekTo(pos: Long) = forward { seekTo(pos.coerceAtLeast(0)) }
}
