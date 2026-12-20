package com.andsi.airlyrics.app.host

import android.animation.ValueAnimator
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.view.OneShotPreDrawListener
import com.andsi.airlyrics.ui.components.LocalLyricsRowView
import com.andsi.airlyrics.ui.components.PanelActivation
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

internal class LocalLyricsEditorOrigin(
    val sessionId: String,
    row: LocalLyricsRowView,
    val activation: PanelActivation,
) {
    private val original = WeakReference(row)
    private val root = WeakReference(row.rootView)
    private val key = row.lyricAnchorKey

    fun visibleRow(): LocalLyricsRowView? {
        val row = original.get()
        if ((row != null) && (row.lyricAnchorKey == key) && row.isVisibleOrigin()) return row
        return root.get()?.findViewWithTag<LocalLyricsRowView>(key)?.takeIf { it.isVisibleOrigin() }
    }

    fun restoreFocus() {
        visibleRow()?.takeIf(View::isFocusable)?.requestFocus()
    }

    private fun View.isVisibleOrigin() = isShown && isAttachedToWindow && getLocalVisibleRect(Rect())
}

internal class LocalLyricsEditorMotion(
    private val coordinator: View,
    private val panel: View,
    private val contents: View,
    private val expandedTop: () -> Int,
) {
    private val easing = PathInterpolator(0.32f, 0.72f, 0f, 1f)
    private var preDraw: OneShotPreDrawListener? = null
    private var frame: Runnable? = null
    private var onClosed: (() -> Unit)? = null
    private var backStart: Float? = null
    private var progress = 1f
    private var reduced = false

    fun open(activation: PanelActivation) {
        panel.alpha = 0f
        preDraw = OneShotPreDrawListener.add(coordinator) {
            preDraw = null
            if (panel.height <= 0) {
                settleOpen()
            } else {
                reduced = !ValueAnimator.areAnimatorsEnabled()
                apply(0f)
                if (reduced) panel.alpha = 1f
                animateTo(1f, activation)
            }
        }
    }

    fun close(activation: PanelActivation, done: () -> Unit) {
        if ((preDraw != null) || !coordinator.isAttachedToWindow || (panel.height <= 0)) {
            done()
            return
        }
        onClosed = done
        if (backStart == null) readPosition()
        backStart = null
        animateTo(0f, activation)
    }

    fun beginBack() {
        if ((onClosed != null) || (preDraw != null) || (panel.height <= 0)) return
        readPosition()
        stopFrame()
        backStart = progress
    }

    fun seekBack(fraction: Float) {
        val start = backStart ?: return
        apply(start * (1f - fraction.coerceIn(0f, 1f)))
    }

    fun cancelBack() {
        if (backStart == null) return
        backStart = null
        animateTo(1f, PanelActivation.TOUCH)
    }

    fun handOffToDrag() {
        if ((frame == null) && (backStart == null)) return
        // ViewDragHelper starts from the layout top, so commit the current offset before it moves the sheet.
        panel.offsetTopAndBottom(panel.translationY.roundToInt())
        settleOpen()
    }

    fun finishForResize() {
        if (onClosed != null) complete(0f) else if (preDraw == null) settleOpen()
    }

    fun dispose() {
        preDraw?.removeListener()
        preDraw = null
        onClosed = null
        settleOpen()
    }

    private fun readPosition() {
        if (frame != null) return
        reduced = !ValueAnimator.areAnimatorsEnabled()
        progress = if (reduced) contents.alpha else {
            val hiddenTop = coordinator.height
            val travel = (hiddenTop - expandedTop()).coerceAtLeast(1)
            ((hiddenTop - panel.y) / travel).coerceIn(0f, 1f)
        }
    }

    private fun apply(position: Float) {
        progress = position
        if (reduced) {
            contents.alpha = position
        } else {
            val hiddenTop = coordinator.height
            val top = hiddenTop + (expandedTop() - hiddenTop) * position
            panel.translationY = top - panel.top
            panel.alpha = (position / 0.5f).coerceIn(0f, 1f)
            contents.alpha = ((position - 0.1f) / 0.55f).coerceIn(0f, 1f)
        }
    }

    private fun animateTo(target: Float, activation: PanelActivation) {
        stopFrame()
        val start = progress
        if (start == target) {
            complete(target)
            return
        }
        val base = when (activation) {
            PanelActivation.TOUCH -> 360
            PanelActivation.POINTER -> 280
            PanelActivation.KEYBOARD -> 240
        }
        val duration = if (reduced) 150 else (base * abs(target - start)).roundToInt().coerceAtLeast(48)
        val began = SystemClock.uptimeMillis()
        val tick = object : Runnable {
            override fun run() {
                if (frame !== this) return
                val elapsed = ((SystemClock.uptimeMillis() - began).toFloat() / duration).coerceAtMost(1f)
                if (elapsed >= 1f) {
                    complete(target)
                } else {
                    val fraction = if (reduced) elapsed else easing.getInterpolation(elapsed)
                    apply(start + ((target - start) * fraction))
                    coordinator.postOnAnimation(this)
                }
            }
        }
        frame = tick
        coordinator.postOnAnimation(tick)
    }

    private fun complete(target: Float) {
        if (target == 1f) {
            settleOpen()
        } else {
            stopFrame()
            apply(0f)
            val done = onClosed
            onClosed = null
            done?.invoke()
        }
    }

    private fun settleOpen() {
        stopFrame()
        backStart = null
        progress = 1f
        panel.translationY = 0f
        panel.alpha = 1f
        contents.alpha = 1f
    }

    private fun stopFrame() {
        frame?.let(coordinator::removeCallbacks)
        frame = null
    }
}
