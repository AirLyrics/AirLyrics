package com.andsi.airlyrics.app.host

import android.animation.ValueAnimator
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.View
import android.view.ViewGroup
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnDetach
import androidx.core.view.doOnPreDraw
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal class MediaRuleMotion(private val panel: ViewGroup) {
    private var running: ValueAnimator? = null
    private var generation = 0
    private var pendingTop: Float? = null

    init {
        panel.doOnDetach {
            generation++
            running?.cancel()
        }
    }

    fun change(from: View?, to: View?, entering: List<View>, update: () -> Unit) {
        val token = ++generation
        val start = pendingTop ?: from?.takeIf { it.isShown }?.screenTop()
        pendingTop = null
        running?.cancel()
        val scroll = panel.parent as? ViewGroup
        val root = scroll?.parent as? ViewGroup
        if (root == null || !panel.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            update()
            return
        }
        val durationMs = AirUiTokens.Motion.ChildEnterMs
        pendingTop = start
        val bounds = ChangeBounds().apply {
            addTarget(scroll)
            addTarget(panel)
            duration = durationMs
            interpolator = EntranceMotion.ease
        }
        TransitionManager.beginDelayedTransition(root, bounds)
        update()
        panel.doOnPreDraw {
            if (token != generation || !panel.isShown) return@doOnPreDraw
            pendingTop = null
            val offset = if (start != null && to != null) start - to.screenTop() else 0f
            val clearance = panel.resources.displayMetrics.density * AirUiTokens.Space.CardV
            val fades = entering.filter { it.isShown && it !== to }
            running = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs
                interpolator = EntranceMotion.ease
                addUpdateListener {
                    val progress = it.animatedFraction
                    val distance = offset * (1f - progress)
                    to?.translationY = distance
                    val opacity = minOf(progress, (1f - kotlin.math.abs(distance) / clearance).coerceAtLeast(0f))
                    for (view in fades) {
                        view.alpha = ((opacity - 0.35f) / 0.65f).coerceIn(0f, 1f)
                        view.translationY = (1f - view.alpha) * panel.resources.displayMetrics.density * 6f
                    }
                }
                doOnEnd {
                    to?.translationY = 0f
                    for (view in fades) {
                        view.alpha = 1f
                        view.translationY = 0f
                    }
                    running = null
                }
                start()
            }
        }
    }

    private fun View.screenTop(): Float {
        val location = IntArray(2)
        getLocationOnScreen(location)
        return location[1].toFloat()
    }
}
