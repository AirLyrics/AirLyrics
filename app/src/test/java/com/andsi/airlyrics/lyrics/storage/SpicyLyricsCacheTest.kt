package com.andsi.airlyrics.lyrics.storage

import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.EditableWordByWordDocument
import com.andsi.airlyrics.lyrics.WordByWordTextEditor
import com.andsi.airlyrics.lyrics.providers.SpicyLyricsParser
import com.andsi.airlyrics.lyrics.providers.spicyFixture
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpicyLyricsCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 1000L
    private val key = SpicyLyricsCache.key("Test", "Artist", 10000)
    private fun cache() = SpicyLyricsCache(folder.root) { now }

    @Test fun exactIdCacheDoesNotReturnAnotherRecording() {
        val cache = cache()
        cache.save(key, "Test", "Artist", "", 10000, spicyFixture())
        assertNotNull(cache.readForTrack(key, "synthetic"))
        assertNull(cache.readForTrack(key, "another-recording"))
        assertNotNull(cache.read(key))
    }

    @Test fun localLyricsFileSizeReportsSpicyCacheDocumentSize() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val title = "Sized Spicy Lyrics"
        val artist = "AndSi"
        val durationMs = 184_000L
        val cacheKey = SpicyLyricsCache.key(title, artist, durationMs)
        val cache = SpicyLyricsCache.forContext(context)
        try {
            assertNotNull(cache.save(cacheKey, title, artist, "", durationMs, spicyFixture()))
            val info = LyricsStorage.readLyricsTextInfo(context, title, artist, durationMs)!!
            val cacheFile = File(context.noBackupFilesDir, "spicy-lyrics/$cacheKey.json")

            assertEquals("spicy:$cacheKey", info.lyricsTextFileName)
            assertTrue(cacheFile.length() > 0L)
            assertEquals(cacheFile.length(), LyricsStorage.localLyricsFileSize(context, info.lyricsTextFileName))
        } finally {
            cache.delete(cacheKey)
        }
    }

    @Test fun editsPreserveRawMarksPreciseTimingsAndOriginalDeadline() {
        val cache = cache()
        val original = cache.save(key, "Test", "Artist", "", 10000, spicyFixture())!!
        val draft = EditableWordByWordDocument(original.wordByWordLines, translatedLrc = original.translatedLrc)
        now += 100
        assertTrue(cache.editWords(key, draft).saved)
        assertEquals(original, cache.read(key))

        val line = draft.lines.single()
        val segments = line.segments.map { it.copy(text = it.text.replace("world", "earth")) }
        val updated = draft.copy(lines = listOf(WordByWordTextEditor.withSegments(line, segments)))
        assertTrue(cache.editWords(key, updated).saved)
        val edited = cache.read(key)!!
        assertNull(cache.readForTrack(key, "another-recording"))
        assertEquals(edited, cache.readForTrack(key, "synthetic"))
        assertEquals(original.access, edited.access)
        assertEquals(original.wordByWordLines.single().endMs, edited.wordByWordLines.single().endMs)
        assertEquals(original.wordByWordLines.single().segments.first(), edited.wordByWordLines.single().segments.first())
        assertTrue(edited.lineLrc.contains("earth"))
        assertEquals(spicyFixture(), JSONObject(folder.root.resolve("$key.json").readText()).getString("raw"))
        val access = requireNotNull(original.access)
        val revision = LyricsStorage.currentRevision()
        now = access.expiresAtMs
        assertNull(cache.read(key))
        assertEquals(1L, LyricsStorage.currentRevision() - revision)
        assertNull(cache.save(key, "Test", "Artist", "", 10000, spicyFixture(), fetchedAtMs = access.fetchedAtMs))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun readsLegacyCachedWordEditsWithTheirOriginalTimingAndExpiry() {
        val cache = cache()
        val original = requireNotNull(cache.save(key, "Test", "Artist", "", 10000, spicyFixture()))
        val cacheFile = folder.root.resolve("$key.json")
        val legacy = JSONObject(cacheFile.readText()).apply {
            put("edit", "[00:01.00]<00:01.00>Edited<00:03.78>")
            put(
                "wordEdit",
                """[{"startMs":1001,"endMs":3789,"text":"Edited",
                    "tokens":[{"startMs":1001,"endMs":3789,"text":"Edited"}]}]""",
            )
        }
        cacheFile.writeText(legacy.toString())

        val restored = requireNotNull(cache.read(key))
        assertEquals("[00:01.001]Edited", restored.lineLrc)
        assertEquals(
            WordByWordSegment("Edited", 1001L, 3789L),
            restored.wordByWordLines.single().segments.single(),
        )
        assertEquals(original.access, restored.access)
    }

    @Test fun editedLineAlsoExpiresAndCannotBeResaved() {
        val cache = cache()
        cache.save(key, "Test", "Artist", "", 10000, spicyFixture("Line", "spotify"))
        now += SpicyLyricsParser.RETENTION_MS - 1
        assertTrue(cache.editPlain(key, "[00:01.00]Correction").saved)
        assertTrue(cache.read(key)!!.lineLrc.contains("Correction"))
        now++
        assertFalse(cache.editPlain(key, "[00:01.00]Extend").saved)
        assertTrue(cache.list().isEmpty())
    }
    @Test fun privateCacheStaysSeparateAndDoesNotBlockManualImport() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val cache = SpicyLyricsCache.forContext(context)
        try {
            cache.save(key, "Test", "Artist", "", 10000, spicyFixture())
            assertEquals(LyricsStorage.PROVENANCE_PROVIDER_CACHE, LyricsStorage.readLyricsTextInfo(context, "Test", "Artist", 10000)!!.provenance)
            assertTrue(LyricsIndexStore.read(context).isEmpty())
            assertFalse(requireNotNull(LyricsStorage.restrictedLyricsAccess(context, "spicy:$key")).allowExport)
            val imported = folder.root.resolve("manual.lrc").apply { writeText("[00:01.00]Manual") }
            assertEquals(
                LyricsStorage.ImportLyricsResult.Saved,
                LyricsStorage.importLyricsTextFromUriWithResult(
                    context, android.net.Uri.fromFile(imported), "Test", "Artist", 10000,
                ),
            )
            assertEquals(LyricsStorage.PROVENANCE_MANUAL_IMPORT, LyricsStorage.readLyricsTextInfo(context, "Test", "Artist", 10000)!!.provenance)
            assertFalse(LyricsStorage.hasWordByWordLyrics(context, "Test", "Artist", 10000))
            assertTrue(LyricsStorage.readLyricsText(context, "Test", "Artist", 10000)!!.contains("Manual"))
        } finally {
            LyricsStorage.deleteLocalLyrics(context, SongIdentity("Test", "Artist", durationMs = 10_000L))
            cache.clear()
        }
    }
    @Test fun clockRollbackAndCorruptionDiscardDocuments() {
        val cache = cache()
        cache.save(key, "Test", "Artist", "", 10000, spicyFixture())
        now--
        assertNull(cache.read(key))
        folder.root.resolve("$key.json").writeText("broken")
        cache.prune()
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun pruneRecoversBackupsAndOnlyDiscardsExpiredFutureOrBrokenDocuments() {
        val cache = cache()
        fun seed(title: String, raw: String = spicyFixture()): String {
            val id = SpicyLyricsCache.key(title, "Artist", 10000)
            assertNotNull(cache.save(id, title, "Artist", "", 10000, raw))
            return id
        }
        fun file(id: String) = folder.root.resolve("$id.json")
        fun sidecar(id: String, suffix: String) = folder.root.resolve("$id.json.$suffix")

        val expired = seed("At deadline")
        now++
        val live = seed("One millisecond left")
        now += SpicyLyricsParser.RETENTION_MS
        val future = seed("Clock rollback")
        now--
        val edited = seed("Edited", spicyFixture("Line", "spotify"))
        assertTrue(cache.editPlain(edited, "[00:01.00]Correction").saved)
        val invalidRaw = seed("Unreadable payload")
        file(invalidRaw).apply { writeText(JSONObject(readText()).put("raw", "broken").toString()) }
        val backupOnly = seed("Backup only")
        val interrupted = seed("Interrupted write")
        val unrelated = folder.root.resolve("A".repeat(64) + ".json").apply { writeText("unrelated") }
        val kept = listOf(live, edited, invalidRaw, backupOnly, interrupted).map(::file) + unrelated
        val expected = kept.associate { it.name to it.readBytes() }

        assertTrue(file(backupOnly).renameTo(sidecar(backupOnly, "bak")))
        file(interrupted).copyTo(sidecar(interrupted, "bak"))
        file(interrupted).writeText("incomplete")
        sidecar(interrupted, "new").writeText("unfinished")
        val broken = "b".repeat(64)
        val orphan = "c".repeat(64)
        file(broken).writeText("broken")
        sidecar(orphan, "new").writeText("uncommitted")
        val keys = listOf(expired, live, future, edited, invalidRaw, backupOnly, interrupted, broken, orphan)
        assertEquals(keys.sorted(), cache.keys().sorted())

        repeat(2) { pass ->
            val revision = LyricsStorage.currentRevision()
            cache.prune()
            assertEquals(if (pass == 0) 4L else 0L, LyricsStorage.currentRevision() - revision)
            assertEquals(expected.keys, folder.root.list()!!.toSet())
            expected.forEach { (name, bytes) -> assertArrayEquals(name, bytes, folder.root.resolve(name).readBytes()) }
        }

        assertNull(cache.read(invalidRaw))
        assertEquals("[00:01.00]Correction", cache.read(edited)?.lineLrc)
        assertEquals(3, cache.read(live)?.wordByWordLines?.single()?.segments?.size)
        assertEquals(setOf(live, edited, backupOnly, interrupted), cache.list().map { it.indexKey.removePrefix("spicy:") }.toSet())
    }
}
