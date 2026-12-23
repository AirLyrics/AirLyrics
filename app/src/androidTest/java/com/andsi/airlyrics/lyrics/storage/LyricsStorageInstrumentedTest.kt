package com.andsi.airlyrics.lyrics.storage

import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsResultCommitter
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class LyricsStorageInstrumentedTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetStorage()
    }

    @After
    fun tearDown() {
        resetStorage()
    }

    @Test
    fun saveReadListAndDeletePlainLyrics_usesManagedIndex() {
        val title = "Storage Test Song"
        val artist = "AndSi"
        val durationMs = 123_456L
        val lineLrc = "[00:01.00]hello\n[00:02.00]world"

        assertTrue(
            writePlainLyricsForStorageTest(
                context = context,
                title = title,
                artist = artist,
                durationMs = durationMs,
                lineLrc = lineLrc,
                album = "Test Album",
                provenance = LyricsStorage.PROVENANCE_DOWNLOADED,
                providerId = "unit-provider",
            ),
        )

        assertEquals(lineLrc, LyricsStorage.readLyricsText(context, title, artist, durationMs))
        assertTrue(LyricsStorage.hasLyricsText(context, title, artist, durationMs))

        val info = LyricsStorage.readLyricsTextInfo(context, title, artist, durationMs)
        assertNotNull(info)
        assertEquals(title, info!!.title)
        assertEquals(artist, info.artist)
        assertEquals("unit-provider", info.providerId)

        val recentItem = LyricsStorage.listRecentLyrics(context, limit = 10)
            .firstOrNull { it.title == title && it.artist == artist }
        assertNotNull(recentItem)
        assertEquals(title, recentItem!!.displayTitle)
        assertTrue(recentItem.hasLyricsText)
        assertFalse(recentItem.hasWordByWordLyrics)

        val song = SongIdentity(title, artist, durationMs = durationMs)
        assertEquals(LyricsStorage.DeleteLocalLyricsItemResult.Deleted(song), LyricsStorage.deleteLocalLyrics(context, song))
        assertNull(LyricsStorage.readLyricsText(context, title, artist, durationMs))
        assertFalse(LyricsStorage.hasLyricsText(context, title, artist, durationMs))
    }

    @Test
    fun saveWordByWordLyrics_deleteWordByWordOnly_keepsPlainLyrics() {
        val title = "Storage Karaoke Song"
        val artist = "AndSi"
        val durationMs = 222_000L
        val lineLrc = "[00:01.00]plain line"
        val wordByWordLines = listOf(
            WordByWordLine(
                startMs = 1_000L,
                endMs = 2_000L,
                text = "sing",
                segments = listOf(
                    WordByWordSegment("si", 1_000L, 1_500L),
                    WordByWordSegment("ng", 1_500L, 2_000L),
                ),
            ),
        )

        val song = SongIdentity(title, artist, durationMs = durationMs)
        val result = LyricsProviderResult("local", "Local", lineLrc, wordByWordLines = wordByWordLines)
        val token = LyricsLookupCancellationToken(song.storageKey(), 1L)
        assertTrue(LyricsResultCommitter(context).applySelection(song, result, token, approvedRevision = null))
        assertTrue(LyricsStorage.hasWordByWordLyrics(context, title, artist, durationMs))
        assertEquals(wordByWordLines, LyricsStorage.readWordByWordLyrics(context, title, artist, durationMs))

        assertEquals(
            LyricsStorage.DeleteLocalLyricsItemResult.Deleted(song),
            LyricsStorage.deleteLocalLyrics(context, song, LyricsStorage.DeleteMode.WORD_BY_WORD),
        )

        assertEquals(lineLrc, LyricsStorage.readLyricsText(context, title, artist, durationMs))
        assertFalse(LyricsStorage.hasWordByWordLyrics(context, title, artist, durationMs))
    }

    @Test
    fun saveLyricsText_respectsOverwriteFalse() {
        val title = "Overwrite Test Song"
        val artist = "AndSi"
        val durationMs = 333_000L
        val first = "[00:01.00]first"
        val second = "[00:01.00]second"

        assertTrue(writePlainLyricsForStorageTest(context, title, artist, durationMs, first, overwrite = true))
        assertFalse(writePlainLyricsForStorageTest(context, title, artist, durationMs, second, overwrite = false))
        assertEquals(first, LyricsStorage.readLyricsText(context, title, artist, durationMs))
    }

    @Test
    fun concurrentSavePlainLyrics_keepsEveryIndexEntry() {
        val count = 32
        val startGate = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(8)
        val futures = (0 until count).map { index ->
            executor.submit<Boolean> {
                check(startGate.await(10, TimeUnit.SECONDS)) { "Save start gate timed out" }
                writePlainLyricsForStorageTest(
                    context = context,
                    title = "Concurrent Song $index",
                    artist = "AndSi",
                    durationMs = 400_000L + index,
                    lineLrc = "[00:01.00]line $index",
                    providerId = "concurrent-test",
                )
            }
        }

        try {
            startGate.countDown()
            futures.forEach { future -> assertTrue(future.get(10, TimeUnit.SECONDS)) }
        } finally {
            startGate.countDown()
            executor.shutdownNow()
            assertTrue("Save workers did not stop", executor.awaitTermination(10, TimeUnit.SECONDS))
        }

        val entries = LyricsIndexStore.read(context)
            .filter { it.providerId == "concurrent-test" }

        assertEquals(count, entries.size)
        (0 until count).forEach { index ->
            assertTrue(entries.any { it.title == "Concurrent Song $index" })
        }
    }

    private fun resetStorage() {
        context.getSharedPreferences("lyrics_storage", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val base = context.getExternalFilesDir(null) ?: context.filesDir
        File(base, "lyrics").deleteRecursively()
    }
}

internal fun writePlainLyricsForStorageTest(
    context: Context,
    title: String,
    artist: String,
    durationMs: Long,
    lineLrc: String,
    album: String = "",
    provenance: String = LyricsStorage.PROVENANCE_DOWNLOADED,
    providerId: String = "local",
    overwrite: Boolean = true,
): Boolean = LyricsStorage.withStorageLock {
    LyricsTextStorageOps.saveLyricsText(
        context, title, artist, durationMs, lineLrc, album, provenance, providerId, overwrite,
    )
}
