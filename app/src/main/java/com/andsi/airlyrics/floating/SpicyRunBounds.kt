package com.andsi.airlyrics.floating

import android.graphics.Path
import android.graphics.RectF
import android.text.Layout

internal class SpicyRunBounds {
    private val selection = Path()
    private val rowClip = Path()
    private val bounds = RectF()

    fun measure(layout: Layout, row: Int, start: Int, end: Int): RectF {
        layout.getSelectionPath(start, end, selection)
        val path = if (layout.getLineForOffset(end) != row) {
            // At a soft wrap, selection includes padding on both rows.
            rowClip.rewind()
            rowClip.addRect(
                layout.getLineLeft(row), layout.getLineTop(row).toFloat(),
                layout.getLineRight(row), layout.getLineBottom(row).toFloat(),
                Path.Direction.CW,
            )
            rowClip.op(selection, Path.Op.INTERSECT)
            rowClip
        } else {
            selection
        }
        path.computeBounds(bounds, true)
        return bounds
    }
}
