package com.andsi.airlyrics.ui.components

import android.os.Looper
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.graphics.Bitmap
import android.graphics.Canvas
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.theme.colorBackground
import java.io.File
import org.robolectric.Shadows.shadowOf
import android.graphics.Rect
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.ui.layout.WindowLayoutSpec
import com.andsi.airlyrics.ui.model.FloatingSettingTile
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.navigation.Page
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowViewRootImpl
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import android.content.Context
import android.view.accessibility.AccessibilityManager

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactSettingsLayoutTest {
    private var controller: ActivityController<MainActivity>? = null
    @After fun tearDown() {
        controller?.close()
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("en-rUS-w320dp-h470dp-mdpi")
    }
    private fun host(): MainUiHost = Robolectric.buildActivity(MainActivity::class.java).setup()
        .also { controller = it }.get().graph.uiHost
    private fun layout(view: View, width: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }
    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun tile(title: String, summary: String = "100%", enabled: Boolean = true, onClick: (View) -> Unit = {}) =
        FloatingSettingTile(title, summary, R.drawable.ic_air_visibility, enabled, onClick)

    @Test fun gridReflowsWithoutStretchingShortRowsOrChangingTileHeights() {
        val host = host()
        val sizes = listOf(
            Triple(1f, 240, 1), Triple(1f, 320, 2), Triple(1f, 700, 3), Triple(1f, 900, 4),
            Triple(1.3f, 430, 2), Triple(2f, 320, 1), Triple(2f, 600, 2),
        )
        for ((scale, width, columns) in sizes) {
            RuntimeEnvironment.setFontScale(scale)
            val short = host.settingGrid(*Array(columns + 1) { tile("Font") }) as AdaptiveGridLayout
            val longTiles = Array(columns + 1) { index ->
                tile("Opacidad de la fuente ".repeat(5), if (index == 0) "R255 G255 B255 A255" else "文字颜色")
            }
            val long = host.settingGrid(*longTiles) as AdaptiveGridLayout
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                short.layoutDirection = direction
                long.layoutDirection = direction
                layout(short, host.dp(width))
                layout(long, host.dp(width))
                assertEquals(columns, short.columns)
                assertEquals(columns, long.columns)
                assertEquals(short.height, long.height)
                val first = long.getChildAt(0)
                val last = long.getChildAt(columns)
                assertEquals(first.width, last.width)
                assertEquals(first.left, last.left)
                assertEquals(first.height, last.height)

                longTiles.forEachIndexed { index, (expectedTitle, expectedSubtitle) ->
                    val card = long.getChildAt(index) as ViewGroup
                    val content = descendants(card)
                    val icon = content.single { it is ImageView }
                    val labels = content.filterIsInstance<TextView>()
                    val title = labels.single { it.text.toString() == expectedTitle }
                    val subtitle = labels.single { it.text.toString() == expectedSubtitle }
                    assertEquals(1, title.maxLines)
                    assertEquals(1, subtitle.maxLines)

                    fun boundsOf(view: View) = Rect().apply {
                        view.getDrawingRect(this)
                        card.offsetDescendantRectToMyCoords(view, this)
                    }
                    val titleBounds = boundsOf(title)
                    assertTrue("Icon should be above the title", boundsOf(icon).bottom <= titleBounds.top)
                    assertTrue("Title should be above the subtitle", titleBounds.bottom <= boundsOf(subtitle).top)
                }
            }
        }
    }

    @Test fun singleItemGroupsAndLiveSummariesKeepTheSameTileGeometry() {
        val host = host()
        lateinit var summary: TextView
        val single = host.settingGrid(tile("Color").copy(onSubtitleViewCreated = { summary = it }))
        val triple = host.settingGrid(tile("控制显示"), tile("Ocultar automáticamente"), tile("Display scope"))
        layout(single, host.dp(320))
        layout(triple, host.dp(320))
        assertEquals(triple.getChildAt(0).width, single.getChildAt(0).width)
        assertEquals(triple.getChildAt(0).height, single.getChildAt(0).height)
        val height = single.height
        summary.text = "Se requiere permiso de superposición · Arrastrable · Tocable".repeat(6)
        layout(single, host.dp(320))
        assertEquals(height, single.height)
        assertTrue(summary.isTextTruncated())
    }

    @Test fun headerActionsKeepTouchTargetsAndPositionAcrossTitleAndUndoChanges() {
        RuntimeEnvironment.setQualifiers("es-w320dp-h640dp-mdpi")
        val host = host()
        for (scale in listOf(1f, 1.3f, 2f)) {
            RuntimeEnvironment.setFontScale(scale)
            for (width in listOf(240, 320, 360)) {
                val header = SettingsPanelHeader(host, "Opacidad de la fuente de los subtítulos", "", {}, {})
                layout(header, host.dp(width))
                val undo = descendants(header).filterIsInstance<SettingsPanelUndoButton>().single()
                val slot = undo.parent as View
                val close = header.getChildAt(2)
                val stableBounds = listOf(header.getChildAt(0), slot, close).associateWith {
                    Rect(it.left, it.top, it.right, it.bottom)
                }
                assertFalse(undo.isEnabled)
                assertTrue(undo.width >= host.dp(48))
                assertEquals(host.dp(48), close.width)
                val height = header.height
                val description = "Restaurar la tipografía personalizada para los subtítulos"
                header.updateUndoAction(
                    SettingsUndoAction(
                        description,
                        SettingsUndoTarget("Tipografía", "Una tipografía personalizada para los subtítulos"),
                    ),
                )
                layout(header, host.dp(width))
                assertTrue(undo.isEnabled)
                assertEquals(description, undo.contentDescription)
                assertEquals(close.left, slot.left + undo.right)
                assertEquals(height, header.height)
                val longTarget = descendants(undo).filterIsInstance<TextView>()
                    .single { it.text.toString() == "Una tipografía personalizada para los subtítulos" }
                assertEquals(View.GONE, longTarget.visibility)
                stableBounds.forEach { (view, rect) ->
                    assertEquals(rect, Rect(view.left, view.top, view.right, view.bottom))
                    assertTrue(rect.left >= 0 && rect.right <= header.width)
                }
            }
        }
    }

    @Test fun readerIsStaticByDefaultAndStopsOnSourceChangeFocusLossAndDetach() {
        val host = host()
        controller!!.visible()
        val source = TextView(host).apply { text = "Long filename / ".repeat(40) }
        val first = FullTextReader(host, source.text.toString(), source, allowScroll = true)
        val second = FullTextReader(host, source.text.toString(), allowScroll = true)
        val dialog = host.showAirDialog(title = null, body = { addView(first); addView(second) })
        shadowOf(Looper.getMainLooper()).idle()
        val decor = dialog.window!!.decorView
        focusWindow(decor, true)
        layout(first, host.dp(280))
        layout(second, host.dp(280))
        assertFalse(first.reading)
        first.startReading()
        assertTrue("attached=${first.isAttachedToWindow}, focus=${first.hasWindowFocus()}, motion=${first.motionAllowed()}", first.reading)
        second.startReading()
        assertFalse(first.reading)
        assertTrue(second.reading)
        focusWindow(decor, false)
        assertFalse(second.reading)
        focusWindow(decor, true)
        first.startReading()
        source.text = "Updated filename"
        assertFalse(first.reading)
        assertTrue(descendants(first).filterIsInstance<TextView>().count { it.text.toString() == source.text.toString() } == 2)
        source.text = "Long filename / ".repeat(8)
        layout(first, host.dp(280))
        val staticHeight = first.height
        first.startReading()
        layout(first, host.dp(280))
        assertEquals(staticHeight, first.height)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800))
        assertTrue(first.reading)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(120))
        assertFalse(first.reading)
        first.startReading()
        (first.parent as ViewGroup).removeView(first)
        assertFalse(first.reading)
        val accessibility = host.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        // Robolectric exposes a public setter but a protected getter, so property syntax cannot compile.
        @Suppress("UsePropertyAccessSyntax")
        shadowOf(accessibility).setTouchExplorationEnabled(true)
        second.startReading()
        assertFalse(second.reading)
        dialog.dismiss()
    }

    @Test fun localizedSettingsKeepBoundSubtitlesReadableAndClickableAtLargeFontScale() {
        val titleIds = listOf(
            R.string.ui_font, R.string.ui_text_color, R.string.ui_font_size,
            R.string.ui_font_opacity, R.string.ui_display_control, R.string.ui_auto_hide, R.string.ui_display_scope,
        )
        for (qualifier in listOf("en-rUS", "es", "zh-rCN", "zh-rTW")) {
            RuntimeEnvironment.setQualifiers("$qualifier-w360dp-h800dp-mdpi")
            RuntimeEnvironment.setFontScale(2f)
            val host = host()
            try {
                val subtitles = mutableListOf<TextView>()
                val clicked = mutableListOf<Int>()
                val grid = host.settingGrid(
                    *titleIds.mapIndexed { index, title ->
                        tile(host.getString(title), "100%", onClick = { clicked += index })
                            .copy(onSubtitleViewCreated = subtitles::add)
                    }.toTypedArray(),
                ) as AdaptiveGridLayout
                layout(grid, host.dp(320))
                assertEquals(qualifier, 1, grid.columns)
                assertEquals(titleIds.size, subtitles.size)
                for (index in titleIds.indices) {
                    val tile = grid.getChildAt(index) as ViewGroup
                    val subtitle = subtitles[index]
                    assertTrue(tile.measuredHeight >= host.dp(AirUiTokens.Layout.FloatingTileMinHeight))
                    assertTrue(tile.left >= 0 && tile.right <= grid.width)
                    assertTrue(subtitle.height >= subtitle.layout.height + subtitle.compoundPaddingTop + subtitle.compoundPaddingBottom)
                    val bounds = Rect()
                    subtitle.getDrawingRect(bounds)
                    tile.offsetDescendantRectToMyCoords(subtitle, bounds)
                    assertTrue("$qualifier subtitle is clipped by tile", bounds.bottom <= tile.height - tile.paddingBottom)
                    assertTrue(descendants(tile).filterIsInstance<TextView>().any { it.text.toString() == host.getString(titleIds[index]) })
                    tile.performClick()
                }
                assertEquals(titleIds.indices.toList(), clicked)
                val tiles = (0 until grid.childCount).map(grid::getChildAt)
                assertEquals(tiles.first().width, tiles.last().width)
                subtitles.first().text = "Updated summary"
                layout(grid, host.dp(320))
                assertTrue(descendants(tiles.first()).filterIsInstance<TextView>().any { it.text.toString() == "Updated summary" })
            } finally {
                controller?.close()
                controller = null
            }
        }
    }

    @Test
    @org.robolectric.annotation.Config(sdk = [34])
    fun floatingPageAndPreviewUseThinFadingIndicators() {
        val host = host()
        val scope = FloatingPageScope(host)
        val page = scope.createView()
        layoutPage(page, 360, 640)
        val preview = requireNotNull(scope.previewHandle).cardView
        val body = descendants(preview).filterIsInstance<ScrollView>().single()
        val outer = descendants(page).filterIsInstance<ScrollView>().first()
        assertNotSame(outer, body)
        for (scroll in listOf(body, outer)) {
            assertTrue(scroll.isVerticalScrollBarEnabled)
            assertTrue(scroll.isScrollbarFadingEnabled)
            assertEquals(View.SCROLLBARS_INSIDE_OVERLAY, scroll.scrollBarStyle)
            assertEquals(host.dp(4), scroll.verticalScrollbarThumbDrawable?.intrinsicWidth)
            assertNull(scroll.verticalScrollbarTrackDrawable)
        }
    }

    @Test fun floatingPanelActionsStayVisibleWhenLongContentScrolls() {
        RuntimeEnvironment.setQualifiers("es-w320dp-h470dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        val host = host()
        val scope = FloatingPageScope(host)
        val page = scope.createView()
        layoutPage(page, 320, 470)
        scope.restoringPanel = true
        scope.panelOpeners.getValue(FloatingPanelId.SUMMARY).invoke()
        layoutPage(page, 320, 470)
        val panel = requireNotNull(scope.activeBubble)
        val header = descendants(panel).filterIsInstance<SettingsPanelHeader>().single()
        val scroll = descendants(panel).filterIsInstance<ScrollView>().single()
        assertTrue(scroll.height > 0)
        assertTrue(scroll.getChildAt(0).height > scroll.height)
        val top = header.top
        scroll.isSmoothScrollingEnabled = false
        scroll.fullScroll(View.FOCUS_DOWN)
        layoutPage(page, 320, 470)
        assertTrue(scroll.scrollY > 0)
        assertEquals(top, header.top)
        assertTrue(header.bottom <= scroll.top)
        val close = descendants(header).single { it.contentDescription == host.getString(R.string.ui_close) }
        assertEquals(host.dp(48), close.width)
        assertTrue(close.bottom <= header.height)
        capturePanel(page, "short-screen-summary")
        close.performClick()
        assertNull(host.interactions.panel)
    }

    @Test fun floatingSubSettingsRenderWithReadableControlsAcrossThemesAndTextSizes() {
        val app = RuntimeEnvironment.getApplication()
        try {
            for ((dark, locale, scale) in listOf(Triple(true, "zh-rCN", 1f), Triple(false, "es", 2f))) {
                RuntimeEnvironment.setQualifiers("$locale-w360dp-h680dp-mdpi")
                RuntimeEnvironment.setFontScale(scale)
                ThemeSettingsStore.setDark(app, dark)
                val host = host()
                try {
                    for (id in listOf(FloatingPanelId.TEXT_COLOR, FloatingPanelId.WINDOW_LAYOUT, FloatingPanelId.CONTENT, FloatingPanelId.AUTO_HIDE)) {
                        host.interactions.panel = null
                        val scope = FloatingPageScope(host)
                        val page = scope.createView()
                        layoutPage(page, 360, 680)
                        scope.restoringPanel = true
                        scope.panelOpeners.getValue(id).invoke()
                        layoutPage(page, 360, 680)
                        val panel = requireNotNull(scope.activeBubble)
                        assertTrue(panel.width <= host.dp(360))
                        assertTrue(panel.height <= host.dp(680))
                        descendants(panel).filterIsInstance<SettingsSliderRow>().forEach { row ->
                            val label = descendants(row).filterIsInstance<TextView>().single { it !== row.valueView }
                            val labelBounds = Rect(0, 0, label.width, label.height)
                            val valueBounds = Rect(0, 0, row.valueView.width, row.valueView.height)
                            row.offsetDescendantRectToMyCoords(label, labelBounds)
                            row.offsetDescendantRectToMyCoords(row.valueView, valueBounds)
                            assertTrue(labelBounds.bottom <= valueBounds.top || labelBounds.right <= valueBounds.left)
                            assertTrue(valueBounds.right <= row.width)
                            if (isVisibleInPanel(row, panel)) {
                                assertTrue(row.valueView.isClickable && row.valueView.isFocusable)
                                assertTrue(valueBounds.width() >= host.dp(48))
                                assertTrue(valueBounds.height() >= host.dp(48))
                            }
                        }
                        capturePanel(page, "$locale-${id.name.lowercase()}")
                    }
                } finally {
                    controller?.close()
                    controller = null
                }
            }
        } finally {
            app.getSharedPreferences("app_theme", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test fun lineRangeShowsAnIllustratedGridAndKeepsItsSelection() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h640dp-mdpi")
        val host = host()
        host.setLyricsLineDisplayMode(LyricsLineDisplayMode.CURRENT_ONLY)
        val (page, panel) = openFloatingPanel(host, FloatingPanelId.LINE_RANGE)
        val options = descendants(panel).filterIsInstance<TextView>()
            .filter { it.isClickable && it.compoundDrawablesRelative[0] != null }
        assertEquals(4, options.size)
        assertEquals(options[0].top, options[1].top)
        assertEquals(options[2].top, options[3].top)
        assertTrue(options[0].left < options[1].left)
        assertTrue(options[0].top < options[2].top)
        assertTrue(options.all { it.compoundDrawablesRelative[1] != null })
        assertEquals(listOf(options.first()), options.filter { it.isSelected })

        options.last().performClick()
        assertEquals(listOf(options.last()), options.filter { it.isSelected })
        assertEquals(LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT, LyricsSettingsStore.getLineDisplayMode(host))
        assertTrue(descendants(page).filterIsInstance<TextView>().any { it.text == options.last().text })
    }

    @Test fun contentKeepsScriptChoicesCollapsedUntilRequested() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h640dp-mdpi")
        val host = host()
        host.setLyricsScriptPreference(LyricsScriptPreference.NONE)
        host.setLyricsContentDisplayMode(LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION)
        val (page, panel) = openFloatingPanel(host, FloatingPanelId.CONTENT)

        val options = descendants(panel).filterIsInstance<TextView>()
            .filter { it.isClickable && it.compoundDrawablesRelative[0] != null && isVisibleInPanel(it, panel) }
        assertEquals(listOf("Original", "Translation", "Both", "Both"), options.map { it.text.toString() })
        assertEquals(options[0].top, options[1].top)
        assertEquals(options[2].top, options[3].top)
        assertTrue(options[0].top < options[2].top)
        assertTrue(options[0].left < options[1].left)
        assertTrue(options[2].left < options[3].left)
        assertEquals(listOf(options[2]), options.filter { it.isSelected })
        assertEquals("Original + translation", options[2].contentDescription)
        capturePanel(page, "content-original-first-en")

        val translationFirst = options[3]
        assertEquals("Translation + original", translationFirst.contentDescription)
        assertTrue(translationFirst.performClick())
        assertEquals("translation_with_original", LyricsSettingsStore.getContentDisplayMode(host).key)
        assertEquals(listOf(translationFirst), options.filter { it.isSelected })
        assertTrue(
            descendants(page).filterIsInstance<TextView>()
            .any { it.text.toString().startsWith("Translation + original ·") },
        )
        layoutPage(page, 360, 640)
        capturePanel(page, "content-translation-first-en")

        fun visibleOptions(resId: Int): List<TextView> = descendants(panel).filterIsInstance<TextView>()
            .filter { it.isClickable && it.text == host.getText(resId) && isVisibleInPanel(it, panel) }
        val translation = options[1]
        translation.performClick()
        assertEquals(LyricsContentDisplayMode.TRANSLATION_ONLY, LyricsSettingsStore.getContentDisplayMode(host))
        assertTrue(translation.isSelected)
        assertTrue(visibleOptions(R.string.ui_script_simplified).isEmpty())

        val scriptLabel = descendants(panel).filterIsInstance<TextView>().single {
            it.text == host.getText(R.string.ui_script_preference)
        }
        val scriptRow = scriptLabel.parent as View
        assertTrue(scriptRow.isClickable)
        assertTrue(descendants(scriptRow).filterIsInstance<TextView>().any { it.text == host.getText(R.string.ui_script_none) })
        scriptRow.performClick()
        visibleOptions(R.string.ui_script_traditional).single().performClick()

        assertEquals(LyricsScriptPreference.TRADITIONAL, LyricsSettingsStore.getScriptPreference(host))
        assertTrue(visibleOptions(R.string.ui_script_traditional).isEmpty())
        assertTrue(
            descendants(scriptRow).filterIsInstance<TextView>().any {
                it.text == host.getText(R.string.ui_script_traditional)
            },
        )
        layoutPage(page, 360, 640)
        scriptRow.performClick()
        assertTrue(visibleOptions(R.string.ui_script_traditional).single().isSelected)
    }

    @Test fun displayControlsUseSwitchesThatFollowTheActualSettings() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h640dp-mdpi")
        val host = host()
        val graph = requireNotNull(controller).get().graph
        val (_, panel) = openFloatingPanel(host, FloatingPanelId.DISPLAY_CONTROL)
        val switches = descendants(panel).filterIsInstance<SwitchCompat>()
        assertEquals(listOf("Drag lock", "Click-through"), switches.map { it.text.toString() })
        val (lock, clickThrough) = switches
        assertFalse(lock.isChecked)
        assertFalse(clickThrough.isChecked)

        lock.performClick()
        assertTrue(lock.isChecked)
        assertTrue(FloatingLyricsStyleStore.isLocked(host))
        assertFalse(clickThrough.isChecked)
        clickThrough.performClick()
        assertTrue(clickThrough.isChecked)
        assertTrue(FloatingLyricsStyleStore.isClickThrough(host))

        graph.toggleFloatingLock()
        graph.uiInvalidator.refreshFloatingControls()
        assertFalse(lock.isChecked)
        assertFalse(FloatingLyricsStyleStore.isLocked(host))
        assertTrue(clickThrough.isChecked)
    }

    @Test fun offsetControlsDragAcrossZeroAndResetOnlyTheActiveScope() {
        RuntimeEnvironment.setQualifiers("en-rUS-w360dp-h640dp-mdpi")
        val host = host()
        host.setWordByWordLyricsEnabled(false)
        host.setLyricsSwitchAnimationMode(LyricsSwitchAnimationMode.NONE)
        val session = MediaSession(host, "floating-offset-test")
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            val player = MediaController(host, session.sessionToken)
            shadowOf(player).setPackageName("test.offset.player")
            fun showSong(title: String) {
                shadowOf(player).setMetadata(
                    MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, 180_000L)
                    .build(),
                )
            }
            showSong("First song")
            shadowOf(host.getSystemService(MediaSessionManager::class.java)).addController(player)
            MediaSourceStore.saveSelectedPackage(host, "test.offset.player")
            val graph = requireNotNull(controller).get().graph
            val mainLooper = shadowOf(Looper.getMainLooper())
            graph.viewModel.selectPage(Page.FLOATING)
            graph.viewModel.refreshForegroundState()
            mainLooper.idle()

            val (page, panel) = openFloatingPanel(host, FloatingPanelId.OFFSET)
            val controls = descendants(panel).filterIsInstance<TextView>()
            val reset = controls.single { it.text == host.getText(R.string.ui_reset_current_song_offset) }
            assertFalse(reset.isEnabled)
            assertTrue(controls.any { it.text == host.getText(R.string.ui_no_offset) })
            val scopeSwitch = controls.filterIsInstance<SwitchCompat>().single()
            assertFalse(scopeSwitch.isChecked)
            val slider = descendants(panel).filterIsInstance<SeekBar>().single()
            assertTrue(slider.height >= host.dp(48))
            assertTrue(slider.width >= panel.width - host.dp(48))
            assertEquals(slider.max, slider.progress * 2)
            fun touch(action: Int, fraction: Float) {
                val x = slider.paddingLeft + fraction * (slider.width - slider.paddingLeft - slider.paddingRight)
                val event = MotionEvent.obtain(0, 0, action, x, slider.height / 2f, 0)
                try {
                    assertTrue(slider.dispatchTouchEvent(event))
                } finally {
                    event.recycle()
                }
            }
            fun dragTo(fraction: Float) {
                touch(MotionEvent.ACTION_DOWN, 0.5f)
                touch(MotionEvent.ACTION_MOVE, fraction)
                touch(MotionEvent.ACTION_UP, fraction)
            }

            fun boundsInPanel(view: View) = Rect(0, 0, view.width, view.height).apply {
                panel.offsetDescendantRectToMyCoords(view, this)
            }
            val resetBounds = boundsInPanel(reset)
            val sliderBounds = boundsInPanel(slider)
            assertTrue(resetBounds.left > sliderBounds.left)
            assertEquals(sliderBounds.right, resetBounds.right)
            assertTrue(resetBounds.top >= sliderBounds.bottom)
            assertTrue(reset.height >= host.dp(AirUiTokens.Layout.IconTouchSize))
            assertNotNull(reset.compoundDrawablesRelative[0])
            capturePanel(page, "offset-slider-neutral")

            requireNotNull(controller).visible().get().setContentView(page)
            layoutPage(page, 360, 640)
            val status = controls.single { it.text == host.getText(R.string.ui_no_offset) }
            touch(MotionEvent.ACTION_DOWN, 0.5f)
            touch(MotionEvent.ACTION_MOVE, 0.25f)
            assertEquals("Lyrics delayed by 5.00s", status.text)
            assertEquals(0L, host.uiActions.currentLyricsOffsetMs())
            touch(MotionEvent.ACTION_CANCEL, 0.25f)
            assertEquals(host.getText(R.string.ui_no_offset), status.text)
            assertEquals(slider.max, slider.progress * 2)
            dragTo(0.495f)
            assertEquals(-100L, host.uiActions.currentLyricsOffsetMs())
            assertTrue(status.alpha < 1f)
            repeat(3) { mainLooper.idleFor(Duration.ofMillis(16)) }
            assertTrue(status.translationY > 0f)
            layoutPage(page, 360, 640)
            assertEquals("−0.10", status.layout.text.toString())
            val late = controls.single { it.text == host.getText(R.string.ui_offset_late) }
            assertEquals(late.currentTextColor, status.currentTextColor)
            capturePanel(page, "offset-feedback")
            assertTrue(reset.isEnabled)
            assertTrue(controls.any { it.text == "Lyrics delayed by 0.10s" })
            dragTo(0.545f)
            assertTrue(controls.any { it.text == "Lyrics advanced by 0.90s" })

            assertTrue(status.translationY < 0f)
            repeat(3) { mainLooper.idleFor(Duration.ofMillis(16)) }
            layoutPage(page, 360, 640)
            capturePanel(page, "offset-reversal")
            repeat(17) { mainLooper.idleFor(Duration.ofMillis(16)) }
            assertEquals(1f, status.alpha, 0f)
            assertEquals(0f, status.translationY, 0f)
            layoutPage(page, 360, 640)
            assertEquals("+0.90", status.layout.text.toString())
            val fast = controls.single { it.text == host.getText(R.string.ui_offset_fast) }
            assertTrue(late.currentTextColor != fast.currentTextColor)
            assertEquals(fast.currentTextColor, status.currentTextColor)
            capturePanel(page, "offset-slider-advanced")
            assertEquals(sliderBounds.top, boundsInPanel(slider).top)
            val playerScope = controls.single { it.text == "This player" }
            val songScope = controls.single { it.text == "This song" }
            assertTrue(songScope.isSelected)
            playerScope.performClick()
            assertTrue(playerScope.isSelected)
            assertTrue(scopeSwitch.isChecked)
            scopeSwitch.performClick()
            assertTrue(songScope.isSelected)
            assertTrue(controls.any { it.text == "Lyrics advanced by 0.90s" })
            scopeSwitch.performClick()
            assertFalse(reset.isEnabled)
            dragTo(0.45f)
            showSong("Second song")
            graph.viewModel.refreshForegroundState()
            mainLooper.idle()
            assertTrue(controls.any { it.text == "Lyrics delayed by 1.00s" })
            assertTrue(reset.isEnabled)
            reset.performClick()
            assertFalse(reset.isEnabled)
            songScope.performClick()
            assertTrue(songScope.isSelected)

            showSong("Second song")
            graph.viewModel.refreshForegroundState()
            mainLooper.idle()
            assertFalse(reset.isEnabled)
            assertTrue(controls.any { it.text == host.getText(R.string.ui_no_offset) })
            showSong("First song")
            graph.viewModel.refreshForegroundState()
            mainLooper.idle()
            assertTrue(reset.isEnabled)
            assertTrue(controls.any { it.text == "Lyrics advanced by 0.90s" })

            touch(MotionEvent.ACTION_DOWN, 0.545f)
            touch(MotionEvent.ACTION_MOVE, 0.25f)
            showSong("Second song")
            graph.viewModel.refreshForegroundState()
            mainLooper.idle()
            touch(MotionEvent.ACTION_UP, 0.25f)
            assertEquals(0L, host.uiActions.currentLyricsOffsetMs())
            assertEquals(slider.max, slider.progress * 2)
            showSong("First song")
            graph.viewModel.refreshForegroundState()
            mainLooper.idle()
            assertEquals(900L, host.uiActions.currentLyricsOffsetMs())
            dragTo(0.5f)
            assertFalse(reset.isEnabled)
            dragTo(0f)
            assertEquals(-300_000L, host.uiActions.currentLyricsOffsetMs())
            dragTo(1f)
            assertEquals(300_000L, host.uiActions.currentLyricsOffsetMs())
            assertTrue(reset.isEnabled)
            reset.performClick()
            assertFalse(reset.isEnabled)
            assertTrue(controls.any { it.text == host.getText(R.string.ui_no_offset) })
        } finally {
            ShadowChoreographer.setPaused(false)
            session.release()
        }
    }

    @Test fun reorganizedFloatingPanelsFitEnglishAndLargeChineseText() {
        val app = RuntimeEnvironment.getApplication()
        ThemeSettingsStore.setDark(app, enabled = true)
        try {
            for ((locale, width) in listOf("en-rUS" to 360, "zh-rCN" to 320)) {
                RuntimeEnvironment.setQualifiers("$locale-w${width}dp-h640dp-mdpi")
                RuntimeEnvironment.setFontScale(if (width == 320) 1.8f else 1f)
                val host = host()
                try {
                    for (id in listOf(
                        FloatingPanelId.DISPLAY_CONTROL, FloatingPanelId.OFFSET, FloatingPanelId.LINE_RANGE, FloatingPanelId.CONTENT,
                    )) {
                        val (page, panel) = openFloatingPanel(host, id, width)
                        assertTrue(panel.width in 1..width)
                        val textViews = descendants(panel).filterIsInstance<TextView>()
                            .filter { isVisibleInPanel(it, panel) && it.text.isNotEmpty() }
                        for (label in textViews) {
                            val bounds = Rect(0, 0, label.width, label.height)
                            panel.offsetDescendantRectToMyCoords(label, bounds)
                            assertTrue("$locale ${label.text}", bounds.left >= 0 && bounds.right <= panel.width)
                            assertTrue("$locale ${label.text}", label.lineCount > 0)
                            assertTrue((0 until label.lineCount).all { label.layout.getEllipsisCount(it) == 0 })
                            if (label.isClickable) {
                                assertTrue(label.width >= host.dp(48))
                                assertTrue(label.height >= host.dp(48))
                            }
                        }
                        capturePanel(page, "options-$locale-${id.name.lowercase()}")
                        if (id == FloatingPanelId.OFFSET) {
                            for (label in textViews.filter { it.isClickable }) {
                                assertTrue(label.height >= label.layout.height + label.compoundPaddingTop + label.compoundPaddingBottom)
                            }
                        }
                    }
                } finally {
                    controller?.close()
                    controller = null
                }
            }
        } finally {
            app.getSharedPreferences("app_theme", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun isVisibleInPanel(view: View, panel: View): Boolean =
        generateSequence(view) { it.parent as? View }
            .takeWhile { it !== panel }
            .all { it.visibility == View.VISIBLE }

    private fun openFloatingPanel(host: MainUiHost, id: FloatingPanelId, width: Int = 360): Pair<View, ViewGroup> {
        host.interactions.panel = null
        val scope = FloatingPageScope(host)
        val page = scope.createView()
        layoutPage(page, width, 640)
        scope.restoringPanel = true
        scope.panelOpeners.getValue(id).invoke()
        scope.restoringPanel = false
        layoutPage(page, width, 640)
        return page to requireNotNull(scope.activeBubble)
    }

    @Test fun interludeSettingsFitAndAdjustInEnglishAndChinese() {
        for ((locale, unitLabel) in listOf("en-rUS" to "s", "zh-rCN" to "秒")) {
            for (width in listOf(390, 320)) {
                RuntimeEnvironment.setQualifiers("$locale-w${width}dp-h640dp-mdpi")
                RuntimeEnvironment.setFontScale(if (width == 320) 1.35f else 1f)
                val host = host()
                try {
                    LyricsSettingsStore.setInterludeAnimationEnabled(host, false)
                    LyricsSettingsStore.setInterludeMinimumIntervalSeconds(host, 9)
                    host.interactions.panel = null
                    val scope = FloatingPageScope(host)
                    val page = scope.createView()
                    layoutPage(page, width, 640)
                    scope.restoringPanel = true
                    scope.panelOpeners.getValue(FloatingPanelId.INTERLUDE_ANIMATION).invoke()
                    val panel = requireNotNull(scope.activeBubble)
                    val toggle = descendants(panel).filterIsInstance<SwitchCompat>().single()
                    val expectedToggle = if (locale == "zh-rCN") "启用" else "Enable"
                    assertEquals(expectedToggle, toggle.text)
                    val labels = descendants(panel).filterIsInstance<TextView>()
                    val value = labels.single { it.text.toString() == "≥ 9 $unitLabel" }
                    val gapLabel = labels.single { it.text.toString() == if (locale == "zh-rCN") "歌词间隔" else "Lyrics gap" }
                    val effect = labels.single { it.text.toString() == if (locale == "zh-rCN") "圆点" else "Dots" }
                    assertFalse(toggle.isChecked)
                    assertFalse(isVisibleInPanel(value, panel))
                    assertFalse(isVisibleInPanel(effect, panel))

                    toggle.performClick()
                    assertTrue(toggle.isChecked)
                    assertTrue(isVisibleInPanel(value, panel))
                    assertTrue(isVisibleInPanel(effect, panel))
                    val decrease = descendants(panel).single {
                        it.contentDescription == host.getText(R.string.ui_interlude_decrease_interval)
                    }
                    val increase = descendants(panel).single {
                        it.contentDescription == host.getText(R.string.ui_interlude_increase_interval)
                    }
                    val warningText = if (locale == "zh-rCN") {
                        "短间隔可能把长句判为间奏。"
                    } else {
                        "With short intervals, long lines may be mistaken for interludes."
                    }
                    fun warning() = labels
                        .firstOrNull { it.text.toString() == warningText }

                    assertNotEquals(View.VISIBLE, warning()?.visibility)
                    decrease.performClick()
                    assertEquals("≥ 8 $unitLabel", value.text)
                    assertNotEquals(View.VISIBLE, warning()?.visibility)
                    decrease.performClick()
                    assertEquals("≥ 7 $unitLabel", value.text)
                    assertEquals(View.VISIBLE, warning()?.visibility)
                    increase.performClick()
                    assertNotEquals(View.VISIBLE, warning()?.visibility)

                    repeat(3) { decrease.performClick() }
                    assertFalse(decrease.isEnabled)
                    assertEquals("≥ 5 $unitLabel", value.text)
                    assertEquals(View.VISIBLE, warning()?.visibility)
                    assertEquals(5, LyricsSettingsStore.getInterludeSettings(host).minimumIntervalSeconds)

                    layoutPage(page, width, 640)
                    assertTrue(panel.width <= width)
                    for (button in listOf(decrease, increase, toggle)) {
                        assertTrue(button.height >= host.dp(48))
                        assertTrue(button.width >= host.dp(48))
                    }
                    for (label in listOf(toggle, gapLabel, value, effect, requireNotNull(warning()))) {
                        assertTrue(label.lineCount > 0)
                        assertTrue((0 until label.lineCount).all { label.layout.getEllipsisCount(it) == 0 })
                    }
                    assertTrue(decrease.right <= value.left)
                    assertTrue(value.right <= increase.left)
                    capturePanel(page, "$locale-interlude-warning-$width")

                    increase.performClick()
                    assertTrue(decrease.isEnabled)
                    assertEquals("≥ 6 $unitLabel", value.text)
                    toggle.performClick()
                    assertFalse(isVisibleInPanel(value, panel))
                    assertFalse(isVisibleInPanel(effect, panel))
                    assertFalse(LyricsSettingsStore.getInterludeSettings(host).enabled)
                    assertEquals(6, LyricsSettingsStore.getInterludeSettings(host).minimumIntervalSeconds)
                } finally {
                    controller?.close()
                    controller = null
                }
            }
        }
    }

    @Test fun minimumFloatingSizeRendersAndPersistsOnRegularAndNarrowScreens() {
        for ((locale, width) in listOf("en-rUS" to 390, "zh-rCN" to 320)) {
            RuntimeEnvironment.setQualifiers("$locale-w${width}dp-h640dp-mdpi")
            val host = host()
            try {
                host.setFloatingPreviewExpanded(true)
                FloatingLyricsStyleStore.setTextSize(host, 18f)
                val scope = FloatingPageScope(host)
                val page = scope.createView()
                layoutPage(page, width, 640)
                scope.restoringPanel = true
                scope.panelOpeners.getValue(FloatingPanelId.TEXT_SIZE).invoke()
                layoutPage(page, width, 640)
                val panel = requireNotNull(scope.activeBubble)
                val slider = descendants(panel).filterIsInstance<SettingsSliderRow>().single()
                val seekBar = slider.seekBar
                val touch = MotionEvent.obtain(
                    0, 0, MotionEvent.ACTION_DOWN, seekBar.paddingLeft.toFloat(), seekBar.height / 2f, 0,
                )
                try {
                    assertTrue(seekBar.dispatchTouchEvent(touch))
                    touch.action = MotionEvent.ACTION_UP
                    assertTrue(seekBar.dispatchTouchEvent(touch))
                } finally {
                    touch.recycle()
                }
                layoutPage(page, width, 640)

                assertEquals(0, seekBar.progress)
                assertEquals(4f, FloatingLyricsStyleStore.getStyle(host).textSizeSp)
                assertEquals("4 sp", slider.valueView.text.toString())
                assertEquals(0, slider.valueView.layout.getEllipsisCount(0))
                assertTrue(slider.seekBar.height >= host.dp(48))
                assertTrue(panel.width <= width)

                val preview = requireNotNull(scope.previewHandle)
                val sizePx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 4f, host.resources.displayMetrics,
                )
                assertEquals(View.VISIBLE, preview.bodyView.visibility)
                assertEquals(sizePx, preview.lyricTextView.textSize, 0.01f)
                capturePanel(page, "$locale-font-size-minimum")
            } finally {
                controller?.close()
                controller = null
            }
        }
    }

    @Test fun floatingPreviewOverlaysSettingsAndFoldingKeepsScrollPosition() {
        for ((locale, size) in listOf("en-rUS" to (390 to 720), "zh-rCN" to (320 to 420))) {
            val (width, height) = size
            RuntimeEnvironment.setQualifiers("$locale-w${width}dp-h${height}dp-mdpi")
            val app = RuntimeEnvironment.getApplication()
            ThemeSettingsStore.setDark(app, locale == "en-rUS")
            val host = host()
            host.windowLayout = WindowLayoutSpec(width.toFloat(), height.toFloat(), 1f)
            try {
                host.setFloatingPreviewExpanded(true)
                host.setLyricsContentDisplayMode(LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION)
                val scope = FloatingPageScope(host)
                val page = scope.createView() as ViewGroup
                layoutPage(page, width, height)
                val preview = requireNotNull(scope.previewHandle)
                if (host.windowLayout.compact) {
                    descendants(preview.cardView).single {
                        it.contentDescription == host.getString(R.string.ui_expand_preview)
                    }.performClick()
                    layoutPage(page, width, height)
                }
                val settings = floatingSettingsScroll(page)
                fun boundsOf(view: View) = Rect().apply {
                    view.getDrawingRect(this)
                    page.offsetDescendantRectToMyCoords(view, this)
                }

                val initialBounds = boundsOf(preview.cardView)
                val expandedInset = settings.paddingTop
                assertEquals(0, boundsOf(settings).top)
                assertTrue(initialBounds.top >= 0 && initialBounds.bottom <= expandedInset)
                settings.scrollTo(0, host.dp(400))
                val scrollY = settings.scrollY
                assertTrue(scrollY > 0)
                assertEquals(locale, initialBounds, boundsOf(preview.cardView))
                val lyric = preview.lyricTextView
                assertTrue(lyric.text.contains(host.getString(R.string.ui_this_is_a_lyric_preview_translation)))
                assertTrue(lyric.layout.height + lyric.compoundPaddingTop + lyric.compoundPaddingBottom <= lyric.height)

                val toggle = descendants(preview.cardView).single {
                    it.contentDescription == host.getString(R.string.ui_collapse_preview)
                }
                val toggleBounds = boundsOf(toggle)
                toggle.performClick()
                layoutPage(page, width, height)
                assertEquals(View.GONE, preview.bodyView.visibility)
                assertEquals(0, settings.paddingTop)
                assertEquals(0, settings.getChildAt(0).top)
                assertEquals(scrollY, settings.scrollY)
                assertEquals(toggleBounds, boundsOf(toggle))
                assertEquals(host.dp(48), toggle.width)
                assertEquals(host.getString(R.string.ui_expand_preview), toggle.contentDescription)

                toggle.performClick()
                layoutPage(page, width, height)
                assertEquals(expandedInset, settings.paddingTop)
                assertEquals(scrollY, settings.scrollY)
            } finally {
                controller?.close()
                controller = null
                app.getSharedPreferences("app_theme", Context.MODE_PRIVATE).edit().clear().commit()
            }
        }
    }

    @Test fun tallFloatingPreviewLeavesRoomForSettingsAndItsToggle() {
        RuntimeEnvironment.setQualifiers("zh-rCN-w320dp-h320dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        val host = host()
        host.windowLayout = WindowLayoutSpec(320f, 320f, 2f)
        host.setLyricsLineDisplayMode(LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT)
        FloatingLyricsStyleStore.setTextSize(host, 56f)
        val scope = FloatingPageScope(host)
        val page = scope.createView() as ViewGroup
        layoutPage(page, 320, 320)
        val preview = requireNotNull(scope.previewHandle)
        val toggle = descendants(preview.cardView).single {
            it.contentDescription == host.getString(R.string.ui_expand_preview)
        }

        toggle.performClick()
        layoutPage(page, 320, 320)
        val settings = floatingSettingsScroll(page)
        val previewScroll = preview.bodyView as ScrollView
        assertTrue(previewScroll.canScrollVertically(1))
        assertEquals(host.dp(48), toggle.height)
        assertTrue(toggle.bottom <= preview.cardView.height)
        assertTrue(settings.height - settings.paddingTop >= host.dp(120))

        previewScroll.scrollTo(0, preview.lyricTextView.height)
        assertTrue(previewScroll.scrollY > 0)
        assertEquals(0, settings.scrollY)
        toggle.performClick()
        layoutPage(page, 320, 320)
        assertEquals(0, settings.paddingTop)
    }

    private fun floatingSettingsScroll(page: View): ScrollView =
        descendants(page).filterIsInstance<ScrollView>().single { scroll ->
            descendants(scroll).any { it.getTag(R.id.interaction_anchor) == "floating.settings" }
        }

    private fun layoutPage(view: View, width: Int, height: Int) {
        // Detached renders need an explicit direction to resolve relative icon drawables.
        descendants(view).forEach { it.layoutDirection = View.LAYOUT_DIRECTION_LTR }
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun capturePanel(page: View, name: String) {
        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply {
                drawColor((page.context as MainUiHost).colorBackground)
                page.draw(this)
            }
            val screenshot = File(System.getProperty("java.io.tmpdir"), "airlyrics-floating-$name.png")
            screenshot.outputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Could not save $screenshot" }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun focusWindow(decor: View, focused: Boolean) {
        val root = ReflectionHelpers.callInstanceMethod<Any>(decor, "getViewRootImpl")
        Shadow.extract<ShadowViewRootImpl>(root).callWindowFocusChanged(focused)
        shadowOf(Looper.getMainLooper()).idle()
    }

}
