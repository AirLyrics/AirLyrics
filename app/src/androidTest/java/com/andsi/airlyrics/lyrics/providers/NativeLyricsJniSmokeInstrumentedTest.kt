package com.andsi.airlyrics.lyrics.providers

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsLookupErrorType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.model.MultipleFailureException

@RunWith(AndroidJUnit4::class)
class NativeLyricsJniSmokeInstrumentedTest {
    @Test
    fun packagedProviderConfigurationIsReportedWithoutCredentials() {
        val configured = com.andsi.airlyrics.core.model.LyricsSourceCapability.spicyConfigured(com.andsi.airlyrics.BuildConfig.SPICY_CLIENT_KEY)
        assertEquals(configured, SpicyLyricsProvider.isConfigured)
        androidx.test.platform.io.PlatformTestStorageRegistry.getInstance()
            .openOutputFile("provider-capabilities.txt").bufferedWriter().use {
                it.write("Spicy configured=$configured\nOffline JNI bindings tested separately; server authorization not tested.\n")
            }
    }

    @Test
    fun nativeLibrary_loadsAndOfflineBindingsRoundTrip() {
        LyricsNativeLibrary.ensureLoaded()

        val failures = mutableListOf<Throwable>()
        try {
            TEST_LOOKUP_IDS.forEach { lookupId ->
                LyricsNativeCancellation.clearLookup(lookupId)
            }

            LyricsNativeCancellation.cancelLookup(CANCEL_BEFORE_START_LOOKUP_ID)
            val canceledBeforeStart = fetchNeteasePlainLyricsValidation(CANCEL_BEFORE_START_LOOKUP_ID)
            assertNativePlainLyricsError(
                plainLyricsResult = canceledBeforeStart,
                expectedSource = "netease-rust",
                expectedMessage = "lookup canceled",
                expectedErrorTypeName = "NativeError",
                expectedErrorType = LyricsLookupErrorType.NativeError,
            )

            LyricsNativeCancellation.cancelLookup(MARKER_CONSUMPTION_LOOKUP_ID)
            val markerPending = fetchNeteasePlainLyricsValidation(MARKER_CONSUMPTION_LOOKUP_ID)
            assertNativePlainLyricsError(
                plainLyricsResult = markerPending,
                expectedSource = "netease-rust",
                expectedMessage = "lookup canceled",
                expectedErrorTypeName = "NativeError",
                expectedErrorType = LyricsLookupErrorType.NativeError,
            )
            val consumedCancellation = fetchNeteasePlainLyricsValidation(MARKER_CONSUMPTION_LOOKUP_ID)
            assertNativePlainLyricsError(
                plainLyricsResult = consumedCancellation,
                expectedSource = "netease-rust",
                expectedMessage = "empty title",
                expectedErrorTypeName = "NotFound",
                expectedErrorType = LyricsLookupErrorType.NotFound,
            )

            LyricsNativeCancellation.cancelLookup(EXPLICIT_CLEAR_LOOKUP_ID)
            LyricsNativeCancellation.clearLookup(EXPLICIT_CLEAR_LOOKUP_ID)
            val explicitlyClearedCancellation = fetchNeteasePlainLyricsValidation(EXPLICIT_CLEAR_LOOKUP_ID)
            assertNativePlainLyricsError(
                plainLyricsResult = explicitlyClearedCancellation,
                expectedSource = "netease-rust",
                expectedMessage = "empty title",
                expectedErrorTypeName = "NotFound",
                expectedErrorType = LyricsLookupErrorType.NotFound,
            )

            for (wantWords in listOf(false, true)) {
                val musixmatchValidation = fetchMusixmatchPlainLyricsValidation(wantWords)
                assertNativePlainLyricsError(
                    plainLyricsResult = musixmatchValidation,
                    expectedSource = "musixmatch-rust",
                    expectedMessage = "musixmatch content not found: empty title",
                    expectedErrorTypeName = "NotFound",
                    expectedErrorType = LyricsLookupErrorType.NotFound,
                )

                val lrclibValidation = fetchLrclibPlainLyricsValidation(wantWords)
                assertNativePlainLyricsError(
                    plainLyricsResult = lrclibValidation,
                    expectedSource = "lrclib-rust",
                    expectedMessage = "LRCLIB lookup requires a title",
                    expectedErrorTypeName = "NotFound",
                    expectedErrorType = LyricsLookupErrorType.NotFound,
                )
            }
        } catch (failure: Throwable) {
            failures += failure
        } finally {
            TEST_LOOKUP_IDS.forEach { lookupId ->
                runCatching {
                    LyricsNativeCancellation.clearLookup(lookupId)
                }.exceptionOrNull()?.let(failures::add)
            }
        }
        MultipleFailureException.assertEmpty(failures)
    }

