package com.andsi.airlyrics.apple

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.core.content.edit
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

data class AppleMusicSession(
    val mediaUserToken: String,
    val storefront: String,
    val savedAtEpochMs: Long,
)

internal object AppleMusicSessionStore {
    private const val PREFS = "apple_music_session"
    private const val KEY_TOKEN = "media_user_token"
    private const val KEY_STOREFRONT = "storefront"
    private const val KEY_SAVED_AT = "saved_at"
    private const val KEY_DEVELOPER_TOKEN = "developer_token"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "airlyrics.apple-music-session"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val FORMAT_VERSION: Byte = 1
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun sessionFile(context: Context) =
        AtomicFile(File(context.noBackupFilesDir, "apple-music-session"))

    @Synchronized
    fun load(context: Context, keyProvider: () -> SecretKey = ::sessionKey): AppleMusicSession? {
        val preferences = prefs(context)
        val stored = runCatching {
            val ciphertext = sessionFile(context).readFully()
            decrypt(ciphertext, keyProvider())
        }.getOrNull()
        if (stored != null) {
            removeLegacySession(preferences)
            return stored
        }

        val token = preferences.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() } ?: return null
        val legacy = AppleMusicSession(
            token,
            preferences.getString(KEY_STOREFRONT, null).orEmpty(),
            preferences.getLong(KEY_SAVED_AT, 0L),
        )
        // Keep the working session if the device cannot protect it yet and retry on the next load.
        runCatching { save(context, legacy, keyProvider) }
        return legacy
    }

    @Synchronized
    fun save(
        context: Context,
        session: AppleMusicSession,
        keyProvider: () -> SecretKey = ::sessionKey,
    ) {
        val key = keyProvider()
        val file = sessionFile(context)
        val ciphertext = encrypt(session, key)
        val stream = file.startWrite()
        try {
            stream.write(ciphertext)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        check(decrypt(file.readFully(), key) == session) { "Apple Music session could not be verified" }
        removeLegacySession(prefs(context))
    }

    @Synchronized
    fun clear(context: Context) {
        sessionFile(context).delete()
        prefs(context).edit(commit = true) { clear() }
    }

    fun cachedDeveloperToken(context: Context, nowEpochSeconds: Long): String? {
        val token = prefs(context).getString(KEY_DEVELOPER_TOKEN, null) ?: return null
        return token.takeIf { AppleMusicTokens.isJwtFresh(it, nowEpochSeconds, 86_400) }
    }

    fun saveDeveloperToken(context: Context, token: String) {
        prefs(context).edit { putString(KEY_DEVELOPER_TOKEN, token) }
    }

    private fun removeLegacySession(preferences: SharedPreferences) {
        if (preferences.contains(KEY_TOKEN)) {
            preferences.edit(commit = true) {
                remove(KEY_TOKEN)
                remove(KEY_STOREFRONT)
                remove(KEY_SAVED_AT)
            }
        }
    }

    private fun encrypt(session: AppleMusicSession, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val payload = JSONObject()
            .put(KEY_TOKEN, session.mediaUserToken)
            .put(KEY_STOREFRONT, session.storefront)
            .put(KEY_SAVED_AT, session.savedAtEpochMs)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val iv = cipher.iv
        check(iv.size == IV_BYTES)
        return byteArrayOf(FORMAT_VERSION) + iv + cipher.doFinal(payload)
    }

    private fun decrypt(ciphertext: ByteArray, key: SecretKey): AppleMusicSession {
        val payloadOffset = 1 + IV_BYTES
        require(ciphertext.size > payloadOffset && ciphertext[0] == FORMAT_VERSION)
        val cipher = Cipher.getInstance(CIPHER)
        val parameters = GCMParameterSpec(TAG_BITS, ciphertext, 1, IV_BYTES)
        cipher.init(Cipher.DECRYPT_MODE, key, parameters)
        val payload = cipher.doFinal(ciphertext, payloadOffset, ciphertext.size - payloadOffset)
        val json = JSONObject(payload.toString(Charsets.UTF_8))
        return AppleMusicSession(
            json.getString(KEY_TOKEN),
            json.getString(KEY_STOREFRONT),
            json.getLong(KEY_SAVED_AT),
        )
    }

    private fun sessionKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) return existingKey

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }
}
