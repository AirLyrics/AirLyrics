package com.andsi.airlyrics.app.render

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnPreDraw
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.navigation.TabSelectionMotion
import com.andsi.airlyrics.ui.widgets.mainTabInterpolator

// Motion Prompt #057 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#057
// Motion Prompt #137 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#137
internal class MainPageTransition {
    private val retiring = mutableListOf<View>()
    private var container: FrameLayout? = null
    private var incoming: View? = null
    private var tabs: TabSelectionMotion? = null
    private var animator: ValueAnimator? = null
    private var preDraw: OneShotPreDrawListener? = null
    private var reducedMotionFrame: Runnable? = null

    fun start(
        container: FrameLayout,
        outgoing: View,
        incoming: View,
        vertical: Boolean,
        distance: Float,
        durationMs: Long,
        reducedMotion: Boolean,
        tabs: TabSelectionMotion?,
        triggerLabel: View?,
    ) {
        this.container = container
        this.incoming = incoming
        this.tabs = tabs

        val previousFocus = container.rootView.findFocus()
        outgoing.findFocus()?.clearFocus()
        outgoing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (outgoing.alpha > 0f && outgoing.isLaidOut) {
            container.startViewTransition(outgoing)
            retiring += outgoing
        }
        container.removeView(outgoing)

        val previous = retiring.map { RetiringPage(it, it.alpha, it.translationX, it.translationY) }
        val x = if (vertical || reducedMotion) 0f else distance
        val y = if (vertical && !reducedMotion) distance else 0f

        fun apply(fraction: Float) {
            val progress = if (reducedMotion) fraction else mainTabInterpolator.getInterpolation(fraction)
            val exit = if (reducedMotion) progress else
                (progress / AirUiTokens.Motion.MainTabExitEnd).coerceIn(0f, 1f)
            val fadeStart = if (reducedMotion) 0f else AirUiTokens.Motion.MainTabEnterStart
            incoming.alpha = ((progress - fadeStart) / (1f - fadeStart)).coerceIn(0f, 1f)
            val scale = if (reducedMotion) 1f else 0.985f + 0.015f * progress
            incoming.scaleX = scale
            incoming.scaleY = scale
            incoming.translationX = x * (1f - progress)
            incoming.translationY = y * (1f - progress)
            if (exit >= 1f) {
                removeRetiring()
            } else {
                previous.forEach { item ->
                    item.view.alpha = item.alpha * (1f - exit)
                    item.view.translationX = if (reducedMotion) 0f else item.x - x * exit
                    item.view.translationY = if (reducedMotion) 0f else item.y - y * exit
                }
            }
            tabs?.update(fraction)
        }

        fun finish() {
            cancel()
            focusPage(incoming, previousFocus, triggerLabel)
        }

        incoming.alpha = 0f
        incoming.translationX = x
        incoming.translationY = y
        if (reducedMotion) {
            apply(0f)
            // ValueAnimator finishes immediately at system scale zero, so drive only opacity here.
            val startedAt = SystemClock.uptimeMillis()
            val frame = object : Runnable {
                override fun run() {
                    if (reducedMotionFrame !== this) return
                    val fraction = ((SystemClock.uptimeMillis() - startedAt).toFloat() /
                        AirUiTokens.Motion.MainTabReducedMotionMs).coerceAtMost(1f)
                    apply(fraction)
                    if (fraction < 1f) incoming.postOnAnimation(this) else finish()
                }
            }
            reducedMotionFrame = frame
            incoming.postOnAnimation(frame)
        } else {
            preDraw = container.doOnPreDraw {
                preDraw = null
                val running = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = durationMs
                    interpolator = LinearInterpolator()
                    addUpdateListener { apply(it.animatedFraction) }
                    addListener(
                        object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                if (animator === animation) finish()
                            }
                        },
                    )
                }
                animator = running
                running.start()
            }
        }
    }

    fun pauseForReplacement() {
        preDraw?.removeListener()
        preDraw = null
        reducedMotionFrame?.let { incoming?.removeCallbacks(it) }
        reducedMotionFrame = null
        animator?.let {
            it.removeAllUpdateListeners()
            it.removeAllListeners()
            it.cancel()
        }
        animator = null
    }

    fun cancel(settleIncoming: Boolean = true) {
        pauseForReplacement()
        removeRetiring()
        if (settleIncoming) {
            incoming?.apply {
                alpha = 1f
                scaleX = 1f
                scaleY = 1f
                translationX = 0f
                translationY = 0f
            }
        }
        incoming = null
        container = null
        tabs?.finish()
        tabs = null
    }

    private fun removeRetiring() {
        if (retiring.isEmpty()) return
        container?.let { host -> retiring.forEach(host::endViewTransition) }
        retiring.clear()
    }

    private fun focusPage(page: View, previousFocus: View?, triggerLabel: View?) {
        if (!page.isShown) return
        val manager = page.context.getSystemService(AccessibilityManager::class.java)
        val touchExploration = manager?.isTouchExplorationEnabled == true
        if (page.isInTouchMode && !touchExploration) return
        val focused = page.rootView.findFocus()
        if (focused != null && focused !== previousFocus) return

        val focusable = ArrayList<View>()
        page.addFocusables(focusable, View.FOCUS_FORWARD, View.FOCUSABLES_ALL)
        val first = focusable.firstOrNull { it !== page && it.isShown && it.isEnabled && it.isClickable }
            ?: focusable.firstOrNull { it !== page && it.isShown && it.isEnabled }
            ?: return
        if (touchExploration) {
            val trigger = triggerLabel ?: return
            val slot = trigger.parent as? View
            if (trigger.hasAccessibilityFocus() || slot?.hasAccessibilityFocus() == true) {
                // The focused tab stays attached in this window, so hand off focus to the newly shown page.
                //noinspection AccessibilityFocus
                first.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            }
        } else {
            first.requestFocus(View.FOCUS_FORWARD)
        }
    }

    @Suppress("DEPRECATION")
    private fun View.hasAccessibilityFocus(): Boolean {
        val info = createAccessibilityNodeInfo()
        return try {
            info.isAccessibilityFocused
        } finally {
            info.recycle()
        }
    }

    private data class RetiringPage(val view: View, val alpha: Float, val x: Float, val y: Float)
}
