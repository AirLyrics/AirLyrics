package com.andsi.airlyrics.floating

import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.media.bluetooth.BluetoothLyricsRoutes
import com.andsi.airlyrics.media.bluetooth.BluetoothLyricsSession
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.settings.store.BluetoothLyricsStore

/**
 * Owned by the existing floating service. The player still owns the audio and playback clock.
 * Nothing is bound to Bluetooth until the user opts in and selects a paired output.
 */
internal class BluetoothLyricsRelay(private val service: FloatingLyricsService) : AutoCloseable {
    private var selected = selectedDevices()
    private val observation = BluetoothLyricsStore.observe {
        selected = selectedDevices()
        refresh()
    }
    private val retry = Runnable { refresh() }
    private var attempts = 0
    private var routes: BluetoothLyricsRoutes? = null
    private var session: BluetoothLyricsSession? = null
    private var publishedAddress: String? = null
    private var publishedSource: MediaSession.Token? = null
    private var publishedSong: PlaybackLyricsKey? = null
    private var wasPlaying = false
    private var checkPriorityAfter: Long? = null
    private val clock = BluetoothPlaybackClock()

    private fun selectedDevices() = if (BluetoothLyricsStore.isEnabled(service)) {
        BluetoothLyricsStore.selectedDevices(service)
    } else emptySet()

    fun refresh() {
        service.syncHandler.removeCallbacks(retry)
        if (selected.isEmpty() || service.currentMedia.sourcePackage != APPLE_MUSIC ||
            service.selectedSourcePackage != APPLE_MUSIC || !service.shouldObserveSelectedMedia() ||
            !BluetoothLyricsRoutes.hasPermission(service)
        ) {
            stop()
            return
        }
        try {
            val monitor = routes ?: BluetoothLyricsRoutes(service, ::refresh).also { routes = it }
            monitor.start()
            val address = monitor.activeAddress(selected) ?: return stopPublishing()
            val controllers = CurrentMediaReader.getActiveControllers(service)
            val source = CurrentMediaReader.selectedController(controllers, APPLE_MUSIC) ?: return stopPublishing()
            // A2DP can belong to another app when a phone supports separate audio outputs.
            if (controllers.any { it.isCompetingPlayer() }) return stopPublishing()
            val continuing = publishedAddress == address && publishedSource == source.sessionToken
            if (publishedAddress != null && !continuing) stopPublishing()
            val initial = source.playbackState ?: return stopPublishing()
            if (source.playbackInfo?.playbackType != MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL ||
                (initial.state != PlaybackState.STATE_PLAYING &&
                    !(continuing && initial.state == PlaybackState.STATE_PAUSED))
            ) return stopPublishing()
            // The source can acquire a new AudioTrack on resume or track change. Re-establish
            // the proxy once then, never on every lyric or when another player has taken over.
            val song = service.currentMedia.playbackLyricsKey()
            val restarting = continuing && initial.state == PlaybackState.STATE_PLAYING &&
                (!wasPlaying || song != publishedSong || sourceRegainedPriority(source))
            val output = session ?: BluetoothLyricsSession(service, ::refresh).also { session = it }
            if (!output.startAudio(restart = restarting)) return stopPublishing()
            val devices = output.routedDevices()
            // A new AudioTrack can take a few mixer cycles to report its output. Do not expose
            // metadata during that interval, and never wait with an old session still published.
            if (devices.isEmpty() && !output.isPublished && attempts++ < 8) {
                service.syncHandler.postDelayed(retry, 60L)
                return
            }
            if (!monitor.matchesOutput(address, devices)) return stopPublishing()
            attempts = 0
            // Audio setup can cross a timestamp or track boundary. Read one final player
            // snapshot for the text, the deadline and the state exposed to Android.
            val playback = source.playbackState ?: return stopPublishing()
            val media = CurrentMediaReader.currentMediaFromController(source, playback) ?: return stopPublishing()
            if (!canPublish(service.currentMedia, media, source.playbackInfo?.playbackType, playback.state) ||
                (!media.isPlaying && !continuing)
            ) return stopPublishing()
            if (song != publishedSong) clock.reset()
            val now = SystemClock.elapsedRealtime()
            val position = clock.sample(playback, now)
            val frame = position?.let { service.renderer.bluetoothFrame(it) }
            output.publish(source, media.copy(positionMs = position ?: 0L), frame?.line, playback)
            if (!output.isPublished) return stopPublishing()
            if (media.isPlaying && (!wasPlaying || song != publishedSong)) checkPriorityAfter = now + 1_000L
            publishedAddress = address
            publishedSource = source.sessionToken
            publishedSong = song
            wasPlaying = media.isPlaying
            // This timer also follows short lines when the enabled overlay is temporarily auto-hidden.
            if (media.isPlaying && frame?.nextDelayMs != null) {
                val speed = playback.playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 1f
                val delay = kotlin.math.ceil(frame.nextDelayMs / speed.toDouble()).toLong()
                val spent = SystemClock.elapsedRealtime() - now
                service.syncHandler.postDelayed(retry, (delay - spent).coerceIn(1L, 60_000L))
            }
        } catch (_: RuntimeException) {
            // The selected session, permission or adapter can disappear during a binder call.
            stop()
        }
    }

