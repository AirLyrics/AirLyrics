package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.lyrics.providers.SongAliasNative
import android.content.Context
import android.util.Log
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.lyrics.providers.SpicyLyricsProvider
import com.andsi.airlyrics.lyrics.providers.AppleLyricsProvider
import com.andsi.airlyrics.lyrics.providers.LocalLyricsProvider
import com.andsi.airlyrics.lyrics.providers.LrclibLyricsProvider
import com.andsi.airlyrics.lyrics.providers.MusixmatchLyricsProvider
import com.andsi.airlyrics.lyrics.providers.NeteaseLyricsProvider
import com.andsi.airlyrics.lyrics.providers.UnisonLyricsClient
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.SongAliasStore
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.LyricsSettings
import java.util.concurrent.CancellationException
import kotlin.time.TimeSource

object LyricsRepository {
    private val onlineLyricsProviders = mapOf(
        LyricsSearchSource.NETEASE to NeteaseLyricsProvider,
        LyricsSearchSource.MUSIXMATCH to MusixmatchLyricsProvider,
        LyricsSearchSource.LRCLIB to LrclibLyricsProvider,
        LyricsSearchSource.SPICY to SpicyLyricsProvider,
        LyricsSearchSource.APPLE to AppleLyricsProvider,
        LyricsSearchSource.UNISON to UnisonLyricsClient(),
    )

    fun lookupLyricsForPlayback(
        context: Context,
        settings: LyricsSettings,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        spotifyTrackId: String? = null,
        onOnlineLookup: (() -> Unit)? = null,
    ): Result<LyricsProviderResult?> = lookupLyricsWithProviders(
        context, onlineLyricsProviders, settings, title, artist, album, durationMs,
        cancellationToken, spotifyTrackId, onOnlineLookup,
    )

    internal fun lookupLyricsWithProviders(
        context: Context,
        onlineLyricsProviders: Map<LyricsSearchSource, LyricsProvider>,
        settings: LyricsSettings,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        spotifyTrackId: String? = null,
        onOnlineLookup: (() -> Unit)? = null,
    ): Result<LyricsProviderResult?> {
        val song = SongIdentity(title, artist, album, durationMs)
        registerConfirmedAliases(context.applicationContext, song)
        val token = cancellationToken ?: LyricsLookupCancellationToken(song.storageKey(), 0L)
        return runCatching {
            LyricsSearchCoordinator.begin(song, token, LyricsSearchOrigin.Automatic, LyricsSearchMode.Original).use { lease ->
                val committer = LyricsResultCommitter(context)
                LyricsRepositoryEngine(
                    localLyricsProvider = LocalLyricsProvider,
                    onlineLyricsProviders = onlineLyricsProviders,
                    settingsReader = { settings },
                    wordByWordLyricsReader = AndroidWordByWordLyricsReader,
                    commitOnlineResult = { request, result ->
                        committer.commitLookup(
                            lease = lease,
                            target = song,
                            request = request,
                            result = result,
                            saveLyricsText = settings.autoSaveLocal,
                            wordByWordEnabled = settings.wordByWordLyricsEnabled,
                        )
                    },
                    lookupLogger = AndroidLyricsLookupLogger,
                ).lookupLyricsForPlayback(
                    context = context,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    cancellationToken = token,
                    spotifyTrackId = spotifyTrackId,
                    onOnlineLookup = onOnlineLookup,
                ).getOrThrow().let { result ->
                    token.throwIfCancellationRequested()
                    if (!settings.wordByWordLyricsEnabled) result?.copy(wordByWordLines = emptyList()) else result
                }
            }
        }
    }

    private fun registerConfirmedAliases(context: Context, song: SongIdentity) {
        val alias = runCatching { SongAliasStore.read(context, song) }.getOrNull() ?: return
        runCatching {
            SongAliasNative.registerJson(SongAliasStore.toNativeJson(listOf(alias)))
        }
    }
}

