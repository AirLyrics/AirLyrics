package com.andsi.airlyrics.ui.pages.floating

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnPreDraw
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.components.FloatingPanelContainerMotion
import com.andsi.airlyrics.ui.components.FloatingPanelOverlay
import com.andsi.airlyrics.ui.components.FloatingPanelSurface
import com.andsi.airlyrics.ui.components.PanelActivation
import com.andsi.airlyrics.ui.components.SettingTileLayout
import com.andsi.airlyrics.ui.components.endFloatingPanelChanges
import com.andsi.airlyrics.ui.model.FloatingFocusBubbleHandle
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.state.bindInteractionScroll
import com.andsi.airlyrics.ui.state.findInteractionScroll
import com.andsi.airlyrics.ui.theme.colorAccentSoft
import com.andsi.airlyrics.ui.theme.colorBubble
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorStroke
import kotlin.math.abs
import kotlin.math.roundToLong

internal class FloatingPanelNavigation {
    private var title: String? = null
    private var back: (() -> Unit)? = null
    private var updateHeader: ((String?, (() -> Unit)?) -> Unit)? = null
    private var headerAction: View? = null
    private var hideReset = false
    private var updateAction: ((View?, Boolean) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    fun showPage(title: String? = null, onBack: (() -> Unit)? = null) {
        this.title = title
        back = onBack
        updateHeader?.invoke(title, onBack)
    }

    fun setHeaderAction(action: View?, hideReset: Boolean = false) {
        headerAction = action
        this.hideReset = hideReset
        updateAction?.invoke(action, hideReset)
    }

    fun bind(
        update: (String?, (() -> Unit)?) -> Unit,
        updateAction: (View?, Boolean) -> Unit,
    ) {
        updateHeader = update
        this.updateAction = updateAction
        update(title, back)
        updateAction(headerAction, hideReset)
    }

    fun close() { onClose?.invoke() }

    val canNavigateBack: Boolean get() = back != null

    fun navigateBack(): Boolean {
        val action = back ?: return false
        action()
        return true
    }
}

internal fun FloatingPageScope.openPanel(
    anchor: View,
    title: String,
    subtitle: String,
    content: LinearLayout.() -> Unit,
): (() -> Unit)? = openFloatingPanel(anchor, title, subtitle, content = { content() })

internal fun FloatingPageScope.openStylePanel(
    anchor: View,
    title: String,
    navigation: FloatingPanelNavigation? = null,
    restoreDefaults: (FloatingLyricsStyle, FloatingLyricsStyle) -> FloatingLyricsStyle,
    content: LinearLayout.(FloatingStylePanelEdits) -> Unit,
): (() -> Unit)? = openFloatingPanel(anchor, title, "", navigation, restoreDefaults) { edits ->
    content(requireNotNull(edits))
}

private fun FloatingPageScope.openFloatingPanel(
    anchor: View,
    title: String,
    subtitle: String,
    navigation: FloatingPanelNavigation? = null,
    restoreDefaults: ((FloatingLyricsStyle, FloatingLyricsStyle) -> FloatingLyricsStyle)? = null,
    content: LinearLayout.(FloatingStylePanelEdits?) -> Unit,
): (() -> Unit)? {
    val overlay = focusOverlay ?: return null
    val id = openingPanelId ?: return null
    val tile = anchor as? SettingTileLayout
    val activation = tile?.panelActivation ?: PanelActivation.TOUCH
    val hint = tile?.let { nextTileHint() }
    val previous = panelPresentation
    if (previous != null && previous.closing && (previous.id == id) && (previous.anchor === anchor) &&
        (previous.navigation?.canNavigateBack != true)
    ) {
        activatePanel(previous)
        previous.open(activation, restoringPanel, hint)
        return { if (activeBubble === previous.bubble) previous.rebuild() }
    }
    retiringPanels.firstOrNull { it.anchor === anchor }?.let { retiring ->
        retiringPanels.remove(retiring)
        retiring.dispose()
    }
    if (previous != null) {
        if (previous.keepClosing(shareSource = previous.anchor === anchor)) {
            retiringPanels += previous
        } else {
            previous.dispose()
        }
        overlay.removeView(previous.bubble)
    }
    host.interactions.panel = id

    val edits = restoreDefaults?.let {
        FloatingStylePanelEdits(this, it)
    }
    val handle = host.floatingFocusBubble(
        title, subtitle,
        onReset = edits?.let { it::reset },
        onClose = { closePanel(overlay.activation) },
        onUndo = edits?.let { it::undo },
        onInteraction = edits?.let { it::finishMotion },
    ) {
        edits?.beginContent()
        content(edits)
    }
    val bubble = handle.view
    val selected = !restoringPanel && ValueAnimator.areAnimatorsEnabled() &&
        activation == PanelActivation.TOUCH && (anchor.isInTouchMode || !anchor.hasFocus())
    val width = host.dp(AirUiTokens.Stroke.Hairline).toFloat()
    val motion = FloatingPanelContainerMotion(
        overlay, anchor, bubble, tile?.titleView, handle.titleView, handle.drawContents,
        FloatingPanelSurface(
            fill = AirColorUtils.opaqueRgb(host.colorCard),
            stroke = host.colorStroke,
            radius = host.dp(AirUiTokens.Radius.Card).toFloat(),
            strokeWidth = width,
        ),
        FloatingPanelSurface(
            fill = AirColorUtils.opaqueRgb(host.colorBubble),
            stroke = host.colorAccentSoft,
            radius = host.dp(AirUiTokens.Radius.Dialog).toFloat(),
            strokeWidth = width,
        ),
        if (selected) FloatingPageTokens.PANEL_SELECTED_ALPHA else 1f,
        if (selected) FloatingPageTokens.PANEL_SELECTED_SCALE else 1f,
    )
    val presentation = FloatingPanelPresentation(
        id, anchor, overlay, handle, edits, navigation, motion,
        spatial = tile != null, onClosed = ::finishPanelClose,
    )
    panelPresentation = presentation
    overlay.containerMotion = motion
    overlay.visibility = View.VISIBLE
    overlay.setOnClickListener { closePanel(overlay.activation) }
    bubble.isClickable = true
    overlay.addView(bubble)

    navigation?.bind(
        update = { pageTitle, onBack ->
            edits?.finishMotion()
            handle.updateNavigation(pageTitle, onBack)
        },
        updateAction = handle.updateHeaderAction,
    )
    activatePanel(presentation)
    edits?.bindBubble(handle)
    bubble.findInteractionScroll()?.let { host.bindInteractionScroll(it, "panel.scroll") }
    presentation.open(activation, restoringPanel, hint)
    return {
        if (activeBubble === bubble) presentation.rebuild()
    }
}

private fun FloatingPageScope.activatePanel(presentation: FloatingPanelPresentation) {
    host.interactions.panel = presentation.id
    activeBubble = presentation.bubble
    activePanelNavigation = presentation.navigation
    activeStylePanel = presentation.edits
    setBackgroundBlockedByPanel(blocked = true)
    focusOverlay?.apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        isFocusableInTouchMode = true
        requestFocus()
    }
    panelBackCallback?.isEnabled = true
}

