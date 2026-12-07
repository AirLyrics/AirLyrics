package com.andsi.airlyrics.ui.widgets

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
class WaterTabHighlightViewTest {
    @Test fun oversizedHighlightCanMoveInsideNarrowRailWithoutAnEmptyClampRange() {
        val view = WaterTabHighlightView(ApplicationProvider.getApplicationContext())
        view.layout(0, 0, 88, 240)
        view.moveTo(44f, 80f, 104f, 60f, animate = false)
        assertTrue(view.hasPosition)
        view.layout(0, 0, 10, 20)
        view.moveTo(44f, 80f, 104f, 60f, animate = false)
        assertTrue(view.hasPosition)
    }

    @Config(sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun reversingMidFlightKeepsTheLastDrawnCapsule() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            Robolectric.buildActivity(Activity::class.java).setup().visible().use { controller ->
                val activity = controller.get()
                val view = WaterTabHighlightView(activity, Color.BLUE)
                activity.setContentView(view, android.view.ViewGroup.LayoutParams(360, 96))
                advanceFrames(2)
                view.moveTo(70f, 48f, 64f, 44f, animate = false)
                val original = pixels(view)
                assertTrue(original.any { Color.alpha(it) > 0 })

                view.moveTo(290f, 48f, 64f, 44f, animate = true)
                advanceFrames(9)
                assertTrue(view.isAnimating)
                val beforeReverse = pixels(view)
                assertFalse(original.contentEquals(beforeReverse))

                view.moveTo(70f, 48f, 64f, 44f, animate = true)
                assertArrayEquals(beforeReverse, pixels(view))

                advanceFrames(32)
                assertArrayEquals(original, pixels(view))
            }
        } finally {
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun advanceFrames(count: Int) {
        repeat(count) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    }

    private fun pixels(view: WaterTabHighlightView): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return IntArray(view.width * view.height).also {
            bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height)
            bitmap.recycle()
        }
    }
}
