package com.andsi.airlyrics.floating

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RegionIterator
import android.os.Build
import android.view.BlurRegion
import android.view.RoundedRectBlurRegion
import android.view.SurfaceView
import android.view.View
import androidx.annotation.RequiresApi

internal class FloatingBubbleBlurView(context: Context) : SurfaceView(context) {
    private val mask = FloatingBubbleBlurMask()
    private val appliedRegion = Region()
    private var appliedRadius = 0
    private var radiusPx = 0
    private var cornerRadiusPx = 0f

    init {
        holder.setFormat(PixelFormat.TRANSLUCENT)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setEffect(radiusPx: Int, cornerRadiusPx: Float) {
        if ((this.radiusPx == radiusPx) && (this.cornerRadiusPx == cornerRadiusPx)) return
        this.radiusPx = radiusPx
        this.cornerRadiusPx = cornerRadiusPx
        requestLayout()
    }

    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    @Suppress("UsePropertyAccessSyntax")
    fun updateRegion(bubble: View) {
        mask.update(bubble, width, height, cornerRadiusPx)
        if ((radiusPx == appliedRadius) && (mask.region == appliedRegion)) return
        val rectangles = RegionIterator(mask.region)
        val bounds = Rect()
        val squareCorners = FloatArray(8)
        val regions = ArrayList<BlurRegion>()
        // The compositor accepts rectangular blur regions, so send the disjoint pixel cover of the bubble.
        while (rectangles.next(bounds)) {
            regions.add(RoundedRectBlurRegion(RectF(bounds), squareCorners, 1f, radiusPx.toFloat()))
        }
        setBlurRegions(regions)
        appliedRegion.set(mask.region)
        appliedRadius = radiusPx
    }
}
