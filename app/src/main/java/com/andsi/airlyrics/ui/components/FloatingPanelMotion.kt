package com.andsi.airlyrics.ui.components

import android.animation.Animator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.RectF
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.Transition
import android.transition.TransitionValues
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import androidx.core.view.doOnPreDraw
import java.util.WeakHashMap
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.EntranceMotion

internal const val FLOATING_PANEL_MOTION_ROOT = "floating.panel"
internal val floatingPanelEaseOut = PathInterpolator(0.23f, 1f, 0.32f, 1f)

internal fun View.floatingPanelMotionRoot(): ViewGroup? =
    generateSequence(this) { it.parent as? View }
        .firstOrNull { it.getTag(R.id.interaction_anchor) == FLOATING_PANEL_MOTION_ROOT } as? ViewGroup

internal fun View.canAnimateFloatingControl(): Boolean =
    isAttachedToWindow && isShown && ValueAnimator.areAnimatorsEnabled() &&
        (isInTouchMode || !hasFocus())

internal fun View.beginFloatingPanelChange() {
    val root = floatingPanelMotionRoot() ?: return
    root.beginPanelTransition(
        TransitionSet().apply {
            ordering = TransitionSet.ORDERING_TOGETHER
            addTransition(ChangeBounds())
            addTransition(FloatingPanelFade())
        },
    )
}

internal fun View.beginFloatingPanelContentReplacement() {
    val root = floatingPanelMotionRoot() ?: return
    endFloatingPanelChanges()
    val bounds = ChangeBounds()
    generateSequence(this) { if (it === root) null else it.parent as? View }
        .forEach { bounds.addTarget(it) }
    root.beginPanelTransition(bounds)
}

private val pendingPanelTransitions = WeakHashMap<ViewGroup, Unit>()

private fun ViewGroup.beginPanelTransition(transition: Transition) {
    val scene = parent as? ViewGroup ?: this
    if (!ValueAnimator.areAnimatorsEnabled()) {
        TransitionManager.endTransitions(scene)
        return
    }
    if (!isAttachedToWindow || !isLaidOut || (!isInTouchMode && findFocus() != null)) return
    // endTransitions() cancels the pending request but leaves its pre-draw listener in place.
    // Starting another request in the same frame lets that old listener consume the new one
    // and restart its canceled Fade. Keep this guard until the old listener has been drained.
    if (pendingPanelTransitions.containsKey(scene)) return
    pendingPanelTransitions[scene] = Unit
    transition.duration = if (transition is TransitionSet) 280L else AirUiTokens.Motion.LayoutChangeMs
    transition.interpolator = EntranceMotion.ease
    TransitionManager.beginDelayedTransition(scene, transition)
    val detach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            pendingPanelTransitions.remove(scene)
            scene.removeOnAttachStateChangeListener(this)
        }
    }
    scene.addOnAttachStateChangeListener(detach)
    // Register after the framework listener, so it cannot steal a subsequent request.
    scene.doOnPreDraw {
        pendingPanelTransitions.remove(scene)
        scene.removeOnAttachStateChangeListener(detach)
    }
}

internal fun View.endFloatingPanelChanges() {
    val root = floatingPanelMotionRoot() ?: return
    TransitionManager.endTransitions(root.parent as? ViewGroup ?: root)
}

/**
 * Framework Fade captures a child's own visibility, not its ancestors' visibility.
 * Filtering before createAnimator also prevents Visibility from copying hidden children
 * into an overlay, where the original parent no longer hides or clips them.
 */
internal class FloatingPanelFade : Fade() {
    override fun captureStartValues(transitionValues: TransitionValues) {
        super.captureStartValues(transitionValues)
        transitionValues.values[SHOWN] = transitionValues.view.isShown
    }

    override fun captureEndValues(transitionValues: TransitionValues) {
        super.captureEndValues(transitionValues)
        transitionValues.values[SHOWN] = transitionValues.view.isShown
    }

    override fun createAnimator(
        sceneRoot: ViewGroup,
        startValues: TransitionValues?,
        endValues: TransitionValues?,
    ): Animator? {
        if (startValues?.values?.get(SHOWN) != true && endValues?.values?.get(SHOWN) != true) return null
        return super.createAnimator(sceneRoot, startValues, endValues)
    }

    private companion object {
        const val SHOWN = "airlyrics:panel:shown"
    }
}

internal enum class PanelActivation { TOUCH, POINTER, KEYBOARD }

internal fun MotionEvent.panelActivation(): PanelActivation =
    if (isFromSource(InputDevice.SOURCE_MOUSE) || isFromSource(InputDevice.SOURCE_TOUCHPAD)) {
        PanelActivation.POINTER
    } else {
        PanelActivation.TOUCH
    }

