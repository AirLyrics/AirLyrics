package com.andsi.airlyrics.lyrics.storage

import com.andsi.airlyrics.testutil.seedLegacyWordLyrics
import com.andsi.airlyrics.testutil.seedPlainLyrics
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.providers.LocalLyricsProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LyricsStorageCrossFormatLifecycleTest : LyricsStorageTestBase() {
    @Test
    fun importWordByWordLyrics_marksGeneratedPlainFallbackSource() {
        val result = LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "word-by-word-fallback-source.lrc",
                text = """
                    [00:10.00]<00:10.00>valid
                """.trimIndent(),
            ),
            title = "Karaoke Fallback Source",
            artist = "AndSi",
            durationMs = 10_000L,
        )

        val info = LyricsStorage.readLyricsTextInfo(context, "Karaoke Fallback Source", "AndSi", 10_000L)

        assertTrue(result is LyricsStorage.ImportLyricsResult.Saved)
        assertEquals("karaoke_fallback", LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK)
        assertEquals("karaoke_fallback", info?.provenance)
    }

    @Test
    fun updateWordByWordLyrics_syncsGeneratedPlainFallbackAndPreservesTranslation() {
        LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "word-by-word-fallback-sync.lrc",
                text = """
                    [00:10.00]<00:10.00>old
                    [00:10.00]旧翻译
                """.trimIndent(),
            ),
            title = "Karaoke Fallback Sync",
            artist = "AndSi",
            durationMs = 10_000L,
        )
        val item = LyricsStorage.listRecentLyrics(context, limit = 8)
            .single { it.title == "Karaoke Fallback Sync" }

        replaceWordInEditor(item, original = "old", replacement = "new")

        assertEquals(
            "[00:10.00]new / 旧翻译",
            LyricsStorage.readLyricsText(context, "Karaoke Fallback Sync", "AndSi", 10_000L),
        )
    }

    @Test
    fun importWordByWordLyrics_blocksWhenManualPlainLyricsExist() {
        val manualPlain = "[00:10.00]manual plain"
        assertTrue(
            seedPlainLyrics(
                context = context,
                title = "Karaoke Manual Plain",
                artist = "AndSi",
                durationMs = 10_000L,
                lineLrc = manualPlain,
                provenance = LyricsStorage.PROVENANCE_MANUAL_IMPORT,
            ),
        )
        val result = LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "word-by-word-manual-plain.lrc",
                text = "[00:10.00]<00:10.00>karaoke",
            ),
            title = "Karaoke Manual Plain",
            artist = "AndSi",
            durationMs = 10_000L,
        )

        assertTrue(result is LyricsStorage.ImportLyricsResult.PlainLyricsAlreadyExists)
        assertFalse(LyricsStorage.hasWordByWordLyrics(context, "Karaoke Manual Plain", "AndSi", 10_000L))
        assertEquals(manualPlain, LyricsStorage.readLyricsText(context, "Karaoke Manual Plain", "AndSi", 10_000L))
    }

    @Test
    fun importPlainLyrics_blocksWhenWordByWordLyricsExist() {
        val wordByWordResult = LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "word-by-word-before-plain.lrc",
                text = "[00:10.00]<00:10.00>karaoke",
            ),
            title = "Plain Blocked By Karaoke",
            artist = "AndSi",
            durationMs = 10_000L,
        )
        val plainResult = LyricsStorage.importLyricsTextFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "plain-after-word-by-word.lrc",
                text = "[00:10.00]manual plain",
            ),
            title = "Plain Blocked By Karaoke",
            artist = "AndSi",
            durationMs = 10_000L,
        )

        assertTrue(wordByWordResult is LyricsStorage.ImportLyricsResult.Saved)
        assertTrue(plainResult is LyricsStorage.ImportLyricsResult.WordByWordLyricsAlreadyExists)
        assertEquals(
            "[00:10.00]karaoke",
            LyricsStorage.readLyricsText(context, "Plain Blocked By Karaoke", "AndSi", 10_000L),
        )
    }

    @Test
    fun importWordByWordLyrics_replacesGeneratedPlainFallback() {
        val firstResult = LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "word-by-word-first-fallback.lrc",
                text = "[00:10.00]<00:10.00>old",
            ),
            title = "Karaoke Replace Fallback",
            artist = "AndSi",
            durationMs = 10_000L,
        )
        val secondResult = LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "word-by-word-second-fallback.lrc",
                text = "[00:10.00]<00:10.00>new",
            ),
            title = "Karaoke Replace Fallback",
            artist = "AndSi",
            durationMs = 10_000L,
            overwrite = true,
        )

        assertTrue(firstResult is LyricsStorage.ImportLyricsResult.Saved)
        assertTrue(secondResult is LyricsStorage.ImportLyricsResult.Saved)
        assertEquals(
            LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK,
            LyricsStorage.readLyricsTextInfo(
                context,
                "Karaoke Replace Fallback",
                "AndSi",
                10_000L,
            )?.provenance,
        )
        assertEquals(
            "[00:10.00]new",
            LyricsStorage.readLyricsText(context, "Karaoke Replace Fallback", "AndSi", 10_000L),
        )
    }

    @Test
    fun playbackDoesNotReadWordByWordLyricsFromAnotherVersion() {
        val title = "Shared title"
        val artist = "Same artist"
        assertEquals(
            LyricsStorage.ImportLyricsResult.Saved,
            LyricsStorage.importWordByWordLyricsFromUriWithResult(
                context, writeImportFile("studio.lrc", "[00:01.00]<00:01.00>Studio<00:02.00>"),
                title, artist, 180_000L,
            ),
        )
        assertEquals(
            "[00:01.00]Studio", LocalLyricsProvider.fetch(
                LyricsLookupRequest(context, title, artist, durationMs = 180_000L),
            ).getOrThrow()?.lineLrc,
        )

        assertNull(
            LocalLyricsProvider.fetch(
                LyricsLookupRequest(context, title, artist, durationMs = 300_000L),
            ).getOrThrow(),
        )
        assertTrue(LyricsStorage.readWordByWordLyrics(context, title, artist, 300_000L).isEmpty())
    }

    @Test
    fun importingAndEditingPlainLyricsPreservesAnotherVersion() {
        val title = "Shared title"
        val artist = "Same artist"
        val studioLyrics = "[00:01.00]Studio lyrics"
        fun importPlain(name: String, lyrics: String, durationMs: Long, overwrite: Boolean) {
            assertEquals(
                LyricsStorage.ImportLyricsResult.Saved,
                LyricsStorage.importLyricsTextFromUriWithResult(
                    context, writeImportFile(name, lyrics), title, artist, durationMs, overwrite = overwrite,
                ),
            )
        }
        importPlain("studio.lrc", studioLyrics, 180_000L, overwrite = false)
        importPlain("live.lrc", "[00:02.00]Live lyrics", 300_000L, overwrite = false)
        importPlain("live-replacement.lrc", "[00:03.00]Updated live lyrics", 300_000L, overwrite = true)

        val live = LyricsStorage.listAllLyrics(context).single { it.durationMs == 300_000L }
        assertEquals(
            "[00:03.00]Updated live lyrics", LyricsStorage.readLocalLyricsItemText(
                context, live, LyricsStorage.LocalLyricsEditTarget.PLAIN,
            ),
        )
        assertTrue(LyricsStorage.updateLyricsItemTextWithResult(context, live, "[00:04.00]Edited live lyrics").saved)

        assertEquals(studioLyrics, LyricsStorage.readLyricsText(context, title, artist, 180_000L))
        assertEquals("[00:04.00]Edited live lyrics", LyricsStorage.readLyricsText(context, title, artist, 300_000L))
        assertEquals(setOf(180_000L, 300_000L), LyricsStorage.listAllLyrics(context).map { it.durationMs }.toSet())
    }

    @Test
    fun importingAndEditingWordByWordLyricsPreservesAnotherVersion() {
        val title = "Shared title"
        val artist = "Same artist"
        fun importWords(name: String, lyric: String, durationMs: Long) {
            assertEquals(
                LyricsStorage.ImportLyricsResult.Saved,
                LyricsStorage.importWordByWordLyricsFromUriWithResult(
                    context, writeImportFile(name, "[00:01.00]<00:01.00>$lyric<00:02.00>"),
                    title, artist, durationMs,
                ),
            )
        }
        importWords("studio.lrc", "Studio", 180_000L)
        importWords("live.lrc", "Live", 300_000L)
        importWords("live-replacement.lrc", "Updated", 300_000L)

        val live = LyricsStorage.listAllLyrics(context).single { it.durationMs == 300_000L }
        replaceWordInEditor(live, original = "Updated", replacement = "Edited")

        assertEquals("Studio", LyricsStorage.readWordByWordLyrics(context, title, artist, 180_000L).single().text)
        assertEquals("Edited", LyricsStorage.readWordByWordLyrics(context, title, artist, 300_000L).single().text)
        assertEquals("[00:01.00]Studio", LyricsStorage.readLyricsText(context, title, artist, 180_000L))
        assertEquals("[00:01.00]Edited", LyricsStorage.readLyricsText(context, title, artist, 300_000L))
    }

    @Test
    fun deleteWordByWordLyrics_removesGeneratedPlainFallback() {
        val importResult = LyricsStorage.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = writeImportFile(
                name = "word-by-word-delete-fallback.lrc",
                text = "[00:10.00]<00:10.00>karaoke",
            ),
            title = "Karaoke Delete Fallback",
            artist = "AndSi",
            durationMs = 10_000L,
        )
        val song = SongIdentity("Karaoke Delete Fallback", "AndSi", durationMs = 10_000L)
        val result = LyricsStorage.deleteLocalLyrics(context, song, LyricsStorage.DeleteMode.WORD_BY_WORD)

        assertTrue(importResult is LyricsStorage.ImportLyricsResult.Saved)
        assertEquals(LyricsStorage.DeleteLocalLyricsItemResult.Deleted(song), result)
        assertFalse(LyricsStorage.hasWordByWordLyrics(context, "Karaoke Delete Fallback", "AndSi", 10_000L))
        assertFalse(LyricsStorage.hasLyricsText(context, "Karaoke Delete Fallback", "AndSi", 10_000L))
    }

    @Test
    fun updateWordByWordLyrics_replacesPlainLyricsWithGeneratedFallback() {
        val wordByWordLines = listOf(
            WordByWordLine(
                startMs = 10_000L,
                endMs = 11_000L,
                text = "karaoke",
                segments = listOf(
                    WordByWordSegment("karaoke", 10_000L, 11_000L),
                ),
            ),
        )
        assertTrue(
            seedPlainLyrics(
                context = context,
                title = "Karaoke Manual Plain",
                artist = "AndSi",
                durationMs = 10_000L,
                lineLrc = "[00:10.00]manual plain / 手动翻译",
                provenance = LyricsStorage.PROVENANCE_MANUAL_IMPORT,
            ),
        )
        assertTrue(
            seedLegacyWordLyrics(
                context = context,
                title = "Karaoke Manual Plain",
                artist = "AndSi",
                durationMs = 10_000L,
                wordByWordLines = wordByWordLines,
            ),
        )
        val item = LyricsStorage.listRecentLyrics(context, limit = 8)
            .single { it.title == "Karaoke Manual Plain" }

        replaceWordInEditor(item, original = "karaoke", replacement = "changed")

        assertEquals(
            LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK,
            LyricsStorage.readLyricsTextInfo(
                context,
                "Karaoke Manual Plain",
                "AndSi",
                10_000L,
            )?.provenance,
        )
        assertEquals(
            "[00:10.00]changed / 手动翻译",
            LyricsStorage.readLyricsText(context, "Karaoke Manual Plain", "AndSi", 10_000L),
        )
    }

}