internal fun FloatingPageScope.installBackHandler(overlay: FloatingPanelOverlay) {
    val backAction: () -> Boolean = back@{
        if (activePanelNavigation?.navigateBack() == true) return@back true
        if (panelPresentation == null) return@back tileBin.back()
        closePanel(PanelActivation.TOUCH)
        true
    }
    host.floatingPanelBackHandler = backAction
    val dispatcher = host.activity.onBackPressedDispatcher
    val backCallback = object : OnBackPressedCallback(false) {
        private var seeking: FloatingPanelPresentation? = null

        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            if (host.floatingPanelBackHandler !== backAction || activePanelNavigation?.canNavigateBack == true) return
            seeking = panelPresentation?.takeUnless { it.closing }?.also { it.startBack() }
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            seeking?.takeIf { it === panelPresentation && !it.closing }?.seekBack(backEvent.progress)
        }

        override fun handleOnBackCancelled() {
            val panel = seeking
            seeking = null
            if (panel != null && panel === panelPresentation && !panel.closing) panel.cancelBack()
        }

        override fun handleOnBackPressed() {
            seeking = null
            if (host.floatingPanelBackHandler === backAction && backAction()) return
            isEnabled = false
            dispatcher.onBackPressed()
        }
    }
    panelBackCallback = backCallback
    overlay.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                dispatcher.addCallback(host.activity, backCallback)
            }

            override fun onViewDetachedFromWindow(view: View) {
                backCallback.remove()
                val panel = panelPresentation
                if (panel == null || panel.bubble.parent === overlay) {
                    releasePanel()
                    if (host.floatingPanelBackHandler === backAction) host.floatingPanelBackHandler = null
                }
            }
        },
    )
}