internal class FloatingPanelOverlay(context: Context) : FrameLayout(context) {
    var containerMotion: FloatingPanelContainerMotion? = null
    var closing = false
    private val retiring = mutableSetOf<FloatingPanelContainerMotion>()
    private var outsideMovingPanel = false
    var activation = PanelActivation.TOUCH
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (closing || containerMotion?.isScrollableHintAt(event.x, event.y) == true) return false
            activation = event.panelActivation()
            outsideMovingPanel = activation == PanelActivation.TOUCH &&
                (containerMotion?.isOutsideMovingSurface(event) == true)
        }
        val mapped = if (activation == PanelActivation.TOUCH && !outsideMovingPanel) {
            containerMotion?.mapTouch(event)
        } else null
        if (mapped == null) return super.dispatchTouchEvent(event)
        return try {
            super.dispatchTouchEvent(mapped)
        } finally {
            mapped.recycle()
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!closing && event.actionMasked == MotionEvent.ACTION_SCROLL &&
            containerMotion?.isScrollableHintAt(event.x, event.y) == true
        ) return false
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        activation = PanelActivation.KEYBOARD
        return try {
            super.dispatchKeyEvent(event)
        } finally {
            activation = PanelActivation.TOUCH
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        outsideMovingPanel || (containerMotion?.controlsVisible == false) || super.onInterceptTouchEvent(event)

    fun keepDrawing(motion: FloatingPanelContainerMotion) {
        retiring += motion
        invalidate()
    }

    fun stopDrawing(motion: FloatingPanelContainerMotion) {
        if (retiring.remove(motion)) invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        retiring.forEach { it.draw(canvas) }
        val motion = containerMotion
        if (motion == null || !motion.draw(canvas)) {
            super.dispatchDraw(canvas)
        }
    }
}

internal data class FloatingPanelSurface(
    val fill: Int,
    val stroke: Int,
    val radius: Float,
    val strokeWidth: Float,
)

