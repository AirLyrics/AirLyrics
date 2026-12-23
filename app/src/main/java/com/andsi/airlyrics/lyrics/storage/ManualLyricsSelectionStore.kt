package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.lyrics.parser.LrcParser
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal object ManualLyricsSelectionStore {
    internal var beforeCommitStep: ((String) -> Unit)? = null

    private fun digest(text: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    data class Selection(val result: LyricsProviderResult, val info: LyricsStorage.StoredLyricsTextInfo)

    data class CommitResult(val lyrics: LyricsProviderResult, val saved: Boolean)

    private fun file(context: Context, song: SongIdentity) = AtomicFile(
        File(File(context.noBackupFilesDir, "lyrics-selections"), song.copy(durationMs = 0L).storageKey() + ".json"),
    )

    private fun snapshot(file: AtomicFile): ByteArray? =
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) file.readFully() else null

    private fun write(file: AtomicFile, bytes: ByteArray?) {
        if (bytes == null) {
            file.delete()
            check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) { "Selection delete failed" }
            return
        }
        check(file.baseFile.parentFile!!.let { it.isDirectory || it.mkdirs() })
        val stream = file.startWrite()
        try { stream.write(bytes); file.finishWrite(stream) }
        catch (error: Exception) { file.failWrite(stream); throw error }
        check(file.readFully().contentEquals(bytes)) { "Selection write failed" }
    }

    private fun selections(bytes: ByteArray?): List<JSONObject> {
        if (bytes == null) return emptyList()
        return runCatching {
            when (val stored = JSONTokener(String(bytes, Charsets.UTF_8)).nextValue()) {
                is JSONObject -> listOf(stored)
                is JSONArray -> (0 until stored.length()).mapNotNull(stored::optJSONObject)
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    private fun writeSelections(file: AtomicFile, records: List<JSONObject>) {
        val text = when (records.size) {
            0 -> null
            1 -> records.single().toString()
            else -> JSONArray(records).toString()
        }
        write(file, text?.toByteArray(Charsets.UTF_8))
    }

    private fun JSONObject.itemKey(): String =
        if (optString("kind") == "spicy") SpicyLyricsCache.PREFIX + optString("key") else optString("key")

    private fun itemKeys(song: SongIdentity, localKey: String?): Set<String> = setOfNotNull(
        localKey?.takeIf { it.isNotBlank() },
        SpicyLyricsCache.PREFIX + SpicyLyricsCache.key(song.title, song.artist, song.durationMs),
    )

    fun read(context: Context, song: SongIdentity): Selection? = LyricsStorage.withStorageLock {
        val records = selections(runCatching { snapshot(file(context, song)) }.getOrNull())
        if (records.isEmpty()) return@withStorageLock null
        val local = LyricsTextStorageOps.readLyricsTextInfo(context, song.title, song.artist, song.durationMs)
        val keys = itemKeys(song, local?.indexKey)
        val scope = LyricsStoragePaths.selectionScope(context)
        val doc = records.lastOrNull { it.optString("directory") == scope && it.itemKey() in keys }
            ?: return@withStorageLock null
        runCatching {
            if (local != null && local.provenance in setOf(LyricsStorage.PROVENANCE_MANUAL_IMPORT, LyricsStorage.PROVENANCE_MANUAL_EDIT, LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK)
                && local.updatedAt > doc.getLong("selectedAt")) return@runCatching null
            if (doc.getString("kind") == "spicy") {
                val cache = SpicyLyricsCache.forContext(context)
                val key = doc.getString("key")
                val result = cache.read(key) ?: return@runCatching null
                val item = cache.item(key) ?: return@runCatching null
                val info = LyricsStorage.StoredLyricsTextInfo(
                    item.title, item.artist, item.durationMs,
                    item.name, item.provenance, item.providerId, item.modifiedTimeMillis, item.indexKey, item.album, isUntimed = item.isUntimed,
                )
                Selection(result.copy(manualLocal = true, selectedManually = true), info)
            } else {
                if (local == null || local.indexKey != doc.getString("key") || local.providerId != doc.getString("provider")) return@runCatching null
                val lyricsText = LyricsTextStorageOps.readLyricsText(context, song.title, song.artist, song.durationMs) ?: return@runCatching null
                val entry = LyricsIndexStore.find(context, song.title, song.artist, song.durationMs)
                // Legacy selections lack a binding between their text and word file. Provider
                // and song identity alone cannot prove ownership, so keep their lyricsText lyrics.
                val ref = if (local.isUntimed) null else doc.optJSONObject("words")
                val json = if (ref != null && entry != null &&
                    entry.key == ref.optString("key") && entry.wordByWordFile == ref.optString("path") &&
                    entry.wordByWordProviderId == ref.optString("provider") &&
                    entry.wordByWordUnisonOrigin == local.unisonOrigin &&
                    digest(lyricsText) == ref.optString("plainDigest")) {
                    LyricsFileStore.readManagedLyrics(context, entry.wordByWordFile)
                        ?.takeIf { digest(it) == ref.optString("digest") }
                } else null
                val payload = json?.let { JSONObject(it) }
                Selection(
                    LyricsProviderResult(
                        "local", "Local lyrics", if (local.isUntimed) "" else payload?.optString("originalLrc") ?: lyricsText,
                        translatedLrc = payload?.optString("translatedLrc")?.takeIf { it.isNotEmpty() },
                        wordByWordLines = json?.let { WordByWordLyricsJsonCodec.parseWordByWordLinesJson(it) }.orEmpty(),
                        matchedTitle = song.title, matchedArtist = song.artist, matchedAlbum = song.album,
                        matchedDurationMs = song.durationMs, manualLocal = true, selectedManually = true,
                        untimedLyrics = if (local.isUntimed) com.andsi.airlyrics.lyrics.UntimedLyrics(lyricsText, local.untimedTranslation) else null,
                        unisonOrigin = local.unisonOrigin,
                    ), local,
                )
            }
        }.getOrNull()
    }

    fun forget(context: Context, song: SongIdentity, itemKey: String? = null) = LyricsStorage.withStorageLock {
        val selectionFile = file(context, song)
        val records = selections(runCatching { snapshot(selectionFile) }.getOrNull())
        if (records.isEmpty()) return@withStorageLock
        val keys = if (itemKey != null) setOf(itemKey) else {
            val entry = LyricsIndexStore.find(context, song.title, song.artist, song.durationMs)
            itemKeys(song, entry?.key)
        }
        val scope = LyricsStoragePaths.selectionScope(context)
        val retained = records.filterNot { it.optString("directory") == scope && it.itemKey() in keys }
        if (retained.size != records.size) {
            runCatching { writeSelections(selectionFile, retained) }
                .onFailure { Log.w("ManualLyricsSelectionStore", "Could not remove lyrics selection", it) }
        }
    }

    /** Called only while the coordinator holds the winning request's commit lease. */
    fun commit(
        context: Context,
        song: SongIdentity,
        mode: LyricsSearchMode,
        result: LyricsProviderResult,
        manual: Boolean,
        saveLyricsText: Boolean,
    ): CommitResult = LyricsStorage.withStorageLock {
        val cacheKey = result.access?.cacheKey
        if (!manual && cacheKey == null && (!saveLyricsText ||
                LyricsStorage.hasWordByWordLyrics(context, song.title, song.artist, song.durationMs))) {
            return@withStorageLock CommitResult(result, saved = false)
        }
        val pending = result.pendingSpicyLyrics
        val cache = SpicyLyricsCache.forContext(context)
        if (!manual && cacheKey != null && pending == null) {
            val cached = checkNotNull(cache.read(cacheKey)) { "Cached lyrics expired before save" }
            return@withStorageLock CommitResult(cached, saved = false)
        }
        val selectionFile = file(context, song)
        val previousSelection = if (manual) snapshot(selectionFile) else null
        val doc = JSONObject().put("directory", LyricsStoragePaths.selectionScope(context))
            .put("mode", mode.name).put("selectedAt", System.currentTimeMillis())
        val previousCache = if (cacheKey != null && pending != null) cache.snapshot(cacheKey) else null
        val fileName = LyricsFileNaming.managedLyricsTextFileName(song, result.isUntimed)
        val relativeFile = LyricsFileNaming.managedRelativePath(fileName)
        val index = if (cacheKey == null) LyricsIndexStore.captureRaw(context) else null
        check(index !is LyricsIndexStore.RawSnapshot.Unreadable) { "Cannot snapshot lyrics index" }
        val oldPlain = if (cacheKey == null) LyricsFileStore.readManagedLyrics(context, relativeFile) else null
        check(cacheKey != null || oldPlain != null || !LyricsFileStore.managedLyricsExists(context, relativeFile)) { "Cannot snapshot lyrics file" }
        val previousEntry = if (manual || cacheKey == null) {
            LyricsIndexStore.find(context, song.title, song.artist, song.durationMs)
        } else null
        val oldPath = if (cacheKey == null) {
            previousEntry?.lyricsTextFile?.takeIf { it.isNotBlank() && it != relativeFile }
        } else null
        val oldOther = oldPath?.let { LyricsFileStore.readManagedLyrics(context, it) }
        check(oldPath == null || oldOther != null || !LyricsFileStore.managedLyricsExists(context, oldPath)) { "Cannot snapshot previous lyrics" }
        val wordFileName = LyricsFileNaming.managedWordByWordFileName(song)
        val wordPath = LyricsFileNaming.managedRelativePath(wordFileName)
        val oldWords = if (cacheKey == null) LyricsFileStore.readManagedLyrics(context, wordPath) else null
        check(cacheKey != null || oldWords != null || !LyricsFileStore.managedLyricsExists(context, wordPath)) { "Cannot snapshot word lyrics" }
        try {
            val saved = if (cacheKey != null) {
                val savedResult = if (pending != null) {
                    checkNotNull(
                        cache.save(
                            cacheKey, song.title, song.artist, song.album, song.durationMs,
                            pending.raw, pending.searchKey, pending.fetchedAtMs,
                        ),
                    )
                } else checkNotNull(cache.read(cacheKey)) { "Cached lyrics expired before save" }
                doc.put("kind", "spicy").put("key", cacheKey)
                savedResult
            } else {
                check(
                    LyricsTextStorageOps.saveLyricsText(
                        context, song.title, song.artist, song.durationMs,
                        result.storageText,
                        song.album, LyricsStorage.PROVENANCE_DOWNLOADED, result.providerId, overwrite = true,
                        isUntimed = result.isUntimed, untimedTranslation = result.untimedLyrics?.translatedText,
                        unisonOrigin = result.unisonOrigin,
                    ),
                ) { "Lyrics save failed" }
                if (result.wordByWordLines.isNotEmpty()) {
                    val json = JSONObject().put("lines", org.json.JSONArray(WordByWordLyricsJsonCodec.wordByWordLinesToJson(result.wordByWordLines)))
                        .put("originalLrc", result.lineLrc).put("translatedLrc", result.translatedLrc.orEmpty()).toString()
                    beforeCommitStep?.invoke("wordFile")
                    check(LyricsFileStore.writeManagedLyrics(context, wordFileName, json)) { "Word lyrics save failed" }
                    val entries = LyricsIndexStore.read(context).map { entry ->
                        if (entry.key == song.storageKey()) entry.copy(
                            wordByWordFile = wordPath,
                            wordByWordProviderId = result.providerId,
                            wordByWordUnisonOrigin = result.unisonOrigin,
                        ) else entry
                    }
                    beforeCommitStep?.invoke("wordIndex")
                    check(LyricsIndexStore.write(context, entries)) { "Word lyrics index save failed" }
                    doc.put(
                        "words", JSONObject().put("key", song.storageKey()).put("path", wordPath)
                        .put("provider", result.providerId).put("digest", digest(json))
                        .put("plainDigest", digest(LrcParser.mergeOriginalAndTranslationForStorage(result.lineLrc, result.translatedLrc))),
                    )
                }
                val info = checkNotNull(LyricsTextStorageOps.readLyricsTextInfo(context, song.title, song.artist, song.durationMs))
                doc.put("kind", "plain").put("key", info.indexKey).put("provider", info.providerId)
                result
            }
            if (manual) {
                val keys = itemKeys(song, previousEntry?.key) + doc.itemKey()
                val scope = doc.getString("directory")
                val retained = selections(previousSelection).filterNot {
                    it.optString("directory") == scope && it.itemKey() in keys
                }
                beforeCommitStep?.invoke("selection")
                writeSelections(selectionFile, retained + doc)
            }
            LyricsStorage.markContentChanged()
            CommitResult(
                saved.copy(pendingSpicyLyrics = null, manualLocal = manual || saved.manualLocal, selectedManually = manual),
                saved = true,
            )
        } catch (error: Exception) {
            fun restore(block: () -> Unit) {
                runCatching(block).exceptionOrNull()?.let(error::addSuppressed)
            }
            if (cacheKey != null && pending != null) restore { cache.restore(cacheKey, previousCache) }
            if (index != null) {
                restore {
                    if (oldPlain == null) {
                        if (LyricsFileStore.managedLyricsExists(context, relativeFile))
                            check(LyricsFileStore.deleteManagedLyrics(context, relativeFile))
                    } else check(LyricsFileStore.writeManagedLyrics(context, fileName, oldPlain))
                }
                restore {
                    if (oldWords == null) {
                        if (LyricsFileStore.managedLyricsExists(context, wordPath))
                            check(LyricsFileStore.deleteManagedLyrics(context, wordPath))
                    } else check(LyricsFileStore.writeManagedLyrics(context, wordFileName, oldWords))
                }
                if (oldPath != null && oldOther != null) restore {
                    check(LyricsFileStore.writeManagedLyrics(context, oldPath.substringAfterLast('/'), oldOther))
                }
                restore { check(LyricsIndexStore.restoreRaw(context, index)) }
            }
            if (manual) restore { write(selectionFile, previousSelection) }
            if (error.suppressed.isNotEmpty()) LyricsStorage.markContentChanged()
            throw error
        }
    }
}
