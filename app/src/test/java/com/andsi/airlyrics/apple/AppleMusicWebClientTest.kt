package com.andsi.airlyrics.apple

import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleMusicWebClientTest {
    @Test
    fun accountRequestControlsRedirectsBeforeSendingTheCredential() = runBlocking {
        lateinit var request: AccountResponse

        val storefront = AppleMusicWebClient.resolveStorefront("test-user", "test-developer") { url ->
            AccountResponse(url, HTTP_OK, """{"data":[{"id":"tw"}]}""").also { request = it }
        }.getOrThrow()

        assertEquals("tw", storefront)
        assertEquals("https", request.url.protocol)
        assertEquals("amp-api.music.apple.com", request.url.host)
        assertEquals("/v1/me/storefront", request.url.path)
        assertEquals("test-user", request.getRequestProperty("media-user-token"))
        assertFalse(request.instanceFollowRedirects)
    }

    @Test
    fun accountRequestFollowsASameOriginRedirect() = runBlocking {
        val requests = mutableListOf<AccountResponse>()

        val storefront = AppleMusicWebClient.resolveStorefront("test-user", "test-developer") { url ->
            val response = if (requests.isEmpty()) {
                AccountResponse(url, 307, location = "/v1/me/storefront/updated")
            } else {
                AccountResponse(url, HTTP_OK, """{"data":[{"id":"tw"}]}""")
            }
            response.also(requests::add)
        }.getOrThrow()

        assertEquals("tw", storefront)
        assertEquals(
            listOf("/v1/me/storefront", "/v1/me/storefront/updated"),
            requests.map { it.url.path },
        )
        assertTrue(requests.all { it.getRequestProperty("media-user-token") == "test-user" })
    }

    @Test
    fun credentialsAreNeverAttachedToADifferentOrigin() = runBlocking {
        val destinations = listOf(
            "https://example.invalid/storefront",
            "http://amp-api.music.apple.com/storefront",
            "https://amp-api.music.apple.com:444/storefront",
        )
        for (destination in destinations) {
            val opened = mutableListOf<String>()
            val result = AppleMusicWebClient.resolveStorefront("test-user", "test-developer") { url ->
                opened += url.toString()
                AccountResponse(url, 302, location = destination)
            }

            assertTrue(result.isFailure)
            assertEquals(listOf("https://amp-api.music.apple.com/v1/me/storefront"), opened)
        }
    }

    private class AccountResponse(
        url: URL,
        private val status: Int,
        private val body: String = "",
        private val location: String? = null,
    ) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = status
        override fun getHeaderField(name: String?): String? = location.takeIf { name == "Location" }
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
    }

    private companion object {
        const val HTTP_OK = HttpURLConnection.HTTP_OK
    }
}
