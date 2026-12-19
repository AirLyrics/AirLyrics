package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.app.Dialog
import android.graphics.Outline
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageButton
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.core.animation.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import com.andsi.airlyrics.design.tokens.AirUiTokens
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val CONTENT_START = 0.32f

internal class AnchoredDialogMotion(
    private val anchor: View,
    private val root: View,
    private val card: View,
    private val content: ViewGroup,
    private val cardRadius: Float,
    private val onProgress: (Float) -> Unit,
) : ViewOutlineProvider() {
    private val iconAnchor = anchor is ImageButton && anchor.background == null
    private val cardAnchor = anchor is ViewGroup
    private val enterMs = if (cardAnchor) AirUiTokens.Motion.MenuEnterMs else AirUiTokens.Motion.InputDialogFadeInMs
    private val exitMs = if (cardAnchor) AirUiTokens.Motion.MenuExitMs else AirUiTokens.Motion.InputDialogExitMs
    private var progress = if (ValueAnimator.areAnimatorsEnabled()) 0f else 1f
    private var origin: Rect? = null
    private val screenPosition = IntArray(2)
    private var animator: ValueAnimator? = null
    private var closing = false
    private var backStart: Float? = null
    private var imeOffset = 0f

    init {
        card.outlineProvider = this
        card.alpha = progress
        card.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionCard() }
        followIme()
    }

    fun enter() {
        if (closing || (backStart != null)) return
        origin = captureAnchor()
        animateTo(1f, enterMs)
    }

    fun exit(onFinished: () -> Unit) {
        closing = true
        if (progress == 1f) origin = captureAnchor()
        animateTo(0f, exitMs, onFinished)
    }

    fun stop() {
        closing = true
        cancelAnimator()
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun registerBack(dialog: Dialog): () -> Unit {
        val dispatcher = dialog.onBackInvokedDispatcher
        fun isImeVisible() =
            ViewCompat.getRootWindowInsets(card)?.isVisible(WindowInsetsCompat.Type.ime()) == true

        val callback = object : OnBackAnimationCallback {
            override fun onBackStarted(backEvent: BackEvent) {
                if (closing || isImeVisible() || !ValueAnimator.areAnimatorsEnabled()) return
                cancelAnimator()
                if (progress == 1f) origin = captureAnchor()
                backStart = progress
            }

            override fun onBackProgressed(backEvent: BackEvent) {
                if (closing) return
                backStart?.let { render(it * (1f - backEvent.progress.coerceIn(0f, 1f))) }
            }

            override fun onBackCancelled() {
                if (closing || backStart == null) return
                backStart = null
                animateTo(1f, enterMs)
            }

            override fun onBackInvoked() {
                if (isImeVisible()) {
                    onBackCancelled()
                    dialog.window?.let {
                        WindowCompat.getInsetsController(it, card).hide(WindowInsetsCompat.Type.ime())
                    }
                } else {
                    dialog.cancel()
                }
            }
        }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        return { dispatcher.unregisterOnBackInvokedCallback(callback) }
    }

    private fun captureAnchor(): Rect? {
        val visible = Rect()
        if (!anchor.isShown || !anchor.getLocalVisibleRect(visible) ||
            visible.width() != anchor.width || visible.height() != anchor.height
        ) return null
        if (iconAnchor) {
            visible.left += anchor.paddingLeft
            visible.top += anchor.paddingTop
            visible.right -= anchor.paddingRight
            visible.bottom -= anchor.paddingBottom
            if (visible.isEmpty) return null
        }
        anchor.getLocationOnScreen(screenPosition)
        visible.offset(screenPosition[0], screenPosition[1])
        return visible
    }

    private fun animateTo(target: Float, fullDuration: Long, onFinished: () -> Unit = {}) {
        cancelAnimator()
        render(progress)
        if (progress == target || !ValueAnimator.areAnimatorsEnabled()) {
            render(target)
            onFinished()
            return
        }
        val next = ValueAnimator.ofFloat(progress, target).apply {
            duration = (fullDuration * kotlin.math.abs(target - progress)).roundToLong().coerceAtLeast(1L)
            interpolator = if (cardAnchor || (iconAnchor && closing)) {
                AccelerateDecelerateInterpolator()
            } else {
                floatingPanelEaseOut
            }
            addUpdateListener { render(it.animatedValue as Float) }
            doOnEnd {
                if (animator === it) {
                    animator = null
                    render(target)
                    onFinished()
                }
            }
        }
        animator = next
        next.start()
    }

    private fun cancelAnimator() {
        val running = animator
        animator = null
        running?.cancel()
    }

    private fun render(amount: Float) {
        progress = amount
        val spatial = origin != null && ValueAnimator.areAnimatorsEnabled()
        card.alpha = when {
            !spatial -> amount
            iconAnchor -> (amount / CONTENT_START).coerceAtMost(1f)
            else -> 1f
        }
        card.clipToOutline = spatial && amount < 1f
        for (index in 0 until content.childCount) {
            val start = CONTENT_START + index.coerceAtMost(3) * 0.07f
            content.getChildAt(index).alpha = if (spatial) ((amount - start) / 0.46f).coerceIn(0f, 1f) else 1f
        }
        positionCard()
        onProgress(amount)
    }

    private fun positionCard() {
        val source = origin
        if (source == null || !card.clipToOutline) {
            card.translationX = 0f
            card.translationY = imeOffset
            return
        }
        root.getLocationOnScreen(screenPosition)
        val centerX = screenPosition[0] + card.left + card.width / 2f
        val centerY = screenPosition[1] + card.top + card.height / 2f + imeOffset
        card.translationX = (source.exactCenterX() - centerX) * (1f - progress)
        card.translationY = imeOffset + (source.exactCenterY() - centerY) * (1f - progress)
        card.invalidateOutline()
    }

    override fun getOutline(view: View, outline: Outline) {
        val source = origin ?: return
        val startWidth = minOf(view.width, source.width())
        val startHeight = minOf(view.height, source.height())
        val width = startWidth + (view.width - startWidth) * progress
        val height = startHeight + (view.height - startHeight) * progress
        val left = ((view.width - width) / 2f).roundToInt()
        val top = ((view.height - height) / 2f).roundToInt()
        val radius = minOf(startWidth, startHeight) / 2f
        outline.setRoundRect(left, top, view.width - left, view.height - top, radius + (cardRadius - radius) * progress)
    }

    private fun followIme() {
        val callback = object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            private var ime: WindowInsetsAnimationCompat? = null
            private var initialTop = 0f
            private var distance = 0f

            override fun onPrepare(animation: WindowInsetsAnimationCompat) {
                if (closing || animation.typeMask and WindowInsetsCompat.Type.ime() == 0) return
                ime = animation
                initialTop = card.top + imeOffset
            }

            override fun onStart(
                animation: WindowInsetsAnimationCompat,
                bounds: WindowInsetsAnimationCompat.BoundsCompat,
            ): WindowInsetsAnimationCompat.BoundsCompat {
                if (animation === ime && !closing) {
                    distance = initialTop - card.top
                    placeForIme(distance)
                }
                return bounds
            }

            override fun onProgress(
                insets: WindowInsetsCompat,
                runningAnimations: MutableList<WindowInsetsAnimationCompat>,
            ): WindowInsetsCompat {
                val animation = ime
                if (!closing && animation != null && animation in runningAnimations) {
                    placeForIme(distance * (1f - animation.interpolatedFraction))
                }
                return insets
            }

            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                if (animation !== ime) return
                ime = null
                if (!closing) placeForIme(0f)
            }
        }
        ViewCompat.setWindowInsetsAnimationCallback(root, callback)
    }

    private fun placeForIme(offset: Float) {
        imeOffset = if (ValueAnimator.areAnimatorsEnabled()) offset else 0f
        positionCard()
    }
}
