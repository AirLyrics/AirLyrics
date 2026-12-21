package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.core.model.LyricsSearchOptions
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.core.model.WordLyricsSource
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.LyricsPrecision
import com.andsi.airlyrics.lyrics.LyricsRepository
import com.andsi.airlyrics.lyrics.search.ManualLyricsSearch
import com.andsi.airlyrics.lyrics.storage.LyricsIndexStore
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.LyricsStorageTestBase
import java.util.concurrent.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NeteaseAutomaticLyricsTest : LyricsStorageTestBase() {
    private val song = SongIdentity("Song", "Artist", "Album", 180_000L)
    private val line = NeteaseLyricsResult(
        "netease", "123", song.title, song.artist, song.album, song.durationMs,
        "[00:01.00]Original", "[00:01.00]翻译",
    )
    private val token = LyricsLookupCancellationToken(song.storageKey(), 1)
    private val time = TestTimeSource()
    private val operations = mutableListOf<String>()

    private fun provider(
        plain: NeteaseLyricsResult? = line,
        lineError: Exception? = null,
        response: (JSONObject) -> String,
    ) = NeteasePlaybackProvider(
        lineLookup = { if (lineError != null) Result.failure(lineError) else Result.success(plain) },
        timeSource = time,
        wordSearch = { context ->
            ManualLyricsSearch(context) { raw, _ ->
                val request = JSONObject(raw)
                operations += request.getString("provider") + ":" + request.getString("operation")
                response(request)
            }
        },
    )

    private fun request(vararg sources: WordLyricsSource) = LyricsLookupRequest(
        context, song.title, song.artist, song.album, song.durationMs, cancellationToken = token,
        wantWords = true, wordSources = sources.toList(),
    )

    private fun track(id: String) = """
        {"id":"$id","title":"Song","artist":"Artist","album":"Album","duration_ms":180000}
    """.trimIndent()

    private fun catalog(id: String, confirm: Boolean = false) = """
        {"ok":true,"recordings":[{"track":${track(id)},"related":true,"requires_confirmation":$confirm}],
         "page":1,"has_more":true,"keyword":"Song"}
    """.trimIndent()

    private fun options(confirm: Boolean = false) = """
        {"ok":true,"versions":[],"options":[{"id":"7","track":${track("hash")},
        "access_key":"key","requires_confirmation":$confirm}]}
    """.trimIndent()

    private fun version(source: String, id: String, confirm: Boolean = false) = """
        {"ok":true,"versions":[{"provider":"$source","id":"$id","track":${track(id.substringBefore(':'))},
        "requires_confirmation":$confirm,"lrc":"[00:01.00]Go","translated_lrc":"[00:01.00]走",
        "lines":[{"startMs":1000,"endMs":2000,"text":"Go","tokens":[
        {"text":"Go","startMs":1000,"endMs":2000}]}]}]}
    """.trimIndent()

    private fun playback(provider: NeteasePlaybackProvider, searchOptions: LyricsSearchOptions) =
        LyricsRepository.lookupLyricsWithProviders(
            context, mapOf(LyricsSearchSource.NETEASE to provider),
            LyricsSettings(
                listOf(LyricsSearchSource.NETEASE), autoSearchOnline = true, autoSaveLocal = true,
                wordByWordLyricsEnabled = false, searchOptions = searchOptions,
            ),
            song.title, song.artist, song.album, song.durationMs,
        ).getOrThrow()

    @Test
    fun automaticPlaybackReusesNeteaseIdAndSavesWordTimingEvenWithHighlightingOff() {
        val provider = provider { request ->
            assertEquals("123", request.getJSONObject("track").getString("id"))
            version("netease", "123")
        }
        val found = playback(provider, LyricsSearchOptions())

        assertEquals(listOf("netease:word_options"), operations)
        assertEquals("[00:01.00]Go", found?.lineLrc)
        assertEquals("[00:01.00]走", found?.translatedLrc)
        assertTrue(requireNotNull(found).wordByWordLines.isEmpty())
        val words = LyricsStorage.readWordByWordLyrics(context, song.title, song.artist, song.durationMs)
        assertEquals("Go", words.single().text)
        assertTrue(NeteaseLyricsProvider.supportsWordTiming)
    }

    @Test
    fun lineServiceFailureStillAllowsSelectedWordSourcesAndKeepsNetworkFailureOnMiss() {
        val timeout = java.net.SocketTimeoutException()
        val fallback = provider(lineError = timeout) { request ->
            if (request.getString("operation") == "word_catalog") catalog("456") else version("qq", "456")
        }
        val found = fallback.fetch(request(WordLyricsSource.NETEASE, WordLyricsSource.QQ)).getOrThrow()
        assertEquals("qq", found?.providerId)
        assertEquals(listOf("qq:word_catalog", "qq:word_options"), operations)

        val miss = provider(lineError = timeout) { catalog("456", confirm = true) }
        assertEquals(timeout, miss.fetch(request(WordLyricsSource.QQ)).exceptionOrNull())
    }

    @Test
    fun qqWinsBeforeNeteaseWhenSelectedFirst() {
        val provider = provider { request ->
            if (request.getString("operation") == "word_catalog") {
                assertEquals("Song Artist", request.getString("keyword"))
                catalog("456")
            } else version("qq", "456")
        }
        val result = provider.fetch(request(WordLyricsSource.QQ, WordLyricsSource.NETEASE)).getOrThrow()

        assertEquals(listOf("qq:word_catalog", "qq:word_options"), operations)
        assertEquals("qq", result?.providerId)
        assertEquals(LyricsPrecision.WORD, result?.precision)
    }

    @Test
    fun skipsUncertainQqRecordingAndSavesSelectedKugouVersionWithActualProvider() {
        val provider = provider(plain = null) { request ->
            when (request.getString("operation")) {
                "word_catalog" -> if (request.getString("provider") == "qq") catalog("456", confirm = true) else catalog("hash")
                "word_options" -> options()
                else -> {
                    assertEquals("7", request.getJSONObject("lyric").getString("id"))
                    version("kugou", "hash:7")
                }
            }
        }
        val found = playback(provider, LyricsSearchOptions(wordSources = listOf(WordLyricsSource.QQ, WordLyricsSource.KUGOU)))

        assertEquals(listOf("qq:word_catalog", "kugou:word_catalog", "kugou:word_options", "kugou:word_download"), operations)
        assertEquals("kugou", found?.providerId)
        val entry = LyricsIndexStore.find(context, song.title, song.artist, song.durationMs)
        assertEquals("kugou", entry?.wordByWordProviderId)
        assertEquals("kugou", entry?.providerId)
    }

    @Test
    fun ignoresUnconfirmedKugouOptionsOrMismatchedDownloadIdentities() {
        for (confirm in listOf(true, false)) {
            operations.clear()
            val provider = provider { request ->
                when (request.getString("operation")) {
                    "word_catalog" -> catalog("hash")
                    "word_options" -> options(confirm)
                    else -> version("kugou", "hash:8")
                }
            }
            val found = provider.fetch(request(WordLyricsSource.KUGOU)).getOrThrow()
            assertEquals(if (confirm) 2 else 3, operations.size)
            assertEquals(line.lrc, found?.lineLrc)
            assertEquals(line.translatedLrc, found?.translatedLrc)
        }
    }

    @Test
    fun unsafeVersionsAndServiceErrorsKeepTheLineResult() {
        for (response in listOf(
            version("netease", "123", confirm = true),
            version("netease", "123").replace("Album", "Concert"),
            version("netease", "123").replace("180000", "230000"),
            version("netease", "123").replace("Artist", "Cover"),
            """{"ok":false,"error_type":"NetworkError"}""",
        )) {
            val found = provider { response }.fetch(request(WordLyricsSource.NETEASE)).getOrThrow()
            assertEquals(line.lrc, found?.lineLrc)
            assertEquals(line.translatedLrc, found?.translatedLrc)
        }
    }

    @Test
    fun wordPreferenceOffMakesNoExtraRequests() {
        val provider = provider { throw AssertionError("Unexpected word lookup") }
        val found = provider.fetch(request(WordLyricsSource.NETEASE).copy(wantWords = false)).getOrThrow()
        assertEquals(line.lrc, found?.lineLrc)
        assertTrue(operations.isEmpty())
    }

    @Test
    fun cancellationDuringUpgradeDoesNotReturnFallback() {
        val provider = provider {
            token.cancel()
            version("netease", "123")
        }
        val result = provider.fetch(request(WordLyricsSource.NETEASE, WordLyricsSource.QQ))
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(listOf("netease:word_options"), operations)
    }

    @Test
    fun slowUpgradeDoesNotStartAnotherOptionalRequest() {
        val provider = provider {
            time += 10.seconds
            catalog("456")
        }
        val result = provider.fetch(request(WordLyricsSource.QQ, WordLyricsSource.NETEASE)).getOrThrow()
        assertEquals(line.lrc, result?.lineLrc)
        assertEquals(listOf("qq:word_catalog"), operations)
    }
}
