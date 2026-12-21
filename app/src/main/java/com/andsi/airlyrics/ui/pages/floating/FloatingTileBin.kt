package com.andsi.airlyrics.ui.pages.floating

import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.children
import androidx.core.view.doOnPreDraw
import androidx.core.view.isEmpty
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.ui.components.AdaptiveGridLayout
import com.andsi.airlyrics.ui.components.GridColumnPolicy
import com.andsi.airlyrics.ui.components.SettingTileLayout
import com.andsi.airlyrics.ui.components.airIconView
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorTextMuted

internal class FloatingTileBin(
    private val scope: FloatingPageScope,
    private val root: FrameLayout,
) {
    private val host = scope.host
    private val tiles = linkedMapOf<FloatingPanelId, SettingTileLayout>()
    private val preferences = host.getSharedPreferences("floating_tile_layout", Context.MODE_PRIVATE)
    private val hideActions = mutableMapOf<SettingTileLayout, Int>()
    private val stored = linkedSetOf<FloatingPanelId>()
    private val button = TileBinButton(host)
    private val gap = host.dp(AirUiTokens.Layout.SettingGap)
    private val grid = AdaptiveGridLayout(
        host, 2, gap, gap,
        columnPolicy = GridColumnPolicy.Breakpoints(listOf(220)),
    )
    private val empty = TextView(host).apply {
        setText(R.string.ui_tile_trash_empty)
        setTextColor(host.colorTextMuted)
        textSize = AirUiTokens.TextSize.BodySmall
    }
    private val panel: FrameLayout = object : FrameLayout(host) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            isOpen && super.dispatchTouchEvent(event)
    }.apply {
        visibility = View.GONE
        setBackgroundColor(0x44000000)
        setOnClickListener { close() }
    }
    private lateinit var drag: TileDragLayer
    private lateinit var sections: List<Section>
    private data class Section(val title: View, val grid: AdaptiveGridLayout, val order: List<SettingTileLayout>)
    private val motion = TileBinMotion(root, panel, button)
    val isOpen get() = motion.isOpen

    fun register(id: FloatingPanelId, tile: SettingTileLayout) {
        tiles[id] = tile
    }

    fun install(page: View, list: LinearLayout) {
        sections = list.children.filterIsInstance<AdaptiveGridLayout>().map { group ->
            Section(
                list.getChildAt(list.indexOfChild(group) - 1), group,
                group.children.filterIsInstance<SettingTileLayout>().toList(),
            )
        }.toList()
        drag = TileDragLayer(scope, page, button, ::store)
        val size = host.dp(64)
        root.addView(
            button,
            FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END).apply {
                bottomMargin = gap
            },
        )
        panel.setPadding(0, 0, 0, size + gap)
        root.addView(drag)
        button.setOnClickListener { if (!drag.busy) open() }
        root.addView(panel)
        val ids = tiles.keys.associateBy { it.name }
        preferences.getString("order", null)?.split(',')?.mapNotNull(ids::get)?.forEach { id ->
            if (stored.add(id)) addStored(tiles.getValue(id))
        }
        updateSections()
        tiles.filterKeys { it !in stored }.values.forEach(::enableDrag)
    }

    private fun enableDrag(tile: SettingTileLayout) {
        tile.tileDrag = drag
        hideActions[tile] = ViewCompat.addAccessibilityAction(tile, host.getString(R.string.ui_tile_hide)) { _, _ ->
            if (drag.busy || isOpen || (scope.panelPresentation != null)) false
            else {
                store(tile)
                true
            }
        }
    }

    private fun updateSections() {
        sections.forEach { (title, group) ->
            group.isVisible = group.isNotEmpty()
            title.isVisible = group.isVisible
        }
        empty.isVisible = stored.isEmpty() && !isOpen
    }

    private fun save() {
        preferences.edit { putString("order", stored.joinToString(",") { it.name }) }
        updateSections()
    }

    private fun idOf(tile: SettingTileLayout) = tiles.entries.first { (_, view) -> view === tile }.key

    private fun store(tile: SettingTileLayout) {
        val id = idOf(tile)
        if (!stored.add(id)) return
        val positions = if (ValueAnimator.areAnimatorsEnabled()) {
            sections.asSequence().flatMap { (title, _, order) -> order + title }.filter { it.isShown && (it !== tile) }
                .associateWith { it.screenPosition() }
        } else emptyMap()
        addStored(tile)
        save()
        if (positions.isNotEmpty()) root.doOnPreDraw {
            positions.forEach { (view, old) ->
                if (!view.isShown) return@forEach
                val now = view.screenPosition()
                if (old.contentEquals(now)) return@forEach
                view.translationX += old[0] - now[0]
                view.translationY += old[1] - now[1]
                view.animate().translationX(0f).translationY(0f)
                    .setDuration(260).setInterpolator(EntranceMotion.ease).start()
            }
        }
    }

    private fun View.screenPosition() = IntArray(2).also { getLocationOnScreen(it) }

    private fun addStored(tile: SettingTileLayout) {
        ensureBubble()
        tile.tileDrag = null
        hideActions.remove(tile)?.let { ViewCompat.removeAccessibilityAction(tile, it) }
        (tile.parent as ViewGroup).removeView(tile)
        val cell = FrameLayout(host)
        cell.addView(tile, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val restore = host.airIconView(
            R.drawable.ic_air_undo, host.colorAccentText,
            host.getString(R.string.ui_tile_restore, tile.titleView.text),
        )
        restore.enableSoftPressFeedback()
        restore.isFocusable = true
        restore.setOnClickListener { restore(tile, cell) }
        val size = host.dp(48)
        cell.addView(restore, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END))
        grid.addView(cell)
    }

    private fun restore(tile: SettingTileLayout, cell: FrameLayout) {
        if (!isOpen || (scope.panelPresentation != null)) return
        val (_, home, order) = sections.first { tile in it.order }
        val index = order.asSequence().takeWhile { it !== tile }.count { it.parent === home }
        if (!stored.remove(idOf(tile))) return
        motion.returnTile(grid, cell, tile, last = stored.isEmpty())
        grid.removeView(cell)
        cell.removeView(tile)
        home.addView(tile, index)
        enableDrag(tile)
        save()
        if (stored.isEmpty()) close()
    }

    fun restorePanel() {
        if ((host.interactions.panel in stored) || (host.interactions.read("floating.bin") != null)) open()
    }

    private fun ensureBubble() {
        if (panel.isEmpty()) {
            val bubble = host.floatingFocusBubble(host.getString(R.string.ui_tile_trash), "", null, ::close) {
                addView(empty)
                addView(grid)
            }.view
            bubble.isClickable = true
            panel.addView(bubble)
        }
    }

    private fun open() {
        ensureBubble()
        empty.isVisible = stored.isEmpty()
        motion.expand()
        host.interactions.write("floating.bin") { putBoolean("open", true) }
        scope.setBackgroundBlockedByPanel(blocked = false)
        scope.panelBackCallback?.isEnabled = true
        panel.getChildAt(0).requestFocus()
    }

    private fun close() {
        if (!isOpen) return
        motion.collapse()
        host.interactions.remove("floating.bin")
        scope.setBackgroundBlockedByPanel(blocked = false)
        scope.panelBackCallback?.isEnabled = false
        button.requestFocus()
    }

    fun blockByPanel(blocked: Boolean) {
        panel.importantForAccessibility = if (blocked || !isOpen) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        panel.descendantFocusability = if (blocked || !isOpen) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_AFTER_DESCENDANTS
        button.isEnabled = !blocked && !isOpen
        button.importantForAccessibility = if (button.isEnabled) View.IMPORTANT_FOR_ACCESSIBILITY_YES
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun back(): Boolean {
        if (drag.busy) return drag.cancelHold()
        if (!isOpen) return false
        close()
        return true
    }

    fun onScroll() {
        if (::drag.isInitialized && !drag.busy && !isOpen) button.hideForScroll()
    }
}
