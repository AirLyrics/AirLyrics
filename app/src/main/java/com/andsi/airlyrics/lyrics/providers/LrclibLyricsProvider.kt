package com.andsi.airlyrics.lyrics.providers

import android.util.Log
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.WordByWordLine

data class LrclibLyricsResult(
    val providerId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lrc: String,
    val translatedLrc: String?,
    val untimedText: String? = null,
    val wordByWordLines: List<WordByWordLine> = emptyList(),
)

object LrclibLyricsProvider : LyricsProvider {
    override val id: String = "lrclib"
    override val name: String = "LRCLIB"
    override val supportsWordTiming = true

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
        return fetchBestLyrics(
            title = request.title,
            artist = request.artist,
            album = request.album,
            durationMs = request.durationMs,
            cancellationToken = request.cancellationToken,
            wantWords = request.wantWords,
        ).map(::toProviderResult)
    }

    fun fetchBestLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        wantWords: Boolean = false,
    ): Result<LrclibLyricsResult?> {
        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            if (BuildConfig.DEBUG) {
                Log.d(
                    "AirLyricsLyrics",
                    "source=lrclib stage=lookup_input title=${title.debugLogValue()} " +
                        "artist=${artist.debugLogValue()} album=${album.debugLogValue()} " +
                        "durationMs=$durationMs",
                )
            }
            val jsonText = withNativeLyricsCancellation(
                token = cancellationToken,
            ) { lookupId ->
                LrclibLyricsNative.fetchBestLyricsJson(
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    lookupId = lookupId,
                    wantWords = wantWords,
                )
            }
            cancellationToken?.throwIfCancellationRequested()

            mapNativeLyricsResultJson(
                jsonText = jsonText,
                fallbackTitle = title,
                fallbackArtist = artist,
                fallbackAlbum = album,
                fallbackDurationMs = durationMs,
            )
        }.recoverNativeLoadFailure(
            providerId = id,
            providerName = name,
        )
    }

    internal fun mapNativeLyricsResultJson(
        jsonText: String,
        fallbackTitle: String,
        fallbackArtist: String,
        fallbackAlbum: String,
        fallbackDurationMs: Long,
    ): LrclibLyricsResult? {
        val nativeResult = NativeLyricsResultParser.parse(
            jsonText = jsonText,
            defaultProviderId = "lrclib-rust",
            fallbackTitle = fallbackTitle,
            fallbackArtist = fallbackArtist,
            fallbackAlbum = fallbackAlbum,
            fallbackDurationMs = fallbackDurationMs,
        )
        if (!nativeResult.ok) {
            if (nativeResult.errorType == LyricsLookupErrorType.NotFound) {
                return null
            }

            throw nativeResult.toNativeLyricsLookupException(
                providerId = id,
                providerName = name,
                defaultMessage = "LRCLIB lookup failed",
            )
        }

        val lrc = nativeResult.primaryLineLrc()
        if (lrc.isBlank() && nativeResult.untimedText == null) return null
        return LrclibLyricsResult(
            providerId = nativeResult.providerId,
            trackId = nativeResult.id,
            title = nativeResult.title,
            artist = nativeResult.artist,
            album = nativeResult.album,
            durationMs = nativeResult.durationMs,
            lrc = lrc,
            translatedLrc = nativeResult.translatedLrc,
            wordByWordLines = nativeResult.wordByWordLines,
            untimedText = nativeResult.untimedText,
        )
    }

    internal fun toProviderResult(result: LrclibLyricsResult?): LyricsProviderResult? {
        return result?.let {
            LyricsProviderResult(
                providerId = id,
                providerName = name,
                lineLrc = it.lrc,
                translatedLrc = it.translatedLrc,
                wordByWordLines = it.wordByWordLines,
                matchedTitle = it.title,
                matchedArtist = it.artist,
                matchedAlbum = it.album,
                matchedDurationMs = it.durationMs,
                untimedLyrics = it.untimedText?.let { text -> com.andsi.airlyrics.lyrics.UntimedLyrics(text) },
            )
        }
    }
}

private fun String.debugLogValue(): String =
    replace(Regex("[\\r\\n\\t]+"), " ").trim().take(200)
