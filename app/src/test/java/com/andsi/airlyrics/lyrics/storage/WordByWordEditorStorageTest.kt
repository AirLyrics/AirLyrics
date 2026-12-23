package com.andsi.airlyrics.lyrics.storage

import com.andsi.airlyrics.testutil.seedLegacyWordLyrics
import com.andsi.airlyrics.app.interaction.EditableLrcDocument
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.EditableWordByWordDocument
import com.andsi.airlyrics.lyrics.providers.spicyFixture
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WordByWordEditorStorageTest : LyricsStorageTestBase() {
    private val lead = WordByWordLine(
        1001, 3789, "Hello world", listOf(
            WordByWordSegment("Hel", 1001, 1432),
            WordByWordSegment("lo ", 1567, 2111),
            WordByWordSegment("world", 2444, 3789),
        ), translatedText = "你好", translatedSegments = listOf(WordByWordSegment("你好", 1001, 3789)),
    )
    private val background = WordByWordLine(
        1201, 3009, "Backing", listOf(
            WordByWordSegment("Backing", 1201, 3009),
        ), isBackground = true,
    )
    private val document = EditableWordByWordDocument(listOf(lead, background), listOf("[ar:Artist]"))

    private fun localItem(): LyricsStorage.LocalLyricsItem {
        assertTrue(
            seedLegacyWordLyrics(
                context, "Song", "Artist", 10000,
                document.lines, metadataLines = document.metadata,
            ),
        )
        return LyricsStorage.listAllLyrics(context).single()
    }

    @Test fun draftRoundTripPreservesPrecisionTranslationsAndOverlappingVoices() {
        val projected = EditableLrcDocument.fromWords(document.serialize())
        assertEquals("Hello world", projected.rows.first().lyric)
        assertEquals("[00:01.001]", projected.rows.first().timestamp)
        assertEquals(document, EditableWordByWordDocument.parse(projected.serialize()))
        assertTrue(document.invalidLines().isEmpty())
        val changed = lead.copy(
            text = "Hello there", segments = lead.segments.dropLast(1) +
            lead.segments.last().copy(text = "there"),
        )
        projected.updateWord(projected.rows.first(), changed)
        val restored = EditableWordByWordDocument.parse(projected.serialize())
        assertEquals(changed, restored.lines.first())
        assertEquals(background, restored.lines.last())
        assertEquals(document.metadata, restored.metadata)
    }

    @Test fun unchangedSaveLeavesTheWordFileAndIndexUntouched() {
        val item = localItem()
        val entry = LyricsIndexStore.read(context).single()
        val before = LyricsFileStore.readManagedLyrics(context, entry.wordByWordFile)
        val draft = requireNotNull(WordByWordEditorStorage.read(context, item))
        assertTrue(WordByWordEditorStorage.save(context, item, draft).saved)
        assertEquals(before, LyricsFileStore.readManagedLyrics(context, entry.wordByWordFile))
        assertEquals(entry, LyricsIndexStore.read(context).single())
    }

    @Test fun editedSavePreservesOtherVoicesAndTranslationsAndRebuildsVocalFallback() {
        val item = localItem()
        val draft = EditableWordByWordDocument.parse(requireNotNull(WordByWordEditorStorage.read(context, item)))
        val changed = lead.copy(
            text = "Hello there", segments = lead.segments.dropLast(1) +
            lead.segments.last().copy(text = "there"),
        )
        assertTrue(WordByWordEditorStorage.save(context, item, draft.copy(lines = listOf(changed, background)).serialize()).saved)
        val reloaded = EditableWordByWordDocument.parse(requireNotNull(WordByWordEditorStorage.read(context, item)))
        assertEquals(listOf(changed, background), reloaded.lines)
        assertEquals(document.metadata, reloaded.metadata)
        val plain = requireNotNull(LyricsTextStorageOps.readLyricsText(context, "Song", "Artist", 10000))
        assertTrue(plain.contains("Hello there"))
        assertTrue(plain.contains("你好"))
        assertFalse(plain.contains("Backing"))
    }

    @Test fun wordTimesRejectReversedRangesAndKeepMilliseconds() {
        assertEquals(1001L, EditableWordByWordDocument.parseTime("00:01.001"))
        assertEquals(1200L, EditableWordByWordDocument.parseTime("00:01.2"))
        assertNull(EditableWordByWordDocument.parseTime("00:60.000"))
        assertFalse(
            document.copy(
                lines = listOf(
                    lead.copy(
                        segments = listOf(
                            WordByWordSegment("bad", 2000, 1000),
                        ),
                    ),
                ),
            ).invalidLines().isEmpty(),
        )
    }

    @Test fun cacheEditsKeepAccessRawResponseAndExactWordData() {
        val cache = SpicyLyricsCache.forContext(context)
        val key = SpicyLyricsCache.key("Song", "Artist", 10000)
        val raw = spicyFixture()
        val initial = cache.save(key, "Song", "Artist", "", 10000, raw)!!
        val item = cache.item(key)!!
        val draft = EditableWordByWordDocument.parse(requireNotNull(WordByWordEditorStorage.read(context, item)))
        val line = draft.lines.single()
        val changed = line.copy(
            text = "Hello there", segments = line.segments.dropLast(1) +
            line.segments.last().copy(text = "there"),
        )
        assertTrue(WordByWordEditorStorage.save(context, item, draft.copy(lines = listOf(changed)).serialize()).saved)
        val reloaded = cache.read(key)!!
        assertEquals(initial.access, reloaded.access)
        assertEquals(listOf(changed), reloaded.wordByWordLines)
        assertTrue(String(cache.snapshot(key)!!).contains("preserve-me"))
        assertFalse(reloaded.access!!.allowExport)
    }

    @Test fun backgroundOnlyEditsDoNotRestoreTheOldLead() {
        val cache = SpicyLyricsCache.forContext(context)
        val key = SpicyLyricsCache.key("Song", "Artist", 10000)
        val original = cache.save(key, "Song", "Artist", "", 10000, spicyFixture())!!
        val edited = EditableWordByWordDocument(original.wordByWordLines.map { it.copy(isBackground = true) })
        assertTrue(cache.editWords(key, edited).saved)
        val restored = cache.read(key)!!
        assertEquals(edited.lines, restored.wordByWordLines)
        assertEquals("", restored.lineLrc)
    }

    @Test fun invalidStructuredRowsCannotBeSilentlyDroppedDuringSave() {
        val item = localItem()
        val before = WordByWordEditorStorage.read(context, item)
        val broken = document.copy(lines = listOf(lead, background.copy(endMs = 1))).serialize()
        assertThrows(IllegalArgumentException::class.java) { WordByWordEditorStorage.save(context, item, broken) }
        assertEquals(before, WordByWordEditorStorage.read(context, item))
    }

    @Test fun deletingAllRowsKeepsMetadataForTheNextInsertion() {
        val empty = document.copy(lines = emptyList())
        assertEquals(empty, EditableWordByWordDocument.parse(empty.serialize()))
    }

    @Test fun clearingCannotOverwriteAWordFileChangedAfterOpening() {
        val item = localItem()
        val changed = document.copy(lines = listOf(lead))
        assertTrue(WordByWordEditorStorage.save(context, item, changed.serialize()).saved)
        val empty = document.copy(lines = emptyList()).serialize()
        assertFalse(WordByWordEditorStorage.save(context, item, empty).saved)
        val current = LyricsStorage.listAllLyrics(context).single()
        val text = requireNotNull(WordByWordEditorStorage.read(context, current))
        assertEquals(changed, EditableWordByWordDocument.parse(text))
    }

    @Test fun emptyTimelineClearsWordsAndTranslationsWithoutDeletingTheIndexEntry() {
        val item = localItem()
        val oldPath = LyricsIndexStore.read(context).single().wordByWordFile
        val empty = document.copy(lines = emptyList(), translatedLrc = "[00:01.00]Old translation")
        assertTrue(WordByWordEditorStorage.save(context, item, empty.serialize()).saved)
        val saved = LyricsStorage.listAllLyrics(context).single()
        assertEquals(item.indexKey, saved.indexKey)
        assertFalse(saved.hasWordByWordLyrics)
        assertFalse(saved.isUntimed)
        assertFalse(LyricsFileStore.managedLyricsExists(context, oldPath))
        assertEquals("", LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
        assertTrue(LyricsStorage.readWordByWordLyrics(context, "Song", "Artist", 10000).isEmpty())
    }

    @Test fun clearingCachedWordsKeepsTheRecordAndOriginalExpiry() {
        val cache = SpicyLyricsCache.forContext(context)
        val key = SpicyLyricsCache.key("Song", "Artist", 10000)
        val original = cache.save(key, "Song", "Artist", "", 10000, spicyFixture())!!
        val empty = document.copy(lines = emptyList()).serialize()
        assertTrue(WordByWordEditorStorage.save(context, cache.item(key)!!, empty).saved)
        val edited = requireNotNull(cache.read(key))
        assertEquals(original.access, edited.access)
        assertTrue(edited.wordByWordLines.isEmpty())
        assertEquals("", edited.lineLrc)
        assertNull(edited.translatedLrc)
        assertFalse(edited.isUntimed)
        assertTrue(LyricsIndexStore.read(context).isEmpty())
    }

    @Test fun lastTimedWordRemovedReplacesWordFileWithTranslatedLineLyrics() {
        val item = localItem()
        val path = LyricsIndexStore.read(context).single().wordByWordFile
        val only = lead.copy(segments = emptyList(), translatedSegments = emptyList(), isLineOnly = true)
        val edited = document.copy(lines = listOf(only))
        assertTrue(WordByWordEditorStorage.save(context, item, edited.serialize()).saved)
        val saved = LyricsStorage.listAllLyrics(context).single()
        assertFalse(saved.hasWordByWordLyrics)
        assertFalse(saved.isUntimed)
        assertFalse(LyricsFileStore.managedLyricsExists(context, path))
        assertNull(WordByWordEditorStorage.read(context, saved))
        val plain = requireNotNull(LyricsStorage.readLyricsText(context, "Song", "Artist", 10000))
        assertTrue(plain.contains("Hello world"))
        assertTrue(plain.contains("你好"))
        assertFalse(plain.contains("Backing"))
    }

    @Test fun lineOnlyCacheEditRetainsRestrictionWithoutRestoringWords() {
        val cache = SpicyLyricsCache.forContext(context)
        val key = SpicyLyricsCache.key("Song", "Artist", 10000)
        val original = cache.save(key, "Song", "Artist", "", 10000, spicyFixture())!!
        val only = lead.copy(segments = emptyList(), translatedSegments = emptyList(), isLineOnly = true)
        assertTrue(
            WordByWordEditorStorage.save(
                context, cache.item(key)!!,
                document.copy(lines = listOf(only)).serialize(),
            ).saved,
        )
        val edited = cache.read(key)!!
        assertEquals(original.access, edited.access)
        assertTrue(edited.wordByWordLines.isEmpty())
        assertFalse(cache.item(key)!!.hasWordByWordLyrics)
        assertTrue(edited.lineLrc.contains("Hello world"))
    }

    @Test fun legacyLrcDraftsStillRestore() {
        val restored = EditableWordByWordDocument.parse("[ar:Artist]\n[00:01.00]<00:01.00>Hello <00:02.00>world<00:03.00>")
        assertEquals("Hello world", restored.lines.single().text)
        assertEquals(listOf("[ar:Artist]"), restored.metadata)
    }
}
