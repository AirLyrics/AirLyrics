package com.andsi.airlyrics.ui.pages.settings

import android.animation.ValueAnimator
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.view.descendants
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.MainUiHost

internal class LanguageTextMotion(private val host: MainUiHost) {
    private var animator: ValueAnimator? = null
    private var labels = emptyList<Pair<TextView, Float>>()

    private fun capture() {
        val container = host.contentContainer ?: return
        labels = (container.descendants.filterIsInstance<TextView>() + host.tabViews.values)
            .filter { it.text.isNotEmpty() && it.isShown }
            .map { it to it.alpha }
            .toList()
    }

    fun fadeOut(progress: Float) {
        if (!ValueAnimator.areAnimatorsEnabled() || progress > AirUiTokens.Motion.MainTabExitEnd) return
        if (labels.isEmpty()) capture()
        render(progress / AirUiTokens.Motion.MainTabExitEnd)
    }

    fun reveal() {
        finish()
        if (!ValueAnimator.areAnimatorsEnabled()) return
        capture()
        if (labels.isEmpty()) return
        render(0f)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = AirUiTokens.Motion.ChildEnterMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { render(it.animatedValue as Float) }
            doOnEnd {
                labels = emptyList()
                animator = null
            }
        }
        animator?.start()
    }

    fun finish() {
        if (labels.isEmpty()) return
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
        render(1f)
        labels = emptyList()
    }

    private fun render(clarity: Float) {
        val radius = (1f - clarity) * host.dp(3)
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && radius >= 0.5f) {
            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL)
        } else null
        for ((label, alpha) in labels) {
            label.alpha = alpha * (0.25f + 0.75f * clarity)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) label.setRenderEffect(effect)
        }
    }
}
