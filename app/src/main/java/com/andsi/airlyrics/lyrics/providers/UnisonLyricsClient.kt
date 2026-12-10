package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsLookupException
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin
import com.andsi.airlyrics.lyrics.UntimedLyrics
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.lyrics.parser.TtmlParseResult
import com.andsi.airlyrics.lyrics.parser.TtmlParser
import com.andsi.airlyrics.lyrics.parser.toParsedWordByWordLyrics
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs

internal class UnisonLyricsClient(
    private val nativeCall: (String, LyricsLookupCancellationToken?) -> String = { request, token ->
        withNativeLyricsCancellation(token) { lookupId ->
            ManualLyricsNative.requestJson(request, "", lookupId)
        }
    },
) : LyricsProvider {
    override val id = PROVIDER_ID
    override val name = PROVIDER_NAME
    override val supportsWordTiming = true
    override val continueOnFailure = true

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = runCatching {
        val song = SongIdentity(request.title, request.artist, request.album, request.durationMs)
        lookup(song, request.cancellationToken)?.lyrics
    }

    data class Candidate(val id: Long, val song: SongIdentity, val score: Double)

    data class Version(val matchedBy: String?, val lyrics: LyricsProviderResult) {
        val origin: UnisonLyricsOrigin = requireNotNull(lyrics.unisonOrigin)
    }

    fun search(song: SongIdentity, token: LyricsLookupCancellationToken? = null): List<Candidate> =
        request("search", requestTrack(song), token) { response ->
            val candidates = response.getJSONArray("candidates")
            List(candidates.length()) { index ->
                val track = candidates.getJSONObject(index)
                Candidate(track.versionId(), track.song(), track.getDouble("score"))
            }
        }.orEmpty()

    fun fetchVersion(id: Long, token: LyricsLookupCancellationToken? = null): Version? {
        require(id > 0)
        return request("fetch", requestTrack(versionId = id.toString()), token) { response ->
            decodeVersion(response, id)
        }
    }

    fun lookup(song: SongIdentity, token: LyricsLookupCancellationToken? = null): Version? {
        token?.throwIfCancellationRequested()
        if (song.title.isBlank() || song.artist.isBlank()) return null
        return request("lookup", requestTrack(song), token) { response -> decodeVersion(response) }
            ?.takeIf { (matchedBy, lyrics) ->
                (matchedBy == "song_artist") && lyrics.matchesRecording(song)
            }
    }

    private fun LyricsProviderResult.matchesRecording(song: SongIdentity): Boolean {
        val titleMatches = SongIdentity.normalizeText(matchedTitle) == SongIdentity.normalizeText(song.title)
        val albumMatches = matchedAlbum.isBlank() || song.album.isBlank() ||
            (SongIdentity.normalizeText(matchedAlbum) == SongIdentity.normalizeText(song.album))
        // Unison allows two seconds of difference from the rounded duration sent to its API.
        val durationMatches = (matchedDurationMs <= 0) || (song.durationMs <= 0) ||
            (abs(matchedDurationMs - song.durationMs) <= DURATION_TOLERANCE_MS)
        return titleMatches && albumMatches && durationMatches
    }

    private fun requestTrack(song: SongIdentity? = null, versionId: String = ""): JSONObject =
        JSONObject()
            .put("id", versionId)
            .put("title", song?.title.orEmpty())
            .put("artist", song?.artist.orEmpty())
            .put("album", song?.album.orEmpty())
            .put("duration_ms", song?.durationMs?.coerceAtLeast(0L) ?: 0L)

    private fun <T> request(
        operation: String,
        track: JSONObject,
        token: LyricsLookupCancellationToken?,
        decode: (JSONObject) -> T,
    ): T? {
        token?.throwIfCancellationRequested()
        val payload = JSONObject()
            .put("provider", PROVIDER_ID)
            .put("operation", operation)
            .put("track", track)
        val raw = runCatching { nativeCall(payload.toString(), token) }
            .recoverNativeLoadFailure(PROVIDER_ID, PROVIDER_NAME)
            .getOrThrow()
        token?.throwIfCancellationRequested()

        return try {
            val response = JSONObject(raw)
            if (!response.getBoolean("ok")) {
                val type = LyricsLookupErrorType.fromNativeName(response.optString("error_type"))
                if (type == LyricsLookupErrorType.NotFound) return null
                throw LyricsLookupException(PROVIDER_ID, PROVIDER_NAME, type, "Unison request failed")
            }
            if (response.optString("content_state") == "empty") return null
            decode(response).also { token?.throwIfCancellationRequested() }
        } catch (error: JSONException) {
            throw invalidResponse(error)
        } catch (error: IllegalArgumentException) {
            throw invalidResponse(error)
        }
    }

    private fun decodeVersion(response: JSONObject, expectedId: Long? = null): Version {
        val track = response.getJSONObject("track")
        val id = track.versionId()
        require((expectedId == null) || (id == expectedId)) { "Unison returned a different lyric version" }
        val (title, artist, album, durationMs) = track.song()
        val submitter = response.getJSONObject("submitter")
        val origin = UnisonLyricsOrigin(
            id,
            response.getString("video_id"),
            submitter.getString("keyId"),
            submitter.getString("displayName"),
        )
        val text = response.getString("lyrics")
        require(text.isNotBlank())
        val result = LyricsProviderResult(
            providerId = PROVIDER_ID,
            providerName = PROVIDER_NAME,
            lineLrc = "",
            matchedTitle = title,
            matchedArtist = artist,
            matchedAlbum = album,
            matchedDurationMs = durationMs,
            unisonOrigin = origin,
        )
        val lyrics = when (response.getString("format")) {
            "ttml" -> {
                val (words, lineLrc) = requireNotNull(TtmlParser.parse(text) as? TtmlParseResult.Success)
                    .document.toParsedWordByWordLyrics()
                require(lineLrc.isNotBlank())
                result.copy(lineLrc = lineLrc, wordByWordLines = words)
            }
            "lrc" -> {
                require(LrcParser.parse(text).any { !it.isMetadata && (it.text.isNotBlank() || it.hasTranslation()) })
                result.copy(lineLrc = text)
            }
            "plain" -> result.copy(untimedLyrics = UntimedLyrics(text))
            else -> throw IllegalArgumentException("Unsupported Unison lyrics format")
        }
        return Version(response.opt("matched_by") as? String, lyrics)
    }

    private fun JSONObject.versionId(): Long = getString("id").toLong().also { require(it > 0) }

    private fun JSONObject.song(): SongIdentity =
        SongIdentity(getString("title"), getString("artist"), getString("album"), getLong("duration_ms"))

    private fun invalidResponse(cause: Exception): LyricsLookupException =
        LyricsLookupException(
            PROVIDER_ID,
            PROVIDER_NAME,
            LyricsLookupErrorType.ParseError,
            "Invalid Unison lyrics response",
            cause,
        )

    private companion object {
        const val PROVIDER_ID = "unison"
        const val PROVIDER_NAME = "Unison"
        const val DURATION_TOLERANCE_MS = 2_500L
    }
}
