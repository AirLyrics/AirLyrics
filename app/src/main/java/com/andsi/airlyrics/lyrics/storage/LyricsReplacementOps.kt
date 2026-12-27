package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.importer.BatchLyricsDocument

internal val BatchLyricsDocument.isEmptyPlainEdit: Boolean
    get() = lineLrc.isEmpty() && words.isEmpty() && !isUntimed && metadata.isEmpty()

internal object LyricsReplacementOps {
    enum class Result { SAVED, STALE, FAILED, ROLLBACK_FAILED }

    fun saveEdit(
        context: Context,
        item: LyricsStorage.LocalLyricsItem,
        document: BatchLyricsDocument,
    ): LyricsStorage.LocalLyricsUpdateResult {
        if (item.indexKey.isBlank() && document.isEmptyPlainEdit) {
            return LyricsStorage.withStorageLock {
                val saved = LyricsFileStore.writeRootPlainLyricsFileByName(context, item.name, "")
                if (saved) LyricsStorage.markContentChanged()
                LyricsStorage.LocalLyricsUpdateResult(saved)
            }
        }
        if (item.indexKey.startsWith(SpicyLyricsCache.PREFIX)) {
            val key = item.indexKey.removePrefix(SpicyLyricsCache.PREFIX)
            return SpicyLyricsCache.forContext(context).replaceEdit(key, document)
        }
        return LyricsStorage.LocalLyricsUpdateResult(replace(context, item, document, editing = true) == Result.SAVED)
    }

    fun replace(
        context: Context,
        item: LyricsStorage.LocalLyricsItem,
        document: BatchLyricsDocument,
        io: ManagedLyricsIo = AndroidManagedLyricsIo,
        indexIo: LyricsIndexIo = AndroidLyricsIndexIo,
        editing: Boolean = false,
    ): Result = LyricsStorage.withStorageLock {
        if (item.indexKey.isBlank() || item.title.isBlank()) return@withStorageLock Result.FAILED
        if (document.lineLrc.isBlank() && !(editing && document.isEmptyPlainEdit)) return@withStorageLock Result.FAILED
        val current = LyricsStorage.itemsForKey(context, item.indexKey).singleOrNull()
        if (current != item) return@withStorageLock Result.STALE
        val song = SongIdentity(item.title, item.artist, item.album, item.durationMs)
        val entries = indexIo.read(context)
        val isCache = item.indexKey.startsWith(SpicyLyricsCache.PREFIX)
        val key = if (isCache) song.storageKey() else item.indexKey
        val existing = entries.singleOrNull { it.key == key }
        if (!isCache && existing == null) return@withStorageLock Result.STALE
        val plainPath = existing?.lyricsTextFile?.takeIf { it.isNotBlank() && existing.isUntimed == document.isUntimed }
            ?: LyricsFileNaming.managedRelativePath(LyricsFileNaming.managedLyricsTextFileName(song, document.isUntimed))
        val obsolete = existing?.lyricsTextFile?.takeIf { it.isNotBlank() && it != plainPath }
        val wordPath = existing?.wordByWordFile?.takeIf { it.isNotBlank() }
            ?: LyricsFileNaming.managedRelativePath(LyricsFileNaming.managedWordByWordFileName(song))
        // Never overwrite a path owned by another entry, including truncated-key collisions.
        fun ownsPath(path: String) = path == plainPath || path == wordPath
        if (entries.any { it.key != key && (ownsPath(it.lyricsTextFile) || ownsPath(it.wordByWordFile)) }) {
            return@withStorageLock Result.FAILED
        }
        val indexSnapshot = indexIo.captureRaw(context)
        if (indexSnapshot is LyricsIndexStore.RawSnapshot.Unreadable) return@withStorageLock Result.FAILED
        val snapshots = linkedMapOf<String, String?>()
        for (path in listOfNotNull(plainPath, wordPath, obsolete).distinct()) {
            snapshots[path] = if (io.exists(context, path)) io.read(context, path) ?: return@withStorageLock Result.FAILED else null
        }
        fun rollback(): Result {
            val filesRestored = snapshots.map { (path, content) ->
                runCatching {
                    if (content == null) !io.exists(context, path) || io.delete(context, path)
                    else io.write(context, path.substringAfterLast('/'), content)
                }.getOrDefault(false)
            }.all { it }
            val indexRestored = runCatching { indexIo.restoreRaw(context, indexSnapshot) }.getOrDefault(false)
            if (!filesRestored || !indexRestored) LyricsStorage.markContentChanged()
            return if (filesRestored && indexRestored) Result.FAILED else Result.ROLLBACK_FAILED
        }
        val now = System.currentTimeMillis()
        val edited = existing.takeIf { editing }
        val origin = if (item.hasWordByWordLyrics) edited?.wordByWordUnisonOrigin else edited?.unisonOrigin
        val replacement = LyricsIndexEntry(
            key, song.title, song.artist, song.album, song.durationMs,
            lyricsTextFile = plainPath,
            wordByWordFile = if (document.words.isEmpty()) "" else wordPath,
            provenance = when {
                document.words.isNotEmpty() -> LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK
                editing -> LyricsStorage.PROVENANCE_MANUAL_EDIT
                else -> LyricsStorage.PROVENANCE_MANUAL_IMPORT
            },
            providerId = "local",
            wordByWordProviderId = if (document.words.isEmpty()) "" else "local",
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            isUntimed = document.isUntimed,
            matchedTitle = edited?.matchedTitle.orEmpty(),
            matchedArtist = edited?.matchedArtist.orEmpty(),
            matchedDurationMs = edited?.matchedDurationMs ?: 0L,
            unisonOrigin = origin,
            wordByWordUnisonOrigin = origin.takeIf { document.words.isNotEmpty() },
        )
        val saved = runCatching {
            check(io.write(context, plainPath.substringAfterLast('/'), document.lineLrc))
            if (document.words.isNotEmpty()) {
                check(io.write(context, wordPath.substringAfterLast('/'), WordByWordLyricsJsonCodec.wordByWordLinesToJson(document.words, document.metadata)))
            } else if (io.exists(context, wordPath)) {
                check(io.delete(context, wordPath))
            }
            check(indexIo.write(context, entries.filterNot { it.key == key } + replacement))
            if (obsolete != null && io.exists(context, obsolete)) check(io.delete(context, obsolete))
        }.isSuccess
        if (!saved) return@withStorageLock rollback()
        if (editing) {
            ManualLyricsSelectionStore.forget(context, song, item.indexKey)
        } else {
            // Imported lyrics are durable local content, independent of the online cache lifetime.
            ManualLyricsSelectionStore.forget(context, song)
            val cache = SpicyLyricsCache.forContext(context)
            cache.delete(SpicyLyricsCache.key(song.title, song.artist, song.durationMs))
            if (isCache) cache.delete(item.indexKey.removePrefix(SpicyLyricsCache.PREFIX))
        }
        LyricsStorage.markContentChanged()
        Result.SAVED
    }
}
