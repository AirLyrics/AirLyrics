package com.andsi.airlyrics.lyrics.providers

import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import com.andsi.airlyrics.lyrics.LyricsLookupException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NativeLyricsResultContractTest {
    @Test
    fun successFixture_mapsThroughNeteasePlainLyricsProductionProvider() {
        val nativeResult =
            requireNotNull(
                NeteaseLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("success"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackDurationMs = 60_000L,
                ),
            )
        val domainResult =
            requireNotNull(NeteaseLyricsProvider.toProviderResult(nativeResult))

        assertEquals("netease-rust", nativeResult.providerId)
        assertEquals("contract-track-42", nativeResult.songId)
        assertEquals("netease", domainResult.providerId)
        assertEquals("NetEase Lyrics", domainResult.providerName)
        assertEquals("[00:01.00]Original line", domainResult.lineLrc)
        assertEquals("[00:01.00]Translated line", domainResult.translatedLrc)
        assertEquals("Contract Song", domainResult.matchedTitle)
        assertEquals("Contract Artist", domainResult.matchedArtist)
        assertEquals("Contract Album", domainResult.matchedAlbum)
        assertEquals(123_000L, domainResult.matchedDurationMs)
    }

    @Test
    fun translatedOnlyNeteaseResultKeepsTranslationSemantics() {
        val nativeResult = requireNotNull(
            NeteaseLyricsProvider.mapNativeLyricsResultJson(
                jsonText = JSONObject()
                    .put("ok", true)
                    .put("source", "netease-rust")
                    .put("id", "translation-only")
                    .put("lrc", "")
                    .put("translated_lrc", "[00:01.00]Translated line")
                    .put("merged_lrc", "[00:01.00]Translated line")
                    .toString(),
                fallbackTitle = "Fallback Title",
                fallbackArtist = "Fallback Artist",
                fallbackDurationMs = 60_000L,
            )
        )
        val domainResult = requireNotNull(NeteaseLyricsProvider.toProviderResult(nativeResult))

        assertEquals("", domainResult.lineLrc)
        assertEquals("[00:01.00]Translated line", domainResult.translatedLrc)
    }

    @Test
    fun translatedFixture_mapsThroughMusixmatchPlainLyricsProductionProviderWithTranslation() {
        val nativeResult =
            requireNotNull(
                MusixmatchLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("translated_success"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackAlbum = "Fallback Album",
                    fallbackDurationMs = 60_000L,
                    translationLanguageCode = "zh",
                ),
            )
        val domainResult =
            requireNotNull(MusixmatchLyricsProvider.toProviderResult(nativeResult))

        assertEquals("musixmatch-rust", nativeResult.providerId)
        assertEquals("musixmatch", domainResult.providerId)
        assertEquals("Musixmatch", domainResult.providerName)
        assertEquals("[00:03.00]Original subtitle", domainResult.lineLrc)
        assertEquals("[00:03.00]Translated subtitle", domainResult.translatedLrc)
    }

    @Test
    fun providerErrorFixture_mapsThroughMusixmatchPlainLyricsProductionProvider() {
        val exception =
            runCatching {
                MusixmatchLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("provider_error"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackAlbum = "Fallback Album",
                    fallbackDurationMs = 60_000L,
                    translationLanguageCode = "zh",
                )
            }.exceptionOrNull()

        assertTrue(exception is LyricsLookupException)
        exception as LyricsLookupException
        assertEquals("musixmatch", exception.providerId)
        assertEquals("Musixmatch", exception.providerName)
        assertEquals(LyricsLookupErrorType.RateLimited, exception.errorType)
        assertEquals("musixmatch rate limit exceeded", exception.detailMessage)
    }

    @Test
    fun nullableFixture_mapsFallbacksThroughMusixmatchPlainLyricsProductionProvider() {
        val nativeResult =
            requireNotNull(
                MusixmatchLyricsProvider.mapNativeLyricsResultJson(
                    jsonText = fixtureCase("nullable_success"),
                    fallbackTitle = "Fallback Title",
                    fallbackArtist = "Fallback Artist",
                    fallbackAlbum = "Fallback Album",
                    fallbackDurationMs = 60_000L,
                    translationLanguageCode = "zh",
                ),
            )
        val domainResult =
            requireNotNull(MusixmatchLyricsProvider.toProviderResult(nativeResult))

        assertEquals("musixmatch-rust", nativeResult.providerId)
        assertEquals("Fallback Album", nativeResult.album)
        assertEquals(60_000L, nativeResult.durationMs)
        assertNull(nativeResult.translatedLrc)
        assertNull(nativeResult.errorType)
        assertNull(nativeResult.errorMessage)
        assertEquals("musixmatch", domainResult.providerId)
        assertEquals("Musixmatch", domainResult.providerName)
        assertEquals("[00:02.00]Original only", domainResult.lineLrc)
        assertNull(domainResult.translatedLrc)
    }

    private fun fixtureCase(name: String): String = fixture.getJSONObject(name).toString()

    private val fixture: JSONObject by lazy {
        val stream =
            requireNotNull(
                javaClass.classLoader?.getResourceAsStream(FIXTURE_RESOURCE),
            ) {
                "Missing shared native result fixture: $FIXTURE_RESOURCE"
            }
        JSONObject(stream.bufferedReader().use { it.readText() })
    }

    private companion object {
        const val FIXTURE_RESOURCE = "native-contract/native-results.json"
    }
}