internal class LyricsRepositoryEngine(
    private val localLyricsProvider: LyricsProvider,
    private val onlineLyricsProviders: Map<LyricsSearchSource, LyricsProvider>,
    private val settingsReader: (Context) -> LyricsSettings,
    private val wordByWordLyricsReader: WordByWordLyricsReader,
    private val commitOnlineResult: (LyricsLookupRequest, LyricsProviderResult) -> LyricsProviderResult,
    private val cachedOnlineLyricsReader: (LyricsProvider, LyricsLookupRequest) -> LyricsProviderResult? = { provider, request -> provider.cached(request) },
    private val lookupLogger: LyricsLookupLogger = LyricsLookupLogger { _, _, _, _, _, _, _ -> },
) {
    fun lookupLyricsForPlayback(
        context: Context,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long,
        cancellationToken: LyricsLookupCancellationToken? = null,
        spotifyTrackId: String? = null,
        onOnlineLookup: (() -> Unit)? = null,
    ): Result<LyricsProviderResult?> {
        val appContext = context.applicationContext
        val request = LyricsLookupRequest(
            context = appContext,
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            cancellationToken = cancellationToken,
            spotifyTrackId = spotifyTrackId
        )

        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            val settings = settingsReader(context)
            fun commit(result: LyricsProviderResult): LyricsProviderResult {
                cancellationToken?.throwIfCancellationRequested()
                return commitOnlineResult(request, result)
            }

            val wordByWordLyricsEnabled = settings.wordByWordLyricsEnabled
            localLyricsProvider.fetch(request).getOrThrow()?.let { local ->
                return@runCatching attachLocalWordByWordLyricsIfAvailable(
                    appContext, local, title, artist, durationMs, wordByWordLyricsEnabled
                )
            }

            val wordSources = if (wordByWordLyricsEnabled) settings.lyricsSearchSources.distinct().filter {
                onlineLyricsProviders[it]?.supportsWordTiming == true
            } else emptyList()
            if (wordSources.isNotEmpty()) {
                for (source in wordSources) {
                    val cached = cachedOnlineLyricsReader(onlineLyricsProviders.getValue(source), request)
                    cancellationToken?.throwIfCancellationRequested()
                    if (cached?.wordByWordLines?.isNotEmpty() == true) return@runCatching cached
                }
            }
            if (!settings.autoSearchOnline) return@runCatching null
            cancellationToken?.throwIfCancellationRequested()
            onOnlineLookup?.invoke()

            val prefetched = mutableMapOf<LyricsSearchSource, PrefetchedLyrics>()
            for (source in wordSources) {
                val started = TimeSource.Monotonic.markNow()
                val result = try {
                    onlineLyricsProviders.getValue(source).fetch(request).getOrThrow()
                } catch (e: Exception) {
                    cancellationToken?.throwIfCancellationRequested()
                    if (e is CancellationException) throw e
                    prefetched[source] = PrefetchedLyrics(Result.failure(e), started.elapsedNow().inWholeMilliseconds)
                    continue
                }
                cancellationToken?.throwIfCancellationRequested()
                prefetched[source] = PrefetchedLyrics(Result.success(result), started.elapsedNow().inWholeMilliseconds)
                if (result?.wordByWordLines?.isNotEmpty() == true) return@runCatching commit(result)
            }
            val sources = settings.lyricsSearchSources
            val prefetchedMatches = prefetched.values.mapNotNull { it.result.getOrNull() }
            val lineFallback = prefetchedMatches.firstOrNull { !it.isUntimed } ?: prefetchedMatches.firstOrNull()
            val onlineLyricsResult = try {
                // Word timing is an optional capability. Once the word-capable prefetch has
                // failed to produce timed words, resolve the ordinary result strictly in the
                // user's configured source order; an Apple line-only hit is still a valid Apple
                // hit and must not be silently demoted.
                lookupOnlineLyrics(sources, request, prefetched)
            } catch (error: Exception) {
                cancellationToken?.throwIfCancellationRequested()
                if (error is CancellationException) throw error
                if (lineFallback == null) throw error
                lineFallback
            }
            cancellationToken?.throwIfCancellationRequested()
            onlineLyricsResult?.let { result ->
                val committed = commit(result)
                attachLocalWordByWordLyricsIfAvailable(appContext, committed, title, artist, durationMs, wordByWordLyricsEnabled)
            }
        }
    }

    private data class PrefetchedLyrics(
        val result: Result<LyricsProviderResult?>,
        val elapsedMs: Long
    )

    private fun lookupOnlineLyrics(
        sources: List<LyricsSearchSource>,
        request: LyricsLookupRequest,
        preloaded: Map<LyricsSearchSource, PrefetchedLyrics> = emptyMap()
    ): LyricsProviderResult? {
        val orderedSources = sources.distinct()
        var lookupError: Throwable? = null
        var textFallback: LyricsProviderResult? = null
        for ((index, source) in orderedSources.withIndex()) {
            request.cancellationToken?.throwIfCancellationRequested()
            val provider = checkNotNull(onlineLyricsProviders[source]) {
                "No online lyrics provider registered for source: ${source.key}"
            }
            lookupLogger.logProviderProgress(
                provider = provider,
                priority = index + 1,
                total = orderedSources.size,
                stage = LyricsLookupProviderStage.ATTEMPT,
                debug = BuildConfig.DEBUG
            )

            val prefetch = preloaded[source]
            val started = TimeSource.Monotonic.markNow()
            val result = try {
                (prefetch?.result ?: provider.fetch(request)).getOrThrow()
            } catch (error: Throwable) {
                request.cancellationToken?.throwIfCancellationRequested()
                if (error is CancellationException) {
                    throw error
                }
                lookupLogger.logProviderFailure(
                    provider = provider,
                    title = request.title,
                    artist = request.artist,
                    durationMs = request.durationMs,
                    error = error,
                    elapsedMs = prefetch?.elapsedMs ?: started.elapsedNow().inWholeMilliseconds,
                    debug = BuildConfig.DEBUG
                )
                if (provider.continueOnFailure) {
                    lookupError = error
                    continue
                }
                if (textFallback != null) { lookupError = error; continue }
                throw error
            }

            request.cancellationToken?.throwIfCancellationRequested()
            if (result == null || !result.hasUsableLyrics()) {
                lookupLogger.logProviderProgress(
                    provider = provider,
                    priority = index + 1,
                    total = orderedSources.size,
                    stage = LyricsLookupProviderStage.MISS,
                    debug = BuildConfig.DEBUG
                )
                continue
            }

            lookupLogger.logProviderProgress(
                provider = provider,
                priority = index + 1,
                total = orderedSources.size,
                stage = LyricsLookupProviderStage.MATCH,
                debug = BuildConfig.DEBUG
            )
            if (result.isUntimed) {
                if (textFallback == null) textFallback = result
                continue
            }
            return result
        }
        textFallback?.let { return it }
        lookupError?.let { throw it }
        return null
    }

    private fun attachLocalWordByWordLyricsIfAvailable(
        context: Context,
        result: LyricsProviderResult,
        title: String,
        artist: String,
        durationMs: Long,
        enabled: Boolean
    ): LyricsProviderResult {
        if (result.isUntimed) return result
        if (!enabled) return if (result.wordByWordLines.isEmpty()) result else result.copy(wordByWordLines = emptyList())
        if (result.access != null || result.selectedManually) return result

        val cachedWordByWordLines = wordByWordLyricsReader.read(
            context = context,
            title = title,
            artist = artist,
            durationMs = durationMs,
            unisonOrigin = result.unisonOrigin,
        )
        if (cachedWordByWordLines.isEmpty()) return result

        return result.copy(wordByWordLines = cachedWordByWordLines)
    }
}

