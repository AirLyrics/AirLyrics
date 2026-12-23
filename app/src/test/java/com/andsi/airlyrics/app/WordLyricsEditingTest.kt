package com.andsi.airlyrics.app

import com.andsi.airlyrics.testutil.seedLegacyWordLyrics
import android.animation.ValueAnimator
import android.app.Dialog
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.floating.FloatingLyricsWindow
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.storage.LyricsStorageTestBase
import com.andsi.airlyrics.lyrics.storage.WordByWordLyricsStorageOps
import com.andsi.airlyrics.testutil.awaitUiCondition as await
import com.andsi.airlyrics.testutil.descendants
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
class WordLyricsEditingTest : LyricsStorageTestBase() {
    private lateinit var controller: ActivityController<MainActivity>
    private val activity get() = controller.get()
    private val line = WordByWordLine(
        1001, 3789, "Hello world", listOf(
            WordByWordSegment("Hello ", 1001, 2111), WordByWordSegment("world", 2444, 3789),
        ), translatedText = "你好",
    )
    private val originalRaw = "<00:01.001>Hello <00:02.111><00:02.444>world<00:03.789>"

    @Before fun open() {
        assertTrue(seedLegacyWordLyrics(context, "Song", "Artist", 10000, listOf(line)))
        controller = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        val host = activity.graph.uiHost
        host.localLyricsRow(host.savedLyricsState().lyrics.single()).performClick()
        await { ShadowDialog.getLatestDialog() is BottomSheetDialog && row() != null }
    }

    @After fun close() { controller.close(); ShadowDialog.reset() }

    @Test fun focusedEditorTemporarilyHidesFloatingLyricsWithoutStoppingThem() {
        ShadowSettings.setCanDrawOverlays(true)
        val overlay = FloatingLyricsWindow(activity) {}
        try {
            val editor = dialog()
            editor.onWindowFocusChanged(false)
            assertTrue(overlay.show())
            val root = requireNotNull(overlay.textView).rootView
            assertEquals(View.VISIBLE, root.visibility)
            editor.onWindowFocusChanged(true)
            assertEquals(View.INVISIBLE, root.visibility)
            assertTrue(overlay.isVisible)
            editor.onWindowFocusChanged(false)
            assertEquals(View.VISIBLE, root.visibility)
            editor.onWindowFocusChanged(true)
            editor.dismiss()
            await { !editor.isShowing }
            assertEquals(View.VISIBLE, root.visibility)
        } finally {
            overlay.hide()
            ShadowSettings.setCanDrawOverlays(false)
        }
    }

