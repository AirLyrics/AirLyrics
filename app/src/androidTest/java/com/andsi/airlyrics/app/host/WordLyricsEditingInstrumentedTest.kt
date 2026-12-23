package com.andsi.airlyrics.app.host

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.i18n.LanguageSettingsStore
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsResultCommitter
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WordLyricsEditingInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation

    @Test fun editAllRoundTripsAllSixFormatChanges() {
        val song = SongIdentity("格式转换 ${SystemClock.elapsedRealtime()}", "Demo", durationMs = 120000L)
        val words = listOf(WordByWordSegment("清", 1000, 1500), WordByWordSegment("风", 1500, 2000))
        val initial = LyricsProviderResult(
            "local", "Local", "",
            wordByWordLines = listOf(WordByWordLine(1000, 2000, "清风", words)),
        )
        val token = LyricsLookupCancellationToken(song.storageKey(), 1L)
        assertTrue(LyricsResultCommitter(context).applySelection(song, initial, token, approvedRevision = null))
        val originalLanguage = LanguageSettingsStore.getMode(context)
        try {
            val locale = InstrumentationRegistry.getArguments().getString("editorLocale")
            if (locale != null) instrumentation.runOnMainSync { LanguageSettingsStore.setMode(context, locale) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val word = R.string.ui_word_by_word
                val line = R.string.ui_plain
                val text = R.string.ui_untimed_lyrics
                lateinit var editAll: String
                lateinit var hideTimes: String
                lateinit var showTimes: String
                lateinit var save: String
                fun reopen(label: Int, expected: String) {
                    scenario.onActivity { activity ->
                        val host = activity.graph.uiHost
                        editAll = activity.getString(R.string.ui_lyrics_mode_text)
                        showTimes = activity.getString(R.string.ui_lyrics_show_times)
                        hideTimes = activity.getString(R.string.ui_lyrics_hide_times)
                        save = activity.getString(R.string.ui_save_changes)
                        val item = host.savedLyricsState().lyrics.single { it.title == song.title }
                        assertEquals(expected, activity.getString(label), item.typeText)
                        assertEquals(label == word, item.hasWordByWordLyrics)
                        assertEquals(label == text, item.isUntimed)
                        host.localLyricsRow(item).performClick()
                    }
                    if (label != text) {
                        val mode = awaitNode { it.text?.toString() == editAll }
                        assertTrue(mode.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    }
                    val field = awaitNode { it.isEditable }
                    assertEquals(expected, field.text.toString())
                    if (label == text) {
                        capture("plain-clock")
                        val root = awaitNode { it.parent == null && it.packageName == context.packageName }
                        val clock = root.findAccessibilityNodeInfosByText(showTimes).single { it.contentDescription == showTimes }
                        assertFalse(clock.isEnabled)
                        val selected = root.findAccessibilityNodeInfosByText(editAll).single { it.isEnabled }
                        val tabBounds = android.graphics.Rect().also(selected::getBoundsInScreen)
                        val clockBounds = android.graphics.Rect().also(clock::getBoundsInScreen)
                        assertTrue(clockBounds.left >= tabBounds.right)
                        assertTrue(
                            "Clock $clockBounds, tab $tabBounds",
                            kotlin.math.abs(clockBounds.centerY() - tabBounds.centerY()) <= 1,
                        )
                    } else if (label == line) {
                        val hide = awaitNode { it.contentDescription == hideTimes }
                        assertTrue(hide.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        val lyrics = expected.replace(Regex("""\[[0-9:.]+]"""), "")
                        awaitNode { it.isEditable && (it.text?.toString() == lyrics) }
                        capture("lrc-clock")
                        val show = awaitNode { it.contentDescription == showTimes }
                        assertTrue(show.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        awaitNode { it.isEditable && (it.text?.toString() == expected) }
                    }
                    val stored = LyricsStorage.readWordByWordLyrics(context, song.title, song.artist, song.durationMs)
                    if (label == word) {
                        assertEquals(words, stored.single().segments)
                        val clock = awaitNode { it.contentDescription == showTimes }
                        assertTrue(clock.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        awaitNode { it.isEditable && it.text?.contains("<00:01.500-00:02.000>风") == true }
                    } else {
                        assertTrue(stored.isEmpty())
                        assertEquals(expected, LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
                    }
                }
                fun convert(value: String, label: Int, expected: String = value) {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                    }
                    assertTrue(awaitNode { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                    awaitNode { it.isEditable && (it.text?.toString() == value) }
                    val button = awaitNode { (it.text?.toString() == save) && it.isEnabled }
                    assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                    awaitNode {
                        (it.parent == null) && (it.packageName == context.packageName) &&
                            it.findAccessibilityNodeInfosByText(save).isEmpty()
                    }
                    reopen(label, expected)
                }
                val synced = "[00:01.00]<00:01.00>清<00:01.50>风<00:02.00>"
                reopen(word, "清风")
                convert("[00:01.000-00:02.000]清风", line, "[00:01.00]清风")
                convert(synced, word, "清风")
                convert("清风\n\n山谷", text)
                convert("[00:03.25]山谷\n[00:04.50]回声", line)
                convert("山谷\n回声", text)
                convert(synced, word, "清风")
            }
        } finally {
            instrumentation.runOnMainSync { LanguageSettingsStore.setMode(context, originalLanguage) }
            LyricsStorage.deleteLocalLyrics(context, song)
        }
    }

    @Test fun emptyDraftSurvivesRecreationWithoutReplacingSavedWords() {
        val song = SongIdentity("临时清空 ${SystemClock.elapsedRealtime()}", "Demo", durationMs = 120000L)
        val words = listOf(WordByWordSegment("原", 1000, 1500), WordByWordSegment("文", 1500, 2000))
        val lines = listOf(WordByWordLine(1000, 2000, "原文", words))
        val result = LyricsProviderResult("local", "Local", "", wordByWordLines = lines)
        val token = LyricsLookupCancellationToken(song.storageKey(), 1L)
        assertTrue(LyricsResultCommitter(context).applySelection(song, result, token, approvedRevision = null))
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var editAll: String
                lateinit var save: String
                scenario.onActivity { activity ->
                    val host = activity.graph.uiHost
                    editAll = activity.getString(R.string.ui_lyrics_mode_text)
                    save = activity.getString(R.string.ui_save_changes)
                    val item = host.savedLyricsState().lyrics.single { it.title == song.title }
                    host.localLyricsRow(item).performClick()
                }
                assertTrue(awaitNode { it.text?.toString() == editAll }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                fun replaceText(value: String) {
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                    }
                    assertTrue(awaitNode { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                }
                awaitNode { it.isEditable && (it.text?.toString() == "原文") }
                replaceText("")
                awaitNode { (it.text?.toString() == save) && it.isEnabled }
                scenario.recreate()
                val restored = awaitNode { it.isEditable }
                assertTrue("Unexpected restored text: ${restored.text}", restored.isShowingHintText || restored.text.isNullOrEmpty())
                lateinit var undo: String
                scenario.onActivity { activity ->
                    assertEquals("", activity.graph.uiHost.editorSession.state.value?.text)
                    undo = activity.getString(R.string.ui_undo_last_change)
                }
                val undoButton = awaitNode { (it.contentDescription == undo) && it.isEnabled }
                assertTrue(undoButton.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode { it.isEditable && (it.text?.toString() == "原文") }
                capture("undo-restored")
                replaceText("")
                val clear = awaitNode { (it.text?.toString() == save) && it.isEnabled }
                capture("empty-draft")
                assertEquals(lines, LyricsStorage.readWordByWordLyrics(context, song.title, song.artist, song.durationMs))
                assertTrue(clear.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode {
                    it.parent == null && it.packageName == context.packageName &&
                        it.findAccessibilityNodeInfosByText(save).isEmpty()
                }
                assertEquals("", LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
                assertTrue(LyricsStorage.readWordByWordLyrics(context, song.title, song.artist, song.durationMs).isEmpty())
                scenario.onActivity { activity ->
                    val host = activity.graph.uiHost
                    val item = host.savedLyricsState().lyrics.single { it.title == song.title }
                    assertEquals(activity.getString(R.string.ui_plain), item.typeText)
                    host.localLyricsRow(item).performClick()
                }
                val mode = awaitNode { it.text?.toString() == editAll }
                capture("cleared-timeline")
                assertTrue(mode.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val empty = awaitNode { it.isEditable }
                assertTrue(empty.isShowingHintText || empty.text.isNullOrEmpty())
                val replacement = "新的一句\n再来一句"
                replaceText(replacement)
                val enabledSave = awaitNode { it.text?.toString() == save && it.isEnabled }
                assertTrue(enabledSave.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode {
                    it.parent == null && it.packageName == context.packageName &&
                        it.findAccessibilityNodeInfosByText(save).isEmpty()
                }
                scenario.onActivity { activity ->
                    val host = activity.graph.uiHost
                    val item = host.savedLyricsState().lyrics.single { it.title == song.title }
                    assertEquals(activity.getString(R.string.ui_untimed_lyrics), item.typeText)
                    host.localLyricsRow(item).performClick()
                }
                awaitNode { it.isEditable && it.text?.toString() == replacement }
                capture("reopened-plain-text")
            }
        } finally {
            LyricsStorage.deleteLocalLyrics(context, song)
        }
    }

    @Test fun editAllShowsConsecutiveLyricsWithoutTimingCodes() {
        val song = SongIdentity("编辑练习 ${SystemClock.elapsedRealtime()}", "Demo", durationMs = 120000L)
        val lines = List(18) { index ->
            val start = (index + 1) * 5000L
            val lyric = listOf("沿着长长的小路看晚霞慢慢落下", "听见风从树梢经过", "云朵轻轻飘过山岗")[index % 3]
            val words = lyric.mapIndexed { i, c ->
                val wordStart = start + (i * 300)
                WordByWordSegment(c.toString(), wordStart, wordStart + 270)
            }
            WordByWordLine(start, start + 4800, lyric, words)
        }
        val result = LyricsProviderResult("local", "Local", "", wordByWordLines = lines)
        val token = LyricsLookupCancellationToken(song.storageKey(), 1L)
        assertTrue(LyricsResultCommitter(context).applySelection(song, result, token, approvedRevision = null))
        val originalLanguage = LanguageSettingsStore.getMode(context)
        try {
            val locale = InstrumentationRegistry.getArguments().getString("editorLocale")
            if (locale != null) instrumentation.runOnMainSync { LanguageSettingsStore.setMode(context, locale) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var editAll: String
                lateinit var save: String
                lateinit var editLine: String
                lateinit var confirm: String
                lateinit var show: String
                lateinit var hide: String
                scenario.onActivity { activity ->
                    val host = activity.graph.uiHost
                    editAll = activity.getString(R.string.ui_lyrics_mode_text)
                    save = activity.getString(R.string.ui_save_changes)
                    editLine = activity.getString(R.string.ui_edit_line)
                    confirm = activity.getString(R.string.ui_confirm_line)
                    show = activity.getString(R.string.ui_lyrics_show_times)
                    hide = activity.getString(R.string.ui_lyrics_hide_times)
                    val item = host.savedLyricsState().lyrics.single { it.title == song.title }
                    host.localLyricsRow(item).performClick()
                }
                val clock = awaitNode { it.contentDescription == hide && it.isClickable }
                assertTrue(clock.text.isNullOrEmpty())
                capture("timeline-shown")
                val settled = awaitNode { it.contentDescription == hide && it.isClickable }
                val clockBounds = android.graphics.Rect().also(settled::getBoundsInScreen)
                holdClock(clockBounds, hide, "timeline-tooltip")
                assertTrue(settled.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val row = awaitNode { it.isClickable && it.contentDescription == lines.first().text }
                capture("timeline-hidden")
                assertTrue(row.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                assertTrue(awaitNode { it.text?.toString() == editLine }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode { it.isEditable && it.text?.toString() == "沿" }
                capture("line-editor")
                val applyLine = awaitNode { it.text?.toString() == confirm && it.isVisibleToUser }
                assertTrue(applyLine.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val mode = awaitNode { it.text?.toString() == editAll }
                assertTrue(mode.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val bulkClock = awaitNode { it.contentDescription == show && it.isClickable }
                assertEquals(clockBounds.left, android.graphics.Rect().also(bulkClock::getBoundsInScreen).left)
                val input = awaitNode { it.isEditable && !it.text.isNullOrEmpty() }
                assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                capture("bulk-editor")
                val original = lines.joinToString("\n") { it.text }
                assertEquals(original, input.text.toString())
                val replacement = original.replaceFirst("沿", "顺")
                val edit = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, replacement)
                }
                assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, edit))
                val selection = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 3)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 3)
                }
                val changed = awaitNode { it.isEditable && it.text?.toString() == replacement }
                assertTrue(changed.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection))
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DEL)
                val shortened = replacement.removeRange(2, 3)
                val edited = awaitNode { it.isEditable && it.text?.toString() == shortened && it.isFocused }
                capture("all-plain")
                val hiddenClock = awaitNode { it.isClickable && it.contentDescription == show }
                holdClock(android.graphics.Rect().also(hiddenClock::getBoundsInScreen), show, "bulk-tooltip")
                val held = awaitNode { it.isEditable && it.text?.toString() == shortened && it.isFocused }
                assertEquals(edited.textSelectionStart, held.textSelectionStart)
                assertEquals(edited.textSelectionEnd, held.textSelectionEnd)
                assertTrue(awaitNode { it.contentDescription == show }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val coded = awaitNode { it.isEditable && it.text?.contains("<00:05.900-00:06.170>长") == true }
                assertTrue(coded.text?.contains("<00:05.600-00:05.870>长") == false)
                capture("all-codes")
                assertTrue(awaitNode { it.contentDescription == hide }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode { it.isEditable && it.text?.toString() == shortened }
                capture("all-return")
                assertTrue(awaitNode { it.text?.toString() == save }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitNode {
                    (it.parent == null) && (it.packageName == context.packageName) &&
                        it.findAccessibilityNodeInfosByText(save).isEmpty()
                }
                val saved = LyricsStorage.readWordByWordLyrics(context, song.title, song.artist, song.durationMs)
                assertEquals(lines.first().segments.first().copy(text = "顺"), saved.first().segments.first())
                assertEquals(
                    lines.first().segments.filterIndexed { index, _ -> index != 2 }.drop(1),
                    saved.first().segments.drop(1),
                )
                assertEquals(lines.drop(1), saved.drop(1))
            }
        } finally {
            instrumentation.runOnMainSync { LanguageSettingsStore.setMode(context, originalLanguage) }
            LyricsStorage.deleteLocalLyrics(context, song)
        }
    }

    private fun holdClock(clockBounds: android.graphics.Rect, actionName: String, name: String) {
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int) {
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action,
                clockBounds.exactCenterX(), clockBounds.exactCenterY(), 0,
            )
            try {
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
        try {
            automation.executeAndWaitForEvent(
                { touch(MotionEvent.ACTION_DOWN) },
                { event -> event.eventType == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_LONG_CLICKED },
                ViewConfiguration.getLongPressTimeout() + 2000L,
            )
            capture(name)
        } finally {
            touch(MotionEvent.ACTION_UP)
        }
        awaitNode { it.isClickable && it.contentDescription == actionName }
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureEditor") != "true") return
        automation.waitForIdle(500, 5000)
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
            automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun awaitNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            automation.waitForIdle(100, 5000)
            automation.rootInActiveWindow?.let { root ->
                val nodes = ArrayDeque<AccessibilityNodeInfo>()
                nodes.add(root)
                while (nodes.isNotEmpty()) {
                    val node = nodes.removeFirst()
                    if (matches(node)) return node
                    repeat(node.childCount) { node.getChild(it)?.let(nodes::add) }
                }
            }
        } while (SystemClock.uptimeMillis() < deadline)
        error("Editor control did not appear")
    }
}
