package com.andsi.airlyrics.lyrics.providers

import android.content.Context
import android.util.Log
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.WordByWordLine
import java.util.Locale

data class MusixmatchLyricsResult(
    val providerId: String,
    val subtitleId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lrc: String,
    val translatedLrc: String? = null,
    val errorType: String? = null,
    val errorMessage: String? = null,
    val wordByWordLines: List<WordByWordLine> = emptyList(),
)

object MusixmatchLyricsProvider : LyricsProvider {
    override val id: String = "musixmatch"
    override val name: String = "Musixmatch"
    override val supportsWordTiming = true

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
        return fetchBestLyrics(
            title = request.title,
            artist = request.artist,
            album = request.album,
            durationMs = request.durationMs,
            translationLanguageCode = request.translationLanguageCode ?: translationLanguageCode(request.context),
            cancellationToken = request.cancellationToken,
            wantWords = request.wantWords,
        ).map { result ->
            toProviderResult(result)
        }
    }


    private fun translationLanguageCode(context: Context): String {
        return context.resources.configuration.locales[0]
            ?.language
            ?.lowercase(Locale.ROOT)
            ?.takeIf { it.isNotBlank() }
            .orEmpty()
    }

    fun fetchBestLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        translationLanguageCode: String = "",
        cancellationToken: LyricsLookupCancellationToken? = null,
        wantWords: Boolean = false,
    ): Result<MusixmatchLyricsResult?> {
        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            if (BuildConfig.DEBUG) {
                Log.d(
                    "AirLyricsLyrics",
                    "source=musixmatch stage=lookup_input title=${title.debugLogValue()} " +
                        "artist=${artist.debugLogValue()} album=${album.debugLogValue()} " +
                        "durationMs=$durationMs translation=$translationLanguageCode",
                )
            }
            val jsonText = withNativeLyricsCancellation(
                token = cancellationToken,
            ) { lookupId ->
                MusixmatchLyricsNative.fetchBestLyricsJson(
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    translationLanguageCode = translationLanguageCode,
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
                translationLanguageCode = translationLanguageCode,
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
        translationLanguageCode: String,
    ): MusixmatchLyricsResult? {
        val nativeResult = NativeLyricsResultParser.parse(
            jsonText = jsonText,
            defaultProviderId = "musixmatch-rust",
            fallbackTitle = fallbackTitle,
            fallbackArtist = fallbackArtist,
            fallbackAlbum = fallbackAlbum,
            fallbackDurationMs = fallbackDurationMs,
        )
        if (!nativeResult.ok) {
            if (nativeResult.errorType == LyricsLookupErrorType.NotFound) {
                if (BuildConfig.DEBUG) {
                    Log.w(
                        "AirLyricsLyrics",
                        "Musixmatch not found: title=$fallbackTitle artist=$fallbackArtist " +
                            "durationMs=$fallbackDurationMs translation=$translationLanguageCode " +
                            "detail=${nativeResult.errorMessage.orEmpty()}",
                    )
                }
                return null
            }
            throw nativeResult.toNativeLyricsLookupException(
                providerId = id,
                providerName = name,
                defaultMessage = "Musixmatch lookup failed",
            )
        }

        val lrc = nativeResult.primaryLineLrc()
        if (lrc.isBlank()) return null

        val translatedLrc = nativeResult.translatedLrc
        if (translationLanguageCode.isNotBlank()) {
            if (translatedLrc.isNullOrBlank()) {
                if (BuildConfig.DEBUG) {
                    Log.i(
                        "AirLyricsLyrics",
                        "Musixmatch translation empty: title=$fallbackTitle " +
                            "artist=$fallbackArtist lang=$translationLanguageCode " +
                            "matched=${nativeResult.title} - ${nativeResult.artist}",
                    )
                }
            } else {
                if (BuildConfig.DEBUG) {
                    Log.i(
                        "AirLyricsLyrics",
                        "Musixmatch translation found: title=$fallbackTitle " +
                            "artist=$fallbackArtist lang=$translationLanguageCode " +
                            "translatedChars=${translatedLrc.length}",
                    )
                }
            }
        }

        return MusixmatchLyricsResult(
            providerId = nativeResult.providerId,
            subtitleId = nativeResult.id,
            title = nativeResult.title,
            artist = nativeResult.artist,
            album = nativeResult.album,
            durationMs = nativeResult.durationMs,
            lrc = lrc,
            translatedLrc = translatedLrc,
            wordByWordLines = nativeResult.wordByWordLines,
            errorType = nativeResult.errorTypeName,
            errorMessage = nativeResult.errorMessage,
        )
    }

    internal fun toProviderResult(result: MusixmatchLyricsResult?): LyricsProviderResult? {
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
            )
        }
    }
}

private fun String.debugLogValue(): String =
    replace(Regex("[\\r\\n\\t]+"), " ").trim().take(200)
