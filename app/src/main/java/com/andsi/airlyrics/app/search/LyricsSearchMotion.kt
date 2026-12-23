package com.andsi.airlyrics.app.search

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import com.andsi.airlyrics.design.tokens.EntranceMotion
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Picture
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageButton
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.withClip
import androidx.core.graphics.withSave
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.lyrics.search.LyricsCandidate
import kotlin.math.abs
import kotlin.math.roundToInt

private fun smoothStep(value: Float): Float {
    val clamped = value.coerceIn(0f, 1f)
    return clamped * clamped * (3f - (2f * clamped))
}

private fun segment(value: Float, start: Float, end: Float) = smoothStep((value - start) / (end - start))

// Motion Prompt #052 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#052
internal class LyricsSearchReveal(
    private val slot: FrameLayout,
    private val content: View,
    private val expandedBottomMargin: Int,
    private val durationMs: Long,
    private val slidePx: Float,
    private val alphaStart: Float = 0.2f,
) {
    private var progress = 0f
    private var expanded = false
    private var animator: ValueAnimator? = null
    private var measuredContentHeight = 0

    init {
        slot.clipChildren = true
        slot.clipToPadding = true
        settle()
        slot.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) = finish()
            },
        )
    }

    fun setExpanded(next: Boolean, animate: Boolean) {
        if (expanded == next) return
        expanded = next
        cancel()
        val width = (slot.width.takeIf { it > 0 } ?: (slot.parent as? View)?.width ?: 0) -
            slot.paddingLeft - slot.paddingRight
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || !slot.isAttachedToWindow || width <= 0) {
            progress = if (next) 1f else 0f
            settle()
            return
        }
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        measuredContentHeight = content.measuredHeight
        if (measuredContentHeight <= 0) {
            progress = if (next) 1f else 0f
            settle()
            return
        }
        content.layoutParams = (content.layoutParams as FrameLayout.LayoutParams).apply {
            height = measuredContentHeight
        }
        slot.visibility = View.VISIBLE
        slot.importantForAccessibility = if (next) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val target = if (next) 1f else 0f
        val distance = abs(target - progress)
        if (distance < 0.001f) {
            progress = target
            settle()
            return
        }
        val running = ValueAnimator.ofFloat(progress, target).apply {
            val fullDuration = if (next) durationMs else minOf(200L, durationMs)
            duration = (fullDuration * distance).roundToInt().toLong().coerceAtLeast(50L)
            interpolator = if (next) EntranceMotion.ease
                else PathInterpolator(0.4f, 0f, 1f, 1f)
            addUpdateListener { animation ->
                if (animator !== animation) return@addUpdateListener
                progress = animation.animatedValue as Float
                applyProgress()
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animator !== animation) return
                        animator = null
                        progress = target
                        settle()
                    }
                },
            )
        }
        animator = running
        applyProgress()
        running.start()
    }

    fun finish() {
        cancel()
        progress = if (expanded) 1f else 0f
        settle()
    }

    fun contentChanged() {
        if (animator == null) return
        val width = (slot.width.takeIf { it > 0 } ?: (slot.parent as? View)?.width ?: 0) -
            slot.paddingLeft - slot.paddingRight
        if (width <= 0) return
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        if (measuredContentHeight != content.measuredHeight) {
            measuredContentHeight = content.measuredHeight
            content.layoutParams = (content.layoutParams as FrameLayout.LayoutParams).apply {
                height = measuredContentHeight
            }
            applyProgress()
        }
    }

    fun prepareAnnouncement() {
        slot.visibility = View.VISIBLE
        slot.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    private fun applyProgress() {
        val params = slot.layoutParams as LinearLayout.LayoutParams
        val height = (measuredContentHeight * progress).roundToInt()
        val margin = (expandedBottomMargin * progress).roundToInt()
        if (params.height != height || params.bottomMargin != margin) {
            params.height = height
            params.bottomMargin = margin
            slot.layoutParams = params
        }
        val reveal = segment(progress, alphaStart, 1f)
        content.alpha = (reveal * 1.6f).coerceAtMost(1f)
        content.translationY = slidePx * (1f - reveal)
    }

    private fun settle() {
        val params = slot.layoutParams as LinearLayout.LayoutParams
        params.height = if (expanded) ViewGroup.LayoutParams.WRAP_CONTENT else 0
        params.bottomMargin = if (expanded) expandedBottomMargin else 0
        slot.layoutParams = params
        content.layoutParams = (content.layoutParams as FrameLayout.LayoutParams).apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        content.alpha = 1f
        content.translationY = 0f
        slot.visibility = if (expanded) View.VISIBLE else View.GONE
        slot.importantForAccessibility = if (expanded) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun cancel() {
        animator?.removeAllListeners()
        animator?.cancel()
        animator = null
    }
}

internal class LyricsSearchPreviewPanel(context: Context) : LinearLayout(context) {
    var blocksInteraction = false
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        blocksInteraction || super.onInterceptTouchEvent(event)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean =
        blocksInteraction || super.onTouchEvent(event)
}

internal data class SearchPreviewRowKey(val source: LyricsSearchSource, val id: String)

internal val LyricsCandidate.previewKey: SearchPreviewRowKey
    get() = SearchPreviewRowKey(source, id)

internal data class SearchPreviewAnchor(val row: View, val title: TextView)

internal enum class SearchPreviewInput(val durationMs: Long) {
    TOUCH(480), POINTER(320), KEYBOARD(240)
}

internal fun MotionEvent.previewInput(): SearchPreviewInput =
    if (isFromSource(InputDevice.SOURCE_MOUSE) || isFromSource(InputDevice.SOURCE_TOUCHPAD)) {
        SearchPreviewInput.POINTER
    } else {
        SearchPreviewInput.TOUCH
    }

internal class LyricsSearchBackButton(context: Context) : AppCompatImageButton(context) {
    var input = SearchPreviewInput.TOUCH
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) input = event.previewInput()
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) input = SearchPreviewInput.TOUCH
        return super.dispatchTouchEvent(event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        input = SearchPreviewInput.KEYBOARD
        return try {
            super.onKeyUp(keyCode, event)
        } finally {
            input = SearchPreviewInput.TOUCH
        }
    }

    override fun performClick(): Boolean = try {
        super.performClick()
    } finally {
        input = SearchPreviewInput.TOUCH
    }
}

