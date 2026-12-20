package com.andsi.airlyrics.ui.pages.media

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaPlayerEntranceMotionTest {
    @Test
    fun removingAPlayerBeforeItsFirstFrameRestoresTheCardForReuse() {
        val motion = MediaPlayerEntranceMotion()
        val card = android.view.View(org.robolectric.RuntimeEnvironment.getApplication())
        motion.updatePackages(setOf("player"))
        motion.bind("player", card, 8f)
        assertEquals(0f, card.alpha, 0f)
        assertEquals(8f, card.translationY, 0f)

        motion.updatePackages(emptySet())

        assertEquals(1f, card.alpha, 0f)
        assertEquals(1f, card.scaleX, 0f)
        assertEquals(1f, card.scaleY, 0f)
        assertEquals(0f, card.translationY, 0f)
    }

    @Test
    fun onlyNewPlayerPackagesEnterAcrossRefreshAndMediaUpdates() {
        val motion = MediaPlayerEntranceMotion()

        assertEquals(setOf("player.a"), motion.updatePackages(setOf("player.a")))
        assertEquals(emptySet<String>(), motion.updatePackages(setOf("player.a")))
        assertEquals(setOf("player.b"), motion.updatePackages(setOf("player.a", "player.b")))
        assertEquals(emptySet<String>(), motion.updatePackages(setOf("player.a", "player.b")))
        assertEquals(emptySet<String>(), motion.updatePackages(setOf("player.b")))
        assertEquals(setOf("player.a"), motion.updatePackages(setOf("player.a", "player.b")))
    }
}
