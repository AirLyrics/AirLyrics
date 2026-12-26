package com.andsi.airlyrics.media

import android.media.session.PlaybackState
import android.os.Looper
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowMediaController

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class MediaNotificationListenerServiceTest : MediaSessionTestFixture() {
    private var lifecycle: ServiceController<MediaNotificationListenerService>? = null
    private lateinit var service: MediaNotificationListenerService
    private lateinit var active: ShadowMediaController

    @Before
    fun connect() {
        active = addSession(TEST_PACKAGE, "Initial")
        val controller = Robolectric.buildService(MediaNotificationListenerService::class.java).create()
        lifecycle = controller
        service = controller.get()
        service.onListenerConnected()
        idleMainLooper()
        assertEquals("Initial", mediaUpdates().single().title)
        assertEquals(1, active.callbacks.size)
        receivedIntents.clear()
    }

    @After
    fun destroyService() {
        lifecycle?.destroy()
        lifecycle = null
    }

    @Test
    fun notificationsRescanActiveSessionOnceAfterLastChange() {
        active.setMetadata(metadata("After post"))
        service.onNotificationPosted(null)
        advance(199)
        assertTrue(receivedIntents.isEmpty())
        advance(1)
        assertEquals("After post", mediaUpdates().single().title)
        receivedIntents.clear()

        active.setMetadata(metadata("After removal"))
        service.onNotificationPosted(null)
        advance(100)
        service.onNotificationRemoved(null)
        advance(199)
        assertTrue(receivedIntents.isEmpty())
        advance(1)
        assertEquals("After removal", mediaUpdates().single().title)
        assertTrue(lostPackages().isEmpty())
    }

    @Test
    fun reconnectBeforeDeadlineDoesNotRevivePendingScan() {
        service.onNotificationPosted(null)
        advance(100)
        service.onListenerDisconnected()
        idleMainLooper()
        assertTrue(active.callbacks.isEmpty())
        assertEquals(listOf(TEST_PACKAGE), lostPackages())
        assertTrue(mediaUpdates().isEmpty())
        receivedIntents.clear()

        val second = addSession(SECOND_PACKAGE, "While disconnected")
        idleMainLooper()
        assertTrue(second.callbacks.isEmpty())
        assertTrue(receivedIntents.isEmpty())

        active.setMetadata(metadata("Reconnected"))
        service.onListenerConnected()
        idleMainLooper()
        assertEquals(listOf("Reconnected", "While disconnected"), mediaUpdates().map { it.title }.sorted())
        assertEquals(1, second.callbacks.size)
        assertEquals(1, active.callbacks.size)
        receivedIntents.clear()

        active.setMetadata(metadata("Stale scan"))
        advance(200)
        assertTrue(receivedIntents.isEmpty())
    }

    @Test
    fun reconnectHandlesEachEventOnceAndDestroyStopsCallbacksAndScans() {
        service.onListenerDisconnected()
        idleMainLooper()
        receivedIntents.clear()
        service.onListenerConnected()
        idleMainLooper()
        assertEquals("Initial", mediaUpdates().single().title)
        assertEquals(1, active.callbacks.size)
        receivedIntents.clear()

        active.executeOnMetadataChanged(metadata("Updated"))
        idleMainLooper()
        assertEquals("Updated", mediaUpdates().single().title)
        receivedIntents.clear()

        val second = addSession(SECOND_PACKAGE, "Second")
        idleMainLooper()
        assertEquals(listOf("Second", "Updated"), mediaUpdates().map { it.title }.sorted())
        assertEquals(1, second.callbacks.size)
        receivedIntents.clear()

        service.onNotificationRemoved(null)
        destroyService()
        idleMainLooper()
        assertEquals(listOf(TEST_PACKAGE, SECOND_PACKAGE).sorted(), lostPackages().sorted())
        assertTrue(mediaUpdates().isEmpty())
        assertTrue(active.callbacks.isEmpty())
        assertTrue(second.callbacks.isEmpty())
        receivedIntents.clear()

        advance(200)
        assertTrue(receivedIntents.isEmpty())
        active.executeOnMetadataChanged(metadata("Late event"))
        val late = addSession("com.example.late", "Late session")
        idleMainLooper()
        assertTrue(active.callbacks.isEmpty())
        assertTrue(second.callbacks.isEmpty())
        assertTrue(late.callbacks.isEmpty())
        assertTrue(receivedIntents.isEmpty())
    }

    private fun addSession(packageName: String, title: String): ShadowMediaController {
        val controller = createController(packageName, metadata(title), playbackState(PlaybackState.STATE_PLAYING))
        mediaSessionManagerShadow().addController(controller)
        return Shadow.extract(controller)
    }

    private fun advance(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
    }
}
