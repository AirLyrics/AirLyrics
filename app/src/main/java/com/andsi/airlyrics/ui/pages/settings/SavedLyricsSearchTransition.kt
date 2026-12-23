package com.andsi.airlyrics.ui.pages.settings

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import androidx.annotation.ColorInt
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.marginBottom
import androidx.core.view.marginTop
import com.andsi.airlyrics.ui.model.MainUiHost
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private const val SEARCH_ICON_CANVAS_DP = 24f

@SuppressLint("ViewConstructor")
internal class SavedLyricsSearchIconView(
    context: MainUiHost,
    @ColorInt color: Int,
    initiallyClose: Boolean,
) : View(context) {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ringBounds = RectF()
    private var morphProgress = if (initiallyClose) 1f else 0f

    var transitionMillis = 360L
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            transitionMillis = if (event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                event.isFromSource(InputDevice.SOURCE_TOUCHPAD)
            ) 240L else 360L
        }
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) transitionMillis = 360L
        return super.dispatchTouchEvent(event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        transitionMillis = 180L
        return try {
            super.onKeyUp(keyCode, event)
        } finally {
            transitionMillis = 360L
        }
    }

    override fun performClick(): Boolean = try {
        super.performClick()
    } finally {
        transitionMillis = 360L
    }

    internal fun setMorphProgress(progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        if (morphProgress == clamped) return
        morphProgress = clamped
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val density = resources.displayMetrics.density
        val desiredIconSize = SEARCH_ICON_CANVAS_DP * density
        val fit = min(1f, min(width, height) / desiredIconSize)
        val drawingScale = density * fit
        val drawnSize = SEARCH_ICON_CANVAS_DP * drawingScale

        canvas.withTranslation((width - drawnSize) / 2f, (height - drawnSize) / 2f) {
            scale(drawingScale, drawingScale)

            val progress = morphProgress

            val ringCollapse = smoothSegment(progress, 0.06f, 0.66f)
            val ringAlpha = 1f - smoothSegment(progress, 0.40f, 0.70f)
            if (ringAlpha > 0.001f && ringCollapse < 0.999f) {
                strokePaint.strokeWidth = lerp(
                    start = 1.95f,
                    end = 1.05f,
                    fraction = smoothSegment(progress, 0f, 0.54f),
                )
                strokePaint.alpha = (255f * ringAlpha).roundToInt()
                ringBounds.set(4.2f, 4.2f, 15.4f, 15.4f)
                drawArc(
                    ringBounds,
                    45f,
                    360f * (1f - ringCollapse),
                    false,
                    strokePaint,
                )
            }

            val primaryLine = smoothSegment(progress, 0.06f, 0.76f)
            strokePaint.strokeWidth = 1.95f
            strokePaint.alpha = 255
            drawLine(
                lerp(13.9f, 6.65f, primaryLine),
                lerp(13.9f, 6.65f, primaryLine),
                lerp(19.35f, 17.35f, primaryLine),
                lerp(19.35f, 17.35f, primaryLine),
                strokePaint,
            )

            val secondaryLine = smoothSegment(progress, 0.48f, 0.94f)
            if (secondaryLine > 0.001f) {
                strokePaint.alpha = (
                    255f * smoothSegment(progress, 0.50f, 0.70f)
                ).roundToInt()
                drawLine(
                    lerp(12f, 17.35f, secondaryLine),
                    lerp(12f, 6.65f, secondaryLine),
                    lerp(12f, 6.65f, secondaryLine),
                    lerp(12f, 17.35f, secondaryLine),
                    strokePaint,
                )
            }

        }
    }
}

internal class SavedLyricsSearchBar(context: Context) : LinearLayout(context) {
    var drawsInTransition = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun draw(canvas: Canvas) {
        if (!drawsInTransition) super.draw(canvas)
    }

    fun drawContents(canvas: Canvas) = super.dispatchDraw(canvas)

