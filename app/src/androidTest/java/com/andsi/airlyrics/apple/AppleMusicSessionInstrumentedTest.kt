package com.andsi.airlyrics.apple

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppleMusicSessionInstrumentedTest {
    @Test
    fun upgradesAndClearsAnExistingSessionUsingAndroidKeyStore() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val namespace = "apple-session-test-${UUID.randomUUID()}"
        val sessionDir = File(app.noBackupFilesDir, namespace)
        assertTrue(sessionDir.mkdir())
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = sessionDir
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("$namespace-$name", mode)
        }
        val legacy = context.getSharedPreferences("apple_music_session", Context.MODE_PRIVATE)
        val session = AppleMusicSession("instrumented-test-session", "tw", 1234L)

        try {
            val seeded = legacy.edit()
                .putString("media_user_token", session.mediaUserToken)
                .putString("storefront", session.storefront)
                .putLong("saved_at", session.savedAtEpochMs)
                .commit()
            assertTrue(seeded)
            assertEquals(session, AppleMusicSessionStore.load(context))
            assertFalse(legacy.contains("media_user_token"))
            assertEquals(session, AppleMusicSessionStore.load(context))

            AppleMusicSessionStore.clear(context)
            assertNull(AppleMusicSessionStore.load(context))
        } finally {
            sessionDir.deleteRecursively()
            app.deleteSharedPreferences("$namespace-apple_music_session")
        }
    }
}
