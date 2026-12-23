package com.andsi.airlyrics.ui.pages.floating.sections

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.widget.SeekBar
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

@SuppressLint("ViewConstructor")
internal class OffsetSlider(
    private val host: MainUiHost,
    private val preview: (Long) -> Unit,
    private val refresh: () -> Unit,
) : AppCompatSeekBar(host) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val density = resources.displayMetrics.density
    private var commit: ((Long) -> Unit)? = null
    private var start = 0
    val isDragging: Boolean get() = commit != null

    init {
        contentDescription = host.getString(R.string.ui_lyrics_offset)
        layoutDirection = LAYOUT_DIRECTION_LTR
        minimumHeight = host.dp(AirUiTokens.Layout.IconTouchSize)
        val inset = host.dp(AirUiTokens.Space.CardV)
        setPadding(inset, 0, inset, 0)
        thumb = null
        background = null
        max = CENTER * 2
        keyProgressIncrement = 1
        host.bindAppearance(this) { it.invalidate() }
        setOnSeekBarChangeListener(
            object : OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    invalidate()
                    if (fromUser && commit == null) {
                        host.uiActions.beginOffsetEdit()?.invoke(offsetMs())
                        refresh()
                    }
                }
            },
        )
    }

    fun show(ms: Long?, description: String) {
        isEnabled = ms != null
        if (commit != null && isEnabled) return
        if (!isEnabled) cancelDrag()
        progress = CENTER + ((ms ?: 0L) / STEP_MS.toFloat()).roundToInt()
        ViewCompat.setStateDescription(this, description)
    }

    private fun offsetMs() = (progress - CENTER) * STEP_MS

    // Reserve half the track for ±5 s. Logarithmic ends retain the full five-minute range.
    private fun trackPosition(steps: Int): Float {
        val magnitude = abs(steps)
        val ratio = if (magnitude <= FINE) magnitude.toDouble() / FINE
        else 1 + ln(magnitude.toDouble() / FINE) / ln(SCALE)
        return steps.sign * ratio.toFloat() / 2
    }

    private fun moveTo(x: Float) {
        val span = (width - paddingLeft - paddingRight).coerceAtLeast(1)
        val position = ((x - paddingLeft) / span * 2 - 1).coerceIn(-1f, 1f)
        val ratio = abs(position).toDouble() * 2
        val steps = if (ratio <= 1) FINE * ratio else FINE * SCALE.pow(ratio - 1)
        val next = CENTER + (position.sign * steps).roundToInt()
        if (next != progress) {
            progress = next
            preview(offsetMs())
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                commit = host.uiActions.beginOffsetEdit() ?: return false
                parent?.requestDisallowInterceptTouchEvent(true)
                start = progress
                isPressed = true
                moveTo(event.x)
            }
            MotionEvent.ACTION_MOVE -> if (commit != null) moveTo(event.x)
            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    moveTo(event.x)
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelDrag()
        }
        return true
    }

    override fun performClick(): Boolean {
        val apply = commit ?: return super.performClick()
        finishDrag()
        if (progress != start) apply(offsetMs())
        refresh()
        super.performClick()
        return true
    }

    private fun finishDrag() {
        commit = null
        isPressed = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    fun cancelDrag() {
        if (commit == null) return
        finishDrag()
        progress = start
        refresh()
    }

    override fun onDetachedFromWindow() {
        cancelDrag()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val center = width / 2f
        val half = center - paddingLeft
        val y = height / 2f
        val steps = progress - CENTER
        val x = center + half * trackPosition(steps)
        val active = host.timingColor(steps.toLong())
        ink.strokeWidth = 6 * density
        for (side in -1..1 step 2) {
            val color = host.timingColor(side.toLong())
            ink.color = ColorUtils.setAlphaComponent(color, if (isEnabled) 54 else 24)
            canvas.drawLine(center, y, center + side * half, y, ink)
        }
        ink.color = active
        canvas.drawLine(center, y, x, y, ink)
        ink.strokeWidth = 2 * density
        ink.color = host.timingColor(0)
        canvas.drawLine(center, y - 8 * density, center, y + 8 * density, ink)
        if (isDragging || isFocused) {
            ink.color = ColorUtils.setAlphaComponent(active, 36)
            canvas.drawCircle(x, y, 16 * density, ink)
        }
        ink.color = active
        canvas.drawCircle(x, y, 10 * density, ink)
        ink.color = host.colorSurfaceLight
        canvas.drawCircle(x, y, 6 * density, ink)
    }

    private companion object {
        const val STEP_MS = 100L
        const val CENTER = 3000
        const val FINE = 50
        const val SCALE = CENTER * 1.0 / FINE
    }
}
