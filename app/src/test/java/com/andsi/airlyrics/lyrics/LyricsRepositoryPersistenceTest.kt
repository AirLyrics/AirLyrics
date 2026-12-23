package com.andsi.airlyrics.lyrics

import com.andsi.airlyrics.testutil.seedLegacyWordLyrics
import com.andsi.airlyrics.testutil.seedPlainLyrics
import com.andsi.airlyrics.testutil.resetLyricsStorage
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSearchOptions
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.providers.SpicyLyricsParser
import com.andsi.airlyrics.lyrics.providers.UnisonLyricsClient
import com.andsi.airlyrics.lyrics.providers.spicyFixture
import com.andsi.airlyrics.lyrics.search.ManualLyricsSearch
import com.andsi.airlyrics.lyrics.storage.LyricsFileStore
import com.andsi.airlyrics.lyrics.storage.LyricsIndexStore
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.ManualLyricsSelectionStore
import com.andsi.airlyrics.lyrics.storage.SpicyLyricsCache
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LyricsRepositoryPersistenceTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetLyricsStorage(context)
    }

    @After
    fun tearDown() {
        resetLyricsStorage(context)
    }

    @Test
    fun onlineResult_autoSave_persistsMergedPlainLrcAndIndexUnlessWordByWordExists() {
        val storedSongResult = providerResult(
            lineLrc = "[00:01.00]hello",
            translatedLrc = "[00:01.00]你好",
        )
        val wordByWordProtectedResult = providerResult(
            lineLrc = "[00:10.00]online replacement",
            translatedLrc = "[00:10.00]线上替换",
        )
        val provider = object : LyricsProvider {
            override val id: String = "netease"
            override val name: String = "NetEase Lyrics"

            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
                return Result.success(
                    if (request.title == STORED_TITLE) storedSongResult else wordByWordProtectedResult,
                )
            }
        }

        run {
            val found = LyricsRepository.lookupLyricsWithProviders(
                onlineLyricsProviders = mapOf(LyricsSearchSource.NETEASE to provider),
                context = context,
                settings = onlineAutoSaveSettings(),
                title = STORED_TITLE,
                artist = ARTIST,
                album = ALBUM,
                durationMs = STORED_DURATION_MS,
            ).getOrThrow()

            assertEquals(storedSongResult, found)
            assertEquals(
                "[00:01.00]hello / 你好",
                LyricsStorage.readLyricsText(
                    context,
                    STORED_TITLE,
                    ARTIST,
                    STORED_DURATION_MS,
                ),
            )

            val storedEntry = LyricsIndexStore.find(
                context,
                STORED_TITLE,
                ARTIST,
                STORED_DURATION_MS,
            )
            assertNotNull("Auto-save must create a managed index entry", storedEntry)
            storedEntry!!
            assertEquals(ALBUM, storedEntry.album)
            assertEquals(LyricsStorage.PROVENANCE_DOWNLOADED, storedEntry.provenance)
            assertEquals("netease", storedEntry.providerId)
            assertTrue(storedEntry.lyricsTextFile.isNotBlank())
            assertEquals(
                "[00:01.00]hello / 你好",
                LyricsFileStore.readManagedLyrics(context, storedEntry.lyricsTextFile),
            )

            val wordByWordLines = listOf(
                WordByWordLine(
                    startMs = 10_000L,
                    endMs = 11_000L,
                    text = "protected karaoke",
                    segments = listOf(
                        WordByWordSegment(
                            text = "protected karaoke",
                            startMs = 10_000L,
                            endMs = 11_000L,
                        ),
                    ),
                ),
            )
            assertTrue(
                seedLegacyWordLyrics(
                    context = context,
                    title = WORD_BY_WORD_TITLE,
                    artist = ARTIST,
                    durationMs = WORD_BY_WORD_DURATION_MS,
                    wordByWordLines = wordByWordLines,
                    album = ALBUM,
                    wordByWordProviderId = "local-karaoke",
                ),
            )

            val protectedFound = LyricsRepository.lookupLyricsWithProviders(
                onlineLyricsProviders = mapOf(LyricsSearchSource.NETEASE to provider),
                context = context,
                settings = onlineAutoSaveSettings(),
                title = WORD_BY_WORD_TITLE,
                artist = ARTIST,
                album = ALBUM,
                durationMs = WORD_BY_WORD_DURATION_MS,
            ).getOrThrow()

            assertEquals(wordByWordProtectedResult, protectedFound)
            assertNull(
                "Online auto-save must not add or replace plain lyrics when word-by-word lyrics exist",
                LyricsStorage.readLyricsText(
                    context,
                    WORD_BY_WORD_TITLE,
                    ARTIST,
                    WORD_BY_WORD_DURATION_MS,
                ),
            )
            assertEquals(
                wordByWordLines,
                LyricsStorage.readWordByWordLyrics(
                    context,
                    WORD_BY_WORD_TITLE,
                    ARTIST,
                    WORD_BY_WORD_DURATION_MS,
                ),
            )
            val protectedEntry = LyricsIndexStore.find(
                context,
                WORD_BY_WORD_TITLE,
                ARTIST,
                WORD_BY_WORD_DURATION_MS,
            )
            assertNotNull(protectedEntry)
            assertTrue(protectedEntry!!.lyricsTextFile.isBlank())
            assertTrue(protectedEntry.wordByWordFile.isNotBlank())
            assertEquals("local-karaoke", protectedEntry.wordByWordProviderId)
        }
    }

    @Test
    fun unisonAutomaticLookupKeepsVersionCreditsAndWordTimingOnOfflineReload() {
        val song = SongIdentity(STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS)
        val track = JSONObject().put("id", "42").put("title", song.title).put("artist", song.artist)
            .put("album", song.album).put("duration_ms", song.durationMs)
        val submitterKey = "ab".repeat(32)
        val ttml = """
            <tt xmlns="http://www.w3.org/ns/ttml"><body><div>
            <p begin="1s" end="2s">
                <span begin="1s" end="1.5s">Hello</span> <span begin="1.5s" end="2s">sky</span>
            </p>
            </div></body></tt>
        """.trimIndent()
        val response = JSONObject().put("ok", true).put("track", track)
            .put("video_id", "testVideoId").put("matched_by", "song_artist")
            .put("submitter", JSONObject().put("keyId", submitterKey).put("displayName", "Test contributor"))
            .put("format", "ttml").put("lyrics", ttml)
        val requests = mutableListOf<JSONObject>()
        val unison = UnisonLyricsClient { payload, _ ->
            requests += JSONObject(payload)
            response.toString()
        }
        val providers = mapOf(LyricsSearchSource.UNISON to unison)
        fun playback(): LyricsProviderResult? = LyricsRepository.lookupLyricsWithProviders(
            context, providers, LyricsSettingsStore.getSettings(context),
            song.title, song.artist, song.album, song.durationMs,
        ).getOrThrow()

        LyricsSettingsStore.setWordByWordLyricsEnabled(context, enabled = true)
        val before = durableState()
        assertNull(playback())
        LyricsSettingsStore.setLyricsSearchSources(context, listOf(LyricsSearchSource.UNISON))
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)
        assertNull(playback())
        assertTrue(requests.isEmpty())

        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, true)
        LyricsSettingsStore.setAutoSaveLocalEnabled(context, false)
        val unsaved = requireNotNull(playback())
        assertEquals("unison", unsaved.providerId)
        assertEquals("lookup", requests.single().getString("operation"))
        val requestedTrack = requests.single().getJSONObject("track")
        assertEquals(song.album, requestedTrack.getString("album"))
        assertEquals(song.durationMs, requestedTrack.getLong("duration_ms"))
        assertEquals(
            listOf(WordByWordSegment("Hello ", 1_000L, 1_500L), WordByWordSegment("sky", 1_500L, 2_000L)),
            unsaved.wordByWordLines.single().segments,
        )
        val origin = UnisonLyricsOrigin(42L, "testVideoId", submitterKey, "Test contributor")
        assertEquals(origin, unsaved.unisonOrigin)
        assertEquals(before, durableState())

        LyricsSettingsStore.setAutoSaveLocalEnabled(context, true)
        val saved = requireNotNull(playback())
        assertEquals(origin, saved.unisonOrigin)
        assertEquals(2, requests.size)
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)

        val offline = requireNotNull(
            LyricsRepository.lookupLyricsForPlayback(
                context, LyricsSettingsStore.getSettings(context),
                song.title, song.artist, song.album, song.durationMs,
            ).getOrThrow(),
        )
        assertEquals("local", offline.providerId)
        assertEquals("[00:01.00]Hello sky", offline.lineLrc)
        assertEquals(saved.wordByWordLines, offline.wordByWordLines)
        assertEquals(origin, offline.unisonOrigin)
        val credit = requireNotNull(offline.unisonOrigin).attribution("Lyrics from Unison")
        assertEquals("https://unison.betterlyrics.org/song/testVideoId", credit.providerUrl)
        assertEquals("https://unison.betterlyrics.org/curator/$submitterKey", credit.credits.single().url)
    }

    @Test
    fun unisonRateLimitLetsPlaybackUseTheNextSource() {
        var unisonRequests = 0
        val unison = UnisonLyricsClient { _, _ ->
            unisonRequests++
            """{"ok":false,"error_type":"RateLimited"}"""
        }
        val lyrics = providerResult("[00:01.00]Fallback", "")
        val fallback = object : LyricsProvider {
            override val id = lyrics.providerId
            override val name = lyrics.providerName
            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = Result.success(lyrics)
        }

        val result = LyricsRepository.lookupLyricsWithProviders(
            context = context,
            onlineLyricsProviders = mapOf(LyricsSearchSource.UNISON to unison, LyricsSearchSource.NETEASE to fallback),
            settings = onlineAutoSaveSettings().copy(
                lyricsSearchSources = listOf(LyricsSearchSource.UNISON, LyricsSearchSource.NETEASE),
                autoSaveLocal = false,
                wordByWordLyricsEnabled = true,
            ),
            title = STORED_TITLE,
            artist = ARTIST,
            album = ALBUM,
            durationMs = STORED_DURATION_MS,
        ).getOrThrow()

        assertEquals(lyrics, result)
        assertEquals(1, unisonRequests)
    }

    private val appleWords = listOf(
        WordByWordLine(
            1000, 2000, "hello",
            listOf(WordByWordSegment("hello", 1000, 2000)),
        ),
    )
    @Test
    fun restrictedWordLyricsStayInProviderCacheWhenAutomaticSaveIsEnabled() {
        val song = SongIdentity("Repository Restricted Lyrics", ARTIST, durationMs = 10_000L)
        val key = SpicyLyricsCache.key(song.title, song.artist, song.durationMs)
        val cache = SpicyLyricsCache.forContext(context)
        val raw = spicyFixture()
        val fetchedAt = System.currentTimeMillis()
        val result = requireNotNull(SpicyLyricsParser.parse(raw, key, fetchedAt)).copy(
            pendingSpicyLyrics = PendingSpicyLyrics(raw, key, fetchedAt),
        )
        val provider = object : LyricsProvider {
            override val id = "spicy"
            override val name = "Spicy Lyrics"
            override val supportsWordTiming = true
            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = Result.success(result)
        }
        try {
            val found = LyricsRepository.lookupLyricsWithProviders(
                context = context,
                onlineLyricsProviders = mapOf(LyricsSearchSource.SPICY to provider),
                settings = onlineAutoSaveSettings().copy(
                    lyricsSearchSources = listOf(LyricsSearchSource.SPICY),
                    wordByWordLyricsEnabled = true,
                ),
                title = song.title,
                artist = song.artist,
                durationMs = song.durationMs,
            ).getOrThrow()

            assertEquals(result.wordByWordLines, found?.wordByWordLines)
            assertEquals(found, cache.read(key))
            assertNull(LyricsIndexStore.find(context, song.title, song.artist, song.durationMs))
            val access = requireNotNull(LyricsStorage.restrictedLyricsAccess(context, "spicy:$key"))
            assertFalse(access.allowExport)
        } finally {
            cache.delete(key)
        }
    }

    private fun appleResult(text: String = "hello") = LyricsProviderResult(
        "apple", "Apple",
        "[00:01.00]$text", "[00:01.00]你好", appleWords,
    )

    private fun lookupApple(
        result: LyricsProviderResult = appleResult(),
        auto: Boolean = false,
        enabled: Boolean = true,
        beforeFetch: (() -> Unit)? = null,
    ): Result<LyricsProviderResult?> {
        val provider = object : LyricsProvider {
            override val id = "apple"
            override val name = "Apple"
            override val supportsWordTiming = true
            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
                beforeFetch?.invoke()
                return Result.success(result)
            }
        }
        return LyricsRepository.lookupLyricsWithProviders(
            context, mapOf(LyricsSearchSource.NETEASE to provider),
            onlineAutoSaveSettings().copy(autoSaveLocal = auto, wordByWordLyricsEnabled = enabled),
            STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS,
        )
    }

    private fun applyApple(result: LyricsProviderResult = appleResult()): Boolean {
        val song = SongIdentity(STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS)
        return ManualLyricsSearch(context).apply(
            song, result, LyricsLookupCancellationToken(song.storageKey(), 1L), approvedRevision = null,
        )
    }

    private fun durableState(): Map<String, List<Byte>> {
        val roots = listOf(
            com.andsi.airlyrics.lyrics.storage.LyricsStoragePaths.fallbackLyricsDir(context),
            java.io.File(context.noBackupFilesDir, "lyrics-selections"),
        )
        return roots.flatMap { root -> root.walkTopDown().filter { it.isFile }.map { file ->
            file.absolutePath to file.readBytes().toList()
        }.toList() }.toMap()
    }

    @Test
    fun appleCommitFailuresRestoreAllFilesAndFirstSaveLeavesNothing() {
        for (existing in listOf(false, true)) for (step in listOf("wordFile", "wordIndex", "selection")) {
            resetLyricsStorage(context)
            if (existing) assertTrue(applyApple())
            val before = durableState()
            ManualLyricsSelectionStore.beforeCommitStep = {
                if (it == step) {
                    val song = SongIdentity(STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS)
                    when (step) {
                        "wordFile" -> assertTrue(
                            LyricsFileStore.writeManagedLyrics(
                                context,
                                com.andsi.airlyrics.lyrics.storage.LyricsFileNaming.managedWordByWordFileName(song), "partial",
                            ),
                        )
                        "wordIndex" -> assertTrue(LyricsIndexStore.write(context, emptyList()))
                        "selection" -> {
                            val target = java.io.File(
                                java.io.File(context.noBackupFilesDir, "lyrics-selections"),
                                song.copy(durationMs = 0L).storageKey() + ".json",
                            )
                            target.parentFile!!.mkdirs()
                            target.writeText("partial")
                        }
                    }
                    error("Injected $step failure")
                }
            }
            try {
                assertTrue(runCatching { applyApple(appleResult("replacement")) }.isFailure)
                assertEquals(before, durableState())
            } finally {
                ManualLyricsSelectionStore.beforeCommitStep = null
            }
        }
    }

    @Test
    fun wordsDownloadedWithHighlightingOffAreSavedForLaterOfflinePlayback() {
        val provider = object : LyricsProvider {
            override val id = "lrclib"
            override val name = "LRCLIB"
            override val supportsWordTiming = true
            override fun fetch(request: LyricsLookupRequest) = Result.success(
                appleResult().copy(providerId = id, wordByWordLines = if (request.wantWords) appleWords else emptyList()),
            )
        }
        val settings = onlineAutoSaveSettings().copy(
            lyricsSearchSources = listOf(LyricsSearchSource.LRCLIB),
            searchOptions = LyricsSearchOptions(words = setOf(LyricsSearchSource.LRCLIB)),
            wordByWordLyricsEnabled = false,
        )
        val displayed = LyricsRepository.lookupLyricsWithProviders(
            context, mapOf(LyricsSearchSource.LRCLIB to provider), settings,
            STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS,
        ).getOrThrow()
        assertTrue(requireNotNull(displayed).wordByWordLines.isEmpty())
        assertEquals(appleWords, LyricsStorage.readWordByWordLyrics(context, STORED_TITLE, ARTIST, STORED_DURATION_MS))

        val offline = LyricsRepository.lookupLyricsWithProviders(
            context, emptyMap(), settings.copy(autoSearchOnline = false, wordByWordLyricsEnabled = true),
            STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS,
        ).getOrThrow()
        assertEquals(appleWords, offline?.wordByWordLines)
    }

    @Test
    fun cachedWordsFollowCurrentAutoSavePreferenceWithoutFetchingAgain() {
        val cached = appleResult()
        val provider = object : LyricsProvider {
            override val id = "apple"
            override val name = "Apple"
            override val supportsWordTiming = true
            override fun cached(request: LyricsLookupRequest) = cached
            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> = error("Unexpected fetch")
        }
        fun playback(online: Boolean, save: Boolean) = LyricsRepository.lookupLyricsWithProviders(
            context, mapOf(LyricsSearchSource.APPLE to provider),
            onlineAutoSaveSettings().copy(
                lyricsSearchSources = listOf(LyricsSearchSource.APPLE),
                autoSearchOnline = online,
                autoSaveLocal = save,
                wordByWordLyricsEnabled = true,
            ),
            STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS,
        ) { error("Unexpected online lookup") }.getOrThrow()

        val before = durableState()
        assertEquals(appleWords, playback(online = true, save = false)?.wordByWordLines)
        assertEquals(appleWords, playback(online = false, save = true)?.wordByWordLines)
        assertEquals(before, durableState())
        assertEquals(appleWords, playback(online = true, save = true)?.wordByWordLines)
        assertNotNull(LyricsStorage.readLyricsText(context, STORED_TITLE, ARTIST, STORED_DURATION_MS))
        assertEquals(appleWords, LyricsStorage.readWordByWordLyrics(context, STORED_TITLE, ARTIST, STORED_DURATION_MS))
        assertNotNull(LyricsIndexStore.find(context, STORED_TITLE, ARTIST, STORED_DURATION_MS))
    }

    @Test
    fun appleAutomaticPersistenceUsesBothSettingsAndManualAlwaysPersists() {
        for (auto in listOf(false, true)) {
            resetLyricsStorage(context)
            val before = durableState()
            assertEquals(appleWords, lookupApple(auto = auto).getOrThrow()!!.wordByWordLines)
            if (!auto) assertEquals(before, durableState())
            else {
                assertNotNull(LyricsStorage.readLyricsText(context, STORED_TITLE, ARTIST, STORED_DURATION_MS))
                assertEquals(appleWords, LyricsStorage.readWordByWordLyrics(context, STORED_TITLE, ARTIST, STORED_DURATION_MS))
            }
        }
        resetLyricsStorage(context)
        assertTrue(applyApple())
        assertNotNull(LyricsStorage.readLyricsText(context, STORED_TITLE, ARTIST, STORED_DURATION_MS))
        assertTrue(lookupApple(enabled = false).getOrThrow()!!.wordByWordLines.isEmpty())
        assertEquals(appleWords, lookupApple().getOrThrow()!!.wordByWordLines)
    }

    @Test
    fun savedLyricsStayAvailableWhenProviderMatchMetadataDiffersOrIsMissing() {
        val titles = listOf(
            "Susan Said" to "我太傻",
            "Radio Love Song" to "电台情歌",
            "Shouldn't Be (feat. a-mei)" to "不应该 feat. 张惠妹",
            "Identical title" to "Identical title",
            "Legacy title" to "",
        )
        for ((title, matchedTitle) in titles) {
            val lyrics = "[00:01.00]Saved lyrics for $title"
            assertTrue(
                seedPlainLyrics(
                    context = context,
                    title = title,
                    artist = ARTIST,
                    durationMs = STORED_DURATION_MS,
                    lineLrc = lyrics,
                    matchedTitle = matchedTitle,
                ),
            )
            val savedFiles = durableState()

            val result = LyricsRepository.lookupLyricsWithProviders(
                context = context,
                onlineLyricsProviders = emptyMap(),
                settings = onlineAutoSaveSettings(),
                title = title,
                artist = ARTIST,
                durationMs = STORED_DURATION_MS,
                onOnlineLookup = { error("Saved lyrics for $title should be available locally") },
            ).getOrThrow()

            assertEquals(title, lyrics, result?.lineLrc)
            assertEquals(title, savedFiles, durableState())
        }
    }

    @Test
    fun localLyricsAppearingDuringSearchProtectsAllPersistence() {
        val old = appleResult("imported")
        var expected: Map<String, List<Byte>>? = null
        val found = lookupApple(
            auto = true, beforeFetch = {
                seedPlainLyrics(
                    context, STORED_TITLE, ARTIST, STORED_DURATION_MS,
                    old.lineLrc, provenance = LyricsStorage.PROVENANCE_MANUAL_IMPORT,
                )
                expected = durableState()
            },
        ).getOrThrow()!!
        assertEquals(old.lineLrc, found.lineLrc)
        assertEquals(expected, durableState())
        assertTrue(found.wordByWordLines.isEmpty())
    }

    @Test
    fun supersededAutomaticRequestCannotOverwriteManualSelection() {
        val song = SongIdentity(STORED_TITLE, ARTIST, ALBUM, STORED_DURATION_MS)
        val chosen = appleResult("manual winner").copy(
            wordByWordLines = listOf(
                WordByWordLine(
                    1000L, 2000L, "manual winner", listOf(WordByWordSegment("manual winner", 1000L, 2000L)),
                ),
            ),
        )
        val fetchStarted = CountDownLatch(1)
        val completeFetch = CountDownLatch(1)
        val lookup = FutureTask {
            lookupApple(
                auto = true, beforeFetch = {
                    fetchStarted.countDown()
                    assertTrue("Timed out waiting to complete the automatic request", completeFetch.await(5, TimeUnit.SECONDS))
                },
            )
        }
        val worker = Thread(lookup, "automatic-lyrics-lookup").apply { start() }
        try {
            assertTrue("Automatic provider did not start", fetchStarted.await(5, TimeUnit.SECONDS))
            assertTrue(
                ManualLyricsSearch(context).apply(
                    song, chosen, LyricsLookupCancellationToken(song.storageKey(), 1L), approvedRevision = null,
                ),
            )
            val committedFiles = durableState()

            completeFetch.countDown()
            val late = lookup.get(5, TimeUnit.SECONDS)
            assertTrue(late.exceptionOrNull() is CancellationException)
            assertEquals(committedFiles, durableState())

            val entry = requireNotNull(LyricsIndexStore.find(context, song.title, song.artist, song.durationMs))
            assertEquals("apple", entry.providerId)
            assertEquals("apple", entry.wordByWordProviderId)
            assertEquals("[00:01.00]manual winner / 你好", LyricsFileStore.readManagedLyrics(context, entry.lyricsTextFile))
            val selected = requireNotNull(ManualLyricsSelectionStore.read(context, song)).result
            assertTrue(selected.selectedManually)
            assertEquals(chosen.lineLrc, selected.lineLrc)
            assertEquals(chosen.wordByWordLines, selected.wordByWordLines)
            assertEquals(
                selected, LyricsRepository.lookupLyricsWithProviders(
                    context = context,
                    onlineLyricsProviders = emptyMap(),
                    settings = onlineAutoSaveSettings().copy(autoSearchOnline = false, wordByWordLyricsEnabled = true),
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    durationMs = song.durationMs,
                ).getOrThrow(),
            )
        } finally {
            completeFetch.countDown()
            lookup.cancel(true)
            worker.join(TimeUnit.SECONDS.toMillis(5))
        }
    }

    private fun onlineAutoSaveSettings(): LyricsSettings {
        return LyricsSettings(
            lyricsSearchSources = listOf(LyricsSearchSource.NETEASE),
            autoSearchOnline = true,
            autoSaveLocal = true,
            contentDisplayMode = LyricsContentDisplayMode.default,
            lineDisplayMode = LyricsLineDisplayMode.default,
            switchAnimationMode = LyricsSwitchAnimationMode.default,
            wordByWordLyricsEnabled = false,
        )
    }

    private fun providerResult(
        lineLrc: String,
        translatedLrc: String,
    ): LyricsProviderResult {
        return LyricsProviderResult(
            providerId = "netease",
            providerName = "NetEase Lyrics",
            lineLrc = lineLrc,
            translatedLrc = translatedLrc,
            matchedTitle = "matched title",
            matchedArtist = "matched artist",
            matchedAlbum = "matched album",
            matchedDurationMs = 180_000L,
        )
    }

    private companion object {
        const val STORED_TITLE = "Repository Persisted Song"
        const val WORD_BY_WORD_TITLE = "Repository Karaoke Song"
        const val ARTIST = "AndSi"
        const val ALBUM = "Repository Album"
        const val STORED_DURATION_MS = 180_000L
        const val WORD_BY_WORD_DURATION_MS = 200_000L
    }
}