internal class FloatingPanelContainerMotion(
    private val overlay: FloatingPanelOverlay,
    private val source: View,
    private val panel: View,
    private val sourceTitle: TextView?,
    private val panelTitle: TextView,
    private val drawPanelContents: (Canvas) -> Unit,
    private val sourceSurface: FloatingPanelSurface,
    private val panelSurface: FloatingPanelSurface,
    private val selectedAlpha: Float,
    private val selectedScale: Float,
) {
    private val panelAccessibility = panel.importantForAccessibility
    private val sourceTile = source as? SettingTileLayout
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Path()
    private val frame = RectF()
    private val touchTransform = Matrix()
    private var geometry: Geometry? = null
    private var ownsSource = true
    var progress = 0f
        private set

    private val contentsAlpha: Float
        get() = if (geometry != null) phase(progress, CONTENT_ENTER_START, CONTENT_ENTER_END) else progress

    val controlsVisible: Boolean
        get() = contentsAlpha >= 0.5f

    val hasMovingSurface: Boolean
        get() = geometry != null && progress > 0f && progress < 1f

    fun setSourceHint(hint: String, animateReplacement: Boolean) {
        sourceTile?.setPanelHint(hint, animateReplacement)
    }

    fun leaveSourceToNextPanel() {
        ownsSource = false
    }

    fun isOutsideMovingSurface(event: MotionEvent): Boolean {
        val layout = geometry ?: return false
        if (!hasMovingSurface) return false
        layout.currentBounds()
        return !frame.contains(event.x, event.y)
    }

    fun mapTouch(event: MotionEvent): MotionEvent? {
        val layout = geometry ?: return null
        if (!controlsVisible || !hasMovingSurface) return null
        layout.currentBounds()
        val end = layout.panelBounds
        val scale = panelContentScale(end)
        touchTransform.setTranslate(-contentLeft(end.width() * scale), -layout.panelContentTop(scale))
        touchTransform.postScale(1f / scale, 1f / scale)
        touchTransform.postTranslate(end.left, end.top)
        return MotionEvent.obtain(event).apply { transform(touchTransform) }
    }

    fun measure(spatial: Boolean): Boolean {
        geometry = if (spatial) source.withoutScale(::captureGeometry) else null
        return geometry != null
    }

    fun isScrollableHintAt(x: Float, y: Float): Boolean {
        if (progress != 1f || panel.boundsIn(overlay).contains(x, y)) return false
        val hint = sourceTile?.scrollableHint ?: return false
        val visible = Rect()
        if (!hint.getGlobalVisibleRect(visible)) return false
        val origin = overlay.boundsIn(overlay.rootView)
        return visible.contains((x + origin.left).toInt(), (y + origin.top).toInt())
    }

    fun apply(progress: Float, allowHintScroll: Boolean = true) {
        this.progress = progress.coerceIn(0f, 1f)
        val spatial = geometry != null
        val moving = spatial && this.progress > 0f && this.progress < 1f
        if (ownsSource) {
            val tile = sourceTile
            if (tile != null) {
                val originalOpacity = if (spatial && this.progress > 0f) 0f
                    else 1f - phase(this.progress, 0f, HINT_SWAP_POINT)
                // The opaque moving panel covers the stationary hint wherever they overlap.
                val hintOpacity = if (spatial) 1f - originalOpacity
                    else phase(this.progress, HINT_SWAP_POINT, 1f)
                val scrollAllowed = allowHintScroll && this.progress == 1f && !overlay.closing
                tile.showPanelHint(originalOpacity, hintOpacity, scrollAllowed)
                source.alpha = 1f
                source.scaleX = 1f
                source.scaleY = 1f
            } else {
                val selection = if (moving) phase(this.progress, 0.55f, 1f) else 1f
                val selected = this.progress > 0f
                val scale = if (selected) mix(1f, selectedScale, selection) else 1f
                source.alpha = if (selected) selectedAlpha * selection else 1f
                source.scaleX = scale
                source.scaleY = scale
            }
        }
        panelTitle.alpha = if (moving && geometry?.title != null) 0f else 1f
        panel.alpha = contentsAlpha
        panel.importantForAccessibility = if (controlsVisible && !overlay.closing) panelAccessibility else
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        overlay.invalidate()
    }

    fun release() {
        geometry = null
        if (ownsSource) source.animate().cancel()
        apply(0f)
        panel.alpha = 1f
        panel.importantForAccessibility = panelAccessibility
    }

    fun draw(canvas: Canvas): Boolean {
        val layout = geometry ?: return false
        if (progress <= 0f || progress >= 1f) return false
        layout.currentBounds()
        val end = layout.panelBounds
        val radius = mix(sourceSurface.radius, panelSurface.radius, progress)
            .coerceAtMost(minOf(frame.width(), frame.height()) / 2f)
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.blendARGB(sourceSurface.fill, panelSurface.fill, progress)
        canvas.drawRoundRect(frame, radius, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = mix(sourceSurface.strokeWidth, panelSurface.strokeWidth, progress)
        paint.color = ColorUtils.blendARGB(sourceSurface.stroke, panelSurface.stroke, progress)
        val edge = paint.strokeWidth / 2f
        val strokeRadius = (radius - edge).coerceAtLeast(0f)
        canvas.drawRoundRect(
            frame.left + edge, frame.top + edge, frame.right - edge, frame.bottom - edge,
            strokeRadius, strokeRadius, paint,
        )

        outline.rewind()
        outline.addRoundRect(frame, radius, radius, Path.Direction.CW)
        canvas.withClip(outline) {
            val leaving = 1f - phase(progress, CONTENT_EXIT_START, CONTENT_EXIT_END)
            if (leaving > 0f) {
                val scale = minOf(1f, frame.width() / source.width, frame.height() / source.height)
                val top = layout.title?.let {
                    val titleInset = it.source.y - layout.sourceBounds.top
                    it.baselineY(progress) - titleInset * scale
                } ?: frame.top
                val layer = saveLayerAlpha(frame, (leaving * 255).toInt())
                translate(contentLeft(source.width * scale), top)
                scale(scale, scale)
                drawPicture(layout.sourceContent)
                restoreToCount(layer)
            }
            val arriving = contentsAlpha
            if (arriving > 0f) {
                val scale = panelContentScale(end)
                val layer = saveLayerAlpha(frame, (arriving * 255).toInt())
                val inset = 6f * panel.resources.displayMetrics.density * (1f - arriving)
                translate(contentLeft(end.width() * scale), layout.panelContentTop(scale) + inset)
                scale(scale, scale)
                drawPanelContents(this)
                restoreToCount(layer)
            }
            layout.title?.draw(this, progress)
        }
        return true
    }

    private fun panelContentScale(end: RectF): Float = (frame.width() / end.width()).coerceAtMost(1f)

    private fun Geometry.panelContentTop(scale: Float): Float {
        val heading = title ?: return frame.top
        // The controls follow the shared title while its distance from the container edge changes.
        return heading.baselineY(progress) - (heading.target.y - panelBounds.top) * scale
    }

    private fun contentLeft(width: Float) =
        if (panel.layoutDirection == View.LAYOUT_DIRECTION_RTL) frame.right - width else frame.left

    private fun Geometry.currentBounds() {
        frame.left = mix(sourceBounds.left, panelBounds.left, progress)
        frame.top = mix(sourceBounds.top, panelBounds.top, progress)
        frame.right = mix(sourceBounds.right, panelBounds.right, progress)
        frame.bottom = mix(sourceBounds.bottom, panelBounds.bottom, progress)
    }

    private fun captureGeometry(): Geometry? {
        val tile = sourceTile ?: return null
        val visible = Rect()
        if (source.width <= 0 || source.height <= 0 || !source.getLocalVisibleRect(visible) ||
            visible.width() < source.width - 1 || visible.height() < source.height - 1
        ) return null
        val start = source.boundsIn(overlay)
        val end = panel.boundsIn(overlay)
        if (start.isEmpty || end.isEmpty || !RectF(0f, 0f, overlay.width.toFloat(), overlay.height.toFloat()).contains(start)) {
            return null
        }

        val title = sourceTitle?.let { SharedTitle.capture(it, panelTitle, overlay) }
        val savedTitleAlpha = sourceTitle?.alpha ?: 1f
        if (title != null) sourceTitle.alpha = 0f
        val content = try {
            source.recordPicture(tile::drawOriginalContents)
        } finally {
            sourceTitle?.alpha = savedTitleAlpha
        }
        return Geometry(start, end, content, title)
    }

    private data class Geometry(
        val sourceBounds: RectF,
        val panelBounds: RectF,
        val sourceContent: Picture,
        val title: SharedTitle?,
    )

    private data class SharedTitle(
        val picture: Picture,
        val source: Baseline,
        val target: Baseline,
        val sizeRatio: Float,
        val localX: Float,
        val localY: Float,
    ) {
        fun baselineY(progress: Float): Float = mix(source.y, target.y, progress)

        fun draw(canvas: Canvas, progress: Float) {
            canvas.withTranslation(mix(source.x, target.x, progress), baselineY(progress)) {
                val scale = mix(1f, sizeRatio, progress)
                scale(scale, scale)
                translate(-localX, -localY)
                drawPicture(picture)
            }
        }

        companion object {
            fun capture(source: TextView, target: TextView, overlay: View): SharedTitle? {
                if (source.text.toString() != target.text.toString() ||
                    !source.hasWholeLine() || !target.hasWholeLine() || source.textSize <= 0f
                ) return null
                val localX = source.leadingEdge()
                val localY = source.baseline.toFloat()
                val start = source.boundsIn(overlay)
                val end = target.boundsIn(overlay)
                return SharedTitle(
                    source.recordPicture(),
                    Baseline(start.left + localX, start.top + localY),
                    Baseline(end.left + target.leadingEdge(), end.top + target.baseline),
                    target.textSize / source.textSize,
                    localX,
                    localY,
                )
            }

            private fun TextView.hasWholeLine(): Boolean {
                val layout = layout ?: return false
                return layout.lineCount == 1 && layout.getEllipsisCount(0) == 0 &&
                    layout.getLineWidth(0) <= width - compoundPaddingLeft - compoundPaddingRight
            }

            private fun TextView.leadingEdge(): Float {
                val rtl = layout.getParagraphDirection(0) < 0
                val edge = if (rtl) layout.getLineRight(0) else layout.getLineLeft(0)
                return compoundPaddingLeft + edge - scrollX
            }
        }
    }

    private data class Baseline(val x: Float, val y: Float)

    private companion object {
        const val CONTENT_EXIT_START = 0.03f
        const val CONTENT_EXIT_END = 0.28f
        const val CONTENT_ENTER_START = 0.23f
        const val CONTENT_ENTER_END = 0.72f
        const val HINT_SWAP_POINT = 0.40f
    }
}

private fun View.recordPicture(render: (Canvas) -> Unit = ::draw): Picture = Picture().also { picture ->
    val canvas = picture.beginRecording(width, height)
    try {
        render(canvas)
    } finally {
        picture.endRecording()
    }
}

private fun View.boundsIn(container: View): RectF {
    val location = IntArray(2)
    val origin = IntArray(2)
    getLocationInWindow(location)
    container.getLocationInWindow(origin)
    val x = (location[0] - origin[0]).toFloat()
    val y = (location[1] - origin[1]).toFloat()
    return RectF(x, y, x + width, y + height)
}

private inline fun <T> View.withoutScale(block: () -> T): T {
    val x = scaleX
    val y = scaleY
    scaleX = 1f
    scaleY = 1f
    return try {
        block()
    } finally {
        scaleX = x
        scaleY = y
    }
}

private fun phase(progress: Float, start: Float, end: Float): Float =
    ((progress - start) / (end - start)).coerceIn(0f, 1f)

private fun mix(start: Float, end: Float, progress: Float): Float =
    start + (end - start) * progress
