package com.andsi.airlyrics.ui.pages.floating

import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.widget.TextView
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode

internal fun View.isPreviewFullyVisible(): Boolean {
    if (!isAttachedToWindow || !isShown || windowVisibility != View.VISIBLE || width <= 0 || height <= 0) return false
    val visible = Rect()
    return getLocalVisibleRect(visible) && visible.left <= 0 && visible.top <= 0 &&
        visible.right >= width && visible.bottom >= height
}

internal class FloatingPreviewSwitchLoop(
    private val view: TextView,
    private val shouldAnimate: () -> Boolean,
    private val play: () -> Unit,
    private val shouldRepeat: () -> Boolean = { true },
    private val isVisible: () -> Boolean = {
        view.isPreviewFullyVisible()
    },
) {
    private var running = false
    private var repeating = true
    private val tick = object : Runnable {
        override fun run() {
            if (!running || !canRun()) {
                stop()
                return
            }
            play()
            if (repeating) view.postDelayed(this, FloatingPageTokens.PREVIEW_LOOP_INTERVAL_MS)
        }
    }

    fun sync() {
        val nextRepeating = shouldRepeat()
        if (repeating != nextRepeating) stop()
        repeating = nextRepeating
        if (canRun()) {
            if (!running) {
                running = true
                if (repeating) {
                    view.postDelayed(tick, FloatingPageTokens.PREVIEW_LOOP_START_DELAY_MS)
                } else {
                    play()
                }
            }
        } else {
            stop()
        }
    }

    private fun canRun(): Boolean =
        shouldAnimate() && ValueAnimator.areAnimatorsEnabled() && isVisible()

    private fun stop() {
        if (!running) return
        running = false
        view.removeCallbacks(tick)
    }
}

internal fun FloatingPageScope.playPreviewSwitchAnimation() {
    val preview = previewHandle ?: return
    if (preview.playback.showingInterlude) return

    val durationMs = when (switchAnimationMode()) {
        LyricsSwitchAnimationMode.NONE, LyricsSwitchAnimationMode.SPICY -> 0L
        LyricsSwitchAnimationMode.FADE -> FloatingPageTokens.PREVIEW_FADE_MS
    }

    host.animateFloatingPreviewText(preview.lyricTextView, durationMs)
}
