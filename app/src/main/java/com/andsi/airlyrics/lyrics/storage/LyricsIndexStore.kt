package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object LyricsIndexStore {
    // Persisted compatibility contract. Do not change the serialized values.
    private const val WORD_BY_WORD_FILE_JSON_FIELD = "karaokeFile"
    private const val WORD_BY_WORD_PROVIDER_JSON_FIELD = "karaokeProvider"

    sealed class RawSnapshot {
        object Missing : RawSnapshot()
        object Unreadable : RawSnapshot()
        class Present(val bytes: ByteArray) : RawSnapshot()
    }

    private fun JSONObject.unisonOrigin(field: String): UnisonLyricsOrigin? =
        optJSONObject(field)?.let { value ->
            runCatching {
                UnisonLyricsOrigin(
                    value.getLong("versionId"),
                    value.getString("videoId"),
                    value.getString("submitterKeyId"),
                    value.getString("submitterName"),
                )
            }.getOrNull()
        }

    private fun UnisonLyricsOrigin.toJson(): JSONObject = JSONObject()
        .put("versionId", versionId)
        .put("videoId", videoId)
        .put("submitterKeyId", submitterKeyId)
        .put("submitterName", submitterName)

    fun read(context: Context): List<LyricsIndexEntry> {
        val text = if (LyricsStoragePaths.getLyricsDirUri(context) != null) {
            val file = LyricsStoragePaths.indexDocumentFile(context, create = false) ?: return emptyList()
            context.contentResolver.openInputStream(file.uri)
                ?.bufferedReader()
                ?.use { it.readText() }
        } else {
            val file = File(LyricsStoragePaths.fallbackLyricsDir(context), INDEX_FILE_NAME)
            if (!file.exists()) return emptyList()
            file.readText()
        } ?: return emptyList()

        return runCatching { decode(text) }.getOrDefault(emptyList())
    }

    fun decode(text: String): List<LyricsIndexEntry> {
        val array = JSONArray(text)
        return List(array.length()) { index ->
            val obj = array.getJSONObject(index)
            LyricsIndexEntry(
                key = obj.optString("key"),
                title = obj.optString("title"),
                artist = obj.optString("artist"),
                album = obj.optString("album"),
                durationMs = obj.optLong("durationMs"),
                lyricsTextFile = obj.optString("file"),
                wordByWordFile = obj.optString(WORD_BY_WORD_FILE_JSON_FIELD),
                provenance = obj.optString("source", LyricsStorage.PROVENANCE_DOWNLOADED),
                providerId = obj.optString("provider", "local"),
                wordByWordProviderId = obj.optString(WORD_BY_WORD_PROVIDER_JSON_FIELD),
                createdAt = obj.optLong("createdAt"),
                updatedAt = obj.optLong("updatedAt"),
                matchedTitle = obj.optString("matchedTitle", ""),
                matchedArtist = obj.optString("matchedArtist", ""),
                matchedDurationMs = obj.optLong("matchedDurationMs", 0L),
                isUntimed = obj.optString("plainType") == "text" || LyricsFileNaming.isUntimedFile(obj.optString("file")),
                untimedTranslation = obj.optString("untimedTranslation").takeIf { it.isNotEmpty() },
                unisonOrigin = obj.unisonOrigin("unison"),
                wordByWordUnisonOrigin = obj.unisonOrigin("wordByWordUnison"),
            )
        }.filter { it.key.isNotBlank() && (it.lyricsTextFile.isNotBlank() || it.wordByWordFile.isNotBlank()) }
    }

    fun write(context: Context, entries: List<LyricsIndexEntry>): Boolean {
        val array = JSONArray()
        entries.sortedByDescending { it.updatedAt }.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("key", entry.key)
                    put("title", entry.title)
                    put("artist", entry.artist)
                    put("album", entry.album)
                    put("durationMs", entry.durationMs)
                    put("file", entry.lyricsTextFile)
                    if (entry.isUntimed) put("plainType", "text")
                    entry.untimedTranslation?.let { put("untimedTranslation", it) }
                    entry.unisonOrigin?.let { put("unison", it.toJson()) }
                    entry.wordByWordUnisonOrigin?.let { put("wordByWordUnison", it.toJson()) }
                    put(WORD_BY_WORD_FILE_JSON_FIELD, entry.wordByWordFile)
                    put("source", entry.provenance)
                    put("provider", entry.providerId)
                    put(WORD_BY_WORD_PROVIDER_JSON_FIELD, entry.wordByWordProviderId)
                    put("createdAt", entry.createdAt)
                    put("updatedAt", entry.updatedAt)
                    if (entry.matchedTitle.isNotBlank()) put("matchedTitle", entry.matchedTitle)
                    if (entry.matchedArtist.isNotBlank()) put("matchedArtist", entry.matchedArtist)
                    if (entry.matchedDurationMs > 0L) put("matchedDurationMs", entry.matchedDurationMs)
                },
            )
        }

        val text = array.toString(2)
        return runCatching {
            if (LyricsStoragePaths.getLyricsDirUri(context) != null) {
                val file = LyricsStoragePaths.indexDocumentFile(context, create = true) ?: return false
                context.contentResolver.openOutputStream(file.uri, "wt")
                    ?.bufferedWriter()
                    ?.use { it.write(text) }
                    ?: return false
                return true
            }

            File(LyricsStoragePaths.fallbackLyricsDir(context), INDEX_FILE_NAME).writeText(text)
            true
        }.getOrDefault(false)
    }

    fun captureRaw(context: Context): RawSnapshot {
        return if (LyricsStoragePaths.getLyricsDirUri(context) != null) {
            val file = LyricsStoragePaths.indexDocumentFile(context, create = false)
                ?: return RawSnapshot.Missing
            val bytes = runCatching {
                context.contentResolver.openInputStream(file.uri)
                    ?.use { it.readBytes() }
            }.getOrNull() ?: return RawSnapshot.Unreadable
            RawSnapshot.Present(bytes)
        } else {
            val file = File(LyricsStoragePaths.fallbackLyricsDir(context), INDEX_FILE_NAME)
            if (!file.exists()) return RawSnapshot.Missing
            runCatching<RawSnapshot> { RawSnapshot.Present(file.readBytes()) }
                .getOrDefault(RawSnapshot.Unreadable)
        }
    }

    fun restoreRaw(context: Context, snapshot: RawSnapshot): Boolean {
        return when (snapshot) {
            RawSnapshot.Unreadable -> false
            RawSnapshot.Missing -> deleteRaw(context)
            is RawSnapshot.Present -> writeRaw(context, snapshot.bytes)
        }
    }

    private fun writeRaw(context: Context, bytes: ByteArray): Boolean {
        return runCatching {
            if (LyricsStoragePaths.getLyricsDirUri(context) != null) {
                val file = LyricsStoragePaths.indexDocumentFile(context, create = true) ?: return false
                context.contentResolver.openOutputStream(file.uri, "wt")
                    ?.use { it.write(bytes) }
                    ?: return false
                return true
            }

            File(LyricsStoragePaths.fallbackLyricsDir(context), INDEX_FILE_NAME).writeBytes(bytes)
            true
        }.getOrDefault(false)
    }

    private fun deleteRaw(context: Context): Boolean {
        return if (LyricsStoragePaths.getLyricsDirUri(context) != null) {
            val file = LyricsStoragePaths.indexDocumentFile(context, create = false)
                ?: return true
            file.delete()
        } else {
            val file = File(LyricsStoragePaths.fallbackLyricsDir(context), INDEX_FILE_NAME)
            !file.exists() || file.delete()
        }
    }

    fun find(context: Context, title: String, artist: String, durationMs: Long): LyricsIndexEntry? =
        find(read(context), SongIdentity(title = title, artist = artist, durationMs = durationMs))

    fun find(entries: List<LyricsIndexEntry>, song: SongIdentity): LyricsIndexEntry? {
        val candidates = entries.filter { it.toSongIdentity().matchesRecording(song) }
        if (candidates.size <= 1) return candidates.singleOrNull()
        val key = song.storageKey()
        return candidates.singleOrNull { it.key == key }
            ?: candidates.singleOrNull { it.durationMs == song.durationMs }
    }

}

internal interface LyricsIndexIo {
    fun read(context: Context): List<LyricsIndexEntry>
    fun find(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
    ): LyricsIndexEntry?
    fun write(context: Context, entries: List<LyricsIndexEntry>): Boolean
    fun captureRaw(context: Context): LyricsIndexStore.RawSnapshot
    fun restoreRaw(context: Context, snapshot: LyricsIndexStore.RawSnapshot): Boolean
}

internal object AndroidLyricsIndexIo : LyricsIndexIo {
    override fun read(context: Context): List<LyricsIndexEntry> {
        return LyricsIndexStore.read(context)
    }

    override fun find(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
    ): LyricsIndexEntry? {
        return LyricsIndexStore.find(context, title, artist, durationMs)
    }

    override fun write(context: Context, entries: List<LyricsIndexEntry>): Boolean {
        return LyricsIndexStore.write(context, entries)
    }

    override fun captureRaw(context: Context): LyricsIndexStore.RawSnapshot {
        return LyricsIndexStore.captureRaw(context)
    }

    override fun restoreRaw(
        context: Context,
        snapshot: LyricsIndexStore.RawSnapshot,
    ): Boolean {
        return LyricsIndexStore.restoreRaw(context, snapshot)
    }
}
