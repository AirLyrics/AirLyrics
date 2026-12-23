package com.andsi.airlyrics.app.search

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.io.PlatformTestStorageRegistry
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupException
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.providers.MusixmatchLyricsProvider
import com.andsi.airlyrics.lyrics.providers.SpicyLyricsProvider
import com.andsi.airlyrics.lyrics.search.LyricsCandidate
import com.andsi.airlyrics.lyrics.search.ManualLyricsSearch
import com.andsi.airlyrics.lyrics.search.ManualLyricsFetchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualSearchLiveInstrumentedTest {
    @Test fun lrclibPreviewKeepsWordTimingAndOrdinaryLines() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveLyricsSearch") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val song = SongIdentity("так по***", "madk1d", "sexyswag", 108_000)
        val candidate = LyricsCandidate(LyricsSearchSource.LRCLIB, "18354225", song, 1.0)
        val token = LyricsLookupCancellationToken(song.storageKey(), 1)
        val preview = ManualLyricsSearch(context).fetchCandidateLyrics(candidate, song, token)
        val result = (preview as ManualLyricsFetchResult.Available).lyrics
        assertEquals("lrclib", result.providerId)
        assertTrue(result.lineLrc.isNotBlank())
        assertTrue(result.wordByWordLines.any { it.segments.size > 1 })
        assertTrue(result.wordByWordLines.any { it.isLineOnly && it.text.isNotBlank() })
    }

    @Test fun musixmatchSelectedTrackReturnsWordTimings() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveLyricsSearch") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val service = ManualLyricsSearch(context)
        val song = SongIdentity("Shape of You", "Ed Sheeran", "÷ (Deluxe)", 234_000)
        val token = LyricsLookupCancellationToken(song.storageKey(), 1)
        val selected = try {
            service.searchCandidates(LyricsSearchSource.MUSIXMATCH, song, token).first()
        } catch (error: LyricsLookupException) {
            throw AssertionError("Musixmatch search failed (${error.errorType})", error)
        }
        val preview = service.fetchCandidateLyrics(selected, song, token)
        val result = (preview as ManualLyricsFetchResult.Available).lyrics
        assertEquals(selected.song.title, result.matchedTitle)
        assertTrue(result.wordByWordLines.any { it.segments.size > 1 })
    }

    @Test fun musixmatchPlaybackReceivesRichSyncOverJni() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveLyricsSearch") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val request = LyricsLookupRequest(
            context, "Shape of You", "Ed Sheeran", "÷ (Deluxe)", 234_000, wantWords = true,
        )
        val result = requireNotNull(MusixmatchLyricsProvider.fetch(request).getOrThrow())
        assertEquals("musixmatch", result.providerId)
        assertTrue(result.lineLrc.isNotBlank())
        assertTrue(
            result.wordByWordLines.any { line ->
                line.segments.size > 1 && line.segments.joinToString("") { it.text } == line.text
            },
        )
    }

    @Test fun reportLiveSearchAndExactCandidateFetch() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveLyricsSearch") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val service = ManualLyricsSearch(context)
        val query = SongIdentity("Hello", "Adele", "", 295000)
        val lines = mutableListOf<String>()
        for (source in LyricsSearchSource.onlineSources) {
            val token = LyricsLookupCancellationToken(query.storageKey(), 1)
            try {
                val candidates = service.searchCandidates(source, query, token)
                lines += "${source.key}: ${candidates.size} candidates"
                val candidate = candidates.firstOrNull() ?: continue
                val fetched = service.fetchCandidateLyrics(candidate, query, token)
                if (fetched is ManualLyricsFetchResult.Unavailable) {
                    lines += "${source.key}: ${fetched.reason}"
                    continue
                }
                val result = (fetched as ManualLyricsFetchResult.Available).lyrics
                assertEquals(candidate.song.title, result.matchedTitle)
                assertEquals(candidate.song.artist, result.matchedArtist)
                assertTrue(result.lineLrc.isNotBlank())
                lines += "${source.key}: selected candidate preview passed (${result.precision})"
            } catch (error: LyricsLookupException) {
                lines += "${source.key}: ${error.errorType}"
                val baselineProvider = when (source) {
                    LyricsSearchSource.MUSIXMATCH -> MusixmatchLyricsProvider
                    LyricsSearchSource.SPICY -> SpicyLyricsProvider
                    else -> null
                }
                baselineProvider?.let { provider ->
                    val baseline = provider.fetch(
                        LyricsLookupRequest(
                            context, query.title, query.artist,
                            query.album, query.durationMs, LyricsLookupCancellationToken(query.storageKey(), 2),
                        ),
                    )
                    val failure = baseline.exceptionOrNull()
                    lines += "${source.key}: existing automatic interface = " + when {
                        failure is LyricsLookupException -> failure.errorType.name
                        failure != null -> failure.javaClass.simpleName
                        baseline.getOrNull() == null -> "NotFound"
                        else -> "Available"
                    }
                }
            }
        }
        PlatformTestStorageRegistry.getInstance().openOutputFile("manual-search-live.txt").bufferedWriter().use {
            it.write(lines.joinToString("\n"))
        }
    }
}
