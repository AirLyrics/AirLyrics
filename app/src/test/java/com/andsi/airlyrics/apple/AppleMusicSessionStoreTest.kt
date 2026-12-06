package com.andsi.airlyrics.apple

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import javax.crypto.spec.SecretKeySpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppleMusicSessionStoreTest {
    private val testKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val session = AppleMusicSession("local-test-session-value", "tw", 1234L)
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AppleMusicSessionStore.clear(context)
    }

    @After
    fun tearDown() {
        AppleMusicSessionStore.clear(context)
    }

    @Test
    fun savedSessionCanBeReadWithoutLeavingAPlaintextPreference() {
        AppleMusicSessionStore.save(context, session) { testKey }

        assertEquals(session, AppleMusicSessionStore.load(context) { testKey })
        assertFalse(legacyPreferences().contains("media_user_token"))
    }

    @Test
    fun existingPlaintextSessionIsMigratedAndThenRemoved() {
        legacyPreferences().edit()
            .putString("media_user_token", session.mediaUserToken)
            .putString("storefront", session.storefront)
            .putLong("saved_at", session.savedAtEpochMs)
            .apply()

        assertEquals(session, AppleMusicSessionStore.load(context) { testKey })
        assertFalse(legacyPreferences().contains("media_user_token"))
        assertEquals(session, AppleMusicSessionStore.load(context) { testKey })
    }

    @Test
    fun failedEncryptionLeavesAnExistingSessionAvailableForRetry() {
        legacyPreferences().edit().putString("media_user_token", session.mediaUserToken).apply()

        val loaded = AppleMusicSessionStore.load(context) { error("Test key is unavailable") }

        assertEquals(session.mediaUserToken, loaded?.mediaUserToken)
        assertEquals(session.mediaUserToken, legacyPreferences().getString("media_user_token", null))
        assertEquals(session.mediaUserToken, AppleMusicSessionStore.load(context) { testKey }?.mediaUserToken)
        assertFalse(legacyPreferences().contains("media_user_token"))
    }

    @Test
    fun logoutClearsTheProtectedSessionAndAnUnrelatedKeyCannotReadIt() {
        AppleMusicSessionStore.save(context, session) { testKey }
        val otherKey = SecretKeySpec(ByteArray(32), "AES")

        assertNull(AppleMusicSessionStore.load(context) { otherKey })
        assertEquals(session, AppleMusicSessionStore.load(context) { testKey })
        AppleMusicSessionStore.clear(context)

        assertNull(AppleMusicSessionStore.load(context) { testKey })
    }

    private fun legacyPreferences() =
        context.getSharedPreferences("apple_music_session", Context.MODE_PRIVATE)
}
