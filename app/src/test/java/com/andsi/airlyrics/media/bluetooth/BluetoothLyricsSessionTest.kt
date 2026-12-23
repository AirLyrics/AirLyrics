package com.andsi.airlyrics.media.bluetooth

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class BluetoothLyricsSessionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val media = CurrentMediaInfo(
        sourcePackage = "com.apple.android.music",
        title = "曲名",
        artist = "アーティスト名",
        album = "アルバム",
        durationMs = 200_000,
        isPlaying = true,
        positionMs = 2_000,
    )

    @Test
    fun absentOrEmptyLyricsLeaveAllTitleFieldsEmpty() {
        for (lyric in listOf(null, "")) {
            val line = BluetoothLyricsMetadata.from(media, lyric)
            val data = line.asMetadata(4)
            val item = line.asQueueItem(4)
            assertEquals("", data.getString(MediaMetadata.METADATA_KEY_TITLE))
            assertEquals("", data.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
            assertEquals("", item.description.title)
            assertEquals("曲名・アーティスト名", data.getString(MediaMetadata.METADATA_KEY_ARTIST))
            assertEquals("曲名・アーティスト名", item.description.subtitle)
        }
    }

    @Test
    fun currentLineAndQueueAgreeWithoutAddingSpaces() {
        val line = BluetoothLyricsMetadata.from(media, "歌詞の一行")
        val data = line.asMetadata(17)
        val item = line.asQueueItem(17)
        assertEquals("歌詞の一行", data.getString(MediaMetadata.METADATA_KEY_TITLE))
        assertEquals("歌詞の一行", data.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
        assertEquals("歌詞の一行", item.description.title)
        assertEquals("曲名・アーティスト名", data.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))
        assertEquals("アルバム", data.getString(MediaMetadata.METADATA_KEY_ALBUM))
        assertEquals(media.durationMs, data.getLong(MediaMetadata.METADATA_KEY_DURATION))
        assertEquals(media.durationMs, item.description.extras?.getLong(MediaMetadata.METADATA_KEY_DURATION))
        assertEquals(17L, item.queueId)
        assertEquals(data.getString(MediaMetadata.METADATA_KEY_MEDIA_ID), item.description.mediaId)
        assertEquals("曲名", BluetoothLyricsMetadata.from(media.copy(artist = ""), null).artist)
    }

    @Test
    fun ticksAndPauseKeepMetadataStableUntilAnotherLineOrSong() {
        val line = BluetoothLyricsMetadata.from(media, "第一行")
        val paused = media.copy(positionMs = 4_000, isPlaying = false, snapshotSequence = 20)
        assertEquals(line, BluetoothLyricsMetadata.from(paused, "第一行"))
        assertNotEquals(line, BluetoothLyricsMetadata.from(media, "第二行"))
        assertNotEquals(line, BluetoothLyricsMetadata.from(media.copy(title = "別の曲"), "第一行"))
    }

    @Test
    fun playbackMirrorsPositionSpeedAndSupportedControlsWithoutClaimingOtherActions() {
        val actions = PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT
        val source = PlaybackState.Builder()
            .setActions(actions or PlaybackState.ACTION_SET_RATING)
            .setState(PlaybackState.STATE_PLAYING, 1_000, 1.25f)
            .build()
        val playing = bluetoothPlaybackState(media, source, 5)
        assertEquals(PlaybackState.STATE_PLAYING, playing.state)
        assertEquals(5L, playing.activeQueueItemId)
        assertEquals(media.positionMs, playing.position)
        assertEquals(1.25f, playing.playbackSpeed, 0f)
        assertEquals(actions, playing.actions)
        val paused = bluetoothPlaybackState(media.copy(isPlaying = false, positionMs = 9_500), source, 5)
        assertEquals(PlaybackState.STATE_PAUSED, paused.state)
        assertEquals(9_500L, paused.position)
        assertEquals(0f, paused.playbackSpeed, 0f)
    }

    @Test
    fun controlsReachOnlyTheSelectedAppleMusicSessionAndIgnoreStaleCallbacks() {
        val apple = MediaSession(context, "apple")
        val other = MediaSession(context, "other")
        try {
            val controller = MediaController(context, apple.sessionToken)
            shadowOf(controller).setPackageName(media.sourcePackage)
            val controls = shadowOf(controller.transportControls)
            val otherControls = shadowOf(other.controller.transportControls)
            var current = true
            val callback = BluetoothLyricsCallback(controller) { current }
            callback.onPlay()
            assertEquals(PlaybackState.ACTION_PLAY, controls.lastPerformedAction)
            callback.onPause()
            assertEquals(PlaybackState.ACTION_PAUSE, controls.lastPerformedAction)
            callback.onSkipToNext()
            assertEquals(PlaybackState.ACTION_SKIP_TO_NEXT, controls.lastPerformedAction)
            callback.onSkipToPrevious()
            assertEquals(PlaybackState.ACTION_SKIP_TO_PREVIOUS, controls.lastPerformedAction)
            callback.onSeekTo(14_500)
            assertEquals(PlaybackState.ACTION_SEEK_TO, controls.lastPerformedAction)
            assertEquals(14_500L, controls.seekToPositionMs)
            current = false
            callback.onPlay()
            assertEquals(PlaybackState.ACTION_SEEK_TO, controls.lastPerformedAction)
            assertEquals(0L, otherControls.lastPerformedAction)
        } finally {
            apple.release()
            other.release()
        }
    }

    @Test
    @Suppress("UsePropertyAccessSyntax")
    fun publishUsesTheProvidedPlaybackSnapshotEvenWhenTheControllerHasChanged() {
        val session = BluetoothLyricsSession(context) {}
        val apple = MediaSession(context, "apple")
        val controller = MediaController(context, apple.sessionToken)
        val snapshot = PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_SEEK_TO)
            .setState(PlaybackState.STATE_PLAYING, 1_000, 1.5f)
            .build()
        val newer = PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PAUSE)
            .setState(PlaybackState.STATE_PLAYING, 2_000, 0.75f)
            .build()
        fun playback(): PlaybackState = ReflectionHelpers.getField(session, "playback")
        try {
            shadowOf(controller).setPackageName(media.sourcePackage)
            shadowOf(controller).setPlaybackState(newer)
            assertTrue(session.startAudio())
            session.publish(controller, media, "第一行", sourceState = snapshot)
            assertEquals(snapshot.actions, playback().actions)
            assertEquals(snapshot.playbackSpeed, playback().playbackSpeed, 0f)
            session.publish(controller, media, "第一行", sourceState = null)
            assertEquals(0L, playback().actions)
            assertEquals(1f, playback().playbackSpeed, 0f)
            session.publish(controller, media, "第一行")
            assertEquals(newer.actions, playback().actions)
            assertEquals(newer.playbackSpeed, playback().playbackSpeed, 0f)
        } finally {
            session.close()
            apple.release()
        }
    }

    @Test
    fun restartingReusesTheTrackAndSessionButAPlaybackErrorWithdrawsBoth() {
        val session = BluetoothLyricsSession(context) {}
        val apple = MediaSession(context, "apple")
        val controller = MediaController(context, apple.sessionToken)
        shadowOf(controller).setPackageName(media.sourcePackage)
        fun track(): AudioTrack? = ReflectionHelpers.getField(session, "audio")
        fun proxy(): MediaSession? = ReflectionHelpers.getField(session, "proxy")
        try {
            assertTrue(session.startAudio(restart = true))
            assertFalse(session.isPublished)
            session.publish(controller, media, "第一行")
            val originalTrack = requireNotNull(track())
            val originalSession = requireNotNull(proxy())
            assertTrue(session.startAudio(restart = true))
            assertSame(originalTrack, track())
            assertSame(originalSession, proxy())
            assertTrue(session.isPublished)
            assertEquals(AudioTrack.PLAYSTATE_PLAYING, originalTrack.playState)

            ShadowAudioTrack.enableIllegalStateOnPlay(true)
            assertTrue(session.startAudio())
            assertFalse(session.startAudio(restart = true))
            assertFalse(originalSession.isActive)
            assertEquals(AudioTrack.STATE_UNINITIALIZED, originalTrack.state)
            assertNull(proxy())
            assertNull(track())
        } finally {
            ShadowAudioTrack.enableIllegalStateOnPlay(false)
            session.close()
            apple.release()
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    fun routeChangeWithdrawsPublishedSessionBeforeNotifyingOwnerAndIgnoresOldCallbacks() {
        val apple = MediaSession(context, "apple")
        val controller = MediaController(context, apple.sessionToken)
        shadowOf(controller).setPackageName(media.sourcePackage)
        val device = AudioDeviceInfoBuilder.newBuilder()
            .setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            .build()
        val main = shadowOf(Looper.getMainLooper())
        var changes = 0
        lateinit var session: BluetoothLyricsSession
        fun proxy(): MediaSession? = ReflectionHelpers.getField(session, "proxy")
        session = BluetoothLyricsSession(context) {
            assertNull(proxy())
            changes++
        }
        try {
            assertTrue(session.startAudio())
            assertNull(proxy())
            ShadowAudioTrack.setRoutedDevice(device)
            main.idle()
            assertEquals(listOf(device), session.routedDevices())
            assertEquals(1, changes)
            session.publish(controller, media, "第一行")
            val published = requireNotNull(proxy())
            assertTrue(published.isActive)
            assertTrue(session.startAudio(restart = true))
            assertSame(published, proxy())
            ShadowAudioTrack.setRoutedDevice(null)
            main.idle()
            assertEquals(2, changes)
            assertFalse(published.isActive)
            assertNull(proxy())
            ShadowAudioTrack.setRoutedDevice(device)
            session.close()
            main.idle()
            assertEquals(2, changes)
        } finally {
            session.close()
            ShadowAudioTrack.setRoutedDevice(null)
            apple.release()
        }
    }

    @Test
    fun silentTrackIsIdempotentReleasedAndReusableAfterPlaybackFailure() {
        val session = BluetoothLyricsSession(context) {}
        val writes = mutableListOf<Pair<AudioTrack, ByteArray>>()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { track, bytes, _ ->
            writes += track to bytes
        }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            ShadowAudioTrack.enableIllegalStateOnPlay(true)
            assertFalse(session.startAudio())
            assertTrue(session.routedDevices().isEmpty())
            ShadowAudioTrack.enableIllegalStateOnPlay(false)
            writes.clear()
            assertTrue(session.startAudio())
            assertTrue(session.startAudio())
            val (track, pcm) = writes.single()
            assertTrue(pcm.isNotEmpty() && pcm.all { it == 0.toByte() })
            assertEquals(AudioTrack.PLAYSTATE_PLAYING, track.playState)
            session.close()
            session.close()
            assertEquals(AudioTrack.STATE_UNINITIALIZED, track.state)
            assertTrue(session.routedDevices().isEmpty())
            assertTrue(session.startAudio())
            assertEquals(2, writes.size)
        } finally {
            ShadowAudioTrack.enableIllegalStateOnPlay(false)
            ShadowAudioTrack.removeAudioDataListener(listener)
            session.close()
        }
    }
}
