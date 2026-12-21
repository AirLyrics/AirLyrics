package com.andsi.airlyrics.ui.pages.floating

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.graphics.withSave
import androidx.core.view.children
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import com.andsi.airlyrics.design.tokens.EntranceMotion
import kotlin.math.abs

internal class TileBinMotion(
    private val root: ViewGroup,
    private val panel: ViewGroup,
    private val button: TileBinButton,
) {
    var isOpen = false
        private set
    private var progress = 0f
    private var resize: ValueAnimator? = null
    private var transition: ValueAnimator? = null
    private val horizontal = OvershootInterpolator(.9f)
    private val vertical = OvershootInterpolator(1.35f)
    private val bubble get() = panel.getChildAt(0) as ViewGroup

    init {
        root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            val resized = ((r - l) != (oldR - oldL)) || ((b - t) != (oldB - oldT))
            if (resized) {
                resize?.cancel()
                if (transition != null) settle()
            }
        }
        panel.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    if (isOpen) {
                        button.present(active = true, animate = false)
                        button.setLid(raised = true)
                    }
                }

                override fun onViewDetachedFromWindow(view: View) {
                    resize?.end()
                    if (transition != null) settle()
                }
            },
        )
    }

    fun expand() {
        panel.isVisible = true
        bubble.minimumHeight = 0
        move(open = true)
    }

    fun collapse() = move(open = false)

    private fun move(open: Boolean) {
        resize?.end()
        isOpen = open
        button.present(active = open)
        button.setLid(raised = open)
        val end = if (open) 1f else 0f
        val distance = abs(end - progress)
        if (!ValueAnimator.areAnimatorsEnabled() || !root.isLaidOut || (distance == 0f)) {
            settle()
            return
        }
        cancelTransition()
        render(progress)
        transition = ValueAnimator.ofFloat(progress, end).apply {
            duration = ((if (open) 285 else 225) * distance).toLong().coerceAtLeast(1)
            interpolator = if (open) LinearInterpolator() else DecelerateInterpolator(1.2f)
            addUpdateListener { render(it.animatedValue as Float) }
            doOnEnd {
                transition = null
                panel.isVisible = isOpen
            }
            start()
        }
    }

    private fun cancelTransition() {
        transition?.apply {
            removeAllListeners()
            cancel()
        }
        transition = null
    }

    private fun settle() {
        cancelTransition()
        render(if (isOpen) 1f else 0f)
        panel.isVisible = isOpen
    }

    private fun render(fraction: Float) {
        progress = fraction
        val unfold = ((fraction - .12f) / .88f).coerceIn(0f, 1f)
        val widthProgress = horizontal.getInterpolation(unfold)
        val heightProgress = vertical.getInterpolation(unfold)
        panel.alpha = (unfold * 2.5f).coerceAtMost(1f)
        val sheet = bubble
        sheet.scaleX = .16f + (.84f * widthProgress)
        sheet.scaleY = .1f + (.9f * heightProgress)
        val dx = (button.left - sheet.left) + ((button.width - sheet.width) / 2f)
        val dy = (button.top - sheet.top) + ((button.height - sheet.height) / 2f)
        sheet.translationX = dx * (1f - widthProgress)
        sheet.translationY = dy * (1f - heightProgress)
        sheet.rotation = -5f * (1f - widthProgress)
        sheet.alpha = (unfold * 3f).coerceAtMost(1f)
        val contents = ((unfold - .1f) * 2.5f).coerceIn(0f, 1f)
        for (i in 0 until sheet.childCount) sheet.getChildAt(i).alpha = contents
    }

    fun returnTile(grid: ViewGroup, cell: View, tile: View, last: Boolean) {
        if (!ValueAnimator.areAnimatorsEnabled() || !cell.isLaidOut) return
        val previousHeight = bubble.height
        if (last) bubble.minimumHeight = previousHeight
        val origin = tile.boundsInRoot()
        val others = grid.children.filter { (it !== cell) && it.getLocalVisibleRect(Rect()) }
            .associateWith { it.boundsInRoot() }
        resize?.end()
        val copy = object : View(root.context) {
            override fun onDraw(canvas: Canvas) {
                if (tile.width == 0 || tile.height == 0) return
                canvas.withSave {
                    scale(origin.width().toFloat() / tile.width, origin.height().toFloat() / tile.height)
                    tile.draw(this)
                }
            }
        }
        copy.layout(origin.left, origin.top, origin.right, origin.bottom)
        root.overlay.add(copy)
        root.doOnPreDraw {
            if (!last) shrinkToGrid(grid, previousHeight)
            others.forEach { (view, before) ->
                if (view.parent !== grid) return@forEach
                val after = view.boundsInRoot()
                if (before == after) return@forEach
                val changesRow = abs(before.top - after.top) > view.height / 2
                if (changesRow && (before.left != after.left)) {
                    val direction = if (grid.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
                    view.translationX = direction * view.width
                    view.translationY = 0f
                    view.alpha = 0f
                } else {
                    view.translationX += before.left - after.left
                    view.translationY += before.top - after.top
                }
                view.animate().translationX(0f).translationY(0f).alpha(1f)
                    .setDuration(245).setInterpolator(horizontal).start()
            }
            val destination = tile.boundsInRoot()
            val visible = last && tile.getLocalVisibleRect(Rect())
            val dx = if (visible) destination.exactCenterX() - origin.exactCenterX() else origin.width() * .22f
            val dy = if (visible) destination.exactCenterY() - origin.exactCenterY() else -origin.height() * .4f
            val endScale = if (visible) destination.width().toFloat() / origin.width() else .18f
            copy.animate().translationX(dx).translationY(dy).rotation(if (visible) 0f else -14f)
                .scaleX(endScale).scaleY(if (visible) 1f else .12f).alpha(0f)
                .setInterpolator(EntranceMotion.ease).setDuration(if (visible) 275 else 205)
                .withEndAction { root.overlay.remove(copy) }.start()
        }
    }

    private fun shrinkToGrid(grid: ViewGroup, previousHeight: Int) {
        val sheet = bubble
        if (!isOpen || (previousHeight <= sheet.height)) return
        val top = sheet.top
        val bottom = sheet.bottom
        val extra = previousHeight - sheet.height
        // Keep the outgoing row inside each viewport until its tiles reach their new positions.
        val viewports = generateSequence<View>(grid) { it.parent as? View }
            .takeWhile { it !== sheet }.associateWith { it.bottom }
        fun applyHeight(delta: Int) {
            sheet.top = top - delta / 2
            sheet.bottom = bottom + (delta - delta / 2)
            viewports.forEach { (view, edge) -> view.bottom = edge + delta }
        }
        applyHeight(extra)
        resize = ValueAnimator.ofInt(extra, 0).apply {
            duration = 245
            interpolator = EntranceMotion.ease
            addUpdateListener { applyHeight(it.animatedValue as Int) }
            doOnEnd { resize = null }
            start()
        }
    }

    private fun View.boundsInRoot(): Rect {
        val position = IntArray(2)
        getLocationOnScreen(position)
        val base = IntArray(2)
        root.getLocationOnScreen(base)
        return Rect(0, 0, width, height).apply {
            offset(position[0] - base[0], position[1] - base[1])
        }
    }
}
