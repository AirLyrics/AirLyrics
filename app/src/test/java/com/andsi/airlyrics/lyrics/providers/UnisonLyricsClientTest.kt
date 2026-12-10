package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsLookupException
import com.andsi.airlyrics.lyrics.LyricsPrecision
import com.andsi.airlyrics.lyrics.WordByWordSegment
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UnisonLyricsClientTest {
    private val song = SongIdentity("Signal & Sky", "Atlas", "Demo", 249_000L)

    @Test
    fun searchReturnsEachVersionOfARecordingForSelection() {
        val tracks = JSONArray()
            .put(track(42L).put("score", 0.9))
            .put(track(43L).put("score", 0.8))
        val response = JSONObject().put("ok", true).put("candidates", tracks)
        val client = UnisonLyricsClient { request, _ ->
            val payload = JSONObject(request)
            assertEquals("unison", payload.getString("provider"))
            assertEquals("search", payload.getString("operation"))
            assertEquals(song.title, payload.getJSONObject("track").getString("title"))
            response.toString()
        }

        val candidates = client.search(song)

        assertEquals(listOf(42L, 43L), candidates.map(UnisonLyricsClient.Candidate::id))
        assertEquals(listOf(song, song), candidates.map(UnisonLyricsClient.Candidate::song))
    }

    @Test
    fun lookupAndFetchDecodeTheSameTtmlVersionWithExactWordTimesAndAttribution() {
        val response = version(
            "ttml",
            """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttp="http://www.w3.org/ns/ttml#parameter"
                xmlns:composer="https://composer.betterlyrics.org/ttml"
                ttp:timeBase="media" composer:timing="Word">
                <body><div>
                    <p begin="2:30.140" end="2:31.738">
                        <span begin="2:30.140" end="2:30.424">Hello</span> <span begin="2:30.638" end="2:31.738">sky</span>
                    </p>
                </div></body>
            </tt>
            """.trimIndent(),
        )
        val requests = mutableListOf<JSONObject>()
        val client = UnisonLyricsClient { request, _ ->
            requests += JSONObject(request)
            response.toString()
        }

        val lookup = requireNotNull(client.lookup(song))
        val fetched = requireNotNull(client.fetchVersion(42L))

        assertEquals(lookup, fetched)
        assertEquals(listOf("lookup", "fetch"), requests.map { it.getString("operation") })
        assertEquals(song.durationMs, requests.first().getJSONObject("track").getLong("duration_ms"))
        assertEquals("42", requests.last().getJSONObject("track").getString("id"))
        assertEquals(42L, fetched.origin.versionId)
        assertEquals("testVideoId", fetched.origin.videoId)
        assertEquals(SUBMITTER_KEY, fetched.origin.submitterKeyId)
        assertEquals("Author", fetched.origin.submitterName)
        assertEquals("song_artist", fetched.matchedBy)
        assertEquals(LyricsPrecision.WORD, fetched.lyrics.precision)
        assertEquals("[02:30.14]Hello sky", fetched.lyrics.lineLrc)
        val (startMs, endMs, text, segments) = fetched.lyrics.wordByWordLines.single()
        assertEquals(150_140L, startMs)
        assertEquals(151_738L, endMs)
        assertEquals("Hello sky", text)
        assertEquals(
            listOf(WordByWordSegment("Hello ", 150_140L, 150_424L), WordByWordSegment("sky", 150_638L, 151_738L)),
            segments,
        )
    }

    @Test
    fun mixedTimingTtmlRetainsBothLinesForLinePlayback() {
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml"><body><div>
              <p begin="1s" end="2s"><span begin="1s" end="2s">Timed words</span></p>
              <p begin="3s" end="4s">Line only</p>
            </div></body></tt>
        """.trimIndent()

        val lyrics = requireNotNull(client(version("ttml", ttml)).lookup(song)).lyrics

        assertEquals(LyricsPrecision.LINE, lyrics.precision)
        assertEquals("[00:01.00]Timed words\n[00:03.00]Line only", lyrics.lineLrc)
    }

    @Test
    fun lrcAndPlainTextKeepTheirRespectivePlaybackFormats() {
        val lrc = "[00:01.000]First line\n[00:04.250]Second line"
        val timed = requireNotNull(client(version("lrc", lrc)).lookup(song)).lyrics
        assertEquals(LyricsPrecision.LINE, timed.precision)
        assertEquals(lrc, timed.lineLrc)
        assertEquals(song.title, timed.matchedTitle)
        assertEquals(song.durationMs, timed.matchedDurationMs)

        val plain = "First verse\n\nSecond verse"
        val untimed = requireNotNull(client(version("plain", plain)).fetchVersion(42L)).lyrics
        assertEquals(LyricsPrecision.TEXT, untimed.precision)
        assertEquals(plain, untimed.untimedLyrics?.text)
        assertTrue(untimed.lineLrc.isEmpty())
    }

    @Test
    fun automaticLookupSkipsConflictingRecordingsButManualFetchStillWorks() {
        val base = version("lrc", "[00:01.00]Hello")
        val otherMatches = listOf(
            JSONObject(base.toString()).put("matched_by", "linked_video"),
            JSONObject(base.toString()).put("track", track(42L).put("title", "Signal & Sky (Live)")),
            JSONObject(base.toString()).put("track", track(42L).put("album", "Live album")),
            JSONObject(base.toString()).put("track", track(42L).put("duration_ms", 275_000L)),
        )
        for (response in otherMatches) {
            assertNull(response.toString(), client(response).lookup(song))
            assertEquals(42L, client(response).fetchVersion(42L)?.origin?.versionId)
        }
    }

    @Test
    fun automaticLookupAcceptsACreditedArtistWhenTheResponseOmitsDuration() {
        val response = version("lrc", "[00:01.00]Hello")
            .put("track", track(42L).put("artist", "Atlas, Guest").put("duration_ms", 0L))

        val result = requireNotNull(client(response).lookup(song)).lyrics

        assertEquals("Atlas, Guest", result.matchedArtist)
        assertEquals(0L, result.matchedDurationMs)
    }

    @Test
    fun missingVersionsAndRateLimitsHaveDifferentOutcomes() {
        val miss = client(JSONObject().put("ok", false).put("error_type", "NotFound"))
        assertNull(miss.lookup(song))
        val missingVersion = client(JSONObject().put("ok", true).put("content_state", "empty"))
        assertNull(missingVersion.fetchVersion(42L))

        val limited = client(JSONObject().put("ok", false).put("error_type", "RateLimited"))
        val error = assertThrows(LyricsLookupException::class.java) { limited.lookup(song) }
        assertEquals(LyricsLookupErrorType.RateLimited, error.errorType)
    }

    @Test
    fun mismatchedVersionsAndMalformedLyricsAreRejected() {
        val mismatch = assertThrows(LyricsLookupException::class.java) {
            client(version("lrc", "[00:01.00]Hello")).fetchVersion(43L)
        }
        assertEquals(LyricsLookupErrorType.ParseError, mismatch.errorType)

        for ((format, lyrics) in listOf("lrc" to "[ti:Title]", "ttml" to "<tt>", "unknown" to "Lyrics")) {
            val error = assertThrows(LyricsLookupException::class.java) {
                client(version(format, lyrics)).lookup(song)
            }
            assertEquals(LyricsLookupErrorType.ParseError, error.errorType)
        }
    }

    @Test
    fun cancelledLookupDiscardsTheNativeResponse() {
        val token = LyricsLookupCancellationToken(song.storageKey(), 1L)
        val client = UnisonLyricsClient { _, active ->
            active?.cancel()
            version("lrc", "[00:01.00]Hello").toString()
        }
        assertThrows(CancellationException::class.java) { client.lookup(song, token) }
    }

    private fun client(response: JSONObject) = UnisonLyricsClient { _, _ -> response.toString() }

    private fun track(id: Long): JSONObject = JSONObject()
        .put("id", id.toString())
        .put("title", song.title)
        .put("artist", song.artist)
        .put("album", song.album)
        .put("duration_ms", song.durationMs)

    private fun version(format: String, lyrics: String): JSONObject = JSONObject()
        .put("ok", true)
        .put("track", track(42L))
        .put("video_id", "testVideoId")
        .put("submitter", JSONObject().put("keyId", SUBMITTER_KEY).put("displayName", "Author"))
        .put("matched_by", "song_artist")
        .put("format", format)
        .put("lyrics", lyrics)

    private companion object {
        const val SUBMITTER_KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    }
}