internal class LyricsSearchSceneLayout(context: Context) : CoordinatorLayout(context) {
    var paneMotion: LyricsSearchPaneMotion? = null

    override fun dispatchDraw(canvas: Canvas) {
        val motion = paneMotion
        if (motion == null || !motion.isMoving) {
            super.dispatchDraw(canvas)
        } else {
            motion.draw(canvas) { super.dispatchDraw(canvas) }
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        paneMotion?.onLayout()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (oldWidth > 0 && oldHeight > 0) paneMotion?.finish()
    }

    fun capture(excluding: View? = null, currentFrame: Boolean = false): Picture {
        val alpha = excluding?.alpha ?: 1f
        excluding?.alpha = 0f
        val picture = Picture()
        val canvas = picture.beginRecording(width, height)
        try {
            if (currentFrame) dispatchDraw(canvas) else super.dispatchDraw(canvas)
        } finally {
            picture.endRecording()
            excluding?.alpha = alpha
        }
        return picture
    }

    fun boundsOf(view: View): RectF? {
        if (view.width <= 0 || view.height <= 0 || !view.isShown || !view.getLocalVisibleRect(Rect())) return null
        val origin = IntArray(2)
        val location = IntArray(2)
        getLocationInWindow(origin)
        view.getLocationInWindow(location)
        val left = (location[0] - origin[0]).toFloat()
        val top = (location[1] - origin[1]).toFloat()
        return RectF(left, top, left + view.width, top + view.height)
    }
}

// Motion Prompt #057 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#057
internal class LyricsSearchPaneMotion(
    private val scene: LyricsSearchSceneLayout,
    private val results: LyricsSourcePages,
    private val preview: LyricsSearchPreviewPanel,
    private val heading: TextView,
    private val backgroundColor: Int,
    private val onSettled: (Boolean) -> Unit,
) {
    private data class Pose(val position: Float, val resultsAlpha: Float, val previewAlpha: Float)

    private data class Element(
        val art: Picture,
        val source: RectF,
        val sourceClip: Rect,
        val textOrigin: PointF?,
        val textSize: Float,
        val sourceViewport: RectF,
        var destination: RectF? = null,
        var destinationViewport: RectF? = null,
    )

    private val curve = PathInterpolator(0.32f, 0.72f, 0f, 1f)
    private val elementBounds = RectF()
    private val elementClip = RectF()
    private var pose = RESTING_RESULTS
    private var resultsFrame: Picture? = null
    private var interruptedFrame: Picture? = null
    private var previewFrame: Picture? = null
    private var previewFrameExcludesHeading = false
    private var element: Element? = null
    private var returnAnchor: (() -> SearchPreviewAnchor?)? = null
    private var hiddenView: View? = null
    private var hiddenAlpha = 1f
    private var backOrigin: Pose? = null
    private var animationFrame: Runnable? = null
    private var awaitingLayout = false
    private var showPreview = false
    private var initialized = false
    private var prepared = false
    private var input = SearchPreviewInput.TOUCH
    private var reduced = false
    var isMoving = false
        private set

    fun prepareOpen(anchor: SearchPreviewAnchor?, previewTitle: String, input: SearchPreviewInput, sameRow: Boolean) {
        if (!ready()) return
        this.input = input
        reduced = !ValueAnimator.areAnimatorsEnabled()
        // If another candidate interrupts a return, its first frame must start at the currently drawn scene.
        if (isMoving && !sameRow) {
            interruptedFrame = scene.capture(currentFrame = true)
            hide(null)
            resultsFrame = scene.capture()
            pose = RESTING_RESULTS
            element = null
        } else if (!isMoving || element == null) {
            val row = anchor?.row
            val title = anchor?.title?.takeIf {
                !reduced && it.text.toString() == previewTitle && it.layout?.lineCount == 1 &&
                    it.getLocalVisibleRect(Rect())
            }
            val subject = if (reduced) null else title ?: row
            element = subject?.let { captureElement(it, title != null) }
            resultsFrame = scene.capture(excluding = subject.takeIf { element != null })
            if (!isMoving) pose = RESTING_RESULTS
        }
        stopClock()
        hide(null)
        backOrigin = null
        previewFrame = null
        prepared = true
    }

    fun prepareReturn(input: SearchPreviewInput) {
        if (!ready()) return
        this.input = input
        refreshMotionPreference()
        if (pose == RESTING_PREVIEW) element?.let(::measureDestination)
        stopClock()
        backOrigin = null
        // The preview view has to remain intact until its current layout has been captured.
        previewFrameExcludesHeading = !reduced && element?.textOrigin != null && element?.destination != null
        previewFrame = scene.capture(excluding = heading.takeIf { previewFrameExcludesHeading })
        prepared = true
    }

    fun show(previewSelected: Boolean, resultsAvailable: Boolean, anchor: (() -> SearchPreviewAnchor?)?) {
        val changed = showPreview != previewSelected
        showPreview = previewSelected
        results.blocksInteraction = previewSelected || !resultsAvailable
        preview.blocksInteraction = !previewSelected
        preview.importantForAccessibility = if (previewSelected) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        results.importantForAccessibility = if (results.blocksInteraction)
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (changed) {
            results.animate().cancel()
            results.alpha = 1f
            results.translationY = 0f
        }
        results.visibility = if (!previewSelected && resultsAvailable) View.VISIBLE else View.GONE
        preview.visibility = if (previewSelected) View.VISIBLE else View.GONE
        if (initialized && !changed) return
        initialized = true
        if (!prepared) {
            finish()
            return
        }
        prepared = false
        returnAnchor = anchor
        awaitingLayout = true
        isMoving = true
        scene.requestLayout()
        scene.invalidate()
    }

    fun onLayout() {
        if (!awaitingLayout) return
        awaitingLayout = false
        val shared = if (reduced) null else element
        shared?.let {
            if (showPreview) {
                measureDestination(shared)
                if (shared.textOrigin != null && shared.destination != null) hide(heading)
            } else if (shared.destination != null) {
                resolveReturn(shared)
            }
        }
        returnAnchor = null
        if (backOrigin == null) playTo(showPreview)
    }

    private fun measureDestination(shared: Element) {
        if (shared.textOrigin != null) {
            shared.destination = titleGeometry(heading)
            shared.destinationViewport = visibleBounds(heading)
        } else {
            shared.destination = scene.boundsOf(preview)
        }
    }

    private fun resolveReturn(shared: Element) {
        val anchor = returnAnchor?.invoke()
        val subject = if (shared.textOrigin != null) anchor?.title else anchor?.row
        val current = when (subject) {
            null -> null
            is TextView -> titleGeometry(subject)
            else -> scene.boundsOf(subject)
        }
        if (current != null) {
            shared.source.set(current)
            if (shared.textOrigin != null && subject != null) {
                visibleBounds(subject)?.let(shared.sourceViewport::set)
            }
            hide(subject)
        } else {
            // A removed or scrolled-off result has no destination for the shared element.
            reduced = true
        }
    }

    fun beginBack() {
        if (!showPreview || !ready()) return
        refreshMotionPreference()
        if (pose == RESTING_PREVIEW) element?.let(::measureDestination)
        stopClock()
        backOrigin = pose
        isMoving = true
    }

    fun updateBack(progress: Float) {
        val origin = backOrigin ?: return
        pose = interpolate(origin, previewSelected = false, fraction = progress.coerceIn(0f, 1f))
        if (!reduced && element?.textOrigin != null && element?.destination != null) {
            hide(heading.takeUnless { pose == RESTING_PREVIEW })
        }
        scene.invalidate()
    }

    fun cancelBack() {
        if (backOrigin == null) return
        backOrigin = null
        playTo(previewSelected = true)
    }

    fun finish() {
        settle()
        element = null
        resultsFrame = null
        previewFrame = null
    }

    fun draw(canvas: Canvas, drawLive: () -> Unit) {
        if (showPreview && pose == RESTING_PREVIEW) {
            drawLive()
            return
        }
        canvas.withClip(0, 0, scene.width, scene.height) {
            val shared = element
            drawLayer(canvas, pose.resultsAlpha) {
                // Returning makes the form visible before AppBarLayout restores its collapsed offset.
                if (showPreview || awaitingLayout) {
                    (interruptedFrame ?: resultsFrame)?.let(canvas::drawPicture)
                    if (reduced && shared != null) {
                        drawArt(canvas, shared, shared.source, 1f, shared.sourceViewport)
                    }
                } else drawLive()
            }
            val destination = shared?.destination
            if (shared != null && destination != null) {
                elementBounds.interpolate(shared.source, destination, pose.position)
                if (shared.textOrigin == null && !reduced && pose.previewAlpha < 1f && pose.position > 0f) {
                    // Keep the expanding surface opaque while its contents appear.
                    withClip(elementBounds) { drawColor(backgroundColor) }
                }
            }
            drawLayer(canvas, pose.previewAlpha) {
                if (showPreview) drawLive() else previewFrame?.let(canvas::drawPicture)
            }
            if (shared != null) {
                when {
                    reduced -> if (!showPreview && previewFrameExcludesHeading && destination != null) {
                        drawArt(canvas, shared, destination, pose.previewAlpha, shared.destinationViewport)
                    }
                    destination == null -> if (showPreview) drawArt(canvas, shared, shared.source, pose.resultsAlpha)
                    shared.textOrigin != null -> {
                        val viewport = shared.destinationViewport
                        viewport?.let { elementClip.interpolate(shared.sourceViewport, it, pose.position) }
                        drawArt(canvas, shared, elementBounds, 1f, elementClip.takeIf { viewport != null })
                    }
                    else -> drawArt(canvas, shared, elementBounds, pose.resultsAlpha)
                }
            }
        }
    }

    private fun RectF.interpolate(start: RectF, end: RectF, position: Float) {
        left = mix(start.left, end.left, position)
        top = mix(start.top, end.top, position)
        right = mix(start.right, end.right, position)
        bottom = mix(start.bottom, end.bottom, position)
    }

    private fun drawArt(canvas: Canvas, shared: Element, bounds: RectF, alpha: Float, viewport: RectF? = null) {
        drawLayer(canvas, alpha) {
            canvas.withSave {
                val textOrigin = shared.textOrigin
                if (textOrigin != null) {
                    viewport?.let { clipRect(it) }
                    val scale = bounds.height() / shared.textSize
                    translate(bounds.left, bounds.bottom)
                    scale(scale, scale)
                    translate(-textOrigin.x, -textOrigin.y)
                } else {
                    clipRect(bounds)
                    translate(bounds.left, bounds.top)
                    clipRect(shared.sourceClip)
                }
                drawPicture(shared.art)
            }
        }
    }

    private inline fun drawLayer(canvas: Canvas, alpha: Float, draw: () -> Unit) {
        if (alpha <= 0f) return
        if (alpha >= 1f) {
            draw()
        } else {
            val save = canvas.saveLayerAlpha(
                0f, 0f, scene.width.toFloat(), scene.height.toFloat(),
                (alpha * 255f).roundToInt(),
            )
            draw()
            canvas.restoreToCount(save)
        }
    }

    private fun captureElement(subject: View, isTitle: Boolean): Element? {
        val surface = scene.boundsOf(subject) ?: return null
        val clip = Rect()
        if (!subject.getLocalVisibleRect(clip)) return null
        val bounds = if (isTitle) titleGeometry(subject as TextView) ?: return null else surface
        val picture = Picture()
        val canvas = picture.beginRecording(subject.width, subject.height)
        try {
            subject.draw(canvas)
        } finally {
            picture.endRecording()
        }
        val label = (subject as? TextView).takeIf { isTitle }
        val textOrigin = label?.let { PointF(it.totalPaddingLeft + it.layout.getLineLeft(0), it.baseline.toFloat()) }
        return Element(picture, bounds, clip, textOrigin, label?.textSize ?: 0f, surface.clippedBy(clip))
    }

    private fun RectF.clippedBy(localClip: Rect) =
        RectF(left + localClip.left, top + localClip.top, left + localClip.right, top + localClip.bottom)

    private fun visibleBounds(view: View): RectF? {
        val bounds = scene.boundsOf(view) ?: return null
        val localClip = Rect()
        return if (view.getLocalVisibleRect(localClip)) bounds.clippedBy(localClip) else null
    }

    private fun titleGeometry(label: TextView): RectF? {
        val bounds = scene.boundsOf(label) ?: return null
        val layout = label.layout ?: return null
        val left = bounds.left + label.totalPaddingLeft + layout.getLineLeft(0)
        val baseline = bounds.top + label.baseline
        return RectF(left, baseline - label.textSize, left + layout.getLineWidth(0), baseline)
    }

    private fun refreshMotionPreference() {
        reduced = !ValueAnimator.areAnimatorsEnabled()
        if (reduced) hide(null)
    }

    private fun ready() = initialized && scene.isAttachedToWindow && scene.width > 0 && scene.height > 0

    private fun hide(view: View?) {
        if (hiddenView === view) return
        hiddenView?.alpha = hiddenAlpha
        hiddenView = view
        if (view != null) {
            hiddenAlpha = view.alpha
            view.alpha = 0f
        }
    }

    private fun playTo(previewSelected: Boolean) {
        stopClock()
        val start = pose
        val target = if (previewSelected) RESTING_PREVIEW else RESTING_RESULTS
        if (start == target) {
            settle()
            return
        }
        val canMove = !reduced && element?.destination != null
        val milliseconds = if (canMove) {
            (input.durationMs * abs(target.position - start.position)).roundToInt().coerceAtLeast(50)
        } else 150
        val startTime = SystemClock.uptimeMillis()
        val frame = object : Runnable {
            override fun run() {
                if (animationFrame !== this) return
                val elapsed = ((SystemClock.uptimeMillis() - startTime).toFloat() / milliseconds).coerceAtMost(1f)
                if (elapsed >= 1f) {
                    settle()
                } else {
                    pose = interpolate(start, previewSelected, if (canMove) curve.getInterpolation(elapsed) else elapsed)
                    scene.invalidate()
                    scene.postOnAnimation(this)
                }
            }
        }
        animationFrame = frame
        scene.postOnAnimation(frame)
    }

    private fun interpolate(start: Pose, previewSelected: Boolean, fraction: Float): Pose {
        val (position, resultsAlpha, previewAlpha) = if (previewSelected) RESTING_PREVIEW else RESTING_RESULTS
        val spatial = !reduced && element?.destination != null
        val exiting = segment(fraction, 0f, if (spatial) 0.3f else 0.5f)
        val entering = segment(fraction, 0.5f, if (spatial) 0.90f else 1f)
        return Pose(
            mix(start.position, position, fraction),
            mix(start.resultsAlpha, resultsAlpha, if (previewSelected) exiting else entering),
            mix(start.previewAlpha, previewAlpha, if (previewSelected) entering else exiting),
        )
    }

    private fun settle() {
        stopClock()
        awaitingLayout = false
        prepared = false
        backOrigin = null
        returnAnchor = null
        hide(null)
        pose = if (showPreview) RESTING_PREVIEW else RESTING_RESULTS
        isMoving = false
        interruptedFrame = null
        previewFrame = null
        previewFrameExcludesHeading = false
        if (!showPreview) {
            resultsFrame = null
            element = null
        }
        scene.invalidate()
        onSettled(showPreview)
    }

    private fun stopClock() {
        animationFrame?.let(scene::removeCallbacks)
        animationFrame = null
    }

    private companion object {
        val RESTING_RESULTS = Pose(0f, 1f, 0f)
        val RESTING_PREVIEW = Pose(1f, 0f, 1f)
        fun mix(start: Float, end: Float, value: Float) = start + (end - start) * value
    }
}