    @Test fun wholeLineInitiallyShowsLyricsAndExpandsToExactTimes() {
        row()!!.performClick()
        await { views().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == activity.getString(R.string.ui_edit_line) } }
        button(R.string.ui_edit_line).performClick()
        await { inputs().size == 7 }
        val raw = inputs().single { it.text.toString() == originalRaw }
        assertFalse(raw.isShown)
        assertFalse(
            views().filterIsInstance<TextView>().any {
                it.isShown && it.text.toString() == activity.getString(R.string.ui_lyrics_show_times)
            },
        )
        assertTrue(views().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == line.text })
        button(R.string.ui_lyrics_line_text).performClick()
        assertTrue(raw.isShown)
    }

    @Test fun tappingLyricsEditsTextAndCarriesSelectionAcrossCodeSwitches() {
        row()!!.performClick()
        await { views().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == activity.getString(R.string.ui_edit_line) } }
        button(R.string.ui_edit_line).performClick()
        val preview = views().filterIsInstance<TextView>().single { it.isShown && it.text.toString() == line.text }
        assertTrue("The plain lyric should be editable", preview.performClick())
        val input = inputs().single { it.isShown && it.text.toString() == line.text }
        input.text.replace(6, 11, "there")
        input.setSelection(6, 9)
        button(R.string.ui_lyrics_line_text).performClick()
        assertEquals(originalRaw.replace("world", "there"), input.text.toString())
        assertEquals("the", input.text.substring(input.selectionStart, input.selectionEnd))
        input.text.replace(input.text.indexOf("444"), input.text.indexOf("444") + 3, "650")
        input.setSelection(input.text.indexOf("there") + 2)
        button(R.string.ui_lyrics_line_text).performClick()
        assertEquals("Hello there", input.text.toString())
        assertEquals(8, input.selectionStart)
        assertTrue(input.hasFocus())
        input.text.delete(0, 6)
        button(R.string.ui_lyrics_line_text).performClick()
        assertEquals("<00:02.650>there<00:03.789>", input.text.toString())
        button(R.string.ui_lyrics_line_text).performClick()
        assertEquals("there", input.text.toString())
        assertTrue(button(R.string.ui_confirm_line).isEnabled)
        button(R.string.ui_confirm_line).performClick()
        await { inputs().isEmpty() }
        button(R.string.ui_save_changes).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
        val saved = WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000).single()
        assertEquals(listOf(WordByWordSegment("there", 2650, 3789)), saved.segments)
        assertEquals("你好", saved.translatedText)
    }

    @Test fun hidingTimeColumnKeepsBackgroundVocalsIdentifiable() {
        button(R.string.ui_lyrics_mode_text).performClick()
        button(R.string.ui_lyrics_show_times).performClick()
        val input = inputs().single()
        input.text.insert(input.text.indexOf("[00:01.001-") + 1, "bg ")
        button(R.string.ui_lyrics_mode_timeline).performClick()
        val label = activity.getString(R.string.ui_lyrics_background)
        await { views().any { it is TextView && it.isShown && it.text.contains(label) } }
        button(R.string.ui_lyrics_hide_times).performClick()
        await { views().none { it is TextView && it.isShown && it.text.contains("00:01.001") } }
        assertTrue(views().any { it is TextView && it.isShown && it.text.contains(label) })
        assertTrue(row()!!.contentDescription.contains(label))
    }

    @Test fun clockStaysInPlaceAndEachTabKeepsItsOwnTimingVisibility() {
        val clock = button(R.string.ui_lyrics_hide_times)
        await { clock.isLaidOut }
        val left = clock.left
        val original = row()!!.contentDescription.toString()
        assertTrue(original.contains("00:01.001"))
        assertTrue(clock.isSelected)
        fun checkHint(label: Int) {
            assertNull(clock.tooltipText)
            assertEquals(activity.getString(label), clock.contentDescription)
            val selected = clock.isSelected
            assertTrue(clock.performLongClick())
            assertEquals(selected, clock.isSelected)
        }
        checkHint(R.string.ui_lyrics_hide_times)
        assertFalse(clock is TextView && clock.text.isNotEmpty())
        val before = activity.graph.uiHost.editorSession.state.value!!.text
        clock.performClick()
        await { views().filterIsInstance<TextView>().none { it.isShown && it.text.contains("00:01.001") } }
        assertEquals(line.text, row()!!.contentDescription.toString())
        assertSame(clock, button(R.string.ui_lyrics_show_times))
        checkHint(R.string.ui_lyrics_show_times)
        assertEquals(before, activity.graph.uiHost.editorSession.state.value!!.text)
        row()!!.performClick()
        await { views().filterIsInstance<TextView>().any { it.isShown && it.text == activity.getString(R.string.ui_edit_line) } }
        clock.performClick()
        assertTrue(button(R.string.ui_edit_line).isShown)
        assertEquals(original, row()!!.contentDescription.toString())
        clock.performClick()
        button(R.string.ui_lyrics_mode_text).performClick()
        await { inputs().singleOrNull()?.isLaidOut == true }
        assertSame(clock, button(R.string.ui_lyrics_show_times))
        assertEquals(left, clock.left)
        clock.performClick()
        assertTrue(inputs().single().text.contains("00:01.001"))
        button(R.string.ui_lyrics_mode_timeline).performClick()
        assertSame(clock, button(R.string.ui_lyrics_show_times))
        assertEquals(line.text, row()!!.contentDescription.toString())
        button(R.string.ui_lyrics_mode_text).performClick()
        assertSame(clock, button(R.string.ui_lyrics_hide_times))
        assertTrue(inputs().single().text.contains("00:01.001"))
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w320dp-h740dp-mdpi")
    fun timecodeSwitchCanReverseAndReducedMotionSettlesImmediately() {
        button(R.string.ui_lyrics_mode_text).performClick()
        val toggle = button(R.string.ui_lyrics_show_times)
        await { toggle.isLaidOut }
        fun tint() = (toggle.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor
        val inactive = tint()
        val paused = ShadowChoreographer.isPaused()
        val delay = ShadowChoreographer.getFrameDelay()
        val scale = ValueAnimator.getDurationScale()
        fun setScale(value: Float) = ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java, "setDurationScale",
            ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, value),
        )
        try {
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            toggle.performClick()
            assertTrue(toggle.isSelected)
            assertEquals(activity.getString(R.string.ui_lyrics_hide_times), toggle.contentDescription.toString())
            repeat(5) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            assertTrue(inputs().single().alpha < 1f)
            val midway = tint()
            assertNotEquals(inactive, midway)
            toggle.performClick()
            assertEquals(midway, tint())
            assertFalse(toggle.isSelected)
            toggle.performClick()
            repeat(16) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            assertNotEquals(midway, tint())
            assertTrue(toggle.isSelected)
            assertEquals(1f, inputs().single().alpha, 0f)
            setScale(0f)
            toggle.performClick()
            assertEquals(inactive, tint())
            val input = inputs().single { it.text.toString() == line.text }
            assertTrue(input.isShown)
            assertEquals(1f, input.alpha, 0f)
            toggle.performClick()
            input.setText("<bad>invalid")
            toggle.performClick()
            assertEquals("<bad>invalid", input.text.toString())
            assertTrue(toggle.isSelected)
        } finally {
            setScale(scale)
            ShadowChoreographer.setFrameDelay(delay)
            ShadowChoreographer.setPaused(paused)
        }
    }

    private fun undoButton(): View = views().single {
        it.isShown && it.isClickable && it.contentDescription in setOf(
            activity.getString(R.string.ui_undo), activity.getString(R.string.ui_undo_last_change),
        )
    }

    @Test fun undoRestoresHiddenWordTimesSelectionAndEarlierEdits() {
        assertFalse(undoButton().isEnabled)
        button(R.string.ui_lyrics_mode_text).performClick()
        val input = inputs().single()
        input.requestFocus()
        input.setSelection(0, 6)
        assertFalse(undoButton().isEnabled)
        input.text.delete(0, 6)
        input.text.clear()
        assertTrue(undoButton().isEnabled)
        undoButton().performClick()
        assertEquals("world", input.text.toString())
        button(R.string.ui_lyrics_show_times).performClick()
        assertTrue(input.text.contains("<00:02.444-00:03.789>world"))
        undoButton().performClick()
        assertEquals(line.text, input.text.toString())
        assertEquals(0, input.selectionStart)
        assertEquals(6, input.selectionEnd)
        assertFalse(undoButton().isEnabled)
        button(R.string.ui_save_changes).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
        assertEquals(line, WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000).single())
    }

    @Test fun undoFromTimelineRestoresThePreviousWordCodes() {
        button(R.string.ui_lyrics_mode_text).performClick()
        button(R.string.ui_lyrics_show_times).performClick()
        val original = inputs().single().text.toString()
        inputs().single().setText(original.replace("00:02.444", "00:02.500"))
        button(R.string.ui_lyrics_mode_timeline).performClick()
        await { row()?.isShown == true }
        undoButton().performClick()
        assertEquals(original, inputs().single().text.toString())
        assertFalse(undoButton().isEnabled)
        button(R.string.ui_save_changes).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
        assertEquals(line, WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000).single())
    }

    @Test fun undoRestoresDeletedTimelineRowAfterRecreation() {
        row()!!.performClick()
        val delete = activity.getString(R.string.ui_delete_lyric_line)
        await { views().any { it.isShown && it.contentDescription == delete } }
        button(R.string.ui_delete).performClick()
        await { views().any { it is TextView && it.isShown && it.text == activity.getString(R.string.ui_add_next_line) } }
        controller.recreate()
        await { ShadowDialog.getLatestDialog()?.isShowing == true && views().any {
            it.isShown && it.contentDescription == activity.getString(R.string.ui_undo_last_change)
        } }
        undoButton().performClick()
        await { row()?.contentDescription?.contains(line.text) == true }
        assertFalse(undoButton().isEnabled)
        button(R.string.ui_save_changes).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
        assertEquals(line, WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000).single())
    }

    @Test fun ordinaryLrcPastedOverHiddenWordsUsesTheNewLineTime() {
        button(R.string.ui_lyrics_mode_text).performClick()
        inputs().single().setText("[00:05.00]Different")
        button(R.string.ui_save_changes).performClick()
        val host = activity.graph.uiHost
        await { host.editorSession.state.value == null }
        val saved = host.savedLyricsState().lyrics.single()
        assertEquals(activity.getString(R.string.ui_plain), saved.typeText)
        host.localLyricsRow(saved).performClick()
        await { host.editorSession.state.value?.text == "[00:05.00]Different" }
    }

    @Test fun timelineDeletionOfLastWordRowKeepsOnlyTheOrdinaryLyric() {
        button(R.string.ui_lyrics_mode_text).performClick()
        button(R.string.ui_lyrics_show_times).performClick()
        inputs().single().append("\n[00:05.000-00:06.000][line]Remaining")
        button(R.string.ui_lyrics_mode_timeline).performClick()
        await { views().any { it is TextView && it.isShown && it.text.contains("Remaining") } }
        row()!!.performClick()
        await { views().any { it.isShown && it.contentDescription == activity.getString(R.string.ui_delete_lyric_line) } }
        button(R.string.ui_delete).performClick()
        button(R.string.ui_save_changes).performClick()
        val host = activity.graph.uiHost
        await { host.editorSession.state.value == null }
        val saved = host.savedLyricsState().lyrics.single()
        assertEquals(activity.getString(R.string.ui_plain), saved.typeText)
        host.localLyricsRow(saved).performClick()
        await { host.editorSession.state.value?.text == "[00:05.00]Remaining" }
    }

    @Test fun savingEmptyEditAllKeepsTheSongAsAnEditablePlainRecord() {
        button(R.string.ui_lyrics_mode_text).performClick()
        inputs().single().text.clear()
        saveAndReopenClearedLyrics()
    }

    @Test fun deletingTheFinalTimelineRowCanBeSaved() {
        row()!!.performClick()
        await { views().any { it.isShown && it.contentDescription == activity.getString(R.string.ui_delete_lyric_line) } }
        button(R.string.ui_delete).performClick()
        saveAndReopenClearedLyrics()
    }

    private fun saveAndReopenClearedLyrics() {
        val host = activity.graph.uiHost
        val original = host.savedLyricsState().lyrics.single()
        val save = button(R.string.ui_save_changes)
        assertTrue(save.isEnabled)
        save.performClick()
        await { host.editorSession.state.value == null }
        val saved = host.savedLyricsState().lyrics.single()
        assertEquals(original.indexKey, saved.indexKey)
        assertEquals(activity.getString(R.string.ui_plain), saved.typeText)
        assertFalse(saved.hasWordByWordLyrics)
        assertFalse(saved.isUntimed)
        host.localLyricsRow(saved).performClick()
        await { host.editorSession.state.value?.text == "" }
    }

    @Test fun clearingEditAllAllowsNewLyricsToReopenAsText() {
        button(R.string.ui_lyrics_mode_text).performClick()
        inputs().single().text.clear()
        assertTrue(button(R.string.ui_save_changes).isEnabled)
        inputs().single().setText("New verse\nSecond line")
        assertTrue(button(R.string.ui_save_changes).isEnabled)
        button(R.string.ui_save_changes).performClick()
        val host = activity.graph.uiHost
        await { host.editorSession.state.value == null }
        val saved = host.savedLyricsState().lyrics.single()
        assertEquals(activity.getString(R.string.ui_untimed_lyrics), saved.typeText)
        assertTrue(saved.isUntimed)
        assertFalse(saved.hasWordByWordLyrics)
        host.localLyricsRow(saved).performClick()
        await { host.editorSession.state.value?.text == "New verse\nSecond line" }
    }

    @Test fun removingWordTagsKeepsLineTimingAndChangesTheSavedLabel() {
        button(R.string.ui_lyrics_mode_text).performClick()
        button(R.string.ui_lyrics_show_times).performClick()
        val input = inputs().single()
        input.setText("[00:01.001-00:03.789]")
        assertFalse(button(R.string.ui_save_changes).isEnabled)
        input.setText("[00:01.001-00:03.789]New verse")
        button(R.string.ui_save_changes).performClick()
        val host = activity.graph.uiHost
        await { host.editorSession.state.value == null }
        val saved = host.savedLyricsState().lyrics.single()
        assertEquals(activity.getString(R.string.ui_plain), saved.typeText)
        assertFalse(saved.hasWordByWordLyrics)
        host.localLyricsRow(saved).performClick()
        await { host.editorSession.state.value?.text?.contains("New verse") == true }
        assertTrue(host.editorSession.state.value!!.text.startsWith("[00:01."))
    }

    @Test fun editAllTogglesAtSelectionAndSavesTheRemainingTimedWords() {
        button(R.string.ui_lyrics_mode_text).performClick()
        val input = inputs().single()
        input.requestFocus()
        input.setSelection(6, 9)
        button(R.string.ui_lyrics_show_times).performClick()
        assertEquals("wor", input.text.substring(input.selectionStart, input.selectionEnd))
        assertTrue(input.hasFocus())
        val ms = input.text.indexOf("444")
        input.text.replace(ms, ms + 3, "650")
        input.setSelection(input.text.indexOf("world") + 2)
        button(R.string.ui_lyrics_hide_times).performClick()
        assertEquals(8, input.selectionStart)
        input.text.delete(0, 6)
        controller.recreate()
        await { ShadowDialog.getLatestDialog()?.isShowing == true && inputs().any { it.isShown } }
        button(R.string.ui_lyrics_show_times).performClick()
        assertTrue(inputs().single().text.contains("<00:02.650-00:03.789>world"))
        button(R.string.ui_lyrics_hide_times).performClick()
        assertEquals("world", inputs().single().text.toString())
        button(R.string.ui_save_changes).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
        val saved = WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000).single()
        assertEquals(listOf(WordByWordSegment("world", 2650, 3789)), saved.segments)
        assertEquals("你好", saved.translatedText)
    }

    @Test fun textCorrectionsRetainTimesAndTranslationAfterRecreation() {
        button(R.string.ui_lyrics_mode_text).performClick()
        assertEquals(line.text, inputs().single().text.toString())
        inputs().single().setText("Hello everyone")
        controller.recreate()
        await { ShadowDialog.getLatestDialog()?.isShowing == true && inputs().any { it.isShown } }
        assertEquals("Hello everyone", inputs().single().text.toString())
        button(R.string.ui_save_changes).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
        assertEquals(
            line.copy(text = "Hello everyone", segments = listOf(line.segments.first(), line.segments.last().copy(text = "everyone"))),
            WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000).single(),
        )
    }

    @Test fun switchingBetweenLyricsAndCodesPreservesBothEditsAndInvalidDrafts() {
        button(R.string.ui_lyrics_mode_text).performClick()
        val input = inputs().single()
        input.setText("Hello\nworld")
        button(R.string.ui_lyrics_show_times).performClick()
        assertEquals("Hello\nworld", input.text.toString())
        assertTrue(
            views().filterIsInstance<TextView>().any {
                it.isShown && it.text.toString() == activity.getString(R.string.ui_lyrics_word_structure, 1)
            },
        )
        input.setText("Hello friend")
        button(R.string.ui_lyrics_show_times).performClick()
        assertTrue(input.text.toString().contains("<00:02.444-00:03.789>friend"))
        input.setText(input.text.toString().replace("00:02.444", "00:02.500"))
        button(R.string.ui_lyrics_hide_times).performClick()
        assertEquals("Hello friend", input.text.toString())
        button(R.string.ui_save_changes).performClick()
        await { activity.graph.uiHost.editorSession.state.value == null }
        val saved = WordByWordLyricsStorageOps.readWordByWordLyrics(context, "Song", "Artist", 10000).single()
        assertEquals(line.segments.last().copy(text = "friend", startMs = 2500), saved.segments.last())
        assertEquals(line.translatedText, saved.translatedText)
    }

    private fun views() = descendants(dialog().window!!.decorView)
    private fun dialog(): Dialog = requireNotNull(ShadowDialog.getLatestDialog()?.takeIf { it.isShowing })
    private fun row(): View? = ShadowDialog.getLatestDialog()?.window?.decorView?.let { root ->
        descendants(root).filterIsInstance<RecyclerView>().singleOrNull()
            ?.findViewHolderForAdapterPosition(0)?.itemView?.let { item ->
                descendants(item).firstOrNull { it.isClickable && !it.contentDescription.isNullOrEmpty() }
            }
    }
    private fun inputs() = views().filterIsInstance<EditText>()
    private fun button(res: Int): View {
        val name = activity.getString(res)
        return views().first {
            it.isShown && when (res) {
                R.string.ui_lyrics_show_times, R.string.ui_lyrics_hide_times -> it.contentDescription == name
                else -> it is TextView && it.text.toString() == name
            }
        }
    }
}