private fun FloatingPageScope.closePanel(activation: PanelActivation) {
    val presentation = panelPresentation ?: return
    if (presentation.closing) return
    activeStylePanel = null
    activeBubble = null
    activePanelNavigation = null
    activeDisplayScopePanelRefresh = null
    host.interactions.panel = null
    setBackgroundBlockedByPanel(blocked = false)
    focusOverlay?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    presentation.close(activation)
}

private fun FloatingPageScope.finishPanelClose(presentation: FloatingPanelPresentation) {
    if (panelPresentation !== presentation) {
        if (retiringPanels.remove(presentation)) presentation.dispose()
        return
    }
    releasePanel()
    val tile = presentation.anchor
    if (tile.isAttachedToWindow && tile.isFocusable) tile.requestFocus()
}

private fun FloatingPageScope.releasePanel() {
    panelPresentation?.dispose()
    panelPresentation = null
    retiringPanels.forEach(FloatingPanelPresentation::dispose)
    retiringPanels.clear()
    focusOverlay?.apply {
        containerMotion = null
        visibility = View.GONE
        removeAllViews()
        closing = false
    }
    panelBackCallback?.isEnabled = tileBin.isOpen
    activeBubble = null
    activePanelNavigation = null
    activeStylePanel = null
    activeDisplayScopePanelRefresh = null
    setBackgroundBlockedByPanel(blocked = false)
}