internal fun interface WordByWordLyricsReader {
    fun read(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        unisonOrigin: UnisonLyricsOrigin?,
    ): List<WordByWordLine>
}

internal fun interface LyricsLookupLogger {
    fun logProviderFailure(
        provider: LyricsProvider,
        title: String,
        artist: String,
        durationMs: Long,
        error: Throwable,
        elapsedMs: Long,
        debug: Boolean
    )

    fun logProviderProgress(
        provider: LyricsProvider,
        priority: Int,
        total: Int,
        stage: LyricsLookupProviderStage,
        debug: Boolean
    ) = Unit
}

internal enum class LyricsLookupProviderStage(val logValue: String) {
    ATTEMPT("provider_attempt"),
    MISS("provider_miss"),
    MATCH("provider_match")
}

private object AndroidWordByWordLyricsReader : WordByWordLyricsReader {
    override fun read(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        unisonOrigin: UnisonLyricsOrigin?,
    ): List<WordByWordLine> = LyricsStorage.readPlaybackWords(context, title, artist, durationMs, unisonOrigin)
}

internal object AndroidLyricsLookupLogger : LyricsLookupLogger {
    override fun logProviderFailure(
        provider: LyricsProvider,
        title: String,
        artist: String,
        durationMs: Long,
        error: Throwable,
        elapsedMs: Long,
        debug: Boolean
    ) {
        val type = (error as? LyricsLookupException)?.errorType ?: LyricsLookupErrorType.Unknown
        val message = "source=${provider.id} lookup failed type=$type elapsedMs=$elapsedMs"
        if (debug) {
            Log.w("AirLyricsLyrics", "$message title=$title artist=$artist durationMs=$durationMs", error)
        } else {
            Log.w("AirLyricsLyrics", message)
        }
    }

    override fun logProviderProgress(
        provider: LyricsProvider,
        priority: Int,
        total: Int,
        stage: LyricsLookupProviderStage,
        debug: Boolean
    ) {
        if (!debug) return
        Log.d(
            "AirLyricsLyrics",
            "stage=${stage.logValue} source=${provider.id} priority=$priority/$total"
        )
    }
}
