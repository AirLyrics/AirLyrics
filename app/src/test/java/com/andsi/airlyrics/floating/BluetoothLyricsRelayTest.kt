package com.andsi.airlyrics.floating

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Looper
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.bluetooth.BluetoothLyricsMetadata
import com.andsi.airlyrics.media.bluetooth.BluetoothLyricsSession
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.settings.store.BluetoothLyricsStore
import com.andsi.airlyrics.settings.store.QuickFloatingStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.PlaybackInfoBuilder
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowBluetoothA2dp
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class BluetoothLyricsRelayTest {
    private val apple = BluetoothLyricsRelay.APPLE_MUSIC
    private val car = "A0:B1:C2:D3:E4:F5"
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun acceptsOnlyTheCurrentLocalAppleMusicRecording() {
        val showing = CurrentMediaInfo(apple, "Song", "Artist", "Album", 103_000, true, 300)
        val local = MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
        val playing = PlaybackState.STATE_PLAYING
        fun accepts(live: CurrentMediaInfo = showing, type: Int? = local, state: Int? = playing) =
            BluetoothLyricsRelay.canPublish(showing, live, type, state)
        assertTrue(accepts())
        assertTrue(accepts(showing.copy(isPlaying = false), state = PlaybackState.STATE_PAUSED))
        assertFalse(accepts(showing.copy(title = "Track after a skip")))
        assertFalse(accepts(showing.copy(artist = "Other artist")))
        assertFalse(accepts(showing.copy(sourcePackage = "other.player")))
        assertFalse(accepts(type = MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE))
        assertFalse(accepts(type = null))
        assertFalse(accepts(state = PlaybackState.STATE_STOPPED))
        assertFalse(accepts(state = PlaybackState.STATE_NONE))
    }

    @Test
    fun missingPositionsRetainTheLastClockUntilTheSongChanges() {
        val clock = BluetoothPlaybackClock()
        fun playing(position: Long, time: Long) = PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, position, 1.5f, time).build()
        val unknown = PlaybackState.PLAYBACK_POSITION_UNKNOWN
        assertNull(clock.sample(playing(unknown, 50), 50))
        assertEquals(1_150L, clock.sample(playing(1_000, 100), 200))
        assertEquals(1_300L, clock.sample(playing(unknown, 300), 300))
        val pause = PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, unknown, 0f, 400).build()
        assertEquals(1_450L, clock.sample(pause, 400))
        assertEquals(1_450L, clock.sample(pause, 4_000))
        assertEquals(1_450L, clock.sample(playing(unknown, 5_000), 5_000))
        assertEquals(1_600L, clock.sample(playing(unknown, 5_100), 5_100))
        assertEquals(900L, clock.sample(playing(900, 0), 5_200))
        assertEquals(1_050L, clock.sample(playing(900, 0), 5_300))
        assertEquals(800L, clock.sample(playing(800, 5_400), 5_400))
        clock.reset()
        assertNull(clock.sample(pause, 9_000))
    }

    @Test
    fun aSecondLocalPlayerBlocksPublishingButAnIdleOrRemoteSessionDoesNot() {
        val other = MediaSession(app, "other")
        try {
            val controller = MediaController(app, other.sessionToken)
            val input = shadowOf(controller)
            input.setPackageName("other.player")
            fun competes(state: Int, type: Int): Boolean {
                input.setPlaybackState(PlaybackState.Builder().setState(state, 100L, 1f).build())
                input.setPlaybackInfo(PlaybackInfoBuilder.newBuilder().setVolumeType(type)
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).build())
                return with(BluetoothLyricsRelay) { controller.isCompetingPlayer() }
            }
            assertTrue(competes(PlaybackState.STATE_PLAYING, MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL))
            assertFalse(competes(PlaybackState.STATE_PAUSED, MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL))
            assertFalse(competes(PlaybackState.STATE_PLAYING, MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE))
        } finally {
            other.release()
        }
    }

    @Test
    fun proxyMetadataNeverFeedsBackIntoTheMusicPicker() {
        val input = MediaSession(app, "music")
        val proxy = MediaSession(app, "lyrics")
        try {
            val player = MediaController(app, input.sessionToken)
            val mirror = MediaController(app, proxy.sessionToken)
            shadowOf(player).setPackageName(apple)
            shadowOf(mirror).setPackageName(app.packageName)
            shadowOf(mirror).setExtras(Bundle().apply { putBoolean(BluetoothLyricsSession.PROXY_MARKER, true) })
            assertEquals(listOf(player), CurrentMediaReader.inputControllers(app, listOf(mirror, player)))
        } finally {
            input.release()
            proxy.release()
        }
    }

    @Implements(BluetoothA2dp::class)
    class PlayingDevice : ShadowBluetoothA2dp() {
        @Implementation
        protected fun isA2dpPlaying(device: BluetoothDevice) = device in getConnectedDevices()
    }

    @Implements(AudioDeviceInfo::class)
    class CarOutput {
        @Implementation protected fun isSink() = true
        @Implementation protected fun getAddress() = "A0:B1:C2:D3:E4:F5"
    }

    @Test
    @Config(shadows = [PlayingDevice::class, CarOutput::class])
    @Suppress("UsePropertyAccessSyntax")
    fun followsTimestampsAndPauseAndStopsOnOutputOrPermissionLoss() {
        val main = shadowOf(Looper.getMainLooper())
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val adapter = requireNotNull(app.getSystemService(BluetoothManager::class.java).adapter)
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        val device = adapter.getRemoteDevice(car)
        val profile = Shadow.newInstanceOf(BluetoothA2dp::class.java)
        shadowOf(profile).addDevice(device, BluetoothProfile.STATE_CONNECTED)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP, profile)
        val route = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP).build()
        ShadowAudioTrack.setRoutedDevice(route)
        ShadowSettings.setCanDrawOverlays(true)
        MediaSourceStore.saveSelectedPackage(app, apple)
        QuickFloatingStore.setDesiredVisible(app, true)
        BluetoothLyricsStore.setDeviceSelected(app, car, true)
        val owner = Robolectric.buildService(FloatingLyricsService::class.java).create()
        val service = owner.get()
        val source = MediaSession(app, "testApple")
        val controller = MediaController(app, source.sessionToken)
        val input = shadowOf(controller)
        input.setPackageName(apple)
        input.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Song")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Artist").build())
        input.setPlaybackInfo(PlaybackInfoBuilder.newBuilder()
            .setVolumeType(MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()).build())
        shadowOf(service.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager).addController(controller)
        fun playback(state: Int, position: Long) {
            input.setPlaybackState(PlaybackState.Builder().setState(state, position, 1f).build())
            val media = requireNotNull(CurrentMediaReader.currentMediaFromController(controller))
            service.lastPlaybackLyricsKey = media.playbackLyricsKey()
            assertTrue(service.applyCurrentMediaInfo(media))
            main.idle()
        }
        fun output(): BluetoothLyricsMetadata? {
            val session = ReflectionHelpers.getField<BluetoothLyricsSession?>(service.bluetoothLyrics, "session")
            return session?.let { ReflectionHelpers.getField(it, "metadata") }
        }
        try {
            assertTrue(service.windowController.show())
            service.renderer.parseAndShow("[00:00.50]first\n[00:01.00]second", emptyText = "empty")
            playback(PlaybackState.STATE_PLAYING, 0)
            assertNull(output())
            BluetoothLyricsStore.setEnabled(app, true)
            main.idle()
            assertEquals("", output()?.title)
            assertEquals("Song・Artist", output()?.artist)
            main.idleFor(Duration.ofMillis(510))
            assertEquals("first", output()?.title)
            playback(PlaybackState.STATE_PAUSED, 550)
            main.idleFor(Duration.ofMillis(600))
            assertEquals("first", output()?.title)
            playback(PlaybackState.STATE_PLAYING, 1_100)
            assertEquals("second", output()?.title)
            playback(PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN)
            assertEquals("second", output()?.title)
            playback(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN)
            assertEquals("second", output()?.title)
            playback(PlaybackState.STATE_PLAYING, 650)
            assertEquals("first", output()?.title)
            playback(PlaybackState.STATE_PLAYING, 1_100)
            assertEquals("second", output()?.title)
            ShadowAudioTrack.setRoutedDevice(null)
            main.idle()
            assertNull(output())
            ShadowAudioTrack.setRoutedDevice(route)
            main.idleFor(Duration.ofMillis(90))
            assertEquals("second", output()?.title)
            BluetoothLyricsStore.setDeviceSelected(app, car, false)
            main.idle()
            assertNull(output())
            shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP, profile)
            BluetoothLyricsStore.setDeviceSelected(app, car, true)
            main.idle()
            assertEquals("second", output()?.title)
            QuickFloatingStore.setDesiredVisible(app, false)
            service.bluetoothLyrics?.refresh()
            assertNull(output())
            shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP, profile)
            QuickFloatingStore.setDesiredVisible(app, true)
            service.bluetoothLyrics?.refresh()
            main.idle()
            assertEquals("second", output()?.title)
            // A live track change can precede AirLyrics' observer callback.
            input.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "Next")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Artist").build())
            service.bluetoothLyrics?.refresh()
            assertNull(output())
            service.renderer.show("No timed lyrics")
            playback(PlaybackState.STATE_PLAYING, 0)
            assertEquals("", output()?.title)
            assertEquals("Next・Artist", output()?.artist)
            shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
            service.bluetoothLyrics?.refresh()
            assertNull(output())
        } finally {
            owner.destroy()
            source.release()
            ShadowAudioTrack.setRoutedDevice(null)
            BluetoothLyricsStore.setEnabled(app, false)
            BluetoothLyricsStore.setDeviceSelected(app, car, false)
            QuickFloatingStore.setDesiredVisible(app, false)
            MediaSourceStore.saveSelectedPackage(app, null)
        }
    }
}