internal class FloatingPanelPresentation(
    val id: FloatingPanelId,
    val anchor: View,
    private val overlay: FloatingPanelOverlay,
    private val handle: FloatingFocusBubbleHandle,
    val edits: FloatingStylePanelEdits?,
    val navigation: FloatingPanelNavigation?,
    private val motion: FloatingPanelContainerMotion,
    private val spatial: Boolean,
    private val onClosed: (FloatingPanelPresentation) -> Unit,
) {
    val bubble get() = handle.view
    var closing = false
        private set
    private var spatialMotion = false
    private var animator: ValueAnimator? = null
    private var postedFrame: Runnable? = null
    private var pendingLayout: OneShotPreDrawListener? = null
    private var backStart = 1f

    fun open(activation: PanelActivation, restored: Boolean, hint: String?) {
        closing = false
        overlay.closing = false
        anchor.animate().cancel()
        val animateHint = !restored && (motion.progress > 0f) && ValueAnimator.areAnimatorsEnabled()
        if (hint != null) motion.setSourceHint(hint, animateReplacement = animateHint)
        if (restored || !overlay.isAttachedToWindow) {
            cancelClock()
            motion.apply(1f)
            return
        }
        if (motion.progress == 1f) {
            // A close can still be queued even when its first frame has not moved yet.
            cancelClock()
            complete(1f)
            return
        }
        if (motion.progress == 0f && (bubble.isLayoutRequested || !bubble.isLaidOut)) {
            cancelClock()
            motion.apply(0f)
            pendingLayout = bubble.doOnPreDraw {
                pendingLayout = null
                prepareMotion()
                animateTo(1f, activation)
            }
        } else {
            if (motion.progress == 0f) prepareMotion()
            animateTo(1f, activation)
        }
    }

    fun close(activation: PanelActivation) {
        closing = true
        overlay.closing = true
        edits?.finishMotion()
        bubble.endFloatingPanelChanges()
        if (motion.progress == 1f) prepareMotion()
        animateTo(0f, activation)
    }

    fun keepClosing(shareSource: Boolean): Boolean {
        if (!closing || !motion.hasMovingSurface) return false
        if (shareSource) motion.leaveSourceToNextPanel()
        overlay.keepDrawing(motion)
        return true
    }

    fun startBack() {
        cancelClock()
        if (motion.progress == 1f) prepareMotion()
        backStart = motion.progress
        motion.apply(backStart, allowHintScroll = false)
    }

    fun seekBack(progress: Float) {
        motion.apply(backStart * (1f - progress.coerceIn(0f, 1f)), allowHintScroll = false)
    }

    fun cancelBack() {
        animateTo(1f, PanelActivation.TOUCH)
    }

    fun settleForLayout() {
        cancelClock()
        motion.measure(spatial = false)
        complete(if (closing) 0f else 1f)
    }

    fun rebuild() {
        if (closing) return
        handle.rebuildContent()
        edits?.updateActions()
    }

    fun dispose() {
        cancelClock()
        edits?.finishMotion()
        navigation?.close()
        overlay.stopDrawing(motion)
        motion.release()
    }

    private fun prepareMotion() {
        spatialMotion = motion.measure(spatial && ValueAnimator.areAnimatorsEnabled())
    }

    // Motion Prompt #049 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#049
    private fun animateTo(target: Float, activation: PanelActivation) {
        cancelClock()
        val start = motion.progress
        if (start == target || !overlay.isAttachedToWindow) {
            complete(target)
            return
        }
        val enabled = ValueAnimator.areAnimatorsEnabled()
        if (!enabled && spatialMotion) {
            motion.measure(spatial = false)
            spatialMotion = false
        }
        val base = if (!spatialMotion) FloatingPageTokens.PANEL_FADE_MS else when (activation) {
            PanelActivation.TOUCH -> FloatingPageTokens.PANEL_TOUCH_MS
            PanelActivation.POINTER -> FloatingPageTokens.PANEL_POINTER_MS
            PanelActivation.KEYBOARD -> FloatingPageTokens.PANEL_KEYBOARD_MS
        }
        val duration = (base * abs(target - start)).roundToLong().coerceAtLeast(1L)
        val movementEase = when {
            !spatialMotion -> null
            target == 0f -> easeInOut
            else -> panelEase
        }

        fun applyFrame(fraction: Float) {
            val move = movementEase?.getInterpolation(fraction) ?: fraction
            motion.apply(start + (target - start) * move)
        }

        applyFrame(0f)
        if (enabled) {
            val running = ValueAnimator.ofFloat(0f, 1f).apply {
                this.duration = duration
                interpolator = LinearInterpolator()
                addUpdateListener { applyFrame(it.animatedValue as Float) }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (animator === animation) {
                                animator = null
                                complete(target)
                            }
                        }
                    },
                )
            }
            animator = running
            running.start()
        } else {
            // A system duration scale of zero also skips opacity in a platform animator.
            val began = SystemClock.uptimeMillis()
            val frame = object : Runnable {
                override fun run() {
                    if (postedFrame !== this) return
                    val progress = ((SystemClock.uptimeMillis() - began) / duration.toFloat()).coerceIn(0f, 1f)
                    applyFrame(progress)
                    if (progress < 1f) {
                        overlay.postOnAnimation(this)
                    } else {
                        postedFrame = null
                        complete(target)
                    }
                }
            }
            postedFrame = frame
            overlay.postOnAnimation(frame)
        }
    }

    private fun complete(target: Float) {
        motion.apply(target)
        if (target == 0f) {
            onClosed(this)
        } else if (!overlay.isInTouchMode && overlay.findFocus() === overlay) {
            handle.closeButton.requestFocus()
        }
    }

    private fun cancelClock() {
        pendingLayout?.removeListener()
        pendingLayout = null
        postedFrame?.let(overlay::removeCallbacks)
        postedFrame = null
        animator?.let {
            it.removeAllListeners()
            it.removeAllUpdateListeners()
            it.cancel()
        }
        animator = null
    }

    private companion object {
        val panelEase = PathInterpolator(0.32f, 0.72f, 0f, 1f)
        val easeInOut = PathInterpolator(0.42f, 0f, 0.58f, 1f)
    }
}
