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
import android.widget.ListView
import androidx.core.graphics.withClip
import androidx.core.view.OneShotPreDrawListener
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.ui.model.LocalLyricsUiItem
import kotlin.math.abs
import kotlin.math.roundToInt

internal class SavedLyricsSearchResultsMotion(
    private val area: ViewGroup,
    private val list: ListView,
    private val adapter: SavedLyricsListAdapter,
) {
    private data class RowFrame(val top: Float, val opacity: Float)
    private data class MovingRow(val view: View, val key: String, val offset: Float, val opacity: Float, val delay: Long)
    private data class FadingRow(
        val picture: Picture,
        val bounds: Rect,
        val top: Float,
        val clip: Rect,
        var opacity: Float,
    )

    private val clock = SavedLyricsSearchClock(list)
    private val curve = EntranceMotion.ease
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
            if (isActive && (oldWidth > 0) && ((right - left) != oldWidth)) finish()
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
            var added = 0
            for ((key, view) in adapter.attachedItems(list)) {
                val from = frames[key]
                val offset = when {
                    reducedMotion -> 0f
                    from != null -> from.top - boundsInArea(view).top
                    else -> 8f * list.resources.displayMetrics.density
                }
                val delay = if (from == null && !reducedMotion) EntranceMotion.stagger(added++) else 0L
                val opacity = from?.opacity ?: 0f
                if (abs(offset) > 0.5f || opacity < 1f) movingRows += MovingRow(view, key, offset, opacity, delay)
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
        val duration = if (reducedMotion) 150L else 230L + (movingRows.maxOfOrNull { it.delay } ?: 0L)
        clock.play(
            duration,
            update = { progress ->
                val time = if (reducedMotion) progress else progress * duration / 230f
                val arriving = smoothSegment(time, 0.5f, 1f)
                val leaving = smoothSegment(time, 0f, if (reducedMotion) 0.5f else 0.3f)
                for ((view, key, offset, opacity, delay) in movingRows) {
                    if (adapter.keys.getOrNull(list.getPositionForView(view)) != key) continue
                    val local = (time - delay / 230f).coerceIn(0f, 1f)
                    view.translationY = offset * (1f - curve.getInterpolation(local))
                    view.alpha = opacity + (1f - opacity) * if (reducedMotion) arriving else smoothSegment(local, 0.12f, 0.72f)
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
