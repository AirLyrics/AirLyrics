package com.andsi.airlyrics.floating

import android.app.Application
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingBubbleBlurMaskTest {
    @Test fun obliqueBubbleKeepsClearCornersAndFollowsItsRoundedEdge() {
        val bubble = bubbleAtFortyFiveDegrees()
        val mask = FloatingBubbleBlurMask()

        mask.update(bubble, 200, 200, cornerRadius = 0f)
        assertTrue(mask.region.contains(100, 100))
        assertTrue(mask.region.contains(114, 163))
        assertFalse("The corner of the outer window must stay clear", mask.region.contains(45, 45))

        mask.update(bubble, 200, 200, cornerRadius = 24f)
        assertTrue(mask.region.contains(100, 100))
        assertFalse("Rounding the visible bubble must also round the blur", mask.region.contains(114, 163))
    }

    @Test fun windowFitScaleAndClipLimitTheBlur() {
        val bubble = bubbleAtFortyFiveDegrees()
        val mask = FloatingBubbleBlurMask()
        mask.update(bubble, 200, 200, cornerRadius = 0f)
        assertTrue(mask.region.contains(140, 140))

        bubble.scaleX = 0.5f
        bubble.scaleY = 0.5f
        mask.update(bubble, 200, 200, cornerRadius = 0f)
        assertTrue(mask.region.contains(100, 100))
        assertFalse(mask.region.contains(140, 140))

        mask.update(bubble, 110, 200, cornerRadius = 0f)
        assertTrue(mask.region.contains(109, 109))
        assertFalse(mask.region.contains(110, 110))
    }

    private fun bubbleAtFortyFiveDegrees() = View(ApplicationProvider.getApplicationContext<Application>()).apply {
        layout(40, 60, 160, 140)
        rotation = 45f
    }
}
