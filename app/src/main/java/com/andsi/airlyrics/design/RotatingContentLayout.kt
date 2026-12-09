package com.andsi.airlyrics.design

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import com.andsi.airlyrics.core.model.FloatingLyricsLayout
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

@SuppressLint("ViewConstructor")
internal open class RotatingContentLayout(private val content: View) : ViewGroup(content.context) {
    private data class WindowSpace(val contentWidth: Int, val width: Int, val height: Int)

    private var windowSpace: WindowSpace? = null
    private var previewHeightLimit: Int? = null

    var preferredWidth = 0
        private set
    var preferredHeight = 0
        private set

    var previewWidthPercent: Int = 100
        set(percent) {
            if (field == percent) return
            field = percent
            requestLayout()
        }

    var rotationDegrees: Int
        get() = content.rotation.toInt()
        set(degrees) {
            if (degrees == rotationDegrees) return
            content.rotation = degrees.toFloat()
            requestLayout()
        }

    init {
        clipChildren = false
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun measureForWindow(contentWidth: Int, availableWidth: Int, availableHeight: Int) {
        val space = WindowSpace(contentWidth, availableWidth, availableHeight)
        if (windowSpace != space) {
            windowSpace = space
            forceLayout()
        }
        measure(
            MeasureSpec.makeMeasureSpec(space.width, MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(space.height, MeasureSpec.AT_MOST),
        )
    }

    fun limitPreviewHeight(height: Int?) {
        if (previewHeightLimit == height) return
        previewHeightLimit = height
        forceLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val window = windowSpace
        if (window == null) {
            val contentWidthSpec = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                widthMeasureSpec
            } else {
                val width = FloatingLyricsLayout.width(MeasureSpec.getSize(widthMeasureSpec), previewWidthPercent)
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
            }
            content.measure(contentWidthSpec, heightMeasureSpec)
        } else {
            content.measure(
                MeasureSpec.makeMeasureSpec(window.contentWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(window.height, MeasureSpec.AT_MOST),
            )
        }

        val width = content.measuredWidth.toDouble()
        val height = content.measuredHeight.toDouble()
        val angle = abs(rotationDegrees)
        val cosine: Double
        val sine: Double
        when (angle) {
            0, 180 -> {
                cosine = 1.0
                sine = 0.0
            }
            90 -> {
                cosine = 0.0
                sine = 1.0
            }
            else -> {
                val radians = Math.toRadians(angle.toDouble())
                cosine = abs(cos(radians))
                sine = sin(radians)
            }
        }
        val rotatedWidth = (width * cosine) + (height * sine)
        val rotatedHeight = (width * sine) + (height * cosine)

        val maxWidth = window?.width ?: specLimit(widthMeasureSpec)
        // Keep the pinned preview within its horizontal layout so it stays visible above the settings panel.
        val previewHeight = if (window == null && angle != 0) {
            minOf(content.measuredHeight, previewHeightLimit ?: specLimit(heightMeasureSpec))
        } else null
        val maxHeight = window?.height ?: previewHeight ?: specLimit(heightMeasureSpec)
        val scale = minOf(
            1.0,
            maxWidth / rotatedWidth.coerceAtLeast(1.0),
            maxHeight / rotatedHeight.coerceAtLeast(1.0),
        )
        content.scaleX = scale.toFloat()
        content.scaleY = content.scaleX
        preferredWidth = ceil(rotatedWidth * scale).toInt().coerceAtMost(maxWidth)
        preferredHeight = previewHeight ?: ceil(rotatedHeight * scale).toInt().coerceAtMost(maxHeight)
        setMeasuredDimension(
            resolveSize(preferredWidth, widthMeasureSpec),
            resolveSize(preferredHeight, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val centerX = (width - content.measuredWidth) / 2f
        val centerY = (height - content.measuredHeight) / 2f
        val x = floor(centerX).toInt()
        val y = floor(centerY).toInt()
        content.layout(x, y, x + content.measuredWidth, y + content.measuredHeight)
        content.translationX = centerX - x
        content.translationY = centerY - y
    }

    private fun specLimit(spec: Int): Int =
        if (MeasureSpec.getMode(spec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
        else MeasureSpec.getSize(spec)
}
