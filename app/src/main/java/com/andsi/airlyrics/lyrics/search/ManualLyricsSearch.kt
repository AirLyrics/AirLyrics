package com.andsi.airlyrics.lyrics.search

import android.content.Context
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.*
import com.andsi.airlyrics.lyrics.providers.*
import com.andsi.airlyrics.lyrics.storage.SpicyLyricsCache
import org.json.JSONObject
import org.json.JSONException

internal data class LyricsCandidate(
    val source: LyricsSearchSource, val id: String,
    val song: SongIdentity, val score: Double, val storefront: String? = null,
    val spotifyIdMatch: Boolean = false, val wordVersion: ManualWordVersion? = null,
    val recording: ManualWordRecording? = null, val wordOption: ManualWordOption? = null,
) {
    val providerKey: String get() = wordVersion?.source?.key ?: recording?.source?.key ?: wordOption?.recording?.source?.key ?: source.key
}

internal data class SpotifyIdLyricsResult(val candidate: LyricsCandidate, val lyrics: LyricsProviderResult)

internal class ManualLyricsSearch(
    private val context: Context,
    private val nativeCall: (String, LyricsLookupCancellationToken) -> String = { request, token ->
        val provider = JSONObject(request).getString("provider")
        if (provider == LyricsSearchSource.APPLE.key) {
            AppleManualLyricsRequest.execute(context, request, token)
        } else {
            val key = if (provider == LyricsSearchSource.SPICY.key) BuildConfig.SPICY_CLIENT_KEY else ""
            withNativeLyricsCancellation(token) { lookup ->
                ManualLyricsNative.requestJson(request, key, lookup)
            }
        }
    },
) {
    private val committer = LyricsResultCommitter(context)
    private val unison = UnisonLyricsClient { request, token -> nativeCall(request, requireNotNull(token)) }

    fun searchCandidates(source: LyricsSearchSource, query: SongIdentity, token: LyricsLookupCancellationToken): List<LyricsCandidate> {
        if (source == LyricsSearchSource.UNISON) {
            return unison.search(query, token).map { LyricsCandidate(source, it.id.toString(), it.song, it.score) }
        }
        val json = request(source, "search", "", query, token)
        val array = json.getJSONArray("candidates")
        return (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            LyricsCandidate(
                source, item.getString("id"), SongIdentity(
                    item.getString("title"),
                    item.getString("artist"), item.getString("album"), item.optLong("duration_ms"),
                ), item.optDouble("score", 0.0), item.optString("storefront").takeIf { it.isNotBlank() },
            )
        }.distinctBy { it.id }
    }

    fun fetchLyricsBySpotifyTrackId(
        id: String, mediaSong: SongIdentity?, target: SongIdentity,
        token: LyricsLookupCancellationToken,
    ): SpotifyIdLyricsResult? {
        val parsedId = com.andsi.airlyrics.core.model.SpotifyTrackId.parse(id)
            ?: throw IllegalArgumentException("Invalid Spotify track ID")
        // A pasted ID may describe another recording. Unknown metadata stays unknown.
        val candidate = LyricsCandidate(
            LyricsSearchSource.SPICY, parsedId,
            mediaSong ?: SongIdentity("", "", "", 0L), 0.0, spotifyIdMatch = true,
        )
        val result = fetchCandidateLyrics(candidate, target, token) as? ManualLyricsFetchResult.Available ?: return null
        return result.lyrics.takeIf { it.manualUnavailableReason() == null }?.let { lyrics ->
            val song = SongIdentity(
                lyrics.matchedTitle.ifBlank { candidate.song.title },
                lyrics.matchedArtist.ifBlank { candidate.song.artist },
                lyrics.matchedAlbum.ifBlank { candidate.song.album },
                lyrics.matchedDurationMs.takeIf { it > 0 } ?: candidate.song.durationMs,
            )
            SpotifyIdLyricsResult(candidate.copy(song = song), lyrics)
        }
    }

    fun resolveInternationalTitle(query: SongIdentity, token: LyricsLookupCancellationToken): SongIdentity? {
        val resolved = InternationalTitleResolver.resolve(
            LyricsLookupRequest(
                context, query.title, query.artist, query.album, query.durationMs, token,
            ),
        )
        if (SongIdentity.normalizeText(resolved.title) == SongIdentity.normalizeText(query.title)) return null
        return query.copy(title = resolved.title, artist = resolved.artist, album = resolved.album)
    }

    fun fetchCandidateLyrics(candidate: LyricsCandidate, target: SongIdentity, token: LyricsLookupCancellationToken): ManualLyricsFetchResult {
        try {
            if (candidate.source == LyricsSearchSource.UNISON) {
                val version = unison.fetchVersion(candidate.id.toLong(), token)
                    ?: return ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.UNKNOWN)
                return ManualLyricsFetchResult.Available(version.lyrics)
            }
            val response = request(candidate.source, "fetch", candidate.id, candidate.song, token, candidate.storefront)
            if (response.optString("content_state") == "empty") {
                val reason = LyricsUnavailableReason.fromWire(response.optString("reason"))
                return if (reason == LyricsUnavailableReason.SOURCE_EMPTY || reason == LyricsUnavailableReason.INSTRUMENTAL)
                    emptyLyrics(candidate) else ManualLyricsFetchResult.Unavailable(reason)
            }
            if (candidate.source == LyricsSearchSource.SPICY) {
                val raw = response.toString()
                val body = response.getJSONObject("response").getJSONObject("Body")
                require(body.getString("id") == candidate.id) { "Candidate identity mismatch" }
                val type = body.getString("Type")
                if (type !in setOf("Syllable", "Line", "Static")) {
                    return ManualLyricsFetchResult.Unavailable(LyricsUnavailableReason.UNSUPPORTED_FORMAT)
                }
                if (type != "Static") {
                    val content = body.getJSONArray("Content")
                    if (content.length() == 0) return emptyLyrics(candidate)
                    for (index in 0 until content.length()) content.getJSONObject(index).getString("Type")
                    if ((0 until content.length()).all { content.getJSONObject(it).getString("Type") == "Instrumental" })
                        return emptyLyrics(candidate)
                }
                val fetchedAt = System.currentTimeMillis()
                val key = SpicyLyricsCache.key(target.title, target.artist, target.durationMs)
                val lyrics = SpicyLyricsParser.parse(response.previewJson(raw), key, fetchedAt)?.copy(
                    pendingSpicyLyrics = PendingSpicyLyrics(raw, "manual:${candidate.id}", fetchedAt),
                )
                val reason = lyrics?.manualUnavailableReason()
                return if (lyrics != null && reason == null) ManualLyricsFetchResult.Available(lyrics)
                else ManualLyricsFetchResult.Unavailable(reason ?: LyricsUnavailableReason.NO_USABLE_LINES)
            }
            val t = candidate.song
            if (candidate.source == LyricsSearchSource.APPLE) {
                require(response.getString("id") == candidate.id) { "Candidate identity mismatch" }
                val lyrics = AppleLyricsProvider.parse(response.previewJson(), t.title, t.artist, t.album, t.durationMs)
                val reason = lyrics?.manualUnavailableReason()
                return if (lyrics != null && reason == null &&
                    (lyrics.lineLrc.isNotBlank() || !lyrics.translatedLrc.isNullOrBlank()))
                    ManualLyricsFetchResult.Available(lyrics)
                else ManualLyricsFetchResult.Unavailable(reason ?: LyricsUnavailableReason.NO_USABLE_LINES)
            }
            val parsed = NativeLyricsResultParser.parse(response.previewJson(), candidate.source.key, t.title,t.artist,t.album,t.durationMs)
            require(parsed.id == candidate.id) { "Candidate identity mismatch" }
            val lyrics = LyricsProviderResult(
                candidate.source.key, candidate.source.key,
                parsed.primaryLineLrc(), parsed.translatedLrc, wordByWordLines = parsed.wordByWordLines,
                matchedTitle = t.title, matchedArtist = t.artist, matchedAlbum = t.album, matchedDurationMs = t.durationMs,
                untimedLyrics = parsed.untimedText?.let(::UntimedLyrics),
            )
            val reason = lyrics.manualUnavailableReason()
            return if (reason == null) ManualLyricsFetchResult.Available(lyrics)
            else ManualLyricsFetchResult.Unavailable(reason)
        } catch (error: JSONException) {
            throw LyricsLookupException(candidate.source.key,candidate.source.key,LyricsLookupErrorType.ParseError,"Invalid lyrics response",error)
        } catch (error: IllegalArgumentException) {
            throw LyricsLookupException(candidate.source.key,candidate.source.key,LyricsLookupErrorType.ParseError,"Invalid lyrics content",error)
        }
    }

    fun searchWordRecordings(
        source:ManualWordSource,query:SongIdentity,page:Int,keyword:String,
        token:LyricsLookupCancellationToken,
    ):ManualWordPage =
        parseWordPage(
            request(
                LyricsSearchSource.NETEASE,"word_catalog","",query,token,
                provider=source.key,extra=JSONObject().put("page",page).put("keyword",keyword),
            ),source,
        )

    fun loadWordRecordingDetails(recording:ManualWordRecording,token:LyricsLookupCancellationToken):ManualWordDetails =
        parseWordDetails(
            request(
                LyricsSearchSource.NETEASE,"word_options",recording.id,recording.song,
                token,provider=recording.source.key,
            ),recording,
        )

    fun loadWordOption(option:ManualWordOption,token:LyricsLookupCancellationToken):ManualWordDetails {
        val lyric=JSONObject().put("id",option.id).put("access_key",option.accessKey)
            .put("requires_confirmation",option.requiresConfirmation)
            .put(
                "track",JSONObject().put("id",option.recording.id).put("title",option.song.title)
                .put("artist",option.song.artist).put("album",option.song.album).put("duration_ms",option.song.durationMs),
            )
        return parseWordDetails(
            request(
                LyricsSearchSource.NETEASE,"word_download",option.recording.id,
                option.recording.song,token,provider=option.recording.source.key,extra=JSONObject().put("lyric",lyric),
            ),option.recording,
        )
    }

    private fun emptyLyrics(candidate: LyricsCandidate) = ManualLyricsFetchResult.Available(
        LyricsProviderResult(
            candidate.source.key, candidate.source.key, "",
            matchedTitle = candidate.song.title, matchedArtist = candidate.song.artist,
            matchedAlbum = candidate.song.album, matchedDurationMs = candidate.song.durationMs,
        ),
    )

    fun apply(
        target: SongIdentity,
        result: LyricsProviderResult,
        token: LyricsLookupCancellationToken,
        approvedRevision: String?,
    ): Boolean {
        require(result.manualUnavailableReason() == null) { "Invalid lyrics cannot be applied" }
        require(result.access?.isExpired() != true) { "Preview expired" }
        return committer.applySelection(target, result, token, approvedRevision)
    }

    fun protectedRevision(target: SongIdentity): String? = committer.protectedRevision(target)

    private fun request(
        source: LyricsSearchSource, operation: String, id: String, song: SongIdentity,
        token: LyricsLookupCancellationToken, storefront: String? = null, provider: String = source.key, extra: JSONObject? = null,
    ): JSONObject {
        val request = JSONObject().put("provider",provider).put("operation",operation)
            .put("language",context.resources.configuration.locales[0]?.language.orEmpty())
            .put(
                "track",JSONObject().put("id",id).put("title",song.title).put("artist",song.artist)
                .put("album",song.album).put("duration_ms",song.durationMs),
            )
        extra?.keys()?.forEach { request.put(it, extra[it]) }
        storefront?.let { request.put("storefront", it) }
        token.throwIfCancellationRequested()
        val raw = nativeCall(request.toString(), token)
        token.throwIfCancellationRequested()
        return JSONObject(raw).also {
            if (!it.optBoolean("ok") && operation == "fetch" && it.optString("error_type") == "NotFound") {
                it.put("ok", true).put("content_state", "empty").put("reason", "unknown")
            }
            if (!it.optBoolean("ok")) throw LyricsLookupException(
                provider,provider,
                LyricsLookupErrorType.fromNativeName(it.optString("error_type")),"Lyrics request failed",
            )
        }
    }
}

private fun JSONObject.previewJson(serialized: String? = null): JSONObject =
    if (canReusePreviewJson(this)) this else JSONObject(serialized ?: toString())

// Android writes 1.0 as 1 and missing array elements as JSON null. Keep the old
// round trip when string coercion could change an ID, a lyric or a token.
internal fun canReusePreviewJson(value: Any?, depth: Int = 0): Boolean {
    if (depth > 64) return false
    return when (value) {
        is JSONObject -> {
            for (key in value.keys()) if (!canReusePreviewJson(value.opt(key), depth + 1)) return false
            true
        }
        is org.json.JSONArray -> (0 until value.length()).all { canReusePreviewJson(value.opt(it), depth + 1) }
        is String, is Boolean, is Int, is Long -> true
        is Double -> value.isFinite() && value % 1.0 != 0.0
        else -> value === JSONObject.NULL
    }
}
