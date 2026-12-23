package com.andsi.airlyrics.lyrics.storage

import com.andsi.airlyrics.testutil.seedPlainLyrics
import com.andsi.airlyrics.core.model.SongIdentity
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LyricsStorageCompatibilityTest : LyricsStorageTestBase() {
    @Test
    fun readLyricsText_usesLegacyIndexPathAfterStorageKeyBecomesRootStable() {
        val lineLrc = "[00:01.00]legacy locale path"
        val identity = SongIdentity(
            title = "INDIGO",
            artist = "ARTIST",
            durationMs = 180_900L,
        )
        val legacyKey = "2c38d002d54afdbf7ca9281fe90d7ae261cff2be"
        val legacyFileName = "2c38d002d54afdbf.lrc"
        val legacyRelativePath = "lyrics/$legacyFileName"

        assertEquals(
            "a11e82c8fbfbe4a976ab8e497d003f8728ab3e98",
            identity.storageKey(),
        )
        assertFalse(identity.storageKey() == legacyKey)
        assertTrue(LyricsFileStore.writeManagedLyrics(context, legacyFileName, lineLrc))
        assertTrue(
            LyricsIndexStore.write(
                context,
                listOf(
                    LyricsIndexEntry(
                        key = legacyKey,
                        title = identity.title,
                        artist = identity.artist,
                        album = "",
                        durationMs = identity.durationMs,
                        lyricsTextFile = legacyRelativePath,
                        provenance = LyricsStorage.PROVENANCE_DOWNLOADED,
                        providerId = "legacy-locale-test",
                        createdAt = 1L,
                        updatedAt = 2L,
                    ),
                ),
            ),
        )

        assertEquals(
            lineLrc,
            LyricsStorage.readLyricsText(
                context,
                identity.title,
                identity.artist,
                identity.durationMs,
            ),
        )
    }

    @Test
    fun readsOneCompatibleDurationButDoesNotGuessWhenDurationIsMissing() {
        val title = "Same track with player duration drift"
        val artist = "Artist"
        val lyrics = "[00:01.00]Stored lyrics"
        assertTrue(seedPlainLyrics(context, title, artist, 180_000L, lyrics))

        assertEquals(lyrics, LyricsStorage.readLyricsText(context, title, artist, 185_000L))
        assertNull(LyricsStorage.readLyricsText(context, title, artist, 185_001L))
        assertNull(LyricsStorage.readLyricsText(context, title, artist, 0L))
    }

    @Test
    fun readLyricsText_matchesStoredIdentityCaseUnderTurkishLocale() {
        val originalLocale = Locale.getDefault()
        val lineLrc = "[00:01.00]locale-independent match"

        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertTrue(
                seedPlainLyrics(
                    context = context,
                    title = "INDIGO",
                    artist = "ARTIST",
                    durationMs = 180_000L,
                    lineLrc = lineLrc,
                ),
            )

            assertEquals(
                lineLrc,
                LyricsStorage.readLyricsText(
                    context = context,
                    title = "indigo",
                    artist = "artist",
                    durationMs = 180_000L,
                ),
            )
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun read_acceptsPersistedPlainAndWordByWordFieldNames() {
        indexFile().writeText(
            """
            [
              {
                "key": "legacy-word-timing",
                "title": "Legacy title",
                "artist": "Legacy artist",
                "album": "Legacy album",
                "durationMs": 185000,
                "file": "lyrics/legacy.lrc",
                "karaokeFile": "lyrics/legacy.karaoke.json",
                "source": "local",
                "provider": "local",
                "karaokeProvider": "legacy-provider",
                "createdAt": 10,
                "updatedAt": 20
              }
            ]
            """.trimIndent(),
        )

        val entry = LyricsIndexStore.read(context).single()

        assertEquals("lyrics/legacy.lrc", entry.lyricsTextFile)
        assertEquals("local", entry.provenance)
        assertEquals("local", entry.providerId)
        assertEquals("lyrics/legacy.karaoke.json", entry.wordByWordFile)
        assertEquals("legacy-provider", entry.wordByWordProviderId)
    }

    @Test
    fun write_preservesPersistedPlainAndWordByWordFieldNames() {
        val entry = LyricsIndexEntry(
            key = "word-timing",
            title = "Title",
            artist = "Artist",
            album = "Album",
            durationMs = 185_000L,
            lyricsTextFile = "lyrics/current.lrc",
            wordByWordFile = "lyrics/current.karaoke.json",
            provenance = "downloaded",
            providerId = "plain-provider",
            wordByWordProviderId = "current-provider",
            createdAt = 30L,
            updatedAt = 40L,
        )

        assertTrue(LyricsIndexStore.write(context, listOf(entry)))

        val json = JSONArray(indexFile().readText()).getJSONObject(0)
        assertTrue(json.has("file"))
        assertEquals("lyrics/current.lrc", json.getString("file"))
        assertTrue(json.has("source"))
        assertEquals("downloaded", json.getString("source"))
        assertTrue(json.has("provider"))
        assertEquals("plain-provider", json.getString("provider"))
        assertTrue(json.has("karaokeFile"))
        assertEquals("lyrics/current.karaoke.json", json.getString("karaokeFile"))
        assertTrue(json.has("karaokeProvider"))
        assertEquals("current-provider", json.getString("karaokeProvider"))
    }

    private fun indexFile(): File =
        File(LyricsStoragePaths.fallbackLyricsDir(context), INDEX_FILE_NAME)
}
