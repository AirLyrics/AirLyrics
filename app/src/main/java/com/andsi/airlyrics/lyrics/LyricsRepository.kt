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
import kotlin.time.Duration.Companion.seconds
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

internal val wordLookupStartBudget = 4.seconds

internal class LyricsRepositoryEngine(
    private val localLyricsProvider: LyricsProvider,
    private val onlineLyricsProviders: Map<LyricsSearchSource, LyricsProvider>,
    private val settingsReader: (Context) -> LyricsSettings,
    private val wordByWordLyricsReader: WordByWordLyricsReader,
    private val commitOnlineResult: (LyricsLookupRequest, LyricsProviderResult) -> LyricsProviderResult,
    private val cachedOnlineLyricsReader: (LyricsProvider, LyricsLookupRequest) -> LyricsProviderResult? = { provider, request -> provider.cached(request) },
    private val lookupLogger: LyricsLookupLogger = LyricsLookupLogger { _, _, _, _, _, _, _ -> },
    private val timeSource: TimeSource = TimeSource.Monotonic,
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
        return runCatching {
            cancellationToken?.throwIfCancellationRequested()
            val settings = settingsReader(context)
            val options = settings.effectiveSearchOptions
            val request = LyricsLookupRequest(
                context = appContext,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                cancellationToken = cancellationToken,
                spotifyTrackId = spotifyTrackId.takeIf { options.useSpotifyId },
                wordSources = options.wordSources,
                translationLanguageCode = options.translation.languageCode,
            )
            fun commit(result: LyricsProviderResult): LyricsProviderResult {
                cancellationToken?.throwIfCancellationRequested()
                return commitOnlineResult(request, result)
            }

            localLyricsProvider.fetch(request).getOrThrow()?.let { local ->
                return@runCatching attachLocalWordByWordLyricsIfAvailable(
                    appContext, local, title, artist, durationMs, settings.wordByWordLyricsEnabled,
                )
            }

            val sources = settings.lyricsSearchSources.distinct()
            if (sources.isEmpty()) return@runCatching null
            val wordSources = sources.asSequence().withIndex().filter { (_, source) ->
                source in options.words && onlineLyricsProviders[source]?.supportsWordTiming == true
            }
            val wordRequest = request.copy(wantWords = true)

            val cached = bestWordLyrics(wordSources) { (_, source) ->
                cancellationToken?.throwIfCancellationRequested()
                cachedOnlineLyricsReader(onlineLyricsProviders.getValue(source), wordRequest)
                    .also { cancellationToken?.throwIfCancellationRequested() }
            }
            if (!settings.autoSearchOnline) return@runCatching cached
            cached?.let { result ->
                if (!settings.autoSaveLocal || (result.access != null)) return@runCatching result
                return@runCatching commit(result)
            }

            cancellationToken?.throwIfCancellationRequested()
            onOnlineLookup?.invoke()
            val prefetched = mutableMapOf<LyricsSearchSource, Result<LyricsProviderResult?>>()
            val words = bestWordLyrics(wordSources, limitUpgradeTime = true) { (index, source) ->
                val attempt = fetchProvider(source, index, sources.size, wordRequest)
                prefetched[source] = attempt
                attempt.getOrNull()
            }
            words?.let { return@runCatching commit(it) }

            val selected = lookupFallback(sources, request, prefetched)
            cancellationToken?.throwIfCancellationRequested()
            selected?.let {
                attachLocalWordByWordLyricsIfAvailable(
                    appContext, commit(it), title, artist, durationMs, settings.wordByWordLyricsEnabled,
                )
            }
        }
    }

    private fun lookupFallback(
        sources: List<LyricsSearchSource>,
        request: LyricsLookupRequest,
        prefetched: Map<LyricsSearchSource, Result<LyricsProviderResult?>>,
    ): LyricsProviderResult? {
        var lookupError: Throwable? = null
        var textFallback: LyricsProviderResult? = null
        for ((index, source) in sources.withIndex()) {
            request.cancellationToken?.throwIfCancellationRequested()
            val attempt = prefetched[source] ?: fetchProvider(source, index, sources.size, request)
            attempt.exceptionOrNull()?.let { error ->
                if (lookupError?.isLyricsNetworkFailure() != true) lookupError = error
            }
            val result = attempt.getOrNull() ?: continue
            if (!result.isUntimed) return result
            if (textFallback == null) textFallback = result
        }
        textFallback?.let { return it }
        lookupError?.let { throw it }
        return null
    }

    private inline fun bestWordLyrics(
        sources: Sequence<IndexedValue<LyricsSearchSource>>,
        limitUpgradeTime: Boolean = false,
        lookup: (IndexedValue<LyricsSearchSource>) -> LyricsProviderResult?,
    ): LyricsProviderResult? {
        val start = if (limitUpgradeTime) timeSource.markNow() else null
        var hasTimedLyrics = false
        var mixed: LyricsProviderResult? = null
        for (source in sources) {
            if (hasTimedLyrics && start != null && start.elapsedNow() >= wordLookupStartBudget) break
            val result = lookup(source) ?: continue
            if (result.isUntimed || !result.hasUsableLyrics()) continue
            hasTimedLyrics = true
            if (result.precision != LyricsPrecision.WORD) continue
            if (result.wordByWordLines.none { it.isLineOnly && !it.isBackground }) return result
            if (mixed == null) mixed = result
        }
        return mixed
    }

    private fun fetchProvider(
        source: LyricsSearchSource,
        index: Int,
        total: Int,
        request: LyricsLookupRequest,
    ): Result<LyricsProviderResult?> {
        request.cancellationToken?.throwIfCancellationRequested()
        val provider = checkNotNull(onlineLyricsProviders[source]) {
            "No online lyrics provider registered for source: ${source.key}"
        }
        fun progress(stage: LyricsLookupProviderStage) {
            lookupLogger.logProviderProgress(provider, index + 1, total, stage, BuildConfig.DEBUG)
        }

        progress(LyricsLookupProviderStage.ATTEMPT)
        val started = timeSource.markNow()
        val result = try {
            provider.fetch(request).getOrThrow()
        } catch (error: Exception) {
            request.cancellationToken?.throwIfCancellationRequested()
            if (error is CancellationException) throw error
            lookupLogger.logProviderFailure(
                provider, request.title, request.artist, request.durationMs, error,
                started.elapsedNow().inWholeMilliseconds, BuildConfig.DEBUG,
            )
            return Result.failure(error)
        }
        request.cancellationToken?.throwIfCancellationRequested()
        val usable = result?.takeIf { it.hasUsableLyrics() }
        progress(if (usable == null) LyricsLookupProviderStage.MISS else LyricsLookupProviderStage.MATCH)
        return Result.success(usable)
    }

    private fun attachLocalWordByWordLyricsIfAvailable(
        context: Context,
        result: LyricsProviderResult,
        title: String,
        artist: String,
        durationMs: Long,
        enabled: Boolean,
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
        debug: Boolean,
    )

    fun logProviderProgress(
        provider: LyricsProvider,
        priority: Int,
        total: Int,
        stage: LyricsLookupProviderStage,
        debug: Boolean,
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
        debug: Boolean,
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
        debug: Boolean,
    ) {
        if (!debug) return
        Log.d(
            "AirLyricsLyrics",
            "stage=${stage.logValue} source=${provider.id} priority=$priority/$total",
        )
    }
}
