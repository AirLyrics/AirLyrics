package com.andsi.airlyrics.floating

import com.andsi.airlyrics.testutil.seedPlainLyrics
import android.os.Looper
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsAttribution
import com.andsi.airlyrics.lyrics.LyricsAccess
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.UntimedLyrics
import java.time.Duration
import android.app.Application
import android.app.Service
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsChangedBroadcast
import com.andsi.airlyrics.testutil.QueuedCallbackDispatcher
import com.andsi.airlyrics.lyrics.LyricsLookupRunner
import com.andsi.airlyrics.lyrics.storage.FALLBACK_LYRICS_DIR
import com.andsi.airlyrics.lyrics.storage.PREFS_NAME
import com.andsi.airlyrics.media.CurrentMediaBroadcast
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.settings.store.QuickFloatingStore
import java.io.File
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.LooperMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class FloatingLyricsServiceCommandLifecycleTest {
    private lateinit var application: Application
    private var serviceController: ServiceController<out FloatingLyricsService>? = null

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        resetState()
        ShadowSettings.setCanDrawOverlays(true)
    }

    @After
    fun tearDown() {
        serviceController?.destroy()
        serviceController = null
        MediaSourceStore.saveSelectedPackage(application, null)
        resetState()
    }

    @Test
    fun serviceCommands_showAndHide_updateActualFloatingWindowState() {
        val controller = Robolectric.buildService(FloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        assertEquals(Service.START_STICKY, send(service, FloatingServiceCommand.Show, startId = 1))
        val windowManager = shadowWindowManager(service)
        val firstView = requireNotNull(service.lyricsView)
        val firstWindow = firstView.rootView
        assertTrue(service.windowController.isVisible)
        assertTrue(QuickFloatingStore.isDesiredVisible(service))
        assertEquals(1, windowManager.views.count { it === firstWindow })

        send(service, FloatingServiceCommand.Show, startId = 2)

        assertSame(firstView, service.lyricsView)
        assertEquals(
            "Repeated Show must reuse the production floating view",
            1,
            windowManager.views.count { it === firstWindow },
        )

        send(service, FloatingServiceCommand.Hide, startId = 3)

        assertFalse(service.windowController.isVisible)
        assertFalse(QuickFloatingStore.isDesiredVisible(service))
        assertNull(service.lyricsView)
        assertFalse(windowManager.views.any { it === firstWindow })

        send(service, FloatingServiceCommand.Hide, startId = 4)

        assertFalse(service.windowController.isVisible)
        assertNull(service.lyricsView)
        assertFalse(windowManager.views.any { it === firstWindow })
    }

    @Test
    fun stickyRestartWithNullIntent_restoresOnlyOneWindowWhenDesiredVisible() {
        val controller = Robolectric.buildService(FloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val initialWindows = shadowWindowManager(service).views.toSet()
        send(service, FloatingServiceCommand.Show)
        val oldRoot = requireNotNull(service.lyricsView).rootView
        val oldWindowManager = shadowWindowManager(service)
        assertEquals(initialWindows + oldRoot, oldWindowManager.views.toSet())

        controller.destroy()
        serviceController = null

        assertEquals(initialWindows, oldWindowManager.views.toSet())
        assertTrue(QuickFloatingStore.isDesiredVisible(application))

        val recreated = Robolectric.buildService(FloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
            .get()
        assertNull(recreated.lyricsView)
        assertEquals(initialWindows, shadowWindowManager(recreated).views.toSet())

        assertEquals(Service.START_STICKY, recreated.onStartCommand(null, 0, 1))

        val newRoot = requireNotNull(recreated.lyricsView).rootView
        val restoredWindows = shadowWindowManager(recreated).views
        assertTrue(recreated.windowController.isVisible)
        assertFalse(restoredWindows.any { it === oldRoot })
        assertEquals(initialWindows.size + 1, restoredWindows.size)
        assertEquals(initialWindows + newRoot, restoredWindows.toSet())
        assertTrue(QuickFloatingStore.isDesiredVisible(application))
    }

    @Test
    fun stickyRestartWithNullIntent_keepsWindowHiddenWhenDesiredHidden() {
        val controller = Robolectric.buildService(FloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val initialWindows = shadowWindowManager(service).views.toSet()
        send(service, FloatingServiceCommand.Hide)
        controller.destroy()
        serviceController = null
        assertFalse(QuickFloatingStore.isDesiredVisible(application))

        val recreated = Robolectric.buildService(FloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
            .get()
        assertNull(recreated.lyricsView)
        assertEquals(initialWindows, shadowWindowManager(recreated).views.toSet())

        assertEquals(Service.START_STICKY, recreated.onStartCommand(null, 0, 1))

        assertFalse(recreated.windowController.isVisible)
        assertNull(recreated.lyricsView)
        assertEquals(initialWindows, shadowWindowManager(recreated).views.toSet())
        assertFalse(QuickFloatingStore.isDesiredVisible(application))
    }

    @Test
    fun serviceCommands_lockAndClickThrough_updateWindowFlagsAndState() {
        val controller = Robolectric.buildService(FloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        val windowManager = shadowWindowManager(service)
        send(service, FloatingServiceCommand.Show)
        val view = requireNotNull(service.lyricsView)
        val layoutParams = view.rootView.layoutParams as WindowManager.LayoutParams

        assertTrue(layoutParams.hasFlag(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE))
        assertFalse(layoutParams.hasFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE))

        send(service, FloatingServiceCommand.ClickThroughOff)
        send(service, FloatingServiceCommand.Lock)

        assertTrue(FloatingLyricsStyleStore.isLocked(service))
        assertFalse(
            "Lock prevents dragging; it must not silently become click-through",
            layoutParams.hasFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        )
        val lockedX = layoutParams.x
        drag(view)
        assertEquals("A locked overlay must not move", lockedX, layoutParams.x)
        assertEquals(
            FloatingWindowStateBroadcast.State(
                visible = true,
                locked = true,
                clickThrough = false,
            ),
            latestWindowState(),
        )

        send(service, FloatingServiceCommand.Unlock)
        drag(view)
        assertTrue("An unlocked overlay remains draggable within the display", layoutParams.x > lockedX)

        send(service, FloatingServiceCommand.ClickThroughOn)

        assertTrue(FloatingLyricsStyleStore.isClickThrough(service))
        assertTrue(layoutParams.hasFlag(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE))
        assertTrue(layoutParams.hasFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE))
        assertEquals(
            FloatingWindowStateBroadcast.State(
                visible = true,
                locked = false,
                clickThrough = true,
            ),
            latestWindowState(),
        )

        send(service, FloatingServiceCommand.ClickThroughOff)

        assertFalse(FloatingLyricsStyleStore.isClickThrough(service))
        assertFalse(layoutParams.hasFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE))

        send(service, FloatingServiceCommand.Hide)
        val detachedFlags = layoutParams.flags
        send(service, FloatingServiceCommand.ClickThroughOn)

        assertNull(service.lyricsView)
        assertFalse(windowManager.views.any { it === view })
        assertEquals(
            "A post-hide command must not mutate the removed view",
            detachedFlags,
            layoutParams.flags,
        )
        assertEquals(
            FloatingWindowStateBroadcast.State(
                visible = false,
                locked = false,
                clickThrough = true,
            ),
            latestWindowState(),
        )
    }

    @Test
    fun interludeSettingsRefresh_updatesTheCountdownAtLyricBoundaries() {
        MediaSourceStore.saveSelectedPackage(application, SOURCE_PACKAGE)
        saveLocalPlainLyrics("[00:01.00]First line\n[00:10.00]Second line\n[00:10.00]")
        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        send(service, FloatingServiceCommand.Show)
        val view = requireNotNull(service.lyricsView)
        val settings = application.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
        settings.edit().putBoolean("interlude_animation_enabled", false).commit()

        assertTrue(service.applyCurrentMediaInfo(media().copy(positionMs = 6_999L)))
        service.callbackDispatcher.takeDelivery().invoke()
        assertEquals("First line", view.text.toString())

        assertTrue(service.applyCurrentMediaInfo(media(sequence = 2L).copy(positionMs = 7_000L)))
        assertEquals("First line", view.text.toString())

        settings.edit().putBoolean("interlude_animation_enabled", true).commit()
        send(service, FloatingServiceCommand.RefreshText)
        assertEquals("•••", view.text.toString())

        settings.edit().putInt("interlude_minimum_interval_seconds", 10).commit()
        send(service, FloatingServiceCommand.RefreshText)
        assertEquals("First line", view.text.toString())

        settings.edit().putInt("interlude_minimum_interval_seconds", 9).commit()
        send(service, FloatingServiceCommand.RefreshText)
        assertEquals("•••", view.text.toString())

        assertTrue(service.applyCurrentMediaInfo(media(sequence = 3L).copy(positionMs = 10_000L)))
        assertEquals("Second line", view.text.toString())

        assertTrue(service.applyCurrentMediaInfo(media(sequence = 4L).copy(positionMs = 6_999L)))
        assertEquals("First line", view.text.toString())
    }

    @Test
    fun reloadLyricsCommand_usesCurrentMediaAndUpdatesActualTextView() {
        MediaSourceStore.saveSelectedPackage(application, SOURCE_PACKAGE)
        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()
        send(service, FloatingServiceCommand.Show)
        val lyricsView = requireNotNull(service.lyricsView)

        send(service, FloatingServiceCommand.ReloadLyrics)

        assertTrue(service.currentMedia.isEmpty)
        assertNull(service.activeLyricsLookupRequestKey)
        assertEquals(0, service.callbackDispatcher.pendingDeliveryCount())

        saveLocalPlainLyrics("[00:01.00]initial command lyrics")
        application.sendBroadcast(CurrentMediaBroadcast.mediaUpdateIntent(application, media()))
        ShadowLooper.idleMainLooper()
        service.callbackDispatcher.takeDelivery().invoke()
        assertEquals("initial command lyrics", lyricsView.text.toString())

        saveLocalPlainLyrics("[00:01.00]reloaded command lyrics")
        send(service, FloatingServiceCommand.ReloadLyrics)
        assertNotNull(
            "ReloadLyrics must enter the existing lookup runner",
            service.activeLyricsLookupRequestKey,
        )
        service.callbackDispatcher.takeDelivery().invoke()

        assertEquals("reloaded command lyrics", lyricsView.text.toString())
        assertNull(service.activeLyricsLookupRequestKey)
    }

    @Test
    fun destroy_cleansWindowReceiversAndPendingCallbacks() {
        MediaSourceStore.saveSelectedPackage(application, SOURCE_PACKAGE)
        FloatingLyricsStyleStore.setAutoHideWhenPaused(application, true)
        FloatingLyricsStyleStore.setAutoHideWhenLyricsUnavailable(application, true)
        saveLocalPlainLyrics("[00:01.00]must not render after destroy")
        val mediaIntent = CurrentMediaBroadcast.mediaUpdateIntent(
            application,
            media(isPlaying = true),
        )
        val lyricsChangedIntent = requireNotNull(
            LyricsChangedBroadcast.lyricsChangedIntent(application, song()),
        )
        val mediaReceiverCountBefore = receiverCount(mediaIntent.action)
        val lyricsReceiverCountBefore = receiverCount(lyricsChangedIntent.action)
        val controller = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create()
            .also { serviceController = it }
        val service = controller.get()

        assertEquals(mediaReceiverCountBefore + 1, receiverCount(mediaIntent.action))
        assertEquals(lyricsReceiverCountBefore + 1, receiverCount(lyricsChangedIntent.action))

        send(service, FloatingServiceCommand.Show)
        val lyricsView = requireNotNull(service.lyricsView)
        val windowView = lyricsView.rootView
        val windowManager = shadowWindowManager(service)
        application.sendBroadcast(mediaIntent)
        ShadowLooper.idleMainLooper()
        val queuedDelivery = service.callbackDispatcher.takeDelivery()
        application.sendBroadcast(
            CurrentMediaBroadcast.mediaUpdateIntent(
                application,
                media(sequence = 2L, isPlaying = false),
            ),
        )
        ShadowLooper.idleMainLooper()
        service.markLyricsUnavailable(service.currentMedia.playbackLyricsKey())
        val textAtDestroy = lyricsView.text.toString()

        assertTrue(windowManager.views.any { it === windowView })
        assertNotNull(service.activeLyricsLookupRequestKey)
        assertTrue(service.syncHandler.hasCallbacks(service.syncRunnable))
        assertTrue(service.syncHandler.hasCallbacks(service.autoHideRunnable))
        assertTrue(service.syncHandler.hasCallbacks(service.currentMediaRefreshRunnable))

        controller.destroy()
        serviceController = null

        assertFalse(service.windowController.isVisible)
        assertNull(service.lyricsView)
        assertFalse(windowManager.views.any { it === windowView })
        assertNull(service.activeLyricsLookupRequestKey)
        assertFalse(service.syncHandler.hasCallbacks(service.syncRunnable))
        assertFalse(service.syncHandler.hasCallbacks(service.autoHideRunnable))
        assertFalse(service.syncHandler.hasCallbacks(service.mediaRestoreRunnable))
        assertFalse(service.syncHandler.hasCallbacks(service.currentMediaRefreshRunnable))
        assertEquals(mediaReceiverCountBefore, receiverCount(mediaIntent.action))
        assertEquals(lyricsReceiverCountBefore, receiverCount(lyricsChangedIntent.action))

        queuedDelivery()
        application.sendBroadcast(
            CurrentMediaBroadcast.mediaUpdateIntent(
                application,
                media(title = "Post-destroy media", sequence = 2L),
            ),
        )
        application.sendBroadcast(lyricsChangedIntent)
        ShadowLooper.idleMainLooper()

        assertEquals(textAtDestroy, lyricsView.text.toString())
        assertEquals(0, service.callbackDispatcher.pendingDeliveryCount())
        assertEquals(TITLE, service.currentMedia.title)

        service.onDestroy()
        assertFalse(service.windowController.isVisible)
        assertNull(service.lyricsView)
    }

    @Test
    fun pausedSyncRunsOnceAndWakesForDeliverySeekOffsetAndPlayback() {
        MediaSourceStore.saveSelectedPackage(application, SOURCE_PACKAGE)
        saveLocalPlainLyrics("[00:00.00]First\n[00:02.00]Second")
        val service = Robolectric.buildService(QueuedLookupFloatingLyricsService::class.java)
            .create().also { serviceController = it }.get()
        send(service, FloatingServiceCommand.Show)
        val view = requireNotNull(service.lyricsView)
        val main = shadowOf(Looper.getMainLooper())
        fun pending() = service.syncHandler.hasCallbacks(service.syncRunnable)
        fun firstCallback() {
            assertTrue(pending())
            main.idleFor(Duration.ofMillis(service.lyricsSyncIntervalMs()))
            assertFalse(pending())
        }

        assertTrue(service.applyCurrentMediaInfo(media()))
        firstCallback()
        service.callbackDispatcher.takeDelivery().invoke()
        assertEquals("First", view.text.toString())
        firstCallback()
        assertTrue(service.applyCurrentMediaInfo(media(sequence = 2).copy(positionMs = 2200)))
        assertEquals("Second", view.text.toString())
        firstCallback()
        assertTrue(service.syncHandler.hasCallbacks(service.currentMediaRefreshRunnable))
        service.applyLyricsOffset(-1500)
        assertEquals("First", view.text.toString())
        firstCallback()
        assertTrue(service.applyCurrentMediaInfo(media(sequence = 3, isPlaying = true)))
        assertTrue(pending())
        main.idleFor(Duration.ofMillis(service.lyricsSyncIntervalMs()))
        assertTrue(pending())
    }

    @Test
    fun restrictedDeliveryWhilePausedRechecksBothAccessBoundsAndCannotRestoreExpiredText() {
        MediaSourceStore.saveSelectedPackage(application, SOURCE_PACKAGE)
        val service = Robolectric.buildService(FloatingLyricsService::class.java)
            .create().also { serviceController = it }.get()
        assertTrue(service.windowController.show())
        val main = shadowOf(Looper.getMainLooper())
        fun pending() = service.syncHandler.hasCallbacks(service.syncRunnable)
        fun advance() = main.idleFor(Duration.ofMillis(service.lyricsSyncIntervalMs()))
        val song = media()
        service.currentMedia = song
        service.lastPlaybackLyricsKey = song.playbackLyricsKey()
        val local = LyricsProviderResult("local", "Local", "[00:00.00]Local")
        val now = System.currentTimeMillis()
        val access = LyricsAccess(now - 60_000, now + 60_000, "test", LyricsAttribution("Provider"))
        val restricted = local.copy(lineLrc = "[00:00.00]Restricted", access = access)
        fun deliver(result: LyricsProviderResult) = service.applyLyricsResult(Result.success(result), song)
        val expired = service.getString(R.string.ui_lyrics_expired)
        fun displayed() = requireNotNull(service.lyricsView).text.toString()

        deliver(local)
        advance()
        assertEquals("Local", displayed())
        assertFalse(pending())
        // Shift the validity window relative to wall time without moving the looper clock.
        val beforeFetch = access.copy(fetchedAtMs = now + 30_000)
        val afterExpiry = access.copy(expiresAtMs = now - 30_000)
        for (invalid in listOf(beforeFetch, afterExpiry)) {
            deliver(restricted)
            assertTrue(pending())
            advance()
            assertTrue(displayed().startsWith("Restricted"))
            assertTrue(pending())
            service.renderer.setLyricsAccess(invalid)
            // Run the queued tick before the separate expiry handler can fire.
            service.syncHandler.removeCallbacks(service.syncRunnable)
            service.syncRunnable.run()
            assertEquals(expired, displayed())
            assertFalse(pending())
        }

        deliver(restricted)
        assertTrue(service.windowController.hide())
        service.renderer.setLyricsAccess(beforeFetch)
        assertTrue(service.applyCurrentMediaInfo(song.copy(snapshotSequence = 2)))
        assertFalse(pending())
        assertTrue(service.showLyrics(manual = true))
        assertEquals(expired, displayed())
        deliver(restricted.copy(lineLrc = "", untimedLyrics = UntimedLyrics("Private")))
        assertFalse(pending())
        assertTrue(displayed().contains(service.getString(R.string.ui_untimed_lyrics_unavailable)))
        assertFalse(displayed().contains("Private"))
    }

    private fun send(
        service: FloatingLyricsService,
        command: FloatingServiceCommand,
        startId: Int = 1,
    ): Int {
        when (command) {
            FloatingServiceCommand.Show -> QuickFloatingStore.setDesiredVisible(application, true)
            FloatingServiceCommand.Hide -> QuickFloatingStore.setDesiredVisible(application, false)
            else -> Unit
        }
        return service.onStartCommand(command.toIntent(application), 0, startId)
    }

    private fun shadowWindowManager(service: FloatingLyricsService): ShadowWindowManagerImpl {
        val windowManager = (service.lyricsView?.rootView?.context ?: service).getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return Shadow.extract(windowManager)
    }

    private fun latestWindowState(): FloatingWindowStateBroadcast.State? {
        return shadowOf(application).broadcastIntents
            .asReversed()
            .firstNotNullOfOrNull(FloatingWindowStateBroadcast::readState)
    }

    private fun receiverCount(action: String?): Int {
        return shadowOf(application).registeredReceivers.count { wrapper ->
            action != null && wrapper.intentFilter.hasAction(action)
        }
    }

    private fun drag(view: View) {
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 20f, 0)
        val move = MotionEvent.obtain(0L, 10L, MotionEvent.ACTION_MOVE, 110f, 20f, 0)
        val up = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_UP, 110f, 20f, 0)
        try {
            assertTrue(view.dispatchTouchEvent(down))
            assertTrue(view.dispatchTouchEvent(move))
            assertTrue(view.dispatchTouchEvent(up))
        } finally {
            down.recycle()
            move.recycle()
            up.recycle()
        }
    }

    private fun saveLocalPlainLyrics(lineLrc: String) {
        assertTrue(
            seedPlainLyrics(
                context = application,
                title = TITLE,
                artist = ARTIST,
                durationMs = DURATION_MS,
                lineLrc = lineLrc,
                providerId = "service-command-test",
            ),
        )
    }

    private fun media(
        title: String = TITLE,
        sequence: Long = 1L,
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

    private fun song(): SongIdentity {
        return SongIdentity(
            title = TITLE,
            artist = ARTIST,
            album = ALBUM,
            durationMs = DURATION_MS,
        )
    }

    private fun resetState() {
        application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        application.getSharedPreferences("floating_quick_control", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        application.getSharedPreferences("floating_lyrics_style", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        application.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val base = application.getExternalFilesDir(null) ?: application.filesDir
        File(base, FALLBACK_LYRICS_DIR).deleteRecursively()
    }

    class QueuedLookupFloatingLyricsService : FloatingLyricsService() {
        val callbackDispatcher = QueuedCallbackDispatcher()
        private val lookupExecutor = Executors.newSingleThreadExecutor()

        override fun createLyricsLookupRunner(): LyricsLookupRunner {
            return LyricsLookupRunner(
                threadNamePrefix = "FloatingLyricsServiceCommandLifecycleTest",
                callbackDispatcher = callbackDispatcher,
                executor = lookupExecutor,
            )
        }
    }

    private fun WindowManager.LayoutParams.hasFlag(flag: Int): Boolean {
        return flags and flag != 0
    }

    private companion object {
        const val SOURCE_PACKAGE = "player.command.lifecycle.test"
        const val TITLE = "Command Lifecycle Song"
        const val ARTIST = "AndSi"
        const val ALBUM = "Command Lifecycle Album"
        const val DURATION_MS = 180_000L
    }
}
