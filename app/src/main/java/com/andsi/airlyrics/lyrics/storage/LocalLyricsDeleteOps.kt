package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.util.Log
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.storage.LyricsStorage.DeleteAllSavedLyricsResult
import com.andsi.airlyrics.lyrics.storage.LyricsStorage.DeleteLocalLyricsItemResult
import com.andsi.airlyrics.lyrics.storage.LyricsStorage.DeleteMode
import java.io.File
import java.nio.file.Files

internal object LocalLyricsDeleteOps {
    fun deleteLocalLyrics(
        context: Context,
        song: SongIdentity,
        mode: DeleteMode,
    ): DeleteLocalLyricsItemResult = delete(context) {
        val library = LyricsDeletionFiles(context)
        val index = readIndex(library)
        val entry = LyricsIndexStore.find(index.entries, song)
        val removedIndexed = entry != null && removeIndexed(library, index, entry, mode)
        if (mode != DeleteMode.WORD_BY_WORD) {
            val name = LyricsFileNaming.legacyPlainFileName(song.title, song.artist, song.durationMs)
            library.rootFiles.singleFileNamed(name, LyricsDeletionFile::name)?.let(::remove)
        }

        val cache = SpicyLyricsCache.forContext(context)
        val key = SpicyLyricsCache.key(song.title, song.artist, song.durationMs)
        val payload = cache.read(key)
        val cacheMode = if (payload?.wordByWordLines?.isNotEmpty() == true) DeleteMode.WORD_BY_WORD else DeleteMode.PLAIN
        val removedCache = if (mode == DeleteMode.ALL || (payload != null && mode == cacheMode)) {
            removeCached(cache, key)
        } else false

        finish(song).also { result ->
            if (result is DeleteLocalLyricsItemResult.Deleted) {
                if (removedIndexed && removesPlain(entry, mode)) {
                    ManualLyricsSelectionStore.forget(context, song, entry.key)
                }
                if (removedCache) {
                    ManualLyricsSelectionStore.forget(context, song, SpicyLyricsCache.PREFIX + key)
                }
            }
        }
    }

    fun deleteLocalLyricsItem(
        context: Context,
        item: LyricsStorage.LocalLyricsItem,
    ): DeleteLocalLyricsItemResult = delete(context) {
        val song = item.title.takeIf { it.isNotBlank() }?.let {
            SongIdentity(it, item.artist, item.album, item.durationMs)
        }
        when {
            item.indexKey.startsWith(SpicyLyricsCache.PREFIX) ->
                removeCached(SpicyLyricsCache.forContext(context), item.indexKey.removePrefix(SpicyLyricsCache.PREFIX))
            item.indexKey.isNotBlank() -> {
                val library = LyricsDeletionFiles(context)
                val index = readIndex(library)
                val entry = index.entries.singleOrNull { it.key == item.indexKey }
                    ?: return@delete DeleteLocalLyricsItemResult.NotFound
                removeIndexed(library, index, entry, DeleteMode.ALL)
                return@delete finish(entry.toSongIdentity())
            }
            LyricsFileNaming.isSafeLyricsTextBaseName(item.name) ->
                LyricsDeletionFiles(context).rootFiles.singleFileNamed(item.name, LyricsDeletionFile::name)?.let(::remove)
        }
        finish(song)
    }

    fun deleteAllSavedLyrics(context: Context): DeleteAllSavedLyricsResult {
        val result = delete(context) {
            val library = LyricsDeletionFiles(context)
            val index = readIndex(library)
            if (index.entries.isNotEmpty()) updateIndex(index, emptyList())

            val indexedNames = index.entries.flatMap { listOf(it.lyricsTextFile, it.wordByWordFile) }
                .filter { it.isNotBlank() }.mapTo(mutableSetOf(), LyricsFileNaming::baseName)
            val managed = library.managedFiles.filter { LyricsFileNaming.isManagedLyricsCandidate(it.name, indexedNames) }
            val legacy = library.rootFiles.filter { LyricsFileNaming.isLegacyPlainLyricsFile(it.name) }
            check(managed.distinctBy { it.name }.size == managed.size)
            check(legacy.distinctBy { it.name }.size == legacy.size)
            managed.forEach(::remove)
            legacy.forEach(::remove)
            val cache = SpicyLyricsCache.forContext(context)
            cache.keys().forEach { removeCached(cache, it) }
            finish(null)
        }
        return when (result) {
            is DeleteLocalLyricsItemResult.Deleted -> DeleteAllSavedLyricsResult.DELETED
            DeleteLocalLyricsItemResult.NotFound -> DeleteAllSavedLyricsResult.NOTHING_TO_DELETE
            DeleteLocalLyricsItemResult.Failed -> DeleteAllSavedLyricsResult.FAILED
        }
    }

    private fun removesPlain(entry: LyricsIndexEntry, mode: DeleteMode): Boolean {
        val generatedPlain = entry.provenance == LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK
        return when (mode) {
            DeleteMode.ALL -> true
            DeleteMode.PLAIN -> !generatedPlain
            DeleteMode.WORD_BY_WORD -> generatedPlain
        }
    }

    private data class Index(val raw: LyricsIndexStore.RawSnapshot, val entries: List<LyricsIndexEntry>)

    private fun readIndex(library: LyricsDeletionFiles): Index {
        val bytes = library.rootFiles.singleFileNamed(INDEX_FILE_NAME, LyricsDeletionFile::name)
            ?.openOriginal?.invoke()?.use { it.readBytes() }
        return if (bytes == null) Index(LyricsIndexStore.RawSnapshot.Missing, emptyList())
        else Index(LyricsIndexStore.RawSnapshot.Present(bytes), LyricsIndexStore.decode(bytes.toString(Charsets.UTF_8)))
    }

