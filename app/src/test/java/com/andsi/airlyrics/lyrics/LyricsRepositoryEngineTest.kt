package com.andsi.airlyrics.lyrics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSearchOptions
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.MusixmatchTranslation
import com.andsi.airlyrics.core.model.WordLyricsSource
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import java.util.concurrent.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.TimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
class LyricsRepositoryEngineTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun wordRequestsUseSourceOptionsEvenWhenDisplayIsOff() {
        val requests = mutableMapOf<LyricsSearchSource, LyricsLookupRequest>()
        val sources = listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.MUSIXMATCH, LyricsSearchSource.NETEASE)
        val providers = sources.associateWith { source ->
            FakePlainLyricsProvider(source.key) {
                requests[source] = it
                Result.success(null)
            }.apply { supportsWordTiming = true }
        }
        val order = listOf(WordLyricsSource.QQ, WordLyricsSource.KUGOU)
        val options = LyricsSearchOptions(
            words = setOf(LyricsSearchSource.NETEASE, LyricsSearchSource.MUSIXMATCH),
            wordSources = order,
            translation = MusixmatchTranslation.CHINESE,
        )
        val engine = engine(
            onlineProviders = providers,
            settings = settings(lyricsSearchSources = sources).copy(searchOptions = options),
        )

        engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertTrue(requests.getValue(LyricsSearchSource.NETEASE).wantWords)
        assertEquals(order, requests.getValue(LyricsSearchSource.NETEASE).wordSources)
        assertEquals("zh", requests.getValue(LyricsSearchSource.MUSIXMATCH).translationLanguageCode)
        assertTrue(requests.getValue(LyricsSearchSource.MUSIXMATCH).wantWords)
        assertTrue(!requests.getValue(LyricsSearchSource.LRCLIB).wantWords)
        assertTrue(providers.values.all { it.calls == 1 })
    }

    @Test
    fun disablingSpicyIdUsesMetadataForCacheAndNetwork() {
        val ids = mutableListOf<String?>()
        val spicy = FakePlainLyricsProvider("spicy") { request ->
            ids += request.spotifyTrackId
            Result.success(null)
        }
        val engine = engine(
            onlineProviders = mapOf(LyricsSearchSource.SPICY to spicy),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true)
                .copy(searchOptions = LyricsSearchOptions(useSpotifyId = false)),
            cachedOnlineLyricsReader = { _, request ->
                ids += request.spotifyTrackId
                null
            },
        )
        engine.lookupLyricsForPlayback(
            context, "Song", "Artist", durationMs = 180_000L, spotifyTrackId = "5l94Up12BJSjhH7Mhr2ji4",
        ).getOrThrow()

        assertEquals(listOf(null, null), ids)
    }

    @Test
    fun disabledWordSourceDoesNotPreemptHigherPriorityLineEvenWhenHighlightingIsOn() {
        val preferred = result("netease", "[00:01.00]line")
        val providers = mapOf(
            LyricsSearchSource.NETEASE to FakePlainLyricsProvider("netease", Result.success(preferred)),
            LyricsSearchSource.SPICY to FakePlainLyricsProvider("spicy", Result.success(spicyResult())),
        )
        val engine = engine(
            onlineProviders = providers,
            settings = settings(lyricsSearchSources = providers.keys.toList(), wordByWordLyricsEnabled = true)
                .copy(searchOptions = LyricsSearchOptions(words = emptySet())),
            cachedOnlineLyricsReader = { _, _ -> spicyResult() },
        )
        assertSame(preferred, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow())
        assertEquals(0, providers.getValue(LyricsSearchSource.SPICY).calls)
    }

    @Test
    fun spotifyIdentityReachesProviderWithoutChangingStorageMetadata() {
        val id = "5l94Up12BJSjhH7Mhr2ji4"
        var received: LyricsLookupRequest? = null
        val spicy = FakePlainLyricsProvider("spicy") { request ->
            received = request
            Result.success(result("spicy", "[00:01.00]exact"))
        }
        val engine = engine(
            onlineProviders = mapOf(LyricsSearchSource.SPICY to spicy),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY)),
        )
        engine.lookupLyricsForPlayback(
            context, "Song", "Artist", "Album", 180_000L,
            spotifyTrackId = id,
        ).getOrThrow()
        assertEquals(id, received?.spotifyTrackId)
        assertEquals("Song", received?.title)
        assertEquals("Album", received?.album)
    }

    @Test
    fun findLyrics_returnsLocalLyricsBeforeOnlineProvider() {
        val local = FakePlainLyricsProvider("local", Result.success(result("local", "[00:01.00]local")))
        val online = FakePlainLyricsProvider("netease", Result.success(result("netease", "[00:01.00]online")))
        val engine = engine(local = local, online = online)

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertEquals("local", found?.providerId)
        assertEquals(1, local.calls)
        assertEquals(0, online.calls)
    }

    @Test
    fun findLyrics_keepsLocalPlainWhenOnlineOnlyReturnsPlain() {
        val local = FakePlainLyricsProvider("local", Result.success(result("local", "[00:01.00]local")))
        val spicy = FakePlainLyricsProvider("spicy", Result.success(result("spicy", "[00:01.00]online")))
        val engine = engine(
            local = local,
            onlineProviders = mapOf(LyricsSearchSource.SPICY to spicy),
            settings = settings(
                lyricsSearchSources = listOf(LyricsSearchSource.SPICY),
                wordByWordLyricsEnabled = true,
            ),
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertEquals("local", found?.providerId)
    }

    @Test
    fun findLyrics_emptySourceOrderDoesNotCallOnlineProvider() {
        val online = FakePlainLyricsProvider("netease", Result.success(result("netease", "[00:01.00]online")))
        val engine = engine(
            online = online,
            settings = settings(lyricsSearchSources = emptyList()),
        )

        var onlineLookups = 0
        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L) {
            onlineLookups++
        }.getOrThrow()

        assertNull(found)
        assertEquals(0, online.calls)
        assertEquals(0, onlineLookups)
    }

    @Test
    fun findLyrics_respectsAutoSearchOnline() {
        val online = FakePlainLyricsProvider("netease", Result.success(result("netease", "[00:01.00]online")))
        val engine = engine(
            online = online,
            settings = settings(autoSearchOnline = false),
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertNull(found)
        assertEquals(0, online.calls)
    }

    @Test
    fun findLyrics_firstOnlineMatchStopsFallback() {
        val neteaseResult = result("netease", "[00:01.00]online")
        val netease = FakePlainLyricsProvider("netease", Result.success(neteaseResult))
        val musixmatch = FakePlainLyricsProvider(
            "musixmatch",
            Result.success(result("musixmatch", "[00:01.00]fallback")),
        )
        val engine = engine(
            onlineProviders = linkedMapOf(
                LyricsSearchSource.MUSIXMATCH to musixmatch,
                LyricsSearchSource.NETEASE to netease,
            ),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.MUSIXMATCH,
                ),
            ),
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertSame(neteaseResult, found)
        assertEquals(1, netease.calls)
        assertEquals(0, musixmatch.calls)
    }

    @Test
    fun findLyrics_translationOnlyMatchStopsFallback() {
        val neteaseResult = result(
            providerId = "netease",
            lineLrc = "",
            translatedLrc = "[00:01.00]翻译",
        )
        val netease = FakePlainLyricsProvider("netease", Result.success(neteaseResult))
        val musixmatch = FakePlainLyricsProvider(
            "musixmatch",
            Result.success(result("musixmatch", "[00:01.00]fallback")),
        )
        val engine = engine(
            onlineProviders = linkedMapOf(
                LyricsSearchSource.NETEASE to netease,
                LyricsSearchSource.MUSIXMATCH to musixmatch,
            ),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.MUSIXMATCH,
                ),
            ),
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertSame(neteaseResult, found)
        assertEquals(1, netease.calls)
        assertEquals(0, musixmatch.calls)
    }

    @Test
    fun findLyrics_missingProviderReturnsConfigurationFailureWithoutFallback() {
        val netease = FakePlainLyricsProvider("netease", Result.success(result("netease", "[00:01.00]online")))
        val engine = engine(
            onlineProviders = mapOf(LyricsSearchSource.NETEASE to netease),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.MUSIXMATCH,
                    LyricsSearchSource.NETEASE,
                ),
            ),
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L)

        assertTrue(found.exceptionOrNull() is IllegalStateException)
        assertTrue(found.exceptionOrNull()?.message.orEmpty().contains("musixmatch"))
        assertEquals(0, netease.calls)
    }

    @Test
    fun findLyrics_fallsBackInConfiguredOrderAndCommitsWinnerOnce() {
        val callOrder = mutableListOf<String>()
        val netease = FakePlainLyricsProvider("netease") {
            callOrder += "netease"
            Result.success(null)
        }
        val musixmatchResult = result("musixmatch", "[00:01.00]winner")
        val musixmatch = FakePlainLyricsProvider("musixmatch") {
            callOrder += "musixmatch"
            Result.success(musixmatchResult)
        }
        val lrclib = FakePlainLyricsProvider("lrclib") {
            callOrder += "lrclib"
            Result.success(result("lrclib", "[00:01.00]unused"))
        }
        val committer = RecordingCommitter()
        val logger = RecordingLogger()
        val engine = engine(
            onlineProviders = linkedMapOf(
                LyricsSearchSource.LRCLIB to lrclib,
                LyricsSearchSource.MUSIXMATCH to musixmatch,
                LyricsSearchSource.NETEASE to netease,
            ),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.MUSIXMATCH,
                    LyricsSearchSource.LRCLIB,
                ),
            ),
            committer = committer,
            lookupLogger = logger,
        )

        val found = engine.lookupLyricsForPlayback(
            context,
            "Song",
            "Artist",
            album = "Album",
            durationMs = 180_000L,
        ).getOrThrow()

        assertSame(musixmatchResult, found)
        assertEquals(listOf("netease", "musixmatch"), callOrder)
        assertEquals(0, lrclib.calls)
        assertEquals(1, committer.committed.size)
        assertSame(musixmatchResult, committer.committed.single().plainLyricsResult)
        assertEquals("Album", committer.committed.single().album)
        assertEquals(
            listOf(
                ProviderProgress("netease", 1, 3, LyricsLookupProviderStage.ATTEMPT),
                ProviderProgress("netease", 1, 3, LyricsLookupProviderStage.MISS),
                ProviderProgress("musixmatch", 2, 3, LyricsLookupProviderStage.ATTEMPT),
                ProviderProgress("musixmatch", 2, 3, LyricsLookupProviderStage.MATCH),
            ),
            logger.progress,
        )
    }

    @Test
    fun findLyrics_fallsBackWhenProviderReturnsBlankLyrics() {
        val blank = FakePlainLyricsProvider("netease", Result.success(result("netease", "   ")))
        val fallbackResult = result("lrclib", "[00:01.00]fallback")
        val fallback = FakePlainLyricsProvider("lrclib", Result.success(fallbackResult))
        val engine = engine(
            onlineProviders = mapOf(
                LyricsSearchSource.NETEASE to blank,
                LyricsSearchSource.LRCLIB to fallback,
            ),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.LRCLIB,
                ),
            ),
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertSame(fallbackResult, found)
        assertEquals(1, blank.calls)
        assertEquals(1, fallback.calls)
    }

    @Test
    fun findLyrics_returnsNullAfterAllProvidersMiss() {
        val callOrder = mutableListOf<String>()
        val providers = LyricsSearchSource.onlineSources.associateWith { source ->
            FakePlainLyricsProvider(source.key) {
                callOrder += source.key
                Result.success(null)
            }
        }
        val committer = RecordingCommitter()
        val logger = RecordingLogger()
        val engine = engine(
            onlineProviders = providers,
            settings = settings(lyricsSearchSources = LyricsSearchSource.onlineSources),
            committer = committer,
            lookupLogger = logger,
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertNull(found)
        assertEquals(LyricsSearchSource.onlineSources.map { it.key }, callOrder)
        assertTrue(committer.committed.isEmpty())
        assertEquals(0, logger.failures)
    }

    @Test
    fun findLyrics_deduplicatesConfiguredSourcesBeforeFallback() {
        val netease = FakePlainLyricsProvider("netease", Result.success(null))
        val lrclibResult = result("lrclib", "[00:01.00]fallback")
        val lrclib = FakePlainLyricsProvider("lrclib", Result.success(lrclibResult))
        val logger = RecordingLogger()
        val engine = engine(
            onlineProviders = mapOf(
                LyricsSearchSource.NETEASE to netease,
                LyricsSearchSource.LRCLIB to lrclib,
            ),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.LRCLIB,
                ),
            ),
            lookupLogger = logger,
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertSame(lrclibResult, found)
        assertEquals(1, netease.calls)
        assertEquals(1, lrclib.calls)
        assertEquals(
            listOf(
                ProviderProgress("netease", 1, 2, LyricsLookupProviderStage.ATTEMPT),
                ProviderProgress("netease", 1, 2, LyricsLookupProviderStage.MISS),
                ProviderProgress("lrclib", 2, 2, LyricsLookupProviderStage.ATTEMPT),
                ProviderProgress("lrclib", 2, 2, LyricsLookupProviderStage.MATCH),
            ),
            logger.progress,
        )
    }

    @Test
    fun findLyrics_attachesCachedWordByWordWhenEnabled() {
        val wordByWordLine = WordByWordLine(
            startMs = 1_000L,
            endMs = 2_000L,
            text = "hello",
            segments = listOf(WordByWordSegment("hello", 1_000L, 2_000L)),
        )
        val engine = engine(
            local = FakePlainLyricsProvider("local", Result.success(result("local", "[00:01.00]hello"))),
            settings = settings(wordByWordLyricsEnabled = true),
            wordByWordLyricsReader = WordByWordLyricsReader { _, _, _, _, _ -> listOf(wordByWordLine) },
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertEquals(listOf(wordByWordLine), found?.wordByWordLines)
    }

    @Test
    fun findLyrics_continuesAfterProviderFailureAndLogsIt() {
        val failure = IllegalStateException("provider down")
        val logger = RecordingLogger()
        val netease = FakePlainLyricsProvider("netease", Result.success(null))
        val musixmatch = FakePlainLyricsProvider("musixmatch", Result.failure(failure))
        val lrclib = FakePlainLyricsProvider(
            "lrclib",
            Result.success(result("lrclib", "[00:01.00]winner")),
        )
        val engine = engine(
            onlineProviders = mapOf(
                LyricsSearchSource.NETEASE to netease,
                LyricsSearchSource.MUSIXMATCH to musixmatch,
                LyricsSearchSource.LRCLIB to lrclib,
            ),
            settings = settings(lyricsSearchSources = LyricsSearchSource.onlineSources),
            lookupLogger = logger,
        )

        val result = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L)

        assertEquals("[00:01.00]winner", result.getOrThrow()?.lineLrc)
        assertEquals(1, netease.calls)
        assertEquals(1, musixmatch.calls)
        assertEquals(1, lrclib.calls)
        assertEquals(1, logger.failures)
    }

    @Test
    fun networkFailureSurvivesLaterServiceErrorsWhenNoProviderMatches() {
        val timeout = java.net.SocketTimeoutException()
        val unavailable = FakePlainLyricsProvider("netease") { throw timeout }
        val failed = FakePlainLyricsProvider("lrclib", Result.failure(IllegalStateException("down")))
        val sources = mapOf(LyricsSearchSource.NETEASE to unavailable, LyricsSearchSource.LRCLIB to failed)
        val engine = engine(onlineProviders = sources, settings = settings(lyricsSearchSources = sources.keys.toList()))

        val result = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L)

        assertSame(timeout, result.exceptionOrNull())
        assertEquals(1, failed.calls)
    }

    @Test
    fun releaseLookupLogLeavesOutTheRawFailureDetails() {
        val provider = FakePlainLyricsProvider("apple", Result.success(null))
        val failure = LyricsLookupException(
            provider.id,
            provider.name,
            LyricsLookupErrorType.NetworkError,
            "https://example.invalid/?query=sample-song",
            IllegalStateException("test-session-value"),
        )
        ShadowLog.clear()

        AndroidLyricsLookupLogger.logProviderFailure(
            provider, "sample-song", "sample-artist", 180_000L, failure, elapsedMs = 12L, debug = false,
        )

        val log = ShadowLog.getLogsForTag("AirLyricsLyrics").single()
        assertNull(log.throwable)
        assertEquals("source=apple lookup failed type=NetworkError elapsedMs=12", log.msg)
    }

    @Test
    fun findLyrics_cancellationBetweenProvidersStopsFallbackWithoutSavingOrLoggingFailure() {
        val token = LyricsLookupCancellationToken(requestKey = "song", generation = 1L)
        val netease = FakePlainLyricsProvider("netease") {
            token.cancel()
            Result.success(null)
        }
        val musixmatch = FakePlainLyricsProvider(
            "musixmatch",
            Result.success(result("musixmatch", "[00:01.00]unused")),
        )
        val committer = RecordingCommitter()
        val logger = RecordingLogger()
        val engine = engine(
            onlineProviders = mapOf(
                LyricsSearchSource.NETEASE to netease,
                LyricsSearchSource.MUSIXMATCH to musixmatch,
            ),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.MUSIXMATCH,
                ),
            ),
            committer = committer,
            lookupLogger = logger,
        )

        val result = engine.lookupLyricsForPlayback(
            context = context,
            title = "Song",
            artist = "Artist",
            durationMs = 180_000L,
            cancellationToken = token,
        )

        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(1, netease.calls)
        assertEquals(0, musixmatch.calls)
        assertTrue(committer.committed.isEmpty())
        assertEquals(0, logger.failures)
    }

    @Test
    fun findLyrics_providerCancellationFailureStopsFallbackWithoutFailureLog() {
        val cancellation = CancellationException("provider canceled")
        val netease = FakePlainLyricsProvider(
            "netease",
            Result.failure(cancellation),
        )
        val musixmatch = FakePlainLyricsProvider(
            "musixmatch",
            Result.success(result("musixmatch", "[00:01.00]unused")),
        )
        val logger = RecordingLogger()
        val engine = engine(
            onlineProviders = mapOf(
                LyricsSearchSource.NETEASE to netease,
                LyricsSearchSource.MUSIXMATCH to musixmatch,
            ),
            settings = settings(
                lyricsSearchSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.MUSIXMATCH,
                ),
            ),
            lookupLogger = logger,
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L)

        assertSame(cancellation, found.exceptionOrNull())
        assertEquals(1, netease.calls)
        assertEquals(0, musixmatch.calls)
        assertEquals(0, logger.failures)
    }

    @Test
    fun findLyrics_stopsWhenCancellationTokenIsAlreadyCanceled() {
        val local = FakePlainLyricsProvider("local", Result.success(result("local", "[00:01.00]local")))
        val engine = engine(local = local)
        val token = LyricsLookupCancellationToken(requestKey = "song", generation = 1L)
        token.cancel()

        val result = engine.lookupLyricsForPlayback(
            context = context,
            title = "Song",
            artist = "Artist",
            durationMs = 180_000L,
            cancellationToken = token,
        )

        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(0, local.calls)
    }

    @Test
    fun automaticLookupKeepsLocalLyricsInsteadOfUpgradingThem() {
        val plain = result("local", "[00:01.00]ordinary", "[00:01.00]translation")
        val spicy = spicyResult()
        val committer = RecordingCommitter()
        var onlineLookups = 0
        val engine = engine(
            local = FakePlainLyricsProvider("local", Result.success(plain)),
            onlineProviders = mapOf(LyricsSearchSource.SPICY to FakePlainLyricsProvider("spicy", Result.success(spicy))),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true),
            committer = committer,
        )
        val found = engine.lookupLyricsForPlayback(
            context, "Song", "Artist", durationMs = 180_000, onOnlineLookup = { onlineLookups++ },
        ).getOrThrow()
        assertSame(plain, found)
        assertEquals(0, onlineLookups)
        assertTrue(committer.committed.isEmpty())
    }

    @Test
    fun manualImportWinsEvenWhenSpicyWordTimingIsSelected() {
        val manual = result("local", "[00:01.00]manual").copy(manualLocal = true)
        val spicy = FakePlainLyricsProvider("spicy", Result.success(spicyResult()))
        val engine = engine(
            local = FakePlainLyricsProvider("local", Result.success(manual)),
            onlineProviders = mapOf(LyricsSearchSource.SPICY to spicy),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true),
        )
        assertSame(manual, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
        assertEquals(0, spicy.calls)
    }

    @Test
    fun manuallySelectedEmptyLyricsSuppressAutomaticAndWordFallbacks() {
        val empty = result("local", "").copy(manualLocal = true, selectedManually = true)
        val spicy = FakePlainLyricsProvider("spicy", Result.success(spicyResult()))
        val engine = engine(
            local = FakePlainLyricsProvider("local", Result.success(empty)),
            onlineProviders = mapOf(LyricsSearchSource.SPICY to spicy),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true),
        )
        assertSame(empty, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
        assertEquals(0, spicy.calls)
    }

    @Test
    fun spicyErrorKeepsExistingDownloadedResult() {
        val plain = result("local", "[00:01.00]ordinary")
        val engine = engine(
            local = FakePlainLyricsProvider("local", Result.success(plain)),
            onlineProviders = mapOf(LyricsSearchSource.SPICY to FakePlainLyricsProvider("spicy", Result.failure(IllegalStateException()))),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true),
        )
        assertSame(plain, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
    }

    @Test
    fun localLyricsAreNotUpgradedWithCachedWordTiming() {
        val plain = result("local", "[00:01.00]old")
        val spicy = spicyResult()
        val online = FakePlainLyricsProvider("spicy", Result.failure(AssertionError("Network must not run")))
        val engine = engine(
            local = FakePlainLyricsProvider("local", Result.success(plain)),
            onlineProviders = mapOf(LyricsSearchSource.SPICY to online),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true, autoSearchOnline = false),
            cachedOnlineLyricsReader = { _, _ -> spicy },
        )
        assertSame(plain, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
        assertEquals(0, online.calls)
    }

    @Test
    fun cachedWordLyricsRemainAvailableWhenOnlineSearchIsDisabled() {
        val cached = spicyResult()
        val provider = FakePlainLyricsProvider("spicy", Result.failure(AssertionError("Network must not run")))
        val engine = engine(
            onlineProviders = mapOf(LyricsSearchSource.SPICY to provider),
            settings = settings(
                lyricsSearchSources = listOf(LyricsSearchSource.SPICY),
                autoSearchOnline = false,
                wordByWordLyricsEnabled = true,
            ),
            cachedOnlineLyricsReader = { _, _ -> cached },
        )
        var onlineLookups = 0

        val found = engine.lookupLyricsForPlayback(
            context, "Song", "Artist", durationMs = 180_000L, onOnlineLookup = { onlineLookups++ },
        ).getOrThrow()

        assertSame(cached, found)
        assertEquals(0, provider.calls)
        assertEquals(0, onlineLookups)
    }

    @Test
    fun cachedCompleteWordsWinOverMixedWithoutStartingNetwork() {
        val full = spicyResult()
        val mixed = full.copy(
            providerId = "apple",
            access = null,
            lineLrc = full.lineLrc + "\n[00:03.00]Wait",
            wordByWordLines = full.wordByWordLines + WordByWordLine(3000, 4000, "Wait", isLineOnly = true),
        )
        val providers = mapOf(
            LyricsSearchSource.APPLE to FakePlainLyricsProvider("apple", Result.success(null)),
            LyricsSearchSource.SPICY to FakePlainLyricsProvider("spicy", Result.success(null)),
        )
        val engine = engine(
            onlineProviders = providers,
            settings = settings(lyricsSearchSources = providers.keys.toList(), wordByWordLyricsEnabled = true),
            cachedOnlineLyricsReader = { provider, _ -> if (provider.id == "apple") mixed else full },
        )
        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L) {
            error("Unexpected lookup")
        }.getOrThrow()

        assertSame(full, found)
        assertTrue(providers.values.all { it.calls == 0 })
    }

    @Test
    fun wordHitReportsEarlierProviderFailureAndWinningSource() {
        val words = spicyResult()
        val logger = RecordingLogger()
        val providers = mapOf(
            LyricsSearchSource.APPLE to FakePlainLyricsProvider("apple", Result.failure(IllegalStateException())),
            LyricsSearchSource.SPICY to FakePlainLyricsProvider("spicy", Result.success(words)),
        )
        val engine = engine(
            onlineProviders = providers,
            settings = settings(lyricsSearchSources = providers.keys.toList(), wordByWordLyricsEnabled = true),
            lookupLogger = logger,
        )
        assertSame(words, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow())
        assertEquals(1, logger.failures)
        assertEquals(
            listOf(
                ProviderProgress("apple", 1, 2, LyricsLookupProviderStage.ATTEMPT),
                ProviderProgress("spicy", 2, 2, LyricsLookupProviderStage.ATTEMPT),
                ProviderProgress("spicy", 2, 2, LyricsLookupProviderStage.MATCH),
            ),
            logger.progress,
        )
    }

    @Test
    fun spicyLineSurvivesAnotherProviderFailure() {
        val line = spicyResult().copy(wordByWordLines = emptyList())
        val engine = engine(
            onlineProviders = mapOf(
                LyricsSearchSource.SPICY to FakePlainLyricsProvider("spicy", Result.success(line)),
                LyricsSearchSource.NETEASE to FakePlainLyricsProvider("netease", Result.failure(IllegalStateException())),
            ),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.NETEASE, LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true),
        )
        assertSame(line, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
    }

    @Test
    fun cancellationDuringWordUpgradeDoesNotPublishResult() {
        val token = LyricsLookupCancellationToken("song", 1)
        val engine = engine(
            onlineProviders = mapOf(
                LyricsSearchSource.SPICY to FakePlainLyricsProvider("spicy") {
                    token.cancel(); Result.success(spicyResult())
                },
            ), settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.SPICY), wordByWordLyricsEnabled = true),
        )
        assertTrue(engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000, cancellationToken = token).exceptionOrNull() is CancellationException)
    }

    @Test
    fun completeWordsWinOverMixedAndMixedSurvivesAnUpgradeFailure() {
        val full = spicyResult()
        val mixed = full.copy(
            providerId = "lrclib",
            lineLrc = full.lineLrc + "\n[00:03.00]Wait",
            wordByWordLines = full.wordByWordLines + WordByWordLine(3000, 4000, "Wait", isLineOnly = true),
        )
        for (upgrade in listOf(Result.success(full), Result.failure(IllegalStateException()))) {
            val first = FakePlainLyricsProvider("lrclib", Result.success(mixed)).apply { supportsWordTiming = true }
            val second = FakePlainLyricsProvider("spicy", upgrade)
            val providers = mapOf(LyricsSearchSource.LRCLIB to first, LyricsSearchSource.SPICY to second)
            val engine = engine(
                onlineProviders = providers,
                settings = settings(lyricsSearchSources = providers.keys.toList(), wordByWordLyricsEnabled = true),
            )
            val selected = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow()
            assertSame(upgrade.getOrNull() ?: mixed, selected)
            assertEquals(1, first.calls)
            assertEquals(1, second.calls)
        }
    }

    @Test
    fun wordDemandFollowsPlaybackSettingsAndOrdinaryFallbackIsNotRefetched() {
        for (enabled in listOf(false, true)) {
            val requests = mutableListOf<Boolean>()
            val line = result("lrclib", "[00:01.00]go")
            val provider = FakePlainLyricsProvider("lrclib") {
                requests += it.wantWords
                Result.success(line)
            }.apply { supportsWordTiming = true }
            val engine = engine(
                onlineProviders = mapOf(LyricsSearchSource.LRCLIB to provider),
                settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.LRCLIB), wordByWordLyricsEnabled = enabled),
            )
            assertSame(line, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
            assertEquals(listOf(enabled), requests)
        }
    }

    @Test
    fun wordSearchFallsBackToHigherPriorityLineSourceBeforeSaving() {
        val preferred = result("netease", "[00:01.00]preferred")
        val line = FakePlainLyricsProvider("netease", Result.success(preferred))
        val wordSource = FakePlainLyricsProvider("apple", Result.success(result("apple", "[00:01.00]other")))
        val providers = mapOf(LyricsSearchSource.NETEASE to line, LyricsSearchSource.APPLE to wordSource)
        val committer = RecordingCommitter()
        val engine = engine(
            onlineProviders = providers,
            settings = settings(lyricsSearchSources = providers.keys.toList(), wordByWordLyricsEnabled = true),
            committer = committer,
        )

        val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180_000L).getOrThrow()

        assertSame(preferred, found)
        assertSame(preferred, committer.committed.single().plainLyricsResult)
        assertEquals(1, line.calls)
        assertEquals(1, wordSource.calls)
    }

    @Test
    fun slowLineMatchDoesNotStartAnotherOptionalWordLookup() {
        val time = TestTimeSource()
        val first = result("lrclib", "[00:01.00]go")
        val lrclib = FakePlainLyricsProvider("lrclib") {
            time += 10.seconds
            Result.success(first)
        }.apply { supportsWordTiming = true }
        val spicy = FakePlainLyricsProvider("spicy", Result.success(spicyResult()))
        val providers = mapOf(LyricsSearchSource.LRCLIB to lrclib, LyricsSearchSource.SPICY to spicy)
        val engine = engine(
            onlineProviders = providers,
            settings = settings(lyricsSearchSources = providers.keys.toList(), wordByWordLyricsEnabled = true),
            timeSource = time,
        )
        assertSame(first, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
        assertEquals(0, spicy.calls)
    }

    @Test
    fun lrclibAndMusixmatchParticipateInWordLookup() {
        assertTrue(com.andsi.airlyrics.lyrics.providers.LrclibLyricsProvider.supportsWordTiming)
        assertTrue(com.andsi.airlyrics.lyrics.providers.MusixmatchLyricsProvider.supportsWordTiming)
    }

    @Test
    fun wordLookupUsesProviderCapabilityRatherThanSourceName() {
        val words = spicyResult().copy(providerId = "future")
        val provider = FakePlainLyricsProvider("future", Result.success(words)).apply { supportsWordTiming = true }
        val engine = engine(
            onlineProviders = mapOf(LyricsSearchSource.LRCLIB to provider),
            settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.LRCLIB), wordByWordLyricsEnabled = true),
        )
        assertSame(words, engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow())
        assertEquals(1, provider.calls)
    }

    @Test
    fun appleFailuresRemainAvailableAcrossWordPrefetchAndFallback() {
        for (wordsEnabled in listOf(false, true)) {
            for (outcome in listOf("success", "miss", "cancel")) {
                val failure = if (outcome == "cancel") CancellationException("cancelled") else
                    LyricsLookupException("apple", "Apple Music", LyricsLookupErrorType.ParseError, "bad response")
                val apple = FakePlainLyricsProvider("apple", Result.failure(failure))
                val fallback = result("lrclib", "[00:01.00]fallback")
                val other = FakePlainLyricsProvider("lrclib", Result.success(if (outcome == "success") fallback else null))
                val logger = RecordingLogger()
                val engine = engine(
                    onlineProviders = mapOf(LyricsSearchSource.APPLE to apple, LyricsSearchSource.LRCLIB to other),
                    settings = settings(lyricsSearchSources = listOf(LyricsSearchSource.APPLE, LyricsSearchSource.LRCLIB), wordByWordLyricsEnabled = wordsEnabled),
                    lookupLogger = logger,
                )
                val found = engine.lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000)
                if (outcome == "success") assertSame(fallback, found.getOrThrow())
                else assertSame(failure, found.exceptionOrNull())
                assertEquals(1, apple.calls)
                assertEquals(if (outcome == "cancel") 0 else 1, other.calls)
                assertEquals(if (outcome == "cancel") 0 else 1, logger.failures)
            }
        }
    }

    @Test fun untimedResultsAreAFallbackAndNeverReceiveOldWordTiming() {
        for (wordsEnabled in listOf(false, true)) {
            val text = result("spicy", "").copy(untimedLyrics = UntimedLyrics("Plain text"))
            val timed = result("lrclib", "[00:01.00]Timed")
            val sources = listOf(LyricsSearchSource.SPICY, LyricsSearchSource.LRCLIB)
            for (later in listOf(timed, null)) {
                val spicy = FakePlainLyricsProvider("spicy", Result.success(text))
                val other = FakePlainLyricsProvider("lrclib", Result.success(later))
                val found = engine(
                    onlineProviders = mapOf(sources[0] to spicy, sources[1] to other),
                    settings = settings(lyricsSearchSources = sources, wordByWordLyricsEnabled = wordsEnabled),
                    wordByWordLyricsReader = WordByWordLyricsReader { _, _, _, _, _ -> spicyResult().wordByWordLines },
                )
                    .lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow()
                if (later == null) assertSame(text, found)
                else assertEquals(timed.lineLrc, found?.lineLrc)
                assertEquals(1, spicy.calls)
                assertEquals(1, other.calls)
            }
            val provider = FakePlainLyricsProvider("spicy", Result.success(timed))
            val selected = engine(
                local = FakePlainLyricsProvider("local", Result.success(text.copy(selectedManually = true))),
                onlineProviders = mapOf(sources[0] to provider),
                settings = settings(lyricsSearchSources = listOf(sources[0]), wordByWordLyricsEnabled = wordsEnabled),
            )
                .lookupLyricsForPlayback(context, "Song", "Artist", durationMs = 180000).getOrThrow()!!
            assertTrue(selected.isUntimed)
            assertTrue(selected.wordByWordLines.isEmpty())
            assertEquals(0, provider.calls)
        }
    }

    private fun spicyResult() = result("spicy", "[00:01.00]word").copy(
        wordByWordLines = listOf(WordByWordLine(1000, 2000, "word", listOf(WordByWordSegment("word", 1000, 2000)))),
        access = LyricsAccess(1, Long.MAX_VALUE, "key", com.andsi.airlyrics.core.model.LyricsAttribution("Spicy Lyrics", emptyList())),
    )

    private fun engine(
        local: LyricsProvider = FakePlainLyricsProvider("local", Result.success(null)),
        online: LyricsProvider = FakePlainLyricsProvider("netease", Result.success(null)),
        onlineProviders: Map<LyricsSearchSource, LyricsProvider> =
            mapOf(LyricsSearchSource.NETEASE to online),
        settings: LyricsSettings = settings(),
        committer: RecordingCommitter = RecordingCommitter(),
        wordByWordLyricsReader: WordByWordLyricsReader = WordByWordLyricsReader { _, _, _, _, _ -> emptyList() },
        cachedOnlineLyricsReader: (LyricsProvider, LyricsLookupRequest) -> LyricsProviderResult? = { _, _ -> null },
        lookupLogger: LyricsLookupLogger = RecordingLogger(),
        timeSource: TimeSource = TimeSource.Monotonic,
    ): LyricsRepositoryEngine {
        return LyricsRepositoryEngine(
            localLyricsProvider = local,
            onlineLyricsProviders = onlineProviders,
            settingsReader = { settings },
            commitOnlineResult = committer::commit,
            wordByWordLyricsReader = wordByWordLyricsReader,
            cachedOnlineLyricsReader = cachedOnlineLyricsReader,
            lookupLogger = lookupLogger,
            timeSource = timeSource,
        )
    }

    private fun settings(
        lyricsSearchSources: List<LyricsSearchSource> =
            listOf(LyricsSearchSource.NETEASE),
        autoSearchOnline: Boolean = true,
        autoSaveLocal: Boolean = true,
        wordByWordLyricsEnabled: Boolean = false,
    ): LyricsSettings {
        return LyricsSettings(
            lyricsSearchSources = lyricsSearchSources,
            autoSearchOnline = autoSearchOnline,
            autoSaveLocal = autoSaveLocal,
            contentDisplayMode = LyricsContentDisplayMode.default,
            lineDisplayMode = LyricsLineDisplayMode.default,
            switchAnimationMode = LyricsSwitchAnimationMode.default,
            wordByWordLyricsEnabled = wordByWordLyricsEnabled,
        )
    }

    private fun result(
        providerId: String,
        lineLrc: String,
        translatedLrc: String? = null,
    ): LyricsProviderResult {
        return LyricsProviderResult(
            providerId = providerId,
            providerName = providerId,
            lineLrc = lineLrc,
            translatedLrc = translatedLrc,
        )
    }

    private class FakePlainLyricsProvider(
        override val id: String,
        private val response: (LyricsLookupRequest) -> Result<LyricsProviderResult?>,
    ) : LyricsProvider {
        constructor(
            id: String,
            response: Result<LyricsProviderResult?>,
        ) : this(id, { response })

        override val name: String = id
        override var supportsWordTiming: Boolean = id == "spicy" || id == "apple"
        private val requests = mutableListOf<LyricsLookupRequest>()
        val calls: Int
            get() = requests.size

        override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
            requests += request
            return response(request)
        }
    }

    private class RecordingCommitter {
        val committed = mutableListOf<CommittedLyrics>()

        fun commit(request: LyricsLookupRequest, result: LyricsProviderResult): LyricsProviderResult {
            committed += CommittedLyrics(request.album, result)
            return result
        }
    }

    private data class CommittedLyrics(val album: String, val plainLyricsResult: LyricsProviderResult)

    private data class ProviderProgress(
        val providerId: String,
        val priority: Int,
        val total: Int,
        val stage: LyricsLookupProviderStage,
    )

    private class RecordingLogger : LyricsLookupLogger {
        var failures: Int = 0
            private set
        val progress = mutableListOf<ProviderProgress>()

        override fun logProviderFailure(
            provider: LyricsProvider,
            title: String,
            artist: String,
            durationMs: Long,
            error: Throwable,
            elapsedMs: Long,
            debug: Boolean,
        ) {
            failures++
        }

        override fun logProviderProgress(
            provider: LyricsProvider,
            priority: Int,
            total: Int,
            stage: LyricsLookupProviderStage,
            debug: Boolean,
        ) {
            progress += ProviderProgress(provider.id, priority, total, stage)
        }
    }
}
