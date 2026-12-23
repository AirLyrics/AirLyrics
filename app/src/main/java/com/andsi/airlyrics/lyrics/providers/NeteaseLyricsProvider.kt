package com.andsi.airlyrics.lyrics.providers

import android.content.Context
import android.util.Log
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.search.ManualLyricsSearch
import com.andsi.airlyrics.lyrics.search.automaticWords
import java.util.concurrent.CancellationException
import kotlin.time.TimeSource

data class NeteaseLyricsResult(
    val providerId: String,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val lrc: String,
    val translatedLrc: String?,
)

internal class NeteasePlaybackProvider(
    private val lineLookup: (LyricsLookupRequest) -> Result<NeteaseLyricsResult?> = { request ->
        NeteaseLyricsProvider.fetchBestLyrics(
            title = request.title,
            artist = request.artist,
            album = request.album,
            durationMs = request.durationMs,
            cancellationToken = request.cancellationToken,
        )
    },
    private val wordSearch: (Context) -> ManualLyricsSearch = { ManualLyricsSearch(it) },
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : LyricsProvider {
    override val id: String = "netease"
    override val name: String = "NetEase Lyrics"

    override val supportsWordTiming: Boolean = true

    override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = runCatching {
        val started = timeSource.markNow()
        val line = lineLookup(request)
        request.cancellationToken?.throwIfCancellationRequested()
        val failure = line.exceptionOrNull()
        if (failure != null && (failure !is Exception || failure is CancellationException)) throw failure
        if (request.wantWords && request.wordSources.isNotEmpty()) {
            wordSearch(request.context).automaticWords(request, line.getOrNull(), started, failure)
                ?.let { return@runCatching it }
        }
        NeteaseLyricsProvider.toProviderResult(line.getOrThrow())
    }
}

object NeteaseLyricsProvider : LyricsProvider by NeteasePlaybackProvider() {

    fun fetchBestLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
    ): Result<NeteaseLyricsResult?> {
        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            if (BuildConfig.DEBUG) {
                Log.d(
                    "AirLyricsLyrics",
                    "source=netease stage=lookup_input title=${title.debugLogValue()} " +
                        "artist=${artist.debugLogValue()} album=${album.debugLogValue()} " +
                        "durationMs=$durationMs",
                )
            }
            val jsonText = withNativeLyricsCancellation(
                token = cancellationToken,
            ) { lookupId ->
                NeteaseLyricsNative.fetchBestLyricsJson(
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    lookupId = lookupId,
                )
            }
            cancellationToken?.throwIfCancellationRequested()

            mapNativeLyricsResultJson(
                jsonText = jsonText,
                fallbackTitle = title,
                fallbackArtist = artist,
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
        fallbackDurationMs: Long,
    ): NeteaseLyricsResult? {
        val nativeResult = NativeLyricsResultParser.parse(
            jsonText = jsonText,
            defaultProviderId = "netease-rust",
            fallbackTitle = fallbackTitle,
            fallbackArtist = fallbackArtist,
            fallbackAlbum = "",
            fallbackDurationMs = fallbackDurationMs,
        )
        if (!nativeResult.ok) {
            if (nativeResult.errorType == LyricsLookupErrorType.NotFound) {
                return null
            }

            throw nativeResult.toNativeLyricsLookupException(
                providerId = id,
                providerName = name,
                defaultMessage = "NetEase lookup failed",
            )
        }

        val translatedLrc = nativeResult.translatedLrc
        val originalLrc = nativeResult.lrc.ifBlank {
            // A legacy native payload may expose only merged_lrc. When translated_lrc is present,
            // however, merged_lrc can itself be the translation-only fallback and must not be
            // relabeled as original lyrics.
            nativeResult.mergedLrc.takeIf { translatedLrc.isNullOrBlank() }.orEmpty()
        }
        if (originalLrc.isBlank() && translatedLrc.isNullOrBlank()) return null

        return NeteaseLyricsResult(
            providerId = nativeResult.providerId,
            songId = nativeResult.id,
            title = nativeResult.title,
            artist = nativeResult.artist,
            album = nativeResult.album,
            durationMs = nativeResult.durationMs,
            lrc = originalLrc,
            translatedLrc = translatedLrc,
        )
    }

    internal fun toProviderResult(result: NeteaseLyricsResult?): LyricsProviderResult? {
        return result?.let {
            LyricsProviderResult(
                providerId = id,
                providerName = name,
                lineLrc = it.lrc,
                translatedLrc = it.translatedLrc,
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
