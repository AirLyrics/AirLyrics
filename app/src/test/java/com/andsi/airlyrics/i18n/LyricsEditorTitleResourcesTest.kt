package com.andsi.airlyrics.i18n

import android.widget.TextView
import androidx.core.view.ViewCompat
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.storage.LyricsStorageTestBase
import com.andsi.airlyrics.testutil.awaitUiCondition
import com.andsi.airlyrics.testutil.descendants
import com.andsi.airlyrics.testutil.seedLegacyWordLyrics
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class LyricsEditorTitleResourcesTest : LyricsStorageTestBase() {
    @Test
    fun editorHeadingDisplaysTheUnmodifiedSongNameInEveryBundledLocale() {
        val song = "A long song / 歌曲 %s"
        val line = WordByWordLine(1000, 2000, "Lyrics", listOf(WordByWordSegment("Lyrics", 1000, 2000)))
        assertTrue(seedLegacyWordLyrics(context, song, "Artist", 10000, listOf(line)))

        val originalQualifiers = RuntimeEnvironment.getQualifiers()
        try {
            for (qualifier in listOf("en-rUS", "es-rES", "ja-rJP", "zh-rCN", "zh-rTW")) {
                RuntimeEnvironment.setQualifiers("$qualifier-w400dp-h900dp-mdpi")
                Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
                    val activity = controller.get()
                    val locale = activity.resources.configuration.locales[0]
                    assertEquals(qualifier, "${locale.language}-r${locale.country}")
                    val host = activity.graph.uiHost
                    val lyrics = host.savedLyricsState().lyrics.single()
                    assertTrue(host.localLyricsRow(lyrics).performClick())
                    awaitUiCondition { (ShadowDialog.getLatestDialog() as? BottomSheetDialog)?.isShowing == true }
                    val dialog = ShadowDialog.getLatestDialog() as BottomSheetDialog
                    val heading = descendants(requireNotNull(dialog.window).decorView)
                        .asSequence()
                        .filterIsInstance<TextView>()
                        .single { it.isShown && ViewCompat.isAccessibilityHeading(it) }
                    assertEquals(qualifier, song, heading.text.toString())
                }
                ShadowDialog.reset()
            }
        } finally {
            RuntimeEnvironment.setQualifiers(originalQualifiers)
            ShadowDialog.reset()
        }
    }
}