    fun captureContents(): Picture = Picture().apply {
        val canvas = beginRecording(this@SavedLyricsSearchBar.width, this@SavedLyricsSearchBar.height)
        try {
            drawContents(canvas)
        } finally {
            endRecording()
        }
    }
}

internal class SavedLyricsSearchTransition(
    private val container: LinearLayout,
    private val header: View,
    private val icon: SavedLyricsSearchIconView,
    private val searchBar: SavedLyricsSearchBar,
    private val results: View,
    initiallyExpanded: Boolean,
) {
    private val clock = SavedLyricsSearchClock(container)
    private val curve = PathInterpolator(0.32f, 0.72f, 0f, 1f)
    private val sourceBounds = Rect()
    private val barBounds = Rect()
    private val shape = requireNotNull(searchBar.background.constantState).newDrawable(container.resources).mutate()
    private var outgoingContents: Picture? = null
    private var nextLayout: OneShotPreDrawListener? = null
    private var targetExpanded = initiallyExpanded
    private var position = if (initiallyExpanded) 1f else 0f
    private var contentOpacity = position
    private var reducedMotion = false
    private var hasOverlay = false
    private var onSettled: (() -> Unit)? = null
    private val isMoving: Boolean get() = hasOverlay

    private val overlay = object : Drawable() {
        override fun draw(canvas: Canvas) {
            if (position <= 0f || barBounds.isEmpty) return
            if (reducedMotion) {
                shape.bounds = barBounds
                shape.alpha = (255f * position).roundToInt()
            } else {
                shape.setBounds(
                    lerp(sourceBounds.left.toFloat(), barBounds.left.toFloat(), position).roundToInt(),
                    lerp(sourceBounds.top.toFloat(), barBounds.top.toFloat(), position).roundToInt().coerceAtLeast(barBounds.top),
                    lerp(sourceBounds.right.toFloat(), barBounds.right.toFloat(), position).roundToInt(),
                    lerp(sourceBounds.bottom.toFloat(), barBounds.bottom.toFloat(), position).roundToInt(),
                )
                shape.alpha = 255
            }
            val field = shape.bounds
            if (field.isEmpty) return
            val contentFit = smoothSegment(field.height().toFloat(), barBounds.height() * 0.5f, barBounds.height() * 0.8f)
            val fieldOpacity = contentOpacity * contentFit
            canvas.withClip(0, barBounds.top, container.width, container.height) {
                shape.draw(this)
                if (fieldOpacity > 0f && clipRect(field)) {
                    val layer = saveLayerAlpha(
                        field.left.toFloat(), field.top.toFloat(), field.right.toFloat(), field.bottom.toFloat(),
                        (255f * fieldOpacity).roundToInt(),
                    )
                    translate(field.left.toFloat(), field.exactCenterY() - barBounds.height() * 0.5f)
                    if (targetExpanded) searchBar.drawContents(this) else outgoingContents?.let(::drawPicture)
                    restoreToCount(layer)
                }
            }
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    init {
        // A backgroundless layout can skip View.draw and its overlay on a software Canvas.
        container.setWillNotDraw(false)
        searchBar.visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
        container.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) = settle()
            },
        )
        container.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (isMoving && oldRight > oldLeft && right - left != oldRight - oldLeft) settle()
        }
    }

    fun setExpanded(expanded: Boolean, durationMs: Long, settled: (() -> Unit)? = null) {
        if (targetExpanded == expanded) return
        if (!expanded && searchBar.width > 0 && searchBar.height > 0) {
            readBarBounds()
            outgoingContents = searchBar.captureContents()
        }
        stop()
        targetExpanded = expanded
        onSettled = settled
        reducedMotion = !ValueAnimator.areAnimatorsEnabled()
        searchBar.visibility = if (expanded) View.VISIBLE else View.GONE
        if (!container.isAttachedToWindow || container.width <= 0 || icon.width <= 0 ||
            (position == targetPosition() && contentOpacity == targetPosition())
        ) {
            settle()
            return
        }

        searchBar.drawsInTransition = expanded
        // Keep the lower rows available as the opening field pushes the viewport down and clips it.
        val height = (container.height - container.paddingBottom - header.bottom - header.marginBottom)
            .takeIf { expanded && !reducedMotion && it > 0 }
        setResultsHeight(height)
        if (!hasOverlay) {
            overlay.setBounds(0, 0, container.width, container.height)
            container.overlay.add(overlay)
            hasOverlay = true
        }
        nextLayout = OneShotPreDrawListener.add(container) {
            nextLayout = null
            if (expanded) readBarBounds()
            if (barBounds.isEmpty) {
                settle()
            } else {
                sourceBounds.set(0, 0, icon.width, icon.height)
                container.offsetDescendantRectToMyCoords(icon, sourceBounds)
                overlay.setBounds(0, 0, container.width, container.height)
                animate(durationMs)
            }
        }
    }

    private fun animate(durationMs: Long) {
        val start = position
        val startOpacity = contentOpacity
        val end = targetPosition()
        val duration = if (reducedMotion) 150L else (durationMs * abs(end - start)).toLong().coerceAtLeast(48L)
        clock.play(
            duration, update = { fraction ->
                val travel = if (reducedMotion) fraction else curve.getInterpolation(fraction)
                position = lerp(start, end, travel)
                val reveal = when {
                    reducedMotion -> travel
                    targetExpanded -> smoothSegment(travel, 0.5f, 1f)
                    else -> smoothSegment(travel, 0f, 0.3f)
                }
                contentOpacity = lerp(startOpacity, end, reveal)
                icon.setMorphProgress(if (reducedMotion) end else position)
                val slot = barBounds.height() + searchBar.marginTop + searchBar.marginBottom
                results.translationY = if (reducedMotion) 0f else (position - end) * slot
                overlay.invalidateSelf()
            },
            end = ::settle,
        )
    }

    private fun readBarBounds() {
        barBounds.set(searchBar.left, searchBar.top, searchBar.right, searchBar.bottom)
    }

    private fun targetPosition() = if (targetExpanded) 1f else 0f

    private fun setResultsHeight(height: Int?) {
        val params = results.layoutParams as LinearLayout.LayoutParams
        val desiredHeight = height ?: 0
        val weight = if (height == null) 1f else 0f
        if (params.height == desiredHeight && params.weight == weight) return
        params.height = desiredHeight
        params.weight = weight
        results.layoutParams = params
    }

    private fun settle() {
        stop()
        position = targetPosition()
        contentOpacity = position
        icon.setMorphProgress(position)
        if (hasOverlay) {
            hasOverlay = false
            container.overlay.remove(overlay)
        }
        outgoingContents = null
        searchBar.drawsInTransition = false
        results.translationY = 0f
        setResultsHeight(null)
        val callback = onSettled
        onSettled = null
        callback?.invoke()
    }

    private fun stop() {
        nextLayout?.removeListener()
        nextLayout = null
        clock.stop()
    }
}

internal class SavedLyricsSearchClock(private val host: View) {
    private var frame: Runnable? = null
    val isRunning: Boolean get() = frame != null

    fun play(durationMs: Long, update: (Float) -> Unit, end: () -> Unit) {
        stop()
        val startedAt = SystemClock.uptimeMillis()
        val callback = object : Runnable {
            override fun run() {
                if (frame !== this) return
                val progress = ((SystemClock.uptimeMillis() - startedAt).toFloat() / durationMs).coerceAtMost(1f)
                update(progress)
                if (frame !== this) return
                if (progress < 1f) {
                    host.postOnAnimation(this)
                } else {
                    frame = null
                    end()
                }
            }
        }
        frame = callback
        update(0f)
        host.postOnAnimation(callback)
    }

    fun stop() {
        frame?.let(host::removeCallbacks)
        frame = null
    }
}

internal fun smoothSegment(value: Float, start: Float, end: Float): Float {
    val normalized = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return normalized * normalized * (3f - 2f * normalized)
}

private fun lerp(start: Float, end: Float, fraction: Float): Float = start + (end - start) * fraction