    private fun Deletion.removeIndexed(
        library: LyricsDeletionFiles,
        index: Index,
        entry: LyricsIndexEntry,
        mode: DeleteMode,
    ): Boolean {
        val removePlain = removesPlain(entry, mode)
        val removeWords = mode != DeleteMode.PLAIN
        val paths = listOfNotNull(
            entry.lyricsTextFile.takeIf { removePlain && it.isNotBlank() },
            entry.wordByWordFile.takeIf { removeWords && it.isNotBlank() },
        ).map(LyricsFileNaming::baseName).distinct()
        if (paths.isEmpty()) return false
        val retained = entry.copy(
            lyricsTextFile = if (removePlain) "" else entry.lyricsTextFile,
            wordByWordFile = if (removeWords) "" else entry.wordByWordFile,
            unisonOrigin = if (removePlain) null else entry.unisonOrigin,
            wordByWordUnisonOrigin = if (removeWords) null else entry.wordByWordUnisonOrigin,
            updatedAt = System.currentTimeMillis(),
        ).takeIf { it.lyricsTextFile.isNotBlank() || it.wordByWordFile.isNotBlank() }
        val updated = index.entries.mapNotNull { if (it.key == entry.key) retained else it }
        updateIndex(index, updated)
        paths.filterNot { path ->
            updated.any {
                (LyricsFileNaming.baseName(it.lyricsTextFile) == path) ||
                    (LyricsFileNaming.baseName(it.wordByWordFile) == path)
            }
        }.forEach { path ->
            library.managedFiles.singleFileNamed(path, LyricsDeletionFile::name)?.let(::remove)
        }
        return true
    }

    private fun delete(context: Context, prepare: Deletion.() -> DeleteLocalLyricsItemResult): DeleteLocalLyricsItemResult {
        val deletion = Deletion(context)
        return try {
            deletion.prepare()
        } catch (error: Exception) {
            Log.w(TAG, "Unable to prepare lyrics deletion", error)
            DeleteLocalLyricsItemResult.Failed
        } finally {
            deletion.cleanUp()
        }
    }

    private class Deletion(private val context: Context) {
        private data class Change(val apply: () -> Unit, val restore: () -> Unit)

        private val changes = mutableListOf<Change>()
        private val files = mutableListOf<LyricsDeletionFile>()
        private var backups: File? = null
        private var keepBackups = false

        private fun backup(): File {
            val directory = backups ?: Files.createTempDirectory(context.cacheDir.toPath(), "lyrics-delete-")
                .toFile().also { backups = it }
            return File.createTempFile("file-", ".bak", directory)
        }

        fun updateIndex(index: Index, updated: List<LyricsIndexEntry>) {
            changes += Change(
                apply = {
                    check(LyricsIndexStore.write(context, updated))
                    val written = LyricsIndexStore.captureRaw(context) as LyricsIndexStore.RawSnapshot.Present
                    val writtenEntries = LyricsIndexStore.decode(written.bytes.toString(Charsets.UTF_8))
                    check(writtenEntries == updated.sortedByDescending { it.updatedAt })
                },
                restore = {
                    if (!indexMatches(index.raw)) {
                        check(LyricsIndexStore.restoreRaw(context, index.raw))
                        check(indexMatches(index.raw))
                    }
                },
            )
        }

        private fun indexMatches(before: LyricsIndexStore.RawSnapshot): Boolean {
            val actual = LyricsIndexStore.captureRaw(context)
            return when (before) {
                LyricsIndexStore.RawSnapshot.Missing -> actual is LyricsIndexStore.RawSnapshot.Missing
                LyricsIndexStore.RawSnapshot.Unreadable -> false
                is LyricsIndexStore.RawSnapshot.Present ->
                    actual is LyricsIndexStore.RawSnapshot.Present && actual.bytes.contentEquals(before.bytes)
            }
        }

        fun remove(file: LyricsDeletionFile) {
            val saved = backup()
            file.capture(saved)
            files += file
            changes += Change(apply = file::delete, restore = { file.restore(saved) })
        }

        fun removeCached(cache: SpicyLyricsCache, key: String): Boolean {
            val bytes = cache.snapshot(key) ?: return false
            val saved = backup().apply { writeBytes(bytes) }
            changes += Change(apply = { cache.restore(key, null) }, restore = { cache.restore(key, saved.readBytes()) })
            return true
        }

        fun finish(song: SongIdentity?): DeleteLocalLyricsItemResult {
            if (changes.isEmpty()) return DeleteLocalLyricsItemResult.NotFound
            val attempted = mutableListOf<Change>()
            return try {
                for (change in changes) {
                    attempted += change
                    change.apply()
                }
                for (group in files.groupBy(LyricsDeletionFile::directory).values) {
                    val remaining = group.first().listNames()
                    check(group.none { it.name in remaining }) { "A lyrics file still exists after deletion" }
                }
                DeleteLocalLyricsItemResult.Deleted(song)
            } catch (error: Exception) {
                // A provider can fail after a write or delete took effect, so undo that step too.
                for (change in attempted.asReversed()) {
                    runCatching(change.restore).onFailure { failure ->
                        keepBackups = true
                        error.addSuppressed(failure)
                    }
                }
                if (keepBackups) LyricsStorage.markContentChanged()
                Log.w(TAG, "Unable to complete lyrics deletion", error)
                DeleteLocalLyricsItemResult.Failed
            }
        }

        fun cleanUp() {
            if (!keepBackups) backups?.deleteRecursively()
        }
    }

    private const val TAG = "LocalLyricsDeleteOps"
}
