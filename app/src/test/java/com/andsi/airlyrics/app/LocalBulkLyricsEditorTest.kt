package com.andsi.airlyrics.app

import com.andsi.airlyrics.testutil.seedLegacyWordLyrics
import com.andsi.airlyrics.testutil.seedPlainLyrics
import android.animation.ValueAnimator
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Insets
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.BackEventCompat
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.LyricsStoragePaths
import com.andsi.airlyrics.lyrics.storage.LyricsStorageTestBase
import com.andsi.airlyrics.lyrics.storage.WordByWordLyricsStorageOps
import com.andsi.airlyrics.testutil.awaitUiCondition as await
import com.andsi.airlyrics.testutil.descendants
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.ui.model.LocalLyricsUiItem
import com.andsi.airlyrics.ui.components.LocalLyricsRowView
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.R as MaterialR
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowViewRootImpl
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalBulkLyricsEditorTest : LyricsStorageTestBase() {
    private lateinit var controller: ActivityController<MainActivity>
    private val activity get() = controller.get()

    @After fun closeEditor() {
        if (::controller.isInitialized) controller.close()
        ShadowDialog.reset()
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun editorRisesFromBelowWithoutMovingTheSavedRow() = withCaretFrameClock {
        val (row, dialog) = openFromSavedPage()
        val panel: View = requireNotNull(dialog.findViewById(MaterialR.id.design_bottom_sheet))
        val title = requireNotNull(textLabel("Voyager"))
        val firstTop = screenCenterY(title)
        val firstX = IntArray(2).also(panel::getLocationOnScreen)[0]
        captureHandoff(dialog, "rise-start")

        ShadowLooper.idleMainLooper(80, TimeUnit.MILLISECONDS)
        val risingTop = screenCenterY(title)
        val risingX = IntArray(2).also(panel::getLocationOnScreen)[0]
        captureHandoff(dialog, "rise-mid")
        ShadowLooper.idleMainLooper(480, TimeUnit.MILLISECONDS)
        val finalTop = screenCenterY(title)
        assertTrue("The editor should rise from below its resting position", risingTop in (finalTop + 1) until firstTop)
        assertEquals("The panel should remain horizontally aligned", firstX, risingX)
        assertEquals(1f, row.alpha, 0f)
        captureHandoff(dialog, "rise-rest")
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun cancellingTheEditorRunsTheReturnAndRestoresSourceFocus() = withCaretFrameClock {
        val (row, dialog) = openFromSavedPage()
        ShadowLooper.idleMainLooper(560, TimeUnit.MILLISECONDS)
        val button = requireNotNull(textLabel(activity.getString(R.string.ui_cancel)))
        assertTrue(button.performClick())
        assertTrue("Cancel should retain the window while the editor slides down", dialog.isShowing)
        assertEquals(null, activity.graph.uiHost.editorSession.state.value)
        val title = requireNotNull(textLabel("Voyager"))
        val before = screenCenterY(title)
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertTrue("The title should descend with the editor when closing", screenCenterY(title) > before)
        captureHandoff(dialog, "slide-out")
        ShadowLooper.idleMainLooper(460, TimeUnit.MILLISECONDS)
        assertFalse(dialog.isShowing)
        assertEquals(null, activity.graph.uiHost.editorSession.state.value)
        assertEquals(1f, row.alpha, 0f)
        assertTrue("Focus should return to the same saved lyric", row.hasFocus())
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w1000dp-h700dp-land-mdpi")
    fun predictiveBackCanBeCancelledWithoutRebuildingTheEditor() = withCaretFrameClock {
        val (row, dialog) = openFromSavedPage(width = 1000, height = 700)
        ShadowLooper.idleMainLooper(560, TimeUnit.MILLISECONDS)
        val decor = requireNotNull(dialog.window).decorView
        val before = editorPixels(decor)
        captureHandoff(dialog, "wide-rest")
        val state = activity.graph.uiHost.editorSession.state.value
        val dispatcher = dialog.onBackPressedDispatcher
        dispatcher.dispatchOnBackStarted(BackEventCompat(1f, 320f, 0f, BackEventCompat.EDGE_LEFT))
        assertArrayEquals(before, editorPixels(decor))
        dispatcher.dispatchOnBackProgressed(BackEventCompat(80f, 320f, 0.5f, BackEventCompat.EDGE_LEFT))
        assertFalse("Back progress should move the editor before it is dismissed", before.contentEquals(editorPixels(decor)))
        captureHandoff(dialog, "wide-back")
        dispatcher.dispatchOnBackCancelled()
        ShadowLooper.idleMainLooper(560, TimeUnit.MILLISECONDS)
        assertTrue(dialog.isShowing)
        assertEquals(state, activity.graph.uiHost.editorSession.state.value)
        assertEquals(1f, row.alpha, 0f)
        assertArrayEquals(before, editorPixels(decor))
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun downwardDragFollowsTheFingerAndCanReturnOrClose() = withCaretFrameClock {
        val (row, dialog) = openFromSavedPage()
        ShadowLooper.idleMainLooper(560, TimeUnit.MILLISECONDS)
        val panel: View = requireNotNull(dialog.findViewById(MaterialR.id.design_bottom_sheet))
        val top = panel.top
        dragSheet(dialog, panel, distance = 72f, release = MotionEvent.ACTION_CANCEL)
        await {
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            dialog.behavior.state == BottomSheetBehavior.STATE_EXPANDED
        }
        assertTrue(dialog.isShowing)
        assertEquals(top, panel.top)
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, dialog.behavior.state)
        assertEquals(1f, row.alpha, 0f)

        dragSheet(dialog, panel, distance = panel.height * 0.78f, release = MotionEvent.ACTION_UP)
        await {
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            !dialog.isShowing
        }
        assertFalse(dialog.isShowing)
        assertEquals(null, activity.graph.uiHost.editorSession.state.value)
        assertEquals(1f, row.alpha, 0f)
        assertTrue(row.hasFocus())
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-night-mdpi")
    fun reducedMotionFadesTheEditorAtItsFinalPosition() = withCaretFrameClock {
        val scale = ValueAnimator.getDurationScale()
        setCaretAnimatorScale(0f)
        try {
            val (row, dialog) = openFromSavedPage(width = 360, height = 800, title = "在天亮之前写给海边的人")
            val window = requireNotNull(dialog.window).decorView
            val panel: View = requireNotNull(dialog.findViewById(MaterialR.id.design_bottom_sheet))
            val startTop = panel.top
            val first = editorPixels(window)
            val panelLocation = IntArray(2).also(panel::getLocationOnScreen)
            val windowLocation = IntArray(2).also(window::getLocationOnScreen)
            val interiorX = panelLocation[0] - windowLocation[0] + panel.width / 2
            val interiorY = panelLocation[1] - windowLocation[1] + panel.height / 2
            val interior = interiorY * window.width + interiorX
            assertEquals(1f, row.alpha, 0f)
            assertEquals("The fading editor should occlude underlying lyrics", 255, Color.alpha(first[interior]))
            ShadowLooper.idleMainLooper(65, TimeUnit.MILLISECONDS)
            val mid = editorPixels(window)
            assertEquals(255, Color.alpha(mid[interior]))
            captureHandoff(dialog, "reduced-zh-opaque")
            assertEquals(startTop, panel.top)
            assertFalse(first.contentEquals(mid))
            ShadowLooper.idleMainLooper(160, TimeUnit.MILLISECONDS)
            assertEquals(startTop, panel.top)
            assertEquals(1f, row.alpha, 0f)
            assertFalse(mid.contentEquals(editorPixels(window)))
        } finally {
            setCaretAnimatorScale(scale)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun movingEditorDoesNotHideARecycledSourceView() = withCaretFrameClock {
        val (row, dialog) = openFromSavedPage()
        assertEquals(1f, row.alpha, 0f)
        val original = activity.graph.uiHost.savedLyricsState().lyrics.single()
        row.bind(original.copy(indexKey = "other-key", name = "Another", displayTitle = "Another"))
        ShadowLooper.idleMainLooper(48, TimeUnit.MILLISECONDS)
        assertEquals("A recycled row belongs to the new song", 1f, row.alpha, 0f)
        assertTrue(dialog.isShowing)
        assertEquals("Voyager", activity.graph.uiHost.editorSession.state.value?.item?.displayTitle)
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun savingFromRecentLyricsKeepsTheScrolledSettingsPageVisible() {
        val title = "Voyager"
        val original = "[00:01.00]A line"
        val edited = "[00:01.00]A longer line saved from the editor on the lyrics settings page"
        assertTrue(seedPlainLyrics(context, title, "Artist", 10_000, original))
        controller = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        activity.graph.viewModel.selectPage(Page.SETTINGS)
        activity.graph.viewModel.openSettingsSubPage(SettingsSubPage.LYRICS)
        activity.graph.uiInvalidator.rebuildCurrentPage(animateContent = false, animateTabs = false)
        val decor = activity.window.decorView
        await {
            layoutWindow(decor, 400, 900)
            descendants(decor).any { it is LocalLyricsRowView && it.isAttachedToWindow && it.width > 0 }
        }

        val row = descendants(decor).filterIsInstance<LocalLyricsRowView>().single()
        val scroll = generateSequence<View>(row) { it.parent as? View }.filterIsInstance<ScrollView>().first()
        scroll.scrollTo(0, scroll.getChildAt(0).height)
        val scrollBeforeSave = scroll.scrollY
        assertTrue(scrollBeforeSave > 0)
        assertTrue("The recent lyric must be visible before it is opened", row.getGlobalVisibleRect(Rect()))
        val rowY = screenCenterY(row)
        val metaBeforeSave = activity.graph.uiHost.recentLyricsState(8).recentLyrics.single().metaText
        assertTrue(row.performClick())
        await { dialogOrNull() is BottomSheetDialog }
        mode(R.string.ui_lyrics_mode_text).performClick()
        editor().setText(edited)

        save()

        assertTrue("Saving should keep the scrolled settings panel attached", scroll.isAttachedToWindow)
        assertEquals(scrollBeforeSave, scroll.scrollY)
        assertEquals(edited, LyricsStorage.readLyricsText(context, title, "Artist", 10_000))
        val updatedMeta = activity.graph.uiHost.recentLyricsState(8).recentLyrics.single().metaText
        assertTrue(metaBeforeSave != updatedMeta)
        await("The edited song should show its new file metadata in the same row") {
            layoutWindow(decor, 400, 900)
            descendants(row).filterIsInstance<TextView>().any { it.text.toString() == updatedMeta }
        }
        assertEquals(scrollBeforeSave, scroll.scrollY)
        assertEquals(rowY, screenCenterY(row))
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun deletingFromTheEditorUpdatesTheMountedSavedLyricsList() = withCaretFrameClock {
        val (_, dialog) = openFromSavedPage()
        val list = descendants(activity.window.decorView).filterIsInstance<ListView>().single()
        assertEquals(1, list.count)
        val delete = descendants(requireNotNull(dialog.window).decorView).single {
            it.contentDescription == activity.getString(R.string.ui_delete_saved_lyrics_action, "Voyager")
        }
        val undo = views().single { it.getTag(R.id.interaction_anchor) == "lyrics.editor.undo" }
        assertSame(delete.parent, undo.parent)
        assertTrue(undo.isShown && undo.right <= delete.left && undo.width >= 48)
        val touchSize = 48 * undo.resources.displayMetrics.density
        assertTrue(undo.width >= touchSize && undo.height >= touchSize)
        assertTrue(delete.performClick())
        await { dialogOrNull()?.let { it !== dialog } == true }
        assertTrue(requireNotNull(textLabel(activity.getString(R.string.ui_delete))).performClick())
        await("The open library should reflect the confirmed deletion") {
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            !dialog.isShowing && list.count == 0
        }

        assertTrue(list.isAttachedToWindow)
        assertTrue(LyricsStorage.listAllLyrics(context).isEmpty())
    }

    private fun dragSheet(dialog: BottomSheetDialog, panel: View, distance: Float, release: Int) {
        val window = requireNotNull(dialog.window).decorView
        val dim = requireNotNull(dialog.window).attributes.dimAmount
        val dimFlag = WindowManager.LayoutParams.FLAG_DIM_BEHIND
        val windowDims = requireNotNull(dialog.window).attributes.flags and dimFlag
        val origin = IntArray(2).also(window::getLocationOnScreen)
        val sheet = IntArray(2).also(panel::getLocationOnScreen)
        val x = (sheet[0] - origin[0] + panel.width / 2).toFloat()
        val y = (sheet[1] - origin[1] + 12).toFloat()
        val start = SystemClock.uptimeMillis()
        val top = panel.top
        fun dispatch(action: Int, offset: Float) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y + offset, 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                dialog.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        dispatch(MotionEvent.ACTION_DOWN, 0f)
        for (fraction in listOf(0.25f, 0.5f, 0.75f, 1f)) {
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            dispatch(MotionEvent.ACTION_MOVE, distance * fraction)
            val attributes = requireNotNull(dialog.window).attributes
            assertEquals("Dragging should keep the same window dim layer", windowDims, attributes.flags and dimFlag)
            assertEquals(dim, attributes.dimAmount, 0f)
        }
        assertEquals(BottomSheetBehavior.STATE_DRAGGING, dialog.behavior.state)
        assertTrue("The sheet should move down during the drag", panel.top > top)
        dispatch(release, distance)
    }

    private fun openFromSavedPage(
        width: Int = 400,
        height: Int = 900,
        title: String = "Voyager",
    ): Pair<LocalLyricsRowView, BottomSheetDialog> {
        assertTrue(seedPlainLyrics(context, title, "Artist", 10_000, "[00:01.00]A line"))
        controller = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        activity.graph.viewModel.selectPage(Page.SETTINGS)
        activity.graph.viewModel.openSettingsSubPage(SettingsSubPage.SAVED_LYRICS)
        activity.graph.uiInvalidator.rebuildCurrentPage(animateContent = false, animateTabs = false)
        val decor = activity.window.decorView
        await {
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            layoutWindow(decor, width, height)
            descendants(decor).filterIsInstance<LocalLyricsRowView>().any {
                it.width > 0 && it.isAttachedToWindow && it.isShown
            }
        }
        val row = descendants(decor).filterIsInstance<LocalLyricsRowView>().single { it.isShown }
        row.isFocusableInTouchMode = true
        assertTrue(row.requestFocus())
        assertTrue(row.performClick())
        await {
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            dialogOrNull()?.window?.decorView?.isAttachedToWindow == true
        }
        val dialog = dialogOrNull() as BottomSheetDialog
        val window = requireNotNull(dialog.window).decorView
        layoutWindow(window, width, height)
        window.viewTreeObserver.dispatchOnPreDraw()
        return row to dialog
    }

    private fun screenCenterY(view: View): Int = IntArray(2).also(view::getLocationOnScreen)[1] + view.height / 2

    private fun editorPixels(window: View): IntArray {
        val image = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        return try {
            window.draw(Canvas(image))
            IntArray(image.width * image.height).also {
                image.getPixels(it, 0, image.width, 0, 0, image.width, image.height)
            }
        } finally {
            image.recycle()
        }
    }

    private fun captureHandoff(dialog: BottomSheetDialog, name: String) {
        val window = requireNotNull(dialog.window)
        val host = activity.window.decorView
        val editor = window.decorView
        val image = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        host.draw(canvas)
        val attrs = window.attributes
        if (attrs.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
            canvas.drawARGB((attrs.dimAmount * 255).toInt(), 0, 0, 0)
        }
        val from = IntArray(2).also(host::getLocationOnScreen)
        val to = IntArray(2).also(editor::getLocationOnScreen)
        canvas.translate((to[0] - from[0]).toFloat(), (to[1] - from[1]).toFloat())
        editor.draw(canvas)
        try {
            File(System.getProperty("java.io.tmpdir"), "airlyrics-editor-handoff-$name.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            image.recycle()
        }
    }

    @Test
    fun clearingNowPlayingUsesTheSavedFileEvenWhenTheIndexTimeDiffers() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]Original"))
        val words = listOf(WordByWordSegment("Original", 1000, 2000))
        val lines = listOf(WordByWordLine(1000, 2000, "Original", words))
        assertTrue(seedLegacyWordLyrics(context, "Song", "Artist", 10000, lines))
        val name = LyricsStorage.listAllLyrics(context).single().name
        val file = File(LyricsStoragePaths.fallbackManagedLyricsDir(context), name)
        assertTrue(file.setLastModified(1_600_000_000_000L))
        assertTrue(seedPlainLyrics(context, "Newer", "Artist", 20000, "[00:01.00]Unrelated"))

        val player = MediaSession(context, "now-playing-edit")
        val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java)!!)
        val media = MediaController(context, player.sessionToken)
        shadowOf(media).setPackageName("editor.player")
        shadowOf(media).setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Song")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Artist")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 10000L)
                .build(),
        )
        val previous = MediaSourceStore.getSelectedPackage(context)
        manager.addController(media)
        MediaSourceStore.saveSelectedPackage(context, "editor.player")
        try {
            controller = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
            val host = activity.graph.uiHost
            val (nowPlaying, recent) = host.recentLyricsState(1)
            assertEquals("Newer", recent.single().title)
            val saved = host.savedLyricsState().lyrics.single { it.title == "Song" }
            var current: LocalLyricsUiItem? = null
            host.loadRecentLyrics(force = true) { state, _ -> current = state.currentItem }
            await { current != null }
            host.localLyricsRow(requireNotNull(current)).performClick()
            await { dialogOrNull() is BottomSheetDialog }
            mode(R.string.ui_lyrics_mode_text).performClick()
            assertEquals("Original", editor().text.toString())
            editor().text.clear()
            requireNotNull(textLabel(activity.getString(R.string.ui_save_changes))).performClick()
            await { host.editorSession.state.value == null || textLabel(activity.getString(R.string.ui_save_failed)) != null }
            assertEquals("", LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
            assertTrue(LyricsStorage.readWordByWordLyrics(context, "Song", "Artist", 10000).isEmpty())
            assertEquals("[00:01.00]Unrelated", LyricsStorage.readLyricsText(context, "Newer", "Artist", 20000))
            assertEquals(saved, current)
            assertEquals(saved, nowPlaying)
        } finally {
            manager.clearControllers()
            player.release()
            MediaSourceStore.saveSelectedPackage(context, previous)
        }
    }

    @Test
    fun savingClearedOrdinaryLyricsLeavesAnEmptyEditableRecord() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[ar:Artist]\n[00:01.00]Original"))
        openEditor()
        mode(R.string.ui_lyrics_mode_text).performClick()
        editor().text.clear()
        save()
        assertEquals("", LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
        val saved = activity.graph.uiHost.savedLyricsState().lyrics.single()
        assertEquals(activity.getString(R.string.ui_plain), saved.typeText)
        activity.graph.uiHost.localLyricsRow(saved).performClick()
        await { dialogOrNull() != null && textLabel(activity.getString(R.string.ui_add_next_line)) != null }
    }

    @Test
    fun clearingStandaloneTextKeepsItsFilenameAndAllowsRefilling() {
        val file = File(LyricsStoragePaths.fallbackLyricsDir(context), "Lyrics.txt")
        file.parentFile!!.mkdirs()
        file.writeText("First verse")
        openEditor()
        editor().text.clear()
        save()
        assertEquals("", file.readText())
        val host = activity.graph.uiHost
        val saved = host.savedLyricsState().lyrics.single()
        assertEquals(activity.getString(R.string.ui_plain), saved.typeText)
        host.localLyricsRow(saved).performClick()
        await { dialogOrNull() != null && host.editorSession.state.value?.text == "" }
        mode(R.string.ui_lyrics_mode_text).performClick()
        editor().setText("New verse")
        save()
        assertEquals("New verse", file.readText())
        assertTrue(host.savedLyricsState().lyrics.single().isUntimed)
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun pastedWordLyricsKeepTheirTimingAfterSwitchingToTimeline() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]Original"))
        openEditor()
        mode(R.string.ui_lyrics_mode_text).performClick()
        editor().setText("[00:01.00]<00:01.00>Hello <00:02.00>world<00:03.00>")
        mode(R.string.ui_lyrics_mode_timeline).performClick()
        assertTrue(mode(R.string.ui_lyrics_mode_timeline).isChecked)
        save()
        assertTrue(LyricsStorage.listAllLyrics(context).single().hasWordByWordLyrics)
        assertEquals(
            2000L,
            WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000)
                .single().segments.last().startMs,
        )
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun removingAllTimeTagsSavesUntimedLyricsWithoutChangingParagraphs() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]Original"))
        openEditor()
        mode(R.string.ui_lyrics_mode_text).performClick()
        editor().setText("[ar:Artist]\n[00:01.00]")
        assertFalse(requireNotNull(textLabel(activity.getString(R.string.ui_save_changes))).isEnabled)
        val text = "First verse\n\nSecond verse"
        editor().setText(text)
        save()
        val item = LyricsStorage.listAllLyrics(context).single()
        assertTrue(item.isUntimed)
        assertEquals(text, LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun timeToggleKeepsOrdinaryLineTimesAcrossBothModes() {
        val original = "[00:01.00]First\n[00:02.125]Second"
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, original))
        openEditor()
        val clock = views().single { it.contentDescription == activity.getString(R.string.ui_lyrics_hide_times) }
        assertTrue(clock.isShown && clock.isEnabled)
        clock.performClick()
        assertFalse(clock.isSelected)
        mode(R.string.ui_lyrics_mode_text).performClick()
        assertEquals(original, editor().text.toString())
        editor().setSelection(original.indexOf("Second"))
        clock.performClick()
        assertEquals("First\nSecond", editor().text.toString())
        assertEquals(6, editor().selectionStart)
        editor().text.replace(6, 12, "Changed")
        clock.performClick()
        assertEquals("[00:01.00]First\n[00:02.125]Changed", editor().text.toString())
        clock.performClick()
        editor().text.delete(0, 6)
        assertEquals("Changed", editor().text.toString())
        assertEquals("[00:02.125]Changed", activity.graph.uiHost.editorSession.state.value?.text)
        views().single { it.contentDescription == activity.getString(R.string.ui_undo_last_change) }.performClick()
        assertEquals("First\nChanged", editor().text.toString())
        assertTrue(opacity(0) < 255)
        assertEquals(255, opacity(6))
        editor().text.delete(0, 6)
        save()
        assertEquals("[00:02.12]Changed", LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
    }

    private fun opacity(offset: Int): Int {
        val paint = TextPaint()
        editor().text.getSpans(offset, offset + 1, CharacterStyle::class.java).forEach { it.updateDrawState(paint) }
        return paint.alpha
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun undoRevealsOnlyTheSelectedCopyOfRepeatedText() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "哈哈哈", isUntimed = true))
        openEditor()
        val input = editor()
        for (offset in listOf(2, 0)) {
            input.setSelection(offset, offset + 1)
            input.text.delete(offset, offset + 1)
            assertEquals("哈哈", input.text.toString())
            views().single { it.contentDescription == activity.getString(R.string.ui_undo_last_change) }.performClick()
            assertEquals("哈哈哈", input.text.toString())
            assertEquals(offset, input.selectionStart)
            assertEquals(offset + 1, input.selectionEnd)
            assertTrue("Restored character at $offset must fade in", opacity(offset) < 255)
            for (index in 0..2) if (index != offset) assertEquals(255, opacity(index))
        }
        save()
        assertEquals("哈哈哈", LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun timeToggleAcceptsNewTimestampsPastedOverHiddenLyrics() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]First\n[00:03.00]Last"))
        openEditor()
        mode(R.string.ui_lyrics_mode_text).performClick()
        val clock = views().single { it.contentDescription == activity.getString(R.string.ui_lyrics_hide_times) }
        clock.performClick()
        editor().text.replace(0, 5, "[00:02.00]New")
        assertEquals("[00:02.00]New\n[00:03.00]Last", editor().text.toString())
        assertTrue(clock.isSelected)
        save()
        assertEquals("[00:02.00]New\n[00:03.00]Last", LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun timedLrcSharesTheDraftAndKeepsInvalidTextOpen() {
        val original = "[00:01.00]Original\n[00:02.00]Second line"
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, original))
        openEditor()
        assertTrue(mode(R.string.ui_lyrics_mode_timeline).isChecked)
        capture("editor-stable-timeline-en-400")
        mode(R.string.ui_lyrics_mode_text).performClick()
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        val initialEditorHeight = textScroller().height
        val invalid = "[00:01.00]Edited\nMissing timestamp"
        editor().setText(invalid)
        val errorText = activity.getString(R.string.ui_lyrics_bulk_invalid_line, 2)
        val save = requireNotNull(textLabel(activity.getString(R.string.ui_save_changes)))
        val timeline = mode(R.string.ui_lyrics_mode_timeline)
        val wasPaused = ShadowChoreographer.isPaused()
        val previousDelay = ShadowChoreographer.getFrameDelay()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            listOf(save, timeline, save, timeline).forEach { trigger ->
                trigger.performClick()
                assertTrue(editor().isEnabled)
                assertTrue(save.isEnabled)
                val error = requireNotNull(textLabel(errorText))
                var moved = false
                repeat(20) {
                    ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                    moved = moved || (error.translationX != 0f)
                }
                assertTrue("Each invalid action moves the error", moved)
                assertEquals(0f, error.translationX, 0.001f)
                assertEquals(initialEditorHeight, textScroller().height)
            }
        } finally {
            ShadowChoreographer.setPaused(wasPaused)
            ShadowChoreographer.setFrameDelay(previousDelay)
        }
        assertTrue(mode(R.string.ui_lyrics_mode_text).isChecked)
        assertEquals(invalid, editor().text.toString())

        val edited = "[00:01.00]Edited\n[00:02.00]New line"
        editor().setText(edited)
        mode(R.string.ui_lyrics_mode_timeline).performClick()
        await { textLabel("New line") != null }
        mode(R.string.ui_lyrics_mode_text).performClick()
        assertEquals(edited, editor().text.toString())
        capture("editor-stable-text-en-400")
        save()
        assertEquals(edited, LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun committedTextIsImmediateWhileItsCaretSlides() {
        val original = "[00:01.00]Test"
        val input = openFocusedTextEditor(original)
        withCaretFrameClock {
            val startX = drawnCaretX(input)
            val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
            assertTrue(connection.commitText("W", 1))
            assertEquals(original + "W", input.text.toString())
            assertEquals(original.length + 1, input.selectionEnd)
            assertEquals(original + "W", activity.graph.uiHost.editorSession.state.value?.text)

            val positions = caretFrames(input)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            val endX = drawnCaretX(input)
            assertTrue(
                "Caret must slide from $startX to $endX, frames were $positions",
                positions.any { (it > startX) && (it < endX) },
            )

            assertTrue(connection.deleteSurroundingText(1, 0))
            assertEquals(original, input.text.toString())
            assertEquals(original.length, input.selectionEnd)
            val reversingX = caretBetween(input, endX, startX)

            assertTrue(connection.commitText("W", 1))
            assertEquals(original + "W", input.text.toString())
            assertEquals("A new edit must continue from the visible caret", reversingX, drawnCaretX(input))
            val returningPositions = caretFrames(input)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            assertEquals("Caret must reach its latest target, frames were $returningPositions", endX, drawnCaretX(input))
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h760dp-mdpi")
    fun tappingMovesTheDrawnCaretUnlessTheSystemDisablesAnimations() {
        val original = "[00:01.00]第一句歌词"
        val input = openFocusedTextEditor(original)
        withCaretFrameClock {
            val originalX = drawnCaretX(input)
            val tappedOffset = original.indexOf('句')
            tapCaret(input, tappedOffset)
            assertEquals(tappedOffset, input.selectionEnd)

            val positions = caretFrames(input)
            ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
            val tappedX = drawnCaretX(input)
            assertTrue(
                "Caret must slide from $originalX to $tappedX, frames were $positions",
                positions.any { it in (tappedX + 1) until originalX },
            )

            ShadowLooper.idleMainLooper(ViewConfiguration.getDoubleTapTimeout().toLong(), TimeUnit.MILLISECONDS)
            val scale = ValueAnimator.getDurationScale()
            try {
                setCaretAnimatorScale(0f)
                tapCaret(input, original.length)
                assertEquals(original.length, input.selectionEnd)
                assertEquals(originalX, drawnCaretX(input))
            } finally {
                setCaretAnimatorScale(scale)
            }
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h760dp-mdpi")
    fun keyboardSelectionSlidesTheCaretInTheLineEditor() {
        val lyric = "编曲：同一行歌词"
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]$lyric"))
        openEditor()
        val list = views().filterIsInstance<RecyclerView>().single()
        await { list.findViewHolderForAdapterPosition(0) != null }
        val row = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
        descendants(row).first { it.isClickable && !it.contentDescription.isNullOrEmpty() }.performClick()
        val editLabel = activity.getString(R.string.ui_edit_line)
        await { textLabel(editLabel) != null }
        requireNotNull(textLabel(editLabel)).performClick()
        await { views().filterIsInstance<EditText>().any { it.isShown && it.text.toString() == lyric } }
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)

        val input = views().filterIsInstance<EditText>().single { it.isShown && it.text.toString() == lyric }
        focusCaret(input)
        withCaretFrameClock {
            val startX = drawnCaretX(input)
            val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
            val targetOffset = lyric.length - 1
            assertTrue(connection.setSelection(targetOffset, targetOffset))
            assertEquals(targetOffset, input.selectionStart)
            assertEquals(targetOffset, input.selectionEnd)
            assertEquals(lyric, input.text.toString())

            val frames = caretFrames(input, frameIntervalMs = 33)
            val targetX = drawnCaretX(input)
            val inBetween = frames.distinct().count { (it > targetX) && (it < startX) }
            assertTrue("Keyboard caret moved from $startX to $targetX, frames were $frames", inBetween >= 2)

            input.setSelection(lyric.length)
            assertEquals("Restoring selection should draw the new position immediately", startX, drawnCaretX(input))
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h760dp-mdpi")
    fun narrowWordEditorRestoresBulkModeAndSavesWithOriginalTranslation() {
        val original = WordByWordLine(
            startMs = 1000,
            endMs = 4200,
            text = "第一句",
            segments = listOf(WordByWordSegment("第一", 1100, 2300), WordByWordSegment("句", 2600, 3800)),
            translatedText = "First line",
            translatedSegments = listOf(WordByWordSegment("First line", 1100, 3500)),
        )
        assertTrue(seedLegacyWordLyrics(context, "歌曲", "歌手", 10000, listOf(original)))
        openEditor()
        capture("editor-stable-timeline-zh-320")
        mode(R.string.ui_lyrics_mode_text).performClick()
        val edited = editor().text.toString().replace("第一", "第二")
        editor().setText(edited)
        controller.recreate()
        await {
            val root = dialogOrNull()?.window?.decorView ?: return@await false
            descendants(root).any { (it is EditText) && it.isShown && (it.text.toString() == edited) }
        }
        assertTrue(mode(R.string.ui_lyrics_mode_text).isChecked)
        capture("editor-stable-text-zh-320")
        save()
        assertEquals(
            original.copy(text = "第二句", segments = listOf(original.segments.first().copy(text = "第二"), original.segments.last())),
            WordByWordLyricsStorageOps.readWordByWordLyrics(context, "歌曲", "歌手", 10000).single(),
        )
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-night-mdpi")
    fun dialogInsetsKeepTheCaretAndFooterReachableWhenKeyboardOpensTwice() {
        val lyrics = (1..24).joinToString("\n") { "[00:%02d.00]歌词 %02d".format(java.util.Locale.ROOT, it, it) }
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 30000, lyrics))
        openEditor()
        val list = views().filterIsInstance<RecyclerView>().single()
        val position = 23
        list.scrollToPosition(position)
        await { list.findViewHolderForAdapterPosition(position) != null }
        val row = requireNotNull(list.findViewHolderForAdapterPosition(position)).itemView
        descendants(row).first { it.isClickable && !it.contentDescription.isNullOrEmpty() }.performClick()
        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        val edit = requireNotNull(textLabel(activity.getString(R.string.ui_edit_line)))
        val bounds = Rect()
        assertTrue(edit.getGlobalVisibleRect(bounds))
        assertEquals(edit.height, bounds.height())

        mode(R.string.ui_lyrics_mode_text).performClick()
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        val dialog = requireNotNull(dialogOrNull())
        val window = requireNotNull(dialog.window)
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING,
            window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
        val decor = window.decorView
        val viewport = dialog.findViewById<FrameLayout>(MaterialR.id.container)
        val save = requireNotNull(textLabel(activity.getString(R.string.ui_save_changes)))
        val input = editor()
        val scroller = textScroller()
        val windowWidth = decor.width
        val windowHeight = decor.height
        val keyboardHeight = 306
        val keyboardTop = windowHeight - keyboardHeight

        fun showInsets(keyboard: Int) {
            val insets = WindowInsets.Builder()
                .setFrame(windowWidth, windowHeight)
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), true)
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 20))
                .setVisible(WindowInsets.Type.navigationBars(), true)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, keyboard))
                .setVisible(WindowInsets.Type.ime(), keyboard > 0)
                .build()
            viewport.dispatchApplyWindowInsets(insets)
        }

        fun assertEditingAreaVisible() {
            val footer = Rect()
            assertTrue("The save button has to be visible", save.getGlobalVisibleRect(footer))
            assertEquals(save.height, footer.height())
            assertTrue("Save button $footer overlaps keyboard at $keyboardTop", footer.bottom <= keyboardTop)

            val visibleText = Rect()
            assertTrue("The lyrics pane has to be visible", scroller.getGlobalVisibleRect(visibleText))
            assertTrue("Lyrics pane has to fit several lines: $visibleText", visibleText.height() >= 120)
            val layout = requireNotNull(input.layout)
            val caretLine = layout.getLineForOffset(input.selectionEnd)
            val location = IntArray(2).also(input::getLocationOnScreen)
            val lineTop = location[1] + input.totalPaddingTop + layout.getLineTop(caretLine)
            val lineBottom = location[1] + input.totalPaddingTop + layout.getLineBottom(caretLine)
            assertTrue(
                "Active line [$lineTop, $lineBottom] outside $visibleText (scroll ${scroller.scrollY})",
                (lineTop >= visibleText.top) && (lineBottom <= visibleText.bottom),
            )
        }

        showInsets(0)
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        val heightWithoutKeyboard = scroller.height
        input.requestFocus()
        repeat(2) { opening ->
            val before = input.text!!.toString()
            val position = if (opening == 0) before.indexOf(']') + 1 else before.trimEnd('\r', '\n').length
            input.setSelection(position)
            scroller.scrollTo(0, 0)
            showInsets(keyboardHeight)
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
            assertEquals("Opening the keyboard must keep the chosen edit position", position, input.selectionEnd)
            assertEditingAreaVisible()
            val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
            assertTrue(connection.commitText("字", 1))
            ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
            assertEquals(position + 1, input.selectionEnd)
            assertEquals(before.replaceRange(position, position, "字"), activity.graph.uiHost.editorSession.state.value?.text)
            assertEditingAreaVisible()
            showInsets(0)
            ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
            assertEquals("The text pane must recover when the keyboard closes", heightWithoutKeyboard, scroller.height)
        }

        showInsets(keyboardHeight)
        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        assertEditingAreaVisible()
        capture("editor-window-ime-visible-zh-360-dark")

        val bodyHeight = scroller.height
        layoutWindow(decor, windowWidth, keyboardTop)
        assertEquals("A window already resized by the IME must fit on its first layout", bodyHeight, scroller.height)
        assertEditingAreaVisible()
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w844dp-h390dp-land-mdpi")
    fun landscapeKeyboardKeepsCaretUndoAndSaveReachable() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "First", isUntimed = true))
        openEditor()
        val dialog = requireNotNull(dialogOrNull())
        val viewport = dialog.findViewById<FrameLayout>(MaterialR.id.container)
        val input = editor()
        val scroller = textScroller()
        fun keyboard(height: Int) {
            viewport.dispatchApplyWindowInsets(
                WindowInsets.Builder().setFrame(844, 390)
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24, 0, 0))
                    .setVisible(WindowInsets.Type.statusBars(), true)
                    .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, height))
                    .setVisible(WindowInsets.Type.ime(), height > 0)
                    .build(),
            )
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        }
        keyboard(0)
        val originalHeight = scroller.height
        input.requestFocus()
        input.setSelection(input.length())
        keyboard(146)
        assertTrue(requireNotNull(input.onCreateInputConnection(EditorInfo())).commitText("!", 1))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertEquals("First!", input.text.toString())
        capture("editor-landscape-ime-en-844")
        val bounds = Rect()
        assertTrue("Editor height ${scroller.height}", scroller.getGlobalVisibleRect(bounds))
        val layout = requireNotNull(input.layout)
        val line = layout.getLineForOffset(input.selectionEnd)
        val top = IntArray(2).also(input::getLocationOnScreen)[1] + input.totalPaddingTop
        assertTrue(top + layout.getLineTop(line) >= bounds.top)
        assertTrue(top + layout.getLineBottom(line) <= bounds.bottom)
        val undo = views().single { it.contentDescription == activity.getString(R.string.ui_undo_last_change) }
        val save = requireNotNull(textLabel(activity.getString(R.string.ui_save_changes)))
        for (button in listOf(undo, save)) {
            assertTrue(button.isEnabled && button.isClickable && button.getGlobalVisibleRect(bounds))
            assertEquals(button.height, bounds.height())
            assertEquals(button.width, bounds.width())
            assertTrue(bounds.bottom <= 390 - 146)
        }
        assertTrue(undo.performClick())
        assertEquals("First", input.text.toString())
        keyboard(0)
        assertEquals(originalHeight, scroller.height)
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w844dp-h390dp-land-mdpi")
    fun openEditorUsesTheResizedWindowForItsAvailableWidthAndHeight() {
        val lyrics = (1..24).joinToString("\n") { "[00:%02d.00]Lyric %02d".format(java.util.Locale.ROOT, it, it) }
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 30_000, lyrics))
        openEditor()
        mode(R.string.ui_lyrics_mode_text).performClick()
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        val dialog = requireNotNull(dialogOrNull())
        val decor = requireNotNull(dialog.window).decorView
        val sheet: View = requireNotNull(dialog.findViewById(MaterialR.id.design_bottom_sheet))
        val shortHeight = textScroller().height

        layoutWindow(decor, 1240, 775)
        assertTrue(sheet.width > 640)
        assertTrue("A taller window gives the editor more room", textScroller().height > (shortHeight + 100))
        val save = requireNotNull(textLabel(activity.getString(R.string.ui_save_changes)))
        fun assertSaveFits() {
            val bounds = Rect()
            save.getDrawingRect(bounds)
            (decor as ViewGroup).offsetDescendantRectToMyCoords(save, bounds)
            assertTrue(bounds.left >= 0 && bounds.right <= decor.width)
            assertTrue(bounds.top >= 0 && bounds.bottom <= decor.height)
        }
        assertSaveFits()

        layoutWindow(decor, 550, 720)
        assertTrue(sheet.width <= 550)
        assertSaveFits()
    }

    @Test
    @Suppress("DEPRECATION")
    @Config(sdk = [28], qualifiers = "en-rUS-w400dp-h800dp-mdpi")
    fun legacyKeyboardUsesTheAlreadyResizedWindow() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions("${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val lyrics = (1..24).joinToString("\n") { "[00:%02d.00]Lyric %02d".format(java.util.Locale.ROOT, it, it) }
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 30000, lyrics))
        openEditor()
        mode(R.string.ui_lyrics_mode_text).performClick()
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)

        val window = requireNotNull(dialogOrNull()?.window)
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            window.attributes.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
        val decor = window.decorView
        val keyboardTop = decor.height - 306
        val scroller = textScroller()
        val heightWithoutKeyboard = scroller.height
        layoutWindow(decor, decor.width, keyboardTop)
        assertTrue(scroller.height in (120 until heightWithoutKeyboard))
        val save = requireNotNull(textLabel(activity.getString(R.string.ui_save_changes)))
        val bounds = Rect()
        assertTrue(save.getGlobalVisibleRect(bounds))
        assertEquals(save.height, bounds.height())
        assertTrue(bounds.bottom <= keyboardTop)
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun rapidSwitchesKeepTheTitleFixedAndAReleasedSwipeKeepsMoving() {
        val lyrics = (1..90).joinToString("\n") {
            "[%02d:%02d.00]Lyric %02d".format(java.util.Locale.ROOT, it / 60, it % 60, it)
        }
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 120000, lyrics))
        openEditor()
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        val title = requireNotNull(textLabel("Song"))
        val baseline = IntArray(2).also(title::getLocationOnScreen)
        val current = IntArray(2)
        val container = requireNotNull(dialogOrNull()).findViewById<FrameLayout>(MaterialR.id.design_bottom_sheet)
        val sheet = container.getChildAt(0)
        fun geometry() = "parent=${(container.parent as View).height}, sheet=${sheet.height}, padding=${sheet.paddingBottom}, top=${container.top}"
        val before = geometry()
        listOf(R.string.ui_lyrics_mode_text, R.string.ui_lyrics_mode_timeline, R.string.ui_lyrics_mode_text).forEach {
            mode(it).performClick()
            repeat(4) {
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                title.getLocationOnScreen(current)
                assertEquals("Before: $before. After: ${geometry()}", baseline[1], current[1])
                assertEquals(1f, title.alpha, 0f)
                assertTrue(title.isShown)
            }
        }

        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        val scroll = textScroller()
        val downTime = SystemClock.uptimeMillis()
        val x = scroll.width / 2f
        val y = scroll.height * 0.75f
        fun touch(action: Int, offset: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y - offset, 0)
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                scroll.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        touch(MotionEvent.ACTION_DOWN, 0f)
        repeat(5) { index ->
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            touch(MotionEvent.ACTION_MOVE, (index + 1) * 28f)
        }
        val beforeRelease = scroll.scrollY
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
        touch(MotionEvent.ACTION_UP, 160f)
        val onRelease = scroll.scrollY
        repeat(18) {
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
            scroll.computeScroll()
        }
        assertTrue("Drag over the text should move it", beforeRelease > 0)
        assertTrue("Motion must continue past release", scroll.scrollY > (onRelease + 30))
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun timelineActionsCollapseAndReverseFromTheirCurrentHeight() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]first\n[00:02.00]last"))
        openEditor()
        val list = views().filterIsInstance<RecyclerView>().single()
        await { list.findViewHolderForAdapterPosition(0) != null }
        val item = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
        val row = descendants(item).first { it.isClickable && !it.contentDescription.isNullOrEmpty() }
        withCaretFrameClock {
            val closed = item.height
            row.performClick()
            val opening = List(20) {
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                item.height
            }
            val opened = item.height
            assertTrue("opening $opening", opening.any { it in (closed + 1) until opened })
            row.performClick()
            repeat(5) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            assertTrue("height $opened -> ${item.height} -> $closed", item.height in (closed + 1) until opened)
            val partial = item.height
            row.performClick()
            assertEquals(partial, item.height)
            repeat(20) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            assertEquals(opened, item.height)
            val edit = requireNotNull(textLabel(activity.getString(R.string.ui_edit_line)))
            assertTrue(edit.isEnabled)
            row.performClick()
            repeat(20) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            assertFalse(edit.isShown)
            assertEquals(closed, item.height)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun timelineDeletionMovesFollowingRowsAfterUpdatingDraft() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]first\n[00:02.00]last"))
        openEditor()
        val list = views().filterIsInstance<RecyclerView>().single()
        await { list.findViewHolderForAdapterPosition(1) != null }
        fun item(index: Int) = requireNotNull(list.findViewHolderForAdapterPosition(index)).itemView
        descendants(item(0)).first { it.isClickable && !it.contentDescription.isNullOrEmpty() }.performClick()
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
        withCaretFrameClock {
            val end = item(0).y
            val start = item(1).y
            descendants(item(0)).single { it.contentDescription == activity.getString(R.string.ui_delete_lyric_line) }.performClick()
            assertEquals("[00:02.00]last", activity.graph.uiHost.editorSession.state.value?.text)
            val frames = List(28) {
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                item(0).y
            }
            assertTrue("positions $frames", frames.any { it > end && it < start })
            assertEquals(end, item(0).y, 0.01f)
            views().single { it.contentDescription == activity.getString(R.string.ui_undo_last_change) }.performClick()
            assertEquals("[00:01.00]first\n[00:02.00]last", activity.graph.uiHost.editorSession.state.value?.text)
            val offsets = mutableListOf<Float>()
            val restored = List(24) {
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                offsets += item(0).translationY
                assertEquals(0f, item(1).translationY, 0f)
                assertEquals(1f, item(1).alpha, 0f)
                item(0).alpha
            }
            assertTrue("opacity $restored", restored.any { it > 0f && it < 1f })
            assertTrue("offsets $offsets", offsets.any { it > 0f })
            assertEquals(0f, offsets.last(), 0f)
            assertEquals(1f, restored.last(), 0f)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-night-mdpi")
    fun timelineWithoutAnimationsSettlesDeletionInOneLayout() {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, "[00:01.00]first\n[00:02.00]last"))
        openEditor()
        val list = views().filterIsInstance<RecyclerView>().single()
        await { list.findViewHolderForAdapterPosition(1) != null }
        val first = requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView
        val target = first.y
        val scale = ValueAnimator.getDurationScale()
        try {
            setCaretAnimatorScale(0f)
            descendants(first).first { it.isClickable && !it.contentDescription.isNullOrEmpty() }.performClick()
            ShadowLooper.idleMainLooper(32, TimeUnit.MILLISECONDS)
            descendants(first).single { it.contentDescription == activity.getString(R.string.ui_delete_lyric_line) }.performClick()
            ShadowLooper.idleMainLooper(32, TimeUnit.MILLISECONDS)
            assertEquals(1, list.adapter?.itemCount)
            assertEquals(target, requireNotNull(list.findViewHolderForAdapterPosition(0)).itemView.y, 0.01f)
        } finally {
            setCaretAnimatorScale(scale)
        }
    }

    private fun layoutWindow(decor: View, width: Int, height: Int) {
        val exact = View.MeasureSpec.EXACTLY
        decor.measure(View.MeasureSpec.makeMeasureSpec(width, exact), View.MeasureSpec.makeMeasureSpec(height, exact))
        decor.layout(0, 0, width, height)
    }

    private fun openEditor() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val host = activity.graph.uiHost
        host.localLyricsRow(host.savedLyricsState().lyrics.single()).performClick()
        await { dialogOrNull() is BottomSheetDialog }
    }

    private fun save() {
        requireNotNull(textLabel(activity.getString(R.string.ui_save_changes))).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
    }

    private fun mode(label: Int) = requireNotNull(textLabel(activity.getString(label))) as RadioButton
    private fun editor() = views().filterIsInstance<EditText>().single { it.isShown }
    private fun textScroller() = views().filterIsInstance<NestedScrollView>().single { it.isShown }
    private fun textLabel(text: String) =
        views().filterIsInstance<TextView>().firstOrNull { it.isShown && (it.text.toString() == text) }
    private fun views() = descendants(requireNotNull(dialogOrNull()?.window).decorView).asSequence()
    private fun dialogOrNull(): Dialog? = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }

    private fun openFocusedTextEditor(text: String): EditText {
        assertTrue(seedPlainLyrics(context, "Song", "Artist", 10000, text))
        openEditor()
        mode(R.string.ui_lyrics_mode_text).performClick()
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)

        return editor().also(::focusCaret)
    }

    private fun focusCaret(input: EditText) {
        val decor = requireNotNull(dialogOrNull()?.window).decorView
        val viewRoot = ReflectionHelpers.callInstanceMethod<Any>(decor, "getViewRootImpl")
        assertTrue(input.requestFocus())
        Shadow.extract<ShadowViewRootImpl>(viewRoot).callWindowFocusChanged(true)
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
        assertTrue(input.hasWindowFocus())
        input.setSelection(input.length())
        requireNotNull(input.textCursorDrawable).setTint(Color.MAGENTA)
    }

    private fun withCaretFrameClock(block: () -> Unit) {
        val wasPaused = ShadowChoreographer.isPaused()
        val previousDelay = ShadowChoreographer.getFrameDelay()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            block()
        } finally {
            ShadowChoreographer.setFrameDelay(previousDelay)
            ShadowChoreographer.setPaused(wasPaused)
        }
    }

    private fun caretFrames(input: EditText, frameIntervalMs: Long = 16): List<Int> = List(6) {
        val x = drawnCaretX(input)
        ShadowLooper.idleMainLooper(frameIntervalMs, TimeUnit.MILLISECONDS)
        x
    }

    private fun caretBetween(input: EditText, fromX: Int, toX: Int): Int {
        val range = (minOf(fromX, toX) + 1) until maxOf(fromX, toX)
        repeat(6) {
            val x = drawnCaretX(input)
            if (x in range) return x
            ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
        }
        error("The caret did not draw between $fromX and $toX")
    }

    private fun tapCaret(input: EditText, offset: Int) {
        val layout = requireNotNull(input.layout)
        val line = layout.getLineForOffset(offset)
        val x = input.compoundPaddingLeft + layout.getPrimaryHorizontal(offset) - input.scrollX
        val y = input.totalPaddingTop + (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f - input.scrollY
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, x, y, 0)
            try {
                input.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun setCaretAnimatorScale(scale: Float) {
        ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java,
            "setDurationScale",
            ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale),
        )
    }

    private fun drawnCaretX(input: EditText): Int {
        val bitmap = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
        try {
            input.draw(Canvas(bitmap))
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width) {
                    if (bitmap.getPixel(x, y) == Color.MAGENTA) return x
                }
            }
            error("The focused editor did not draw its cursor")
        } finally {
            bitmap.recycle()
        }
    }

    private fun capture(name: String) {
        ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
        val dialog = requireNotNull(dialogOrNull())
        val root = dialog.window!!.decorView
        val screen = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(screen))
        File(System.getProperty("java.io.tmpdir"), "airlyrics-$name.png").outputStream().use {
            screen.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        screen.recycle()
        listOf(
            mode(R.string.ui_lyrics_mode_timeline),
            mode(R.string.ui_lyrics_mode_text),
            requireNotNull(textLabel(activity.getString(R.string.ui_save_changes))),
        ).forEach { view ->
            val bounds = Rect()
            val description = "$name: ${view.text}, ${view.width} × ${view.height}"
            assertTrue(description, view.getGlobalVisibleRect(bounds))
            assertTrue("$description, $bounds", (bounds.width() == view.width) && (bounds.height() == view.height))
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun composingChineseInHiddenTextKeepsTimesAndMapsSelectionBackToCodes() {
        val input = openFocusedTextEditor("[00:01.00]A\n[00:02.125]B")
        val clock = views().single { it.contentDescription == activity.getString(R.string.ui_lyrics_hide_times) }
        clock.performClick()
        input.setSelection(2, 3)
        val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
        assertTrue(connection.setComposingText("zhong", 1))
        assertEquals(2, android.view.inputmethod.BaseInputConnection.getComposingSpanStart(input.text))
        assertEquals(7, android.view.inputmethod.BaseInputConnection.getComposingSpanEnd(input.text))
        assertTrue(connection.commitText("中", 1))
        assertEquals("A\n中", input.text.toString())
        assertEquals(3, input.selectionEnd)
        assertEquals(-1, android.view.inputmethod.BaseInputConnection.getComposingSpanStart(input.text))
        input.setSelection(2, 3)
        clock.performClick()
        val coded = "[00:01.00]A\n[00:02.125]中"
        assertEquals(coded, input.text.toString())
        assertEquals(coded.lastIndex, input.selectionStart)
        assertEquals(coded.length, input.selectionEnd)
    }
}
