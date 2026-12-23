package com.andsi.airlyrics.floating

import android.os.Build
import android.view.RoundedRectBlurRegion
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.FutureTask

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
class FloatingBubbleBlurViewTest {
    @Test
    fun blurRegionsFollowTheBubbleWithoutCoveringOuterCorners() {
        assumeTrue(
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) &&
                (Build.VERSION.SDK_INT_FULL >= (Build.VERSION_CODES_FULL.CINNAMON_BUN + 2)),
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val check = FutureTask {
            val context = instrumentation.targetContext
            val bubble = View(context).apply {
                layout(40, 60, 160, 140)
                rotation = 45f
            }
            val surface = FloatingBubbleBlurView(context)
            surface.layout(0, 0, 200, 200)
            surface.setEffect(radiusPx = 16, cornerRadiusPx = 24f)
            surface.updateRegion(bubble)

            fun covers(x: Float, y: Float) = surface.blurRegions.any {
                (it as RoundedRectBlurRegion).bounds.contains(x, y)
            }

            assertTrue(covers(100f, 100f))
            assertTrue(covers(140f, 140f))
            assertFalse(covers(45f, 45f))
            assertTrue(surface.blurRegions.all { it.blurRadius == 16f })

            bubble.rotation = -45f
            surface.updateRegion(bubble)
            assertTrue(covers(140f, 60f))
            assertFalse(covers(140f, 140f))
        }
        instrumentation.runOnMainSync(check)
        check.get()
    }
}
