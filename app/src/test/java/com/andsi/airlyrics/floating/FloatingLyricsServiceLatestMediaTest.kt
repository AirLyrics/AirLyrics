package com.andsi.airlyrics.floating

import com.andsi.airlyrics.core.model.LyricsAttribution
import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.lyrics.LyricsAccess
import com.andsi.airlyrics.lyrics.LyricsSearchCoordinator
import com.andsi.airlyrics.lyrics.LyricsSearchOrigin
import com.andsi.airlyrics.testutil.seedLegacyWordLyrics
import com.andsi.airlyrics.testutil.seedPlainLyrics
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import com.andsi.airlyrics.lyrics.LyricsLookupException
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import org.robolectric.Shadows.shadowOf
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.core.model.LyricsSearchOptions
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.BroadcastLyricsChangedPublisher
import com.andsi.airlyrics.lyrics.LyricsChange
import com.andsi.airlyrics.lyrics.LyricsChangeKind
import com.andsi.airlyrics.testutil.QueuedCallbackDispatcher
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupRunner
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsRepository
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.createLyricsLookupExecutor
import com.andsi.airlyrics.lyrics.storage.FALLBACK_LYRICS_DIR
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.PREFS_NAME
import com.andsi.airlyrics.media.CurrentMediaBroadcast
import com.andsi.airlyrics.media.MediaRule
import com.andsi.airlyrics.media.MediaRules
import com.andsi.airlyrics.media.SongField
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.displayText
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.settings.store.QuickFloatingStore
import java.io.File
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class FloatingLyricsServiceLatestMediaTest {
    private lateinit var context: Context
    private var serviceController: ServiceController<out FloatingLyricsService>? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetState()
        ShadowSettings.setCanDrawOverlays(true)
        MediaSourceStore.saveSelectedPackage(context, SOURCE_PACKAGE)
        QuickFloatingStore.setDesiredVisible(context, true)
    }

    @After
    fun tearDown() {
        serviceController?.destroy()
        serviceController = null
        MediaSourceStore.saveSelectedPackage(context, null)
        resetState()
    }

    // ShadowMediaController exposes a public setter but a protected metadata getter.
    @Suppress("UsePropertyAccessSyntax")
    @Test
    fun neteaseBluetoothLyricChangesKeepLocalWordLyricsWithoutAnotherLookup() {
        val source = "com.netease.cloudmusic"
        MediaSourceStore.saveSelectedPackage(context, source)
        LyricsSettingsStore.setWordByWordLyricsEnabled(context, true)
        saveLocalPlainLyrics(OLD_TITLE, "[00:00.00]local words")
        assertTrue(
            seedLegacyWordLyrics(
                context = context,
                title = OLD_TITLE,
                artist = ARTIST,
                durationMs = DURATION_MS,
                wordByWordLines = listOf(
                    WordByWordLine(
                        startMs = 0L,
                        endMs = 10_000L,
                        text = "local words",
                        segments = listOf(WordByWordSegment("local words", 0L, 10_000L)),
                    ),
                ),
            ),
        )
        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }
        val service = controller.get()
        val session = MediaSession(context, "netease-local-lyrics")
        val mediaController = MediaController(context, session.sessionToken)
        shadowOf(mediaController).setPackageName(source)
        fun read(lyric: String): CurrentMediaInfo {
            shadowOf(mediaController).setMetadata(
                MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, lyric)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "$OLD_TITLE - $ARTIST")
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, OLD_TITLE)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, ARTIST)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, DURATION_MS)
                .build(),
            )
            return requireNotNull(CurrentMediaReader.currentMediaFromController(mediaController))
        }
        try {
            assertTrue(service.showLyrics(manual = true))
            assertTrue(service.applyCurrentMediaInfo(read("说再见太难")))
            service.callbackDispatcher.takeDelivery()()
            val view = requireNotNull(service.lyricsView)
            assertEquals("local words", view.text.toString())
            for (lyric in listOf("谁转身离开", "开始用力去猜")) {
                assertTrue(service.applyCurrentMediaInfo(read(lyric)))
            }
            service.awaitLookupIdle()
            assertEquals(0, service.callbackDispatcher.pendingDeliveryCount())
            assertEquals("local words", view.text.toString())
        } finally {
            session.release()
        }
    }

    @Suppress("UsePropertyAccessSyntax")
    @Test
    fun radioLookupWaitsAcrossBroadcastsAndPollsWithoutRestartingTheDeadline() {
        val session = MediaSession(context, "radio")
        val player = MediaController(context, session.sessionToken)
        shadowOf(player).setPackageName(SOURCE_PACKAGE)
        val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java)!!)
        val main = ShadowLooper.shadowMainLooper()
        fun advance(ms: Long) {
            val end = android.os.SystemClock.uptimeMillis() + ms
            while (android.os.SystemClock.uptimeMillis() < end) {
                main.idleFor(Duration.ofMillis(minOf(16L, end - android.os.SystemClock.uptimeMillis())))
            }
        }
        fun publish(title: String, artist: String = "", duration: Long = -1) {
            val metadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
                .build()
            shadowOf(player).setMetadata(metadata)
            val media = requireNotNull(CurrentMediaReader.currentMediaFromController(player))
            context.sendBroadcast(CurrentMediaBroadcast.mediaUpdateIntent(context, media))
            main.idle()
        }
        val rule = requireNotNull(MediaRule.compile(SongField.TITLE, MediaRule.EXAMPLE, skipUnmatched = false))
        MediaRules.save(context, SOURCE_PACKAGE, rule)
        val wasPaused = ShadowChoreographer.isPaused()
        val oldDelay = ShadowChoreographer.getFrameDelay()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            val service = Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
                .create().also { serviceController = it }.get()
            assertTrue(service.showLyrics(manual = true))
            advance(64)
            manager.addController(player)
            publish("mp3-128")
            advance(1542)
            service.assertNoNewLookup()
            publish("Radio Paradise")
            advance(203)
            service.assertNoNewLookup()
            publish("David Gray - Nightblindness", "Radio Paradise")
            service.takeLookupSettings()
            assertEquals("Nightblindness", service.lastLookupMedia?.title)
            assertEquals("David Gray", service.lastLookupMedia?.artist)
            advance(4000)
            service.assertNoNewLookup()

            publish("stream")
            advance(2000)
            publish("Station")
            advance(1499)
            service.assertNoNewLookup()
            advance(1)
            service.takeLookupSettings()
            assertEquals("Station", service.lastLookupMedia?.title)
            publish("Station")
            advance(4000)
            service.assertNoNewLookup()

            publish(NEW_TITLE, ARTIST, DURATION_MS)
            advance(749)
            service.assertNoNewLookup()
            advance(1)
            service.takeLookupSettings()
            assertEquals(NEW_TITLE, service.lastLookupMedia?.title)
            publish("last stream")
            advance(32)
            assertEquals("last stream", service.currentMedia.title)
            manager.clearControllers()
            service.handleMediaSourceLost(SOURCE_PACKAGE)
            advance(4000)
            service.assertNoNewLookup()
        } finally {
            ShadowChoreographer.setFrameDelay(oldDelay)
            ShadowChoreographer.setPaused(wasPaused)
            MediaRules.save(context, SOURCE_PACKAGE, null)
            manager.clearControllers()
            session.release()
        }
    }

    @Test
    fun newMediaCancelsOldLookup_andOnlyLatestLyricsReachTextView() {
        saveLocalPlainLyrics(OLD_TITLE, "[00:01.00]old lyrics")
        saveLocalPlainLyrics(NEW_TITLE, "[00:01.00]new lyrics")
        saveLocalPlainLyrics(DESTROYED_TITLE, "[00:01.00]destroyed lyrics")

        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val callbackDispatcher = service.callbackDispatcher

        assertTrue("Robolectric must expose a real floating TextView", service.showLyrics(manual = true))
        val lyricsView = requireNotNull(service.lyricsView)

        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, sequence = 1L)))
        val oldDelivery = callbackDispatcher.takeDelivery()

        assertTrue(service.applyCurrentMediaInfo(media(NEW_TITLE, sequence = 2L)))
        val newDelivery = callbackDispatcher.takeDelivery()

        oldDelivery()
        newDelivery()

        assertEquals("new lyrics", lyricsView.text.toString())

        assertTrue(service.applyCurrentMediaInfo(media(DESTROYED_TITLE, sequence = 3L)))
        val deliveryAfterDestroy = callbackDispatcher.takeDelivery()
        val textAtDestroy = lyricsView.text.toString()

        controller.destroy()
        serviceController = null
        deliveryAfterDestroy()

        assertEquals(
            "A queued callback must not change the TextView after service destruction",
            textAtDestroy,
            lyricsView.text.toString(),
        )
    }

    @Test
    fun rejectedLatestLookup_clearsServiceRequestStateAndSearchingUi() {
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        val controller = Robolectric.buildService(RejectedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val rejectedMedia = media(REJECTED_TITLE, sequence = 10L, isPlaying = true)

        assertTrue(service.showLyrics(manual = true))
        val lyricsView = requireNotNull(service.lyricsView)
        assertTrue(service.applyCurrentMediaInfo(rejectedMedia))

        assertNull(service.activeLyricsLookupRequestKey)
        assertEquals(
            "${rejectedMedia.displayText}\n${context.getString(R.string.ui_lyrics_not_found)}",
            lyricsView.text.toString(),
        )
    }

    @Test
    fun notFoundTextOmitsProviderPriorityAndSearchOrder() {
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            LyricsSearchSource.onlineSources,
        )
        val controller = Robolectric.buildService(FloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val media = media(OLD_TITLE, sequence = 1L)

        val text = service.notFoundText(media)

        assertEquals(
            "${media.displayText}\n${service.getString(R.string.ui_lyrics_not_found)}",
            text,
        )
        assertFalse(text.contains("→"))
        LyricsSearchSource.onlineSources.forEach { source ->
            assertFalse(text.contains(source.key, ignoreCase = true))
        }
    }

    @Test
    fun selectedSessionDisappears_pollingPausesRendererAtLastEstimatedPosition() {
        assertPositionFrozenOnSourceLoss(offsetMs = 0L)
    }

    @Test
    fun playerOffsetSurvivesSongChangeAndLyricsDelivery() {
        val first = media(OLD_TITLE, sequence = 1L)
        val second = media(NEW_TITLE, sequence = 2L)
        saveLocalPlainLyrics(OLD_TITLE, "[00:00.00]first")
        saveLocalPlainLyrics(NEW_TITLE, "[00:00.00]early\n[00:01.00]later")
        val service = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
            .get()
        LyricsOffsetStore.setUsePlayerOffset(context, SOURCE_PACKAGE, enabled = true)
        try {
            LyricsOffsetStore.adjustOffsetMs(context, first.toSongIdentity(), -500L, first.sourcePackage)
            assertTrue(service.showLyrics(manual = true))
            assertTrue(service.applyCurrentMediaInfo(first))
            service.callbackDispatcher.takeDelivery()()
            assertTrue(service.applyCurrentMediaInfo(second))
            service.callbackDispatcher.takeDelivery()()
            assertEquals(500L, service.renderer.getEstimatedPositionMs())
            assertEquals("early", requireNotNull(service.lyricsView).text.toString())
        } finally {
            LyricsOffsetStore.resetOffset(context, first.toSongIdentity(), first.sourcePackage)
            LyricsOffsetStore.setUsePlayerOffset(context, SOURCE_PACKAGE, enabled = false)
        }
    }

    @Test
    fun selectedSessionDisappears_appliesPositiveOffsetOnce() {
        assertPositionFrozenOnSourceLoss(offsetMs = 450L)
    }

    @Test
    fun selectedSessionDisappears_keepsRawPositionWhenNegativeOffsetClampsToZero() {
        assertPositionFrozenOnSourceLoss(offsetMs = -2_500L)
    }

    private fun assertPositionFrozenOnSourceLoss(offsetMs: Long) {
        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val playingMedia = media(OLD_TITLE, sequence = 1L, isPlaying = true)
        LyricsOffsetStore.setOffsetMs(context, song(OLD_TITLE), offsetMs)
        try {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(10))
            assertTrue(service.showLyrics(manual = true))
            assertTrue(service.applyCurrentMediaInfo(playingMedia))
            assertNull(service.readSelectedCurrentMediaInfo())

            val refreshInterval = FloatingLyricsService.CURRENT_MEDIA_REFRESH_INTERVAL_MS
            ShadowLooper.idleMainLooper(refreshInterval, TimeUnit.MILLISECONDS)

            val rawPosition = playingMedia.positionMs + refreshInterval
            val renderedPosition = (rawPosition + offsetMs).coerceAtLeast(0L)
            assertFalse(service.currentMedia.isPlaying)
            assertEquals("raw position at offset $offsetMs", rawPosition, service.currentMedia.positionMs)
            assertEquals("rendered position at offset $offsetMs", renderedPosition, service.renderer.getEstimatedPositionMs())

            ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
            assertEquals(rawPosition, service.currentMedia.positionMs)
            assertEquals(renderedPosition, service.renderer.getEstimatedPositionMs())
        } finally {
            LyricsOffsetStore.resetOffset(context, song(OLD_TITLE))
        }
    }

    @Suppress("UsePropertyAccessSyntax")
    @Test
    fun pausedAutoHideKeepsPollingAndRestoresWhenPlaybackResumes() {
        FloatingLyricsStyleStore.setAutoHideWhenPaused(context, true)
        val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java))
        val session = MediaSession(context, "paused-autohide")
        val mediaController = MediaController(context, session.sessionToken)
        val mediaShadow = shadowOf(mediaController)
        mediaShadow.setPackageName(SOURCE_PACKAGE)
        mediaShadow.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, OLD_TITLE)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, ARTIST)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, DURATION_MS)
                .build(),
        )
        mediaShadow.setPlaybackState(
            PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 1_000L, 0f).build(),
        )
        manager.addController(mediaController)
        try {
            val service = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
                .create()
                .also { serviceController = it }
                .get()
            assertTrue(service.showLyrics(manual = true))
            ShadowLooper.idleMainLooper(AUTO_HIDE_WHEN_PAUSED_DELAY_MS, TimeUnit.MILLISECONDS)

            assertFalse(service.windowController.isVisible)
            assertTrue(QuickFloatingStore.isDesiredVisible(context))

            mediaShadow.setPlaybackState(
                PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 1_000L, 1f).build(),
            )
            ShadowLooper.idleMainLooper(
                FloatingLyricsService.CURRENT_MEDIA_REFRESH_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )

            assertTrue(service.currentMedia.isPlaying)
            assertTrue(service.windowController.isVisible)
        } finally {
            manager.clearControllers()
            session.release()
        }
    }

    @Test
    fun lyricsChanged_visibleServiceReloadsSameSongAndIgnoresDifferentSong() {
        saveLocalPlainLyrics(OLD_TITLE, "[00:01.00]initial lyrics")
        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val callbackDispatcher = service.callbackDispatcher
        assertTrue(service.showLyrics(manual = true))
        val lyricsView = requireNotNull(service.lyricsView)
        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, sequence = 1L)))
        callbackDispatcher.takeDelivery().invoke()
        assertEquals("initial lyrics", lyricsView.text.toString())

        saveLocalPlainLyrics(OLD_TITLE, "[00:01.00]first changed lyrics")
        publishLyricsChanged(
            SongIdentity(
                title = OLD_TITLE.lowercase(),
                artist = "  $ARTIST ",
                album = "Different album is ignored by production matching",
                durationMs = DURATION_MS + 3_000L,
            ),
        )
        val firstChangedDelivery = callbackDispatcher.takeDelivery()

        saveLocalPlainLyrics(OLD_TITLE, "[00:01.00]latest changed lyrics")
        publishLyricsChanged(song(OLD_TITLE))
        val latestChangedDelivery = callbackDispatcher.takeDelivery()

        firstChangedDelivery()
        latestChangedDelivery()
        assertEquals("latest changed lyrics", lyricsView.text.toString())

        publishLyricsChanged(song(NEW_TITLE))
        publishLyricsChanged(song(OLD_TITLE).copy(durationMs = DURATION_MS + 120_000L), LyricsChangeKind.DELETED)
        service.awaitLookupIdle()
        assertEquals(0, callbackDispatcher.pendingDeliveryCount())

        controller.destroy()
        serviceController = null
        publishLyricsChanged(song(OLD_TITLE))
        assertEquals(0, callbackDispatcher.pendingDeliveryCount())
        assertNull(service.activeLyricsLookupRequestKey)
    }

    @Test
    fun automaticSaveDoesNotRestartItsOwnFloatingLyricsLookup() {
        LyricsSettingsStore.setLyricsSearchSources(context, listOf(LyricsSearchSource.NETEASE))
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        LyricsSettingsStore.setAutoSaveLocalEnabled(context, true)
        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val lineLrc = "[00:01.00]automatically saved lyrics"
        service.onlineProvider = object : LyricsProvider {
            override val id = "netease"
            override val name = "NetEase"

            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
                return Result.success(LyricsProviderResult(id, name, lineLrc))
            }
        }

        assertTrue(service.showLyrics(manual = true))
        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, sequence = 1L)))
        service.callbackDispatcher.takeDelivery().invoke()
        assertEquals("automatically saved lyrics", service.lyricsView?.text.toString())
        assertEquals(lineLrc, LyricsStorage.readLyricsText(context, OLD_TITLE, ARTIST, DURATION_MS))

        ShadowLooper.idleMainLooper()
        service.awaitLookupIdle()
        assertNull(service.activeLyricsLookupRequestKey)
        assertEquals(0, service.callbackDispatcher.pendingDeliveryCount())
        assertEquals("automatically saved lyrics", service.lyricsView?.text.toString())
    }

    private fun offlineLookup(): RecordingLookupFloatingLyricsService {
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        val service = Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }.get()
        service.showLyrics(manual = true)
        service.lookupResult = Result.failure(
            LyricsLookupException("test", "Test", LyricsLookupErrorType.NetworkError, "offline"),
        )
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence = 1, isPlaying = true))
        assertTrue(service.takeLookupSettings().autoSearchOnline)
        service.callbackDispatcher.takeDelivery().invoke()
        return service
    }

    private fun reconnect(service: FloatingLyricsService) {
        val manager = requireNotNull(service.getSystemService(ConnectivityManager::class.java))
        val activeBeforeRecovery = service.activeLyricsLookupRequestKey
        val network = ShadowNetwork.newInstance(42)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val callbacks = shadowOf(manager).networkCallbacks
        assertTrue(callbacks.isNotEmpty())
        callbacks.forEach {
            it.onLost(network)
            it.onCapabilitiesChanged(network, capabilities)
        }
        assertEquals(activeBeforeRecovery, service.activeLyricsLookupRequestKey)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        callbacks.forEach { it.onCapabilitiesChanged(network, capabilities) }
    }

    @Test
    fun validatedNetworkRetriesPlayingSongOnlyOnceEvenIfRetryFails() {
        val service = offlineLookup()
        reconnect(service)
        assertTrue(service.takeLookupSettings().autoSearchOnline)
        assertEquals(OLD_TITLE, service.lastLookupMedia?.title)
        service.callbackDispatcher.takeDelivery().invoke()
        reconnect(service)
        assertNull(service.activeLyricsLookupRequestKey)
    }

    @Test
    fun recoveryBeforeFailureDeliveryStillDisplaysRetriedLyrics() {
        val service = offlineLookup()
        service.reloadCurrentLyrics()
        service.takeLookupSettings()
        val failure = service.callbackDispatcher.takeDelivery()
        reconnect(service)
        service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "[00:00.00]recovered"))
        failure()
        assertTrue(service.takeLookupSettings().autoSearchOnline)
        service.callbackDispatcher.takeDelivery().invoke()
        assertEquals("recovered", service.lyricsView?.text.toString())
        reconnect(service)
        assertNull(service.activeLyricsLookupRequestKey)
    }

    @Test
    fun pausedPlaybackDoesNotRetryAndDestroyReleasesNetworkCallback() {
        val service = offlineLookup()
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence = 2, isPlaying = false))
        reconnect(service)
        assertNull(service.activeLyricsLookupRequestKey)
        val manager = requireNotNull(service.getSystemService(ConnectivityManager::class.java))
        requireNotNull(serviceController).destroy()
        serviceController = null
        assertTrue(shadowOf(manager).networkCallbacks.isEmpty())
    }

    @Test
    fun reconnectRespectsDisabledSearchAndTrackChanges() {
        val service = offlineLookup()
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)
        reconnect(service)
        assertNull(service.activeLyricsLookupRequestKey)
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        service.reloadCurrentLyrics()
        service.takeLookupSettings()
        service.callbackDispatcher.takeDelivery().invoke()
        service.lookupResult = Result.success(null)
        service.applyCurrentMediaInfo(media(NEW_TITLE, sequence = 2, isPlaying = true))
        service.takeLookupSettings()
        service.callbackDispatcher.takeDelivery().invoke()
        reconnect(service)
        assertNull(service.activeLyricsLookupRequestKey)
    }

    @Test
    fun deletedLyricsDoNotReappearFromProviderCache() {
        LyricsSettingsStore.setLyricsSearchSources(context, listOf(LyricsSearchSource.NETEASE))
        LyricsSettingsStore.setWordByWordLyricsEnabled(context, true)
        LyricsSettingsStore.setAutoSaveLocalEnabled(context, false)
        val service = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
            .get()
        service.onlineProvider = object : LyricsProvider {
            override val id = "cached"
            override val name = "Cached"
            override val supportsWordTiming = true
            override fun cached(request: LyricsLookupRequest) = LyricsProviderResult(
                id, name, "[00:01.00]cached",
                wordByWordLines = listOf(WordByWordLine(1000, 2000, "cached", listOf(WordByWordSegment("cached", 1000, 2000)))),
            )
            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = error("Unexpected fetch")
        }

        assertTrue(service.showLyrics(manual = true))
        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, sequence = 1L, isPlaying = true)))
        service.callbackDispatcher.takeDelivery().invoke()
        val lyricsView = requireNotNull(service.lyricsView)
        assertEquals("cached", lyricsView.text.toString())

        publishAllLyricsDeleted()
        service.callbackDispatcher.takeDelivery().invoke()
        assertTrue(lyricsView.text.toString().contains(context.getString(R.string.ui_lyrics_removed_auto_search_paused)))
    }

    @Test
    fun deletedLyrics_pauseAutomaticLookupUntilManualUpdateOrTrackChange() {
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        val controller = Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val firstMedia = media(OLD_TITLE, sequence = 1L, isPlaying = true)
        assertTrue(service.showLyrics(manual = true))
        val lyricsView = requireNotNull(service.lyricsView)
        service.currentMedia = firstMedia
        service.lastPlaybackLyricsKey = firstMedia.playbackLyricsKey()

        service.lookupResult = Result.success(null)
        publishLyricsChanged(song(OLD_TITLE), LyricsChangeKind.DELETED)
        assertFalse(service.takeLookupSettings().autoSearchOnline)
        assertEquals(firstMedia, service.lastLookupMedia)
        service.callbackDispatcher.takeDelivery().invoke()

        assertEquals(song(OLD_TITLE), service.automaticOnlineLookupSuppressedSong)
        assertTrue(
            lyricsView.text.toString().contains(
                context.getString(R.string.ui_lyrics_removed_auto_search_paused),
            ),
        )

        service.lookupResult = Result.success(
            LyricsProviderResult(
                providerId = "manual-test",
                providerName = "Manual Test",
                lineLrc = "[00:01.00]manual lyrics",
            ),
        )
        publishLyricsChanged(song(OLD_TITLE), LyricsChangeKind.UPDATED)
        assertTrue(service.takeLookupSettings().autoSearchOnline)
        service.callbackDispatcher.takeDelivery().invoke()

        assertNull(service.automaticOnlineLookupSuppressedSong)
        assertEquals("manual lyrics", lyricsView.text.toString())

        service.lookupResult = Result.success(null)
        publishAllLyricsDeleted()
        assertFalse(service.takeLookupSettings().autoSearchOnline)
        service.callbackDispatcher.takeDelivery().invoke()

        val enrichedCurrentMedia = firstMedia.copy(
            album = "Updated metadata album",
            durationMs = DURATION_MS + 3_000L,
            snapshotSequence = 2L,
        )
        assertTrue(service.applyCurrentMediaInfo(enrichedCurrentMedia))
        assertFalse(service.takeLookupSettings().autoSearchOnline)
        assertEquals(enrichedCurrentMedia, service.lastLookupMedia)
        service.callbackDispatcher.takeDelivery().invoke()
        assertEquals(song(OLD_TITLE), service.automaticOnlineLookupSuppressedSong)

        service.lookupResult = Result.success(
            LyricsProviderResult(
                providerId = "automatic-test",
                providerName = "Automatic Test",
                lineLrc = "[00:01.00]next song lyrics",
            ),
        )
        assertTrue(service.applyCurrentMediaInfo(media(NEW_TITLE, sequence = 3L, isPlaying = true)))
        assertTrue(service.takeLookupSettings().autoSearchOnline)
        assertEquals(NEW_TITLE, service.lastLookupMedia?.title)
        service.callbackDispatcher.takeDelivery().invoke()

        assertNull(service.automaticOnlineLookupSuppressedSong)
        assertEquals("next song lyrics", lyricsView.text.toString())
    }

    @Test
    fun lateSpotifyIdDoesNotRetryWhenSpicyIdSearchIsOff() {
        LyricsSettingsStore.setLyricsSearchSources(context, listOf(LyricsSearchSource.SPICY))
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, enabled = true)
        LyricsSettingsStore.setSearchOptions(context, LyricsSearchOptions(useSpotifyId = false))
        val service = Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }.get()
        service.showLyrics(manual = true)
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence = 1))
        service.takeLookupSettings()
        service.callbackDispatcher.takeDelivery().invoke()

        val update = media(OLD_TITLE, sequence = 2).copy(spotifyTrackId = "5l94Up12BJSjhH7Mhr2ji4")
        service.applyCurrentMediaInfo(update)
        assertNull(service.activeLyricsLookupRequestKey)
        assertNull(service.lastLookupMedia?.spotifyTrackId)
    }

    @Test
    fun lateSpotifyIdRetriesMissingLookupOnceAndOldResultCannotWin() {
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        val controller = Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }
        val service = controller.get()
        service.showLyrics(manual = true)
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence=1))
        service.takeLookupSettings()
        val oldDelivery = service.callbackDispatcher.takeDelivery()
        val id = "5l94Up12BJSjhH7Mhr2ji4"
        service.lookupResult = Result.success(LyricsProviderResult("spicy","Spicy","[00:00.00]exact"))
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence=2).copy(spotifyTrackId=id))
        service.takeLookupSettings()
        val exactDelivery = service.callbackDispatcher.takeDelivery()
        oldDelivery()
        exactDelivery()
        assertEquals(id,service.lastLookupMedia?.spotifyTrackId)
        assertEquals("exact",service.lyricsView?.text.toString())
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence=3))
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence=4).copy(spotifyTrackId=id))
        assertEquals(0,service.callbackDispatcher.pendingDeliveryCount())
    }

    @Test
    fun lateSpotifyIdKeepsAlreadyAvailableLyrics() {
        val controller = Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }
        val service = controller.get()
        service.lookupResult = Result.success(LyricsProviderResult("local","Local","[00:00.00]saved"))
        service.showLyrics(manual = true)
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence=1))
        service.takeLookupSettings()
        service.callbackDispatcher.takeDelivery().invoke()
        service.applyCurrentMediaInfo(media(OLD_TITLE, sequence=2).copy(spotifyTrackId="5l94Up12BJSjhH7Mhr2ji4"))
        assertEquals("saved",service.lyricsView?.text.toString())
        assertEquals(0,service.callbackDispatcher.pendingDeliveryCount())
        assertNull(service.lastLookupMedia?.spotifyTrackId)
    }

    @Test
    fun sameSongReloadRejectsQueuedLyricsAndReadsLatestPausedPositionAndOffset() {
        val service = Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }.get()
        assertTrue(service.showLyrics(manual = true))
        val first = media(OLD_TITLE, 1)
        service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "[00:00.00]discarded"))
        assertTrue(service.applyCurrentMediaInfo(first))
        service.callbackDispatcher.takeDelivery()()
        service.reloadCurrentLyrics()
        val old = service.callbackDispatcher.takeDelivery()
        service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "[00:01.00]early\n[00:03.00]latest"))
        service.reloadCurrentLyrics()
        val latest = service.callbackDispatcher.takeDelivery()
        assertTrue(service.applyCurrentMediaInfo(first.copy(positionMs = 2800L, snapshotSequence = 2L)))
        LyricsOffsetStore.adjustOffsetMs(context, first.toSongIdentity(), 500L, first.sourcePackage)
        try {
            val loading = service.lyricsView?.text.toString()
            old()
            assertEquals(loading, service.lyricsView?.text.toString())
            latest()
            assertEquals("latest", service.lyricsView?.text.toString())
        } finally {
            LyricsOffsetStore.adjustOffsetMs(context, first.toSongIdentity(), -500L, first.sourcePackage)
        }
    }

    @Test
    fun staleNetworkFailureCannotRetryAfterSuccessfulReload() {
        val service = offlineLookup()
        service.reloadCurrentLyrics()
        service.takeLookupSettings()
        val failure = service.callbackDispatcher.takeDelivery()
        service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "[00:00.00]ok"))
        service.reloadCurrentLyrics()
        service.takeLookupSettings()
        service.callbackDispatcher.takeDelivery()()
        failure()
        reconnect(service)
        service.assertNoNewLookup()
        assertEquals("ok", service.lyricsView?.text.toString())
    }

    private fun recordingService(): RecordingLookupFloatingLyricsService {
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        return Robolectric.buildService(RecordingLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }.get().also { assertTrue(it.showLyrics(manual = true)) }
    }

    @Test
    fun unrestrictedWordsArePreparedBeforeDeliveryButExpiredWordsAreNeverRead() {
        val service = recordingService()
        val reads = mutableListOf<Thread>()
        val words = object : AbstractList<WordByWordLine>() {
            override val size = 1
            override fun get(index: Int): WordByWordLine {
                reads += Thread.currentThread()
                return WordByWordLine(0, 3000, "first")
            }
        }
        val lyrics = LyricsProviderResult("test", "Test", "[00:01.00]first", wordByWordLines = words)
        service.lookupResult = Result.success(lyrics)
        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, 1)))
        val delivery = service.callbackDispatcher.takeDelivery()
        assertTrue(reads.isNotEmpty() && reads.none { it === Thread.currentThread() })
        delivery()
        assertEquals("first", service.lyricsView?.text.toString())
        reads.clear()
        service.lookupResult = Result.success(lyrics.copy(access = LyricsAccess(0, 1, "key", LyricsAttribution("Test"))))
        service.reloadCurrentLyrics()
        service.callbackDispatcher.takeDelivery()()
        assertTrue(reads.isEmpty())
        assertEquals(context.getString(R.string.ui_lyrics_expired), service.lyricsView?.text.toString())
    }

    @Test
    fun preparationFailureDoesNotScheduleNetworkRetry() {
        val service = recordingService()
        val broken = object : AbstractList<WordByWordLine>() {
            override val size = 1
            override fun get(index: Int): WordByWordLine = throw java.net.SocketException("preparation")
        }
        service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "[00:00.00]bad", wordByWordLines = broken))
        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, 1, isPlaying = true)))
        service.takeLookupSettings()
        service.callbackDispatcher.takeDelivery()()
        reconnect(service)
        service.assertNoNewLookup()
        assertNull(service.activeLyricsLookupRequestKey)
    }

    @Test
    fun manualSearchTakesOverBeforeQueuedAutomaticDelivery() {
        val service = recordingService()
        service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "[00:00.00]stale"))
        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, 1)))
        val pending = service.callbackDispatcher.takeDelivery()
        val song = song(OLD_TITLE)
        LyricsSearchCoordinator.begin(
            song, LyricsLookupCancellationToken("manual", 1), LyricsSearchOrigin.Manual, LyricsSearchMode.Original,
        ).use {
            service.showManualLyricsSearch(song)
            val manual = service.lyricsView?.text.toString()
            pending()
            assertEquals(manual, service.lyricsView?.text.toString())
            assertNull(service.activeLyricsLookupRequestKey)
        }
    }

    @Test
    fun reloadInterruptsWordPreparationBeforeReadingTheRest() {
        val service = recordingService()
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val words = object : AbstractList<WordByWordLine>() {
            override val size = 1000
            override fun get(index: Int): WordByWordLine {
                reads.incrementAndGet()
                if (index == 0) {
                    started.countDown()
                    try {
                        check(release.await(5, TimeUnit.SECONDS))
                    } catch (_: InterruptedException) {
                        // Simulate a provider collection that ignores the worker interrupt.
                    }
                }
                return WordByWordLine(index.toLong(), index + 1L, "stale")
            }
        }
        service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "", wordByWordLines = words))
        assertTrue(service.applyCurrentMediaInfo(media(OLD_TITLE, 1)))
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            service.lookupResult = Result.success(LyricsProviderResult("test", "Test", "[00:00.00]latest"))
            service.reloadCurrentLyrics()
        } finally {
            release.countDown()
        }
        service.callbackDispatcher.takeDelivery()()
        assertEquals("latest", service.lyricsView?.text.toString())
        assertTrue(reads.get() in 1 until words.size)
    }

    private fun saveLocalPlainLyrics(title: String, lineLrc: String) {
        assertTrue(
            seedPlainLyrics(
                context = context,
                title = title,
                artist = ARTIST,
                durationMs = DURATION_MS,
                lineLrc = lineLrc,
                providerId = "service-test",
            ),
        )
    }

    private fun media(
        title: String,
        sequence: Long,
        isPlaying: Boolean = false,
    ): CurrentMediaInfo {
        return CurrentMediaInfo(
            sourcePackage = SOURCE_PACKAGE,
            title = title,
            artist = ARTIST,
            album = ALBUM,
            durationMs = DURATION_MS,
            isPlaying = isPlaying,
            positionMs = 1_000L,
            snapshotSequence = sequence,
        )
    }

    private fun song(title: String): SongIdentity {
        return SongIdentity(
            title = title,
            artist = ARTIST,
            album = ALBUM,
            durationMs = DURATION_MS,
        )
    }

    private fun publishLyricsChanged(
        target: SongIdentity,
        kind: LyricsChangeKind = LyricsChangeKind.UPDATED,
    ) {
        BroadcastLyricsChangedPublisher(context).publish(LyricsChange(target, kind))
        ShadowLooper.idleMainLooper()
    }

    private fun publishAllLyricsDeleted() {
        BroadcastLyricsChangedPublisher(context).publishDeleted()
        ShadowLooper.idleMainLooper()
    }

    private fun resetState() {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences("floating_quick_control", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        File(base, FALLBACK_LYRICS_DIR).deleteRecursively()
    }

    class QueuedLookupFloatingLyricsService : FloatingLyricsService() {
        val callbackDispatcher = QueuedCallbackDispatcher()
        private val lookupExecutor = Executors.newSingleThreadExecutor()
        var onlineProvider: LyricsProvider? = null

        override fun lookupLyricsForMedia(
            media: CurrentMediaInfo,
            settings: LyricsSettings,
            cancellationToken: LyricsLookupCancellationToken,
        ): Result<LyricsProviderResult?> {
            val provider = onlineProvider ?: return super.lookupLyricsForMedia(media, settings, cancellationToken)
            return LyricsRepository.lookupLyricsWithProviders(
                context = this,
                onlineLyricsProviders = mapOf(LyricsSearchSource.NETEASE to provider),
                settings = settings,
                title = media.title,
                artist = media.artist,
                album = media.album,
                durationMs = media.durationMs,
                cancellationToken = cancellationToken,
            )
        }

        override fun createLyricsLookupRunner(): LyricsLookupRunner {
            return LyricsLookupRunner(
                threadNamePrefix = "FloatingLyricsServiceLatestMediaTest",
                callbackDispatcher = callbackDispatcher,
                executor = lookupExecutor,
            )
        }

        fun awaitLookupIdle() {
            val idle = java.util.concurrent.CountDownLatch(1)
            lookupExecutor.execute { idle.countDown() }
            assertTrue("Timed out waiting for lyrics lookup executor", idle.await(5, TimeUnit.SECONDS))
        }
    }

    class RejectedLookupFloatingLyricsService : FloatingLyricsService() {
        private val rejectedExecutor = createLyricsLookupExecutor(
            "FloatingLyricsRejectedLookup",
        ).apply {
            shutdown()
        }

        override fun createLyricsLookupRunner(): LyricsLookupRunner {
            return LyricsLookupRunner(
                threadNamePrefix = "unused-by-injected-executor",
                callbackDispatcher = { block -> block() },
                executor = rejectedExecutor,
            )
        }
    }

    class RecordingLookupFloatingLyricsService : FloatingLyricsService() {
        val callbackDispatcher = QueuedCallbackDispatcher()
        private val lookupExecutor = Executors.newSingleThreadExecutor()
        private val lookupSettings = LinkedBlockingQueue<LyricsSettings>()

        @Volatile
        var lookupResult: Result<LyricsProviderResult?> = Result.success(null)

        @Volatile
        var lastLookupMedia: CurrentMediaInfo? = null

        override fun createLyricsLookupRunner(): LyricsLookupRunner {
            return LyricsLookupRunner(
                threadNamePrefix = "FloatingLyricsRecordingLookupTest",
                callbackDispatcher = callbackDispatcher,
                executor = lookupExecutor,
            )
        }

        override fun lookupLyricsForMedia(
            media: CurrentMediaInfo,
            settings: LyricsSettings,
            cancellationToken: LyricsLookupCancellationToken,
        ): Result<LyricsProviderResult?> {
            cancellationToken.throwIfCancellationRequested()
            lastLookupMedia = media
            lookupSettings.put(settings)
            return lookupResult
        }

        fun assertNoNewLookup() {
            lookupExecutor.submit {}.get(5, TimeUnit.SECONDS)
            assertTrue("Unexpected lookup for ${lastLookupMedia?.title}", lookupSettings.isEmpty())
        }

        fun takeLookupSettings(): LyricsSettings {
            return requireNotNull(lookupSettings.poll(5, TimeUnit.SECONDS)) {
                "Timed out waiting for lyrics lookup settings"
            }
        }
    }

    private companion object {
        const val SOURCE_PACKAGE = "player.service.test"
        const val ARTIST = "AndSi"
        const val ALBUM = "Service Test Album"
        const val DURATION_MS = 180_000L
        const val OLD_TITLE = "Old Service Song"
        const val NEW_TITLE = "New Service Song"
        const val DESTROYED_TITLE = "Destroyed Service Song"
        const val REJECTED_TITLE = "Rejected Service Song"
    }
}