    // Apple Music can start its own track after sending a track change. Check once,
    // without trying to displace a different app or repeatedly restarting the proxy.
    private fun sourceRegainedPriority(source: MediaController): Boolean {
        val deadline = checkPriorityAfter ?: return false
        if (SystemClock.elapsedRealtime() < deadline) return false
        checkPriorityAfter = null
        if (Build.VERSION.SDK_INT < 33) return false
        return runCatching {
            service.getSystemService(MediaSessionManager::class.java)?.mediaKeyEventSession == source.sessionToken
        }.getOrDefault(false)
    }

    private fun stopPublishing() {
        service.syncHandler.removeCallbacks(retry)
        attempts = 0
        session?.close()
        session = null
        publishedAddress = null
        publishedSource = null
        publishedSong = null
        wasPlaying = false
        checkPriorityAfter = null
        clock.reset()
    }

    fun stop() {
        stopPublishing()
        routes?.close()
        routes = null
    }

    override fun close() {
        observation.close()
        stop()
    }

    companion object {
        const val APPLE_MUSIC = "com.apple.android.music"

        internal fun MediaController.isCompetingPlayer() = packageName != APPLE_MUSIC &&
            playbackState?.state == PlaybackState.STATE_PLAYING &&
            playbackInfo?.playbackType != MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE

        internal fun canPublish(
            displayed: CurrentMediaInfo,
            live: CurrentMediaInfo,
            playbackType: Int?,
            state: Int?,
        ): Boolean = displayed.sourcePackage == APPLE_MUSIC && live.sourcePackage == APPLE_MUSIC &&
            !live.isEmpty && displayed.playbackLyricsKey() == live.playbackLyricsKey() &&
            playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL &&
            (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_PAUSED)
    }
}

/** Use every timestamped position, including small seeks. Some players omit positions on pause. */
internal class BluetoothPlaybackClock {
    private var anchor: PlaybackState? = null
    private var untimedPosition: Long? = null

    fun sample(state: PlaybackState, now: Long): Long? {
        val previous = anchor
        val untimed = state.position >= 0L && state.lastPositionUpdateTime <= 0L &&
            state.state == PlaybackState.STATE_PLAYING
        val current = when {
            state.position >= 0L && !untimed -> state
            state.position < 0L && previous == null -> return null
            previous != null && previous.state == state.state && previous.playbackSpeed == state.playbackSpeed &&
                (state.position < 0L || untimedPosition == state.position) -> previous
            else -> {
                val position = state.position.takeIf { it >= 0L }
                    ?: CurrentMediaReader.estimatedPositionMs(previous, now)
                PlaybackState.Builder(state).setState(state.state, position, state.playbackSpeed, now).build()
            }
        }
        anchor = current
        untimedPosition = state.position.takeIf { untimed }
        return CurrentMediaReader.estimatedPositionMs(current, now)
    }

    fun reset() {
        anchor = null
        untimedPosition = null
    }
}
