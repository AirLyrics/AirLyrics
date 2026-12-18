package com.andsi.airlyrics.settings.store

import android.content.Context
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.core.prefs.prefs
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.media.toSongIdentity
import java.util.Locale

object LyricsOffsetStore {
    private const val PREFS_NAME = "lyrics_offset_store"
    private const val KEY_PREFIX = "song_offset_ms_"
    private const val MAX_OFFSET_MS = 300_000L

    private fun store(context: Context) = prefs(context, PREFS_NAME)

    fun usesPlayerOffset(context: Context, sourcePackage: String): Boolean =
        sourcePackage.isNotBlank() && store(context).getBoolean("use_player_offset_$sourcePackage", defaultValue = false)

    fun setUsePlayerOffset(context: Context, sourcePackage: String, enabled: Boolean) {
        if (sourcePackage.isNotBlank()) store(context).setBoolean("use_player_offset_$sourcePackage", enabled)
    }

    private fun playerKey(media: CurrentMediaInfo) = "player_offset_ms_${media.sourcePackage}"

    fun getOffsetMs(context: Context, media: CurrentMediaInfo): Long =
        if (usesPlayerOffset(context, media.sourcePackage)) store(context).getLong(playerKey(media), 0L)
        else getOffsetMs(context, media.toSongIdentity())

    fun setOffsetMs(context: Context, media: CurrentMediaInfo, offsetMs: Long): Long {
        if (!usesPlayerOffset(context, media.sourcePackage)) {
            return setOffsetMs(context, media.toSongIdentity(), offsetMs)
        }
        val offset = offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        store(context).setLong(playerKey(media), offset)
        return offset
    }

    fun adjustOffsetMs(context: Context, media: CurrentMediaInfo, deltaMs: Long): Long =
        setOffsetMs(context, media, getOffsetMs(context, media) + deltaMs)

    fun resetOffset(context: Context, media: CurrentMediaInfo) {
        if (usesPlayerOffset(context, media.sourcePackage)) {
            store(context).edit { remove(playerKey(media)) }
        } else {
            resetOffset(context, media.toSongIdentity())
        }
    }

    fun getOffsetMs(context: Context, identity: SongIdentity): Long {
        if (identity.title.isBlank()) return 0L
        val preferences = store(context)
        val exactKey = offsetKey(identity)
        val weakKey = weakOffsetKey(identity)

        if (preferences.contains(exactKey)) {
            val offset = preferences.getLong(exactKey, 0L)
            if (!preferences.contains(weakKey)) {
                preferences.setLong(weakKey, offset)
            }
            return offset
        }

        nearbyDurationKeys(identity).firstOrNull { preferences.contains(it) }?.let { nearbyKey ->
            val offset = preferences.getLong(nearbyKey, 0L)
            preferences.edit {
                putLong(exactKey, offset)
                putLong(weakKey, offset)
            }
            return offset
        }

        if (preferences.contains(weakKey)) {
            val offset = preferences.getLong(weakKey, 0L)
            preferences.setLong(exactKey, offset)
            return offset
        }

        findLegacyOffset(preferences, identity, Locale.getDefault())?.let { legacyOffset ->
            return setOffsetMs(context, identity, legacyOffset)
        }

        return 0L
    }

    fun setOffsetMs(context: Context, identity: SongIdentity, offsetMs: Long): Long {
        if (identity.title.isBlank()) return 0L
        val safeOffset = offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        val exactKey = offsetKey(identity)
        val weakKey = weakOffsetKey(identity)
        store(context).edit {
            putLong(exactKey, safeOffset)
            putLong(weakKey, safeOffset)
        }
        return safeOffset
    }

    fun adjustOffsetMs(context: Context, identity: SongIdentity, deltaMs: Long): Long {
        val current = getOffsetMs(context, identity)
        return setOffsetMs(context, identity, current + deltaMs)
    }

    fun resetOffset(context: Context, identity: SongIdentity) {
        if (identity.title.isBlank()) return
        store(context).edit {
            remove(offsetKey(identity))
            remove(weakOffsetKey(identity))
            nearbyDurationKeys(identity).forEach { remove(it) }
        }
    }

    private fun nearbyDurationKeys(identity: SongIdentity): List<String> {
        if (identity.durationMs <= 0L) return emptyList()
        val durationSeconds = identity.durationSeconds
        return (-5L..5L)
            .asSequence()
            .filter { it != 0L }
            .map { durationSeconds + it }
            .filter { it > 0L }
            .map { offsetKeyByDurationSeconds(identity, it) }
            .toList()
    }

    private fun offsetKeyByDurationSeconds(identity: SongIdentity, durationSeconds: Long): String {
        return KEY_PREFIX + identity.storageKeyAtDurationSeconds(durationSeconds)
    }

    private fun offsetKey(identity: SongIdentity): String {
        return KEY_PREFIX + identity.storageKey()
    }

    private fun weakOffsetKey(identity: SongIdentity): String {
        return KEY_PREFIX + identity.storageKeyAtDurationSeconds(0L)
    }

    private fun findLegacyOffset(
        preferences: com.andsi.airlyrics.core.prefs.PreferenceStore,
        identity: SongIdentity,
        currentLocale: Locale
    ): Long? {
        val durationCandidates = buildList {
            add(identity.durationSeconds)
            if (identity.durationMs > 0L) {
                addAll(
                    (-5L..5L)
                        .asSequence()
                        .filter { it != 0L }
                        .map { identity.durationSeconds + it }
                        .filter { it > 0L }
                        .toList()
                )
            }
            add(0L)
        }.distinct()
        val legacyKeys = identity
            .legacyStorageKeysAtDurationSeconds(durationCandidates, currentLocale)
            .map { KEY_PREFIX + it }

        val matchedKey = legacyKeys.firstOrNull { preferences.contains(it) } ?: return null
        return preferences.getLong(matchedKey, 0L)
    }
}