    @Test
    fun spicyBindingsRejectMissingCredentialsOffline() {
        val lookupId = Long.MAX_VALUE - 106L
        try {
            val results = listOf(
                SpicyLyricsNative.fetchLyricsJson("Test", "Artist", "", 1000L, "", lookupId),
                SpicyLyricsNative.fetchLyricsForSearchJson("Test", "Artist", "", 1000L, "", lookupId, international = false),
                SpicyLyricsNative.fetchLyricsForSearchJson("Test", "Artist", "", 1000L, "", lookupId, international = true),
                SpicyLyricsNative.fetchLyricsForSearchJson("Test", "Artist", "", 1000L, "", lookupId, international = false, wantWords = false),
            )
            results.forEachIndexed { index, raw ->
                val result = JSONObject(raw)
                assertFalse("Spicy binding $index must reject missing credentials", result.getBoolean("ok"))
                assertEquals("NeedCredential", result.getString("error_type"))
            }
        } finally {
            LyricsNativeCancellation.clearLookup(lookupId)
        }
    }

    @Test
    fun appleManualBindingRejectsMissingCredentialsOffline() {
        val lookupId = Long.MAX_VALUE - 107L
        try {
            for (operation in listOf("search", "fetch")) {
                val request = """{"provider":"apple","operation":"$operation","track":{"id":"42","title":"Song","artist":"Artist","album":"","duration_ms":1000}}"""
                val result = JSONObject(AppleLyricsNative.requestManualJson(request, "", "", "us", lookupId))
                assertFalse(result.getBoolean("ok"))
                assertEquals("NeedCredential", result.getString("error_type"))
            }
        } finally {
            LyricsNativeCancellation.clearLookup(lookupId)
        }
    }

    @Test
    fun unisonClientRoutesSearchAndLookupThroughJniOffline() {
        val client = UnisonLyricsClient()
        val emptyQuery = SongIdentity("", "", durationMs = 0L)

        assertTrue(client.search(emptyQuery).isEmpty())
        assertNull(client.lookup(emptyQuery))
    }

    private fun fetchNeteasePlainLyricsValidation(lookupId: Long): NativeLyricsJsonResult {
        return parseNativeLyricsResult(
            NeteaseLyricsNative.fetchBestLyricsJson(
                title = "",
                artist = "",
                album = "",
                durationMs = 0L,
                lookupId = lookupId,
            ),
            defaultProviderId = "netease-rust",
        )
    }

    private fun fetchMusixmatchPlainLyricsValidation(wantWords: Boolean): NativeLyricsJsonResult {
        return parseNativeLyricsResult(
            MusixmatchLyricsNative.fetchBestLyricsJson(
                title = "",
                artist = "",
                album = "",
                durationMs = 0L,
                translationLanguageCode = "zh",
                lookupId = MUSIXMATCH_VALIDATION_LOOKUP_ID,
                wantWords = wantWords,
            ),
            defaultProviderId = "musixmatch-rust",
        )
    }

    private fun fetchLrclibPlainLyricsValidation(wantWords: Boolean): NativeLyricsJsonResult {
        return parseNativeLyricsResult(
            LrclibLyricsNative.fetchBestLyricsJson(
                title = "",
                artist = "",
                album = "",
                durationMs = 0L,
                lookupId = LRCLIB_VALIDATION_LOOKUP_ID,
                wantWords = wantWords,
            ),
            defaultProviderId = "lrclib-rust",
        )
    }

    private fun parseNativeLyricsResult(
        jsonText: String,
        defaultProviderId: String,
    ): NativeLyricsJsonResult {
        return NativeLyricsResultParser.parse(
            jsonText = jsonText,
            defaultProviderId = defaultProviderId,
            fallbackTitle = "",
            fallbackArtist = "",
            fallbackAlbum = "",
            fallbackDurationMs = 0L,
        )
    }

    private fun assertNativePlainLyricsError(
        plainLyricsResult: NativeLyricsJsonResult,
        expectedSource: String,
        expectedMessage: String,
        expectedErrorTypeName: String = "Unknown",
        expectedErrorType: LyricsLookupErrorType = LyricsLookupErrorType.Unknown,
    ) {
        assertFalse(plainLyricsResult.ok)
        assertEquals(expectedSource, plainLyricsResult.providerId)
        assertEquals(expectedErrorTypeName, plainLyricsResult.errorTypeName)
        assertEquals(expectedErrorType, plainLyricsResult.errorType)
        assertEquals(expectedMessage, plainLyricsResult.errorMessage)
    }

    private companion object {
        const val CANCEL_BEFORE_START_LOOKUP_ID = Long.MAX_VALUE - 101L
        const val MARKER_CONSUMPTION_LOOKUP_ID = Long.MAX_VALUE - 102L
        const val EXPLICIT_CLEAR_LOOKUP_ID = Long.MAX_VALUE - 103L
        const val MUSIXMATCH_VALIDATION_LOOKUP_ID = Long.MAX_VALUE - 104L
        const val LRCLIB_VALIDATION_LOOKUP_ID = Long.MAX_VALUE - 105L

        val TEST_LOOKUP_IDS =
            listOf(
                CANCEL_BEFORE_START_LOOKUP_ID,
                MARKER_CONSUMPTION_LOOKUP_ID,
                EXPLICIT_CLEAR_LOOKUP_ID,
                MUSIXMATCH_VALIDATION_LOOKUP_ID,
                LRCLIB_VALIDATION_LOOKUP_ID,
            )
    }
}
