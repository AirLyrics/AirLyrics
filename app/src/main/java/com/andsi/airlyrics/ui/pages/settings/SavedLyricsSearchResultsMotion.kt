package com.andsi.airlyrics.ui.pages.settings

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Picture
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ListView
import androidx.core.graphics.withClip
import androidx.core.view.OneShotPreDrawListener
import com.andsi.airlyrics.ui.model.LocalLyricsUiItem
import kotlin.math.abs
import kotlin.math.roundToInt

internal class SavedLyricsSearchResultsMotion(
    private val area: ViewGroup,
    private val list: ListView,
    private val adapter: SavedLyricsListAdapter,
) {
    private data class RowFrame(val top: Float, val opacity: Float)
    private data class MovingRow(val view: View, val key: String, val offset: Float, val opacity: Float)
    private data class FadingRow(
        val picture: Picture,
        val bounds: Rect,
        val top: Float,
        val clip: Rect,
        var opacity: Float,
    )

    private val clock = SavedLyricsSearchClock(list)
    private val curve = PathInterpolator(0.42f, 0f, 0.58f, 1f)
    private val movingRows = mutableListOf<MovingRow>()
    private var fadingRows = emptyMap<String, FadingRow>()
    private var nextLayout: OneShotPreDrawListener? = null
    private var incomingHint: View? = null
    private var overlayAttached = false
    val isActive: Boolean get() = (nextLayout != null) || clock.isRunning

    private val overlay = object : Drawable() {
        override fun draw(canvas: Canvas) {
            for ((picture, bounds, top, clip, opacity) in fadingRows.values) {
                if (opacity <= 0f) continue
                canvas.withClip(clip) {
                    val layer = saveLayerAlpha(
                        bounds.left.toFloat(), top, bounds.right.toFloat(), top + bounds.height(),
                        (255f * opacity).roundToInt(),
                    )
                    translate(bounds.left.toFloat(), top)
                    drawPicture(picture)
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
        area.setWillNotDraw(false)
        area.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val oldWidth = oldRight - oldLeft
            if (isActive && (oldWidth > 0) && (right - left != oldWidth)) finish()
        }
    }

    fun submit(items: List<LocalLyricsUiItem>, hint: View?) {
        if (adapter.items == items) return
        if (!list.isAttachedToWindow || list.width <= 0 || area.height <= 0) {
            finish()
            adapter.submit(items)
            return
        }

        val targetKeys = items.mapTo(HashSet(), LocalLyricsUiItem::selectionKey)
        val frames = HashMap<String, RowFrame>()
        val outgoing = linkedMapOf<String, FadingRow>()
        fadingRows.forEach { (key, row) ->
            frames[key] = RowFrame(row.top, row.opacity)
            if (key !in targetKeys && row.opacity > 0f) outgoing[key] = row
        }
        val viewport = boundsInArea(list)
        for ((key, view) in adapter.attachedItems(list)) {
            val bounds = boundsInArea(view)
            val top = bounds.top + view.translationY
            if (top >= viewport.bottom || top + bounds.height() <= viewport.top) continue
            frames[key] = RowFrame(top, view.alpha)
            if (key !in targetKeys && view.alpha > 0f && view.width > 0 && view.height > 0) {
                outgoing[key] = FadingRow(capture(view), bounds, top, viewport, view.alpha)
            }
        }

        finish()
        adapter.submit(items)
        fadingRows = outgoing
        incomingHint = hint?.also { it.alpha = 0f }
        val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
        nextLayout = OneShotPreDrawListener.add(area) {
            nextLayout = null
            for ((key, view) in adapter.attachedItems(list)) {
                val from = frames[key]
                val offset = if (from != null && !reducedMotion) from.top - boundsInArea(view).top else 0f
                val opacity = from?.opacity ?: 0f
                if (abs(offset) > 0.5f || opacity < 1f) movingRows += MovingRow(view, key, offset, opacity)
            }
            if (movingRows.isEmpty() && fadingRows.isEmpty() && incomingHint == null) {
                finish()
            } else {
                if (fadingRows.isNotEmpty()) {
                    overlay.setBounds(0, 0, area.width, area.height)
                    area.overlay.add(overlay)
                    overlayAttached = true
                }
                animate(reducedMotion)
            }
        }
    }

    fun finish() {
        nextLayout?.removeListener()
        nextLayout = null
        clock.stop()
        for ((view) in movingRows) {
            view.translationY = 0f
            view.alpha = 1f
        }
        movingRows.clear()
        incomingHint?.alpha = 1f
        incomingHint = null
        if (overlayAttached) {
            area.overlay.remove(overlay)
            overlayAttached = false
        }
        fadingRows = emptyMap()
    }

    private fun animate(reducedMotion: Boolean) {
        val exitAlphas = fadingRows.mapValues { it.value.opacity }
        clock.play(
            if (reducedMotion) 150L else 230L,
            update = { progress ->
                val shift = curve.getInterpolation(progress)
                val arriving = smoothSegment(progress, 0.5f, 1f)
                val leaving = smoothSegment(progress, 0f, if (reducedMotion) 0.5f else 0.3f)
                for ((view, key, offset, opacity) in movingRows) {
                    if (adapter.keys.getOrNull(list.getPositionForView(view)) != key) continue
                    view.translationY = offset * (1f - shift)
                    view.alpha = opacity + (1f - opacity) * arriving
                }
                fadingRows.forEach { (key, row) -> row.opacity = exitAlphas.getValue(key) * (1f - leaving) }
                incomingHint?.alpha = arriving
                overlay.invalidateSelf()
            },
            end = ::finish,
        )
    }

    private fun boundsInArea(view: View) = Rect(0, 0, view.width, view.height).also {
        area.offsetDescendantRectToMyCoords(view, it)
    }

    private fun capture(view: View): Picture = Picture().apply {
        val canvas = beginRecording(view.width, view.height)
        try {
            view.draw(canvas)
        } finally {
            endRecording()
        }
    }
}
