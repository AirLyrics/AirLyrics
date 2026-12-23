package com.andsi.airlyrics.ui.state

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.core.animation.doOnEnd
import com.andsi.airlyrics.design.tokens.EntranceMotion

internal class InteractionUiRegistry {
    private val windows = linkedMapOf<Dialog, () -> Unit>()
    private val snapshots = linkedMapOf<Any, () -> Unit>()
    var releasing = false
        private set

    fun register(dialog: Dialog, closeImmediately: () -> Unit) {
        dialog.window?.let { window ->
            if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) {
                window.setDimAmount(maxOf(window.attributes.dimAmount, maxShowingDimAmount()))
            }
        }
        windows[dialog] = closeImmediately
    }

    private var backdrop: View? = null
    private var motion: ValueAnimator? = null

    fun recede(page: View) {
        if (!ValueAnimator.areAnimatorsEnabled() || page.resources.configuration.screenWidthDp >= 600) return
        if (backdrop === page) return
        backdrop = page
        animateBackdrop(page, 0.95f)
    }

    fun forget(dialog: Dialog) {
        if (windows.remove(dialog) != null && windows.isEmpty()) {
            backdrop?.let { animateBackdrop(it, 1f) }
        }
    }

    private fun animateBackdrop(page: View, target: Float) {
        motion?.cancel()
        val opening = target < 1f
        val density = page.resources.displayMetrics.density
        var previousRadius = -1
        motion = ValueAnimator.ofFloat(page.scaleX, target).apply {
            duration = if (opening) 360L else 150L
            interpolator = EntranceMotion.backdrop
            doOnEnd { motion = null }
            addUpdateListener {
                val scale = it.animatedValue as Float
                page.scaleX = scale
                page.scaleY = scale
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && page.isHardwareAccelerated) {
                    val radius = ((1f - scale) * 80f * density + 0.5f).toInt()
                    if (radius != previousRadius) {
                        previousRadius = radius
                        val blur = radius.toFloat()
                        page.setRenderEffect(
                            if (radius <= 0) null else
                            RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP),
                        )
                    }
                }
            }
        }
        motion?.start()
        if (!opening) backdrop = null
    }

    fun maxShowingDimAmount(): Float = windows.keys.asSequence()
        .filter { it.isShowing }
        .mapNotNull { it.window?.attributes }
        .filter { it.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0 }
        .maxOfOrNull { it.dimAmount } ?: 0f

    fun snapshot(key: Any, capture: () -> Unit) { snapshots[key] = capture }
    fun forgetSnapshot(key: Any) { snapshots.remove(key) }
    fun capture() { snapshots.values.toList().forEach { it() } }

    fun releaseWindows() {
        capture()
        releasing = true
        try { windows.values.toList().forEach { it() } } finally {
            windows.clear()
            motion?.end()
            motion = null
            backdrop?.let {
                it.scaleX = 1f
                it.scaleY = 1f
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) it.setRenderEffect(null)
            }
            backdrop = null
            releasing = false
        }
    }

    fun destroy() {
        releaseWindows()
        snapshots.clear()
    }
}
