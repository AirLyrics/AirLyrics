package com.andsi.airlyrics.floating

import android.graphics.Path
import android.graphics.Region
import android.view.View

internal class FloatingBubbleBlurMask {
    val region = Region()
    private val outline = Path()
    private val clip = Region()

    fun update(bubble: View, width: Int, height: Int, cornerRadius: Float) {
        outline.rewind()
        outline.addRoundRect(
            0f, 0f, bubble.width.toFloat(), bubble.height.toFloat(),
            cornerRadius, cornerRadius, Path.Direction.CW,
        )
        outline.transform(bubble.matrix)
        outline.offset(bubble.left.toFloat(), bubble.top.toFloat())
        clip.set(0, 0, width, height)
        region.setPath(outline, clip)
    }
}
