package com.andsi.airlyrics.ui.components

import android.animation.ValueAnimator
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.FrameLayout
import android.widget.ScrollView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.navigation.createBottomTabs
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdaptiveTextLayoutTest {
    private var controller: ActivityController<MainActivity>? = null

    @After fun tearDown() {
        controller?.close()
        RuntimeEnvironment.setFontScale(1f)
    }

    private fun host(): MainUiHost = Robolectric.buildActivity(MainActivity::class.java).setup()
        .also { controller = it }.get().graph.uiHost

    private fun layout(view: View, width: Int, height: Int = 0) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, if (height == 0) View.MeasureSpec.UNSPECIFIED else View.MeasureSpec.AT_MOST),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    @Test fun gridReflowsWithoutReplacingChildrenAndRestoresColumns() {
        val host = host()
        val grid = AdaptiveGridLayout(host, 2, host.dp(8), host.dp(8))
        val first = TextView(host).apply { text = "Restaurar configuración"; textSize = 18f }
        val second = TextView(host).apply { text = "Cancelar"; textSize = 18f }
        grid.addView(first)
        grid.addView(second)
        layout(grid, host.dp(240))
        assertEquals(1, grid.columns)
        assertTrue(first.bottom <= second.top)
        layout(grid, host.dp(800))
        assertEquals(2, grid.columns)
        assertSame(first, grid.getChildAt(0))
        assertEquals(first.height, second.height)
        grid.layoutDirection = View.LAYOUT_DIRECTION_RTL
        layout(grid, host.dp(800))
        assertTrue(first.left > second.left)
    }

    @Test fun headerKeepsCloseAtTopAndMovesWholeTextActionBelowTitle() {
        val host = host()
        val title = TextView(host).apply { text = "Tamaño de fuente de los subtítulos"; textSize = 24f }
        val action = TextView(host).apply { text = "Restaurar configuración"; textSize = 16f }
        val close = View(host).apply { layoutParams = ViewGroup.LayoutParams(host.dp(40), host.dp(40)) }
        val header = host.adaptiveHeader(title, action, close) as AdaptiveLabelValueLayout
        layout(header, host.dp(260))
        assertTrue(header.isStacked)
        assertTrue(action.top >= title.bottom)
        assertEquals(0, close.top)
        assertEquals(header.width, close.right)
        assertEquals(0, action.left)
        assertTrue(title.right <= close.left)
        assertEquals(0, title.layout.getEllipsisCount(title.lineCount - 1))
    }

    @Test fun fullStatusAndLocalizedLabelsStayReadableAtLargeFontScales() {
        val host = host()
        val labels = listOf("Font settings", "Configuración de subtítulos", "悬浮歌词显示设置", "懸浮歌詞顯示設定", "إعدادات كلمات الأغاني")
        for (scale in listOf(1f, 1.3f, 2f)) {
            RuntimeEnvironment.setFontScale(scale)
            for (width in listOf(320, 360, 600)) for (label in labels) {
                val row = settingRow(host, label, "Available · local word-by-word lyrics ".repeat(8)) as AdaptiveLabelValueLayout
                layout(row, host.dp(width))
                val value = row.valueView as TextView
                assertTrue(row.isStacked)
                assertTrue(row.labelView.bottom <= value.top)
                assertNull(value.ellipsize)
                assertTrue(value.right <= row.width)
                assertTrue(value.bottom <= row.height)
                assertEquals(0, value.left)
            }
        }
    }

    @Test fun productionStatusRowStacksOnlyBelowItsNaturalWidth() {
        val host = host()
        val row = settingRow(host, host.getString(R.string.ui_current_offset), host.getString(R.string.ui_no_offset)) as AdaptiveLabelValueLayout
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        row.measure(unspecified, unspecified)
        val natural = row.measuredWidth
        assertTrue(natural > 1)
        layout(row, natural + 1)
        assertFalse("Just above the natural width", row.isStacked)
        layout(row, natural - 1)
        assertTrue("Just below the natural width", row.isStacked)
        assertTrue(row.labelView.bottom <= row.valueView.top)
    }

    @Test fun expandingSummaryDoesNotClickParentAndBindingRestoresOnlyMatchingItem() {
        val host = host()
        var parentClicks = 0
        val state = mutableSetOf<String>()
        val text = TextView(host).apply { this.text = "A very long song name / 路径/".repeat(20); textSize = 18f }
        val summary = host.expandableText(text)
        val parent = LinearLayout(host).apply {
            addView(summary)
            setOnClickListener { parentClicks++ }
        }
        summary.bindExpansion(state, "first")
        layout(parent, host.dp(240))
        val collapsedHeight = summary.height
        val action = summary.getChildAt(1)
        assertEquals(View.VISIBLE, action.visibility)
        action.performClick()
        layout(parent, host.dp(240))
        assertTrue(summary.height > collapsedHeight)
        assertEquals(0, parentClicks)
        assertTrue("first" in state)
        summary.bindExpansion(state, "second")
        layout(parent, host.dp(240))
        assertEquals(2, text.maxLines)
        summary.bindExpansion(state, "first")
        layout(parent, host.dp(240))
        assertEquals(Int.MAX_VALUE, text.maxLines)
        text.text = "Short"
        layout(parent, host.dp(240))
        assertEquals(View.GONE, action.visibility)
    }

    @Test fun expandableTitleReversesHeightAndChevronFromTheVisibleFrame() {
        RuntimeEnvironment.setFontScale(1.7f)
        val host = host()
        val text = TextView(host).apply {
            this.text = "A long title with 歌詞 and several visible lines ".repeat(5)
            textSize = 18f
        }
        val summary = host.expandableText(text)
        val parent = LinearLayout(host).apply { addView(summary) }
        val activity = requireNotNull(controller)
        activity.get().setContentView(parent)
        activity.visible()
        val width = host.dp(320)
        layout(parent, width)
        val collapsed = summary.height
        val chevron = summary.getChildAt(1).apply { isFocusable = false }
        val durationScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        val originalScale = ValueAnimator.getDurationScale()
        durationScale.invoke(null, 1f)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            fun advance(count: Int) {
                repeat(count) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
                layout(parent, width)
            }

            assertTrue(chevron.performClick())
            advance(4)
            val midHeight = summary.height
            val midRotation = chevron.rotation
            assertTrue("Height ${summary.height}, underlying text ${text.height}", midHeight in (collapsed + 1) until text.height)
            assertTrue(midRotation in -89f..89f)
            assertTrue(chevron.performClick())
            assertEquals(midHeight, summary.height)
            assertEquals(midRotation, chevron.rotation, 0.001f)
            advance(16)
            assertEquals(collapsed, summary.height)
            assertEquals(90f, chevron.rotation, 0.001f)
            assertEquals(2, text.maxLines)

            assertTrue(chevron.performClick())
            advance(4)
            layout(parent, host.dp(360))
            assertEquals(Int.MAX_VALUE, text.maxLines)
            assertEquals(-90f, chevron.rotation, 0.001f)
            assertTrue(summary.height >= text.height)
        } finally {
            ShadowChoreographer.setPaused(false)
            durationScale.invoke(null, originalScale)
        }
    }

    @Test fun bottomNavigationGrowsInsteadOfClippingLargeLabels() {
        RuntimeEnvironment.setFontScale(2f)
        val host = host()
        val tabs = createBottomTabs(host)
        host.tabViews.values.forEach { it.text = "Configuración de subtítulos" }
        layout(tabs, host.dp(320))
        host.tabViews.values.forEach { label ->
            assertTrue(label.lineCount > 1)
            assertTrue(label.height >= label.layout.height + label.compoundPaddingTop + label.compoundPaddingBottom)
            assertTrue(label.width <= (label.parent as View).width)
        }
        assertTrue(tabs.height > host.dp(86))
    }

    @Test fun floatingPanelBoundsLongContentAndRetainsResetAndCloseActions() {
        RuntimeEnvironment.setFontScale(2f)
        val host = host()
        var resets = 0
        var closes = 0
        val panel = host.floatingFocusBubble(
            "Tamaño de fuente de los subtítulos", "", { resets++ }, { closes++ }, onUndo = {},
        ) {
            addView(TextView(host).apply { text = "Contenido de configuración\n".repeat(30); textSize = 18f })
        }
        panel.updateActions(true, null)
        val parent = FrameLayout(host).apply { addView(panel.view) }
        layout(parent, host.dp(320), host.dp(240))
        assertTrue(panel.view.left >= 0 && panel.view.right <= parent.width)
        assertTrue(panel.view.top >= 0 && panel.view.bottom <= parent.height)
        val scroll = descendants(panel.view).filterIsInstance<ScrollView>().single()
        assertTrue(scroll.getChildAt(0).height > scroll.height)
        val reset = descendants(panel.view).single { it.getTag(R.id.interaction_anchor) == "floating.panel.reset" }
        assertTrue("The controls need a scrollable viewport", scroll.height > 0)
        assertTrue(reset.parent === scroll.getChildAt(0))
        scroll.scrollTo(0, reset.bottom)
        assertTrue(reset.bottom - scroll.scrollY <= scroll.height)
        reset.performClick()
        descendants(panel.view).single { it.contentDescription == host.getString(R.string.ui_close) }.performClick()
        assertEquals(1, resets)
        assertEquals(1, closes)
    }

    @Test fun selectedOptionReflowsWithoutLosingItsSelectionOrClickHandler() {
        val host = host()
        var selected = "first"
        val grid = host.liveOptionGrid(
            listOf(
                com.andsi.airlyrics.ui.model.KeyedOptionItem("first", "Restaurar configuración", selected = true) { selected = "first" },
                com.andsi.airlyrics.ui.model.KeyedOptionItem("second", "Mostrar subtítulos traducidos", selected = false) { selected = "second" },
            ),
        ) as AdaptiveGridLayout
        layout(grid, host.dp(200))
        assertEquals(1, grid.columns)
        val second = grid.getChildAt(1)
        second.performClick()
        layout(grid, host.dp(800))
        assertEquals("second", selected)
        assertSame(second, grid.getChildAt(1))
        assertEquals(2, grid.columns)
    }

    @Test fun dialogShrinksInternalViewportThenScrollsWholePanelInShortWindow() {
        val host = host()
        val listViewport = FrameLayout(host).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(320), 1f)
        }
        val dialog = host.showAirDialog(
            title = "Seleccionar aplicaciones para mostrar subtítulos",
            positiveText = "Guardar selección",
            negativeText = "Cancelar",
            useOuterScroll = false,
            body = { addView(listViewport) },
        )
        val scroll = descendants(requireNotNull(dialog.window).decorView)
            .filterIsInstance<androidx.core.widget.NestedScrollView>().single()
        layout(scroll, host.dp(320), host.dp(360))
        assertTrue(listViewport.height < host.dp(320))
        assertTrue(listViewport.height >= host.dp(96))
        layout(scroll, host.dp(320), host.dp(120))
        assertTrue(scroll.getChildAt(0).height > scroll.height)
        assertTrue(listViewport.height >= host.dp(96))
        dialog.dismiss()
    }

    @Test fun oversizedSnackbarUsesCompleteMessageDetails() {
        val host = host()
        val activity = requireNotNull(controller).get()
        val anchor = requireNotNull(activity.graph.viewRefs.feedbackAnchor)
        layout(anchor.rootView, host.dp(320), host.dp(480))
        var details: CharSequence? = null
        val feedback = com.andsi.airlyrics.ui.feedback.SnackbarAirFeedback(
            activity, { anchor }, activity.graph.crossWindowFeedback, { true },
            { com.andsi.airlyrics.ui.theme.AirLyricsTheme.palette(isDark = false, com.andsi.airlyrics.core.model.ThemeAccent.DEFAULT) },
            showLongMessage = { details = it },
        )
        val message = "Long message with all its details\n".repeat(100)
        feedback.showMessage(message)
        assertEquals("root=${anchor.rootView.height}, anchor=${anchor.height}, snackbar=${feedback.activeSnackbar?.view?.measuredHeight}", message, details)
        assertNull(feedback.activeSnackbar)
    }

    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
}
