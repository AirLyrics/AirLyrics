package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import com.andsi.airlyrics.core.model.SongIdentity

internal object LocalLyricsDeleteOps {
    fun deleteLocalLyricsItem(
        context: Context,
        item: LyricsStorage.LocalLyricsItem
    ): LyricsStorage.DeleteLocalLyricsItemResult {
        return if (item.indexKey.isNotBlank()) {
            deleteIndexedLyricsItem(context, item.indexKey)
        } else {
            deleteRootLyricsItem(context, item)
        }
    }

    private fun deleteIndexedLyricsItem(
        context: Context,
        indexKey: String
    ): LyricsStorage.DeleteLocalLyricsItemResult {
        val entries = LyricsIndexStore.read(context)
        val entry = entries.singleOrNull { it.key == indexKey }
            ?: return LyricsStorage.DeleteLocalLyricsItemResult.NotFound
        return deleteIndexedLyrics(context, entries, entry, LyricsStorage.DeleteMode.ALL)
    }

    private fun deleteIndexedLyrics(
        context: Context,
        entries: List<LyricsIndexEntry>,
        entry: LyricsIndexEntry,
        mode: LyricsStorage.DeleteMode,
    ): LyricsStorage.DeleteLocalLyricsItemResult {
        val generatedPlain = entry.provenance == LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK
        val removePlain = when (mode) {
            LyricsStorage.DeleteMode.ALL -> true
            LyricsStorage.DeleteMode.PLAIN -> !generatedPlain
            LyricsStorage.DeleteMode.WORD_BY_WORD -> generatedPlain
        }
        val removeWords = mode != LyricsStorage.DeleteMode.PLAIN
        val paths = listOfNotNull(
            entry.lyricsTextFile.takeIf { removePlain && it.isNotBlank() },
            entry.wordByWordFile.takeIf { removeWords && it.isNotBlank() },
        ).distinct()
        if (paths.isEmpty()) return LyricsStorage.DeleteLocalLyricsItemResult.NotFound

        val retained = entry.copy(
            lyricsTextFile = if (removePlain) "" else entry.lyricsTextFile,
            wordByWordFile = if (removeWords) "" else entry.wordByWordFile,
            unisonOrigin = if (removePlain) null else entry.unisonOrigin,
            wordByWordUnisonOrigin = if (removeWords) null else entry.wordByWordUnisonOrigin,
            updatedAt = System.currentTimeMillis(),
        ).takeIf { it.lyricsTextFile.isNotBlank() || it.wordByWordFile.isNotBlank() }
        val updatedEntries = entries.mapNotNull { if (it.key == entry.key) retained else it }
        val rawIndex = LyricsIndexStore.captureRaw(context)
        if (rawIndex is LyricsIndexStore.RawSnapshot.Unreadable) {
            return LyricsStorage.DeleteLocalLyricsItemResult.Failed
        }

        val fileSnapshots = paths
            .filterNot { path ->
                updatedEntries.any { (it.lyricsTextFile == path) || (it.wordByWordFile == path) }
            }
            .map { relativeFile ->
                ManagedFileSnapshot.capture(context, relativeFile)
                    ?: return LyricsStorage.DeleteLocalLyricsItemResult.Failed
            }

        // Update the index before deleting files so an interrupted delete leaves no broken entry.
        if (!LyricsIndexStore.write(context, updatedEntries)) {
            LyricsIndexStore.restoreRaw(context, rawIndex)
            return LyricsStorage.DeleteLocalLyricsItemResult.Failed
        }

        val filesDeleted = fileSnapshots.all { it.delete(context) }
        if (!filesDeleted) {
            val filesRestored = fileSnapshots.map { it.restore(context) }.all { it }
            if (filesRestored) {
                LyricsIndexStore.restoreRaw(context, rawIndex)
            }
            return LyricsStorage.DeleteLocalLyricsItemResult.Failed
        }

        return LyricsStorage.DeleteLocalLyricsItemResult.Deleted(entry.toSongIdentity())
    }

    private sealed class ManagedFileSnapshot {
        object Missing : ManagedFileSnapshot()

        data class Present(
            val relativeFile: String,
            val content: String
        ) : ManagedFileSnapshot()

        fun delete(context: Context): Boolean {
            return when (this) {
                is Missing -> true
                is Present -> {
                    !LyricsFileStore.managedLyricsExists(context, relativeFile) ||
                        LyricsFileStore.deleteManagedLyrics(context, relativeFile)
                }
            }
        }

        fun restore(context: Context): Boolean {
            return when (this) {
                is Missing -> true
                is Present -> {
                    LyricsFileStore.managedLyricsExists(context, relativeFile) ||
                        LyricsFileStore.writeManagedLyrics(
                            context = context,
                            fileName = relativeFile.substringAfterLast('/'),
                            lyrics = content
                        )
                }
            }
        }

        companion object {
            fun capture(context: Context, relativeFile: String): ManagedFileSnapshot? {
                if (!LyricsFileStore.managedLyricsExists(context, relativeFile)) {
                    return Missing
                }
                val content = LyricsFileStore.readManagedLyrics(context, relativeFile) ?: return null
                return Present(relativeFile, content)
            }
        }
    }

    private fun deleteRootLyricsItem(
        context: Context,
        item: LyricsStorage.LocalLyricsItem
    ): LyricsStorage.DeleteLocalLyricsItemResult {
        if (!LyricsFileNaming.isSafeLyricsTextBaseName(item.name)) {
            return LyricsStorage.DeleteLocalLyricsItemResult.NotFound
        }
        if (!LyricsFileStore.legacyPlainLyricsExists(context, item.name)) {
            return LyricsStorage.DeleteLocalLyricsItemResult.NotFound
        }
        if (!LyricsFileStore.deleteLegacyPlainLyrics(context, item.name)) {
            return LyricsStorage.DeleteLocalLyricsItemResult.Failed
        }

        val target = item.title.takeIf { it.isNotBlank() }?.let { title ->
            SongIdentity(
                title = title,
                artist = item.artist,
                album = item.album,
                durationMs = item.durationMs
            )
        }
        return LyricsStorage.DeleteLocalLyricsItemResult.Deleted(target)
    }

    fun deleteAllSavedLyrics(context: Context): LyricsStorage.DeleteAllSavedLyricsResult {
        val entries = LyricsIndexStore.read(context)
        val indexedFiles = entries.flatMap { entry ->
            listOf(entry.lyricsTextFile, entry.wordByWordFile)
        }
        val fileResult = LyricsFileStore.deleteAllSavedLyricsFiles(context, indexedFiles)
        val hadSavedLyrics = entries.isNotEmpty() || fileResult.foundAny

        if (!fileResult.deletedAll) {
            return LyricsStorage.DeleteAllSavedLyricsResult.FAILED
        }
        if (entries.isNotEmpty() && !LyricsIndexStore.write(context, emptyList())) {
            return LyricsStorage.DeleteAllSavedLyricsResult.FAILED
        }

        return if (hadSavedLyrics) {
            LyricsStorage.DeleteAllSavedLyricsResult.DELETED
        } else {
            LyricsStorage.DeleteAllSavedLyricsResult.NOTHING_TO_DELETE
        }
    }

    fun deleteLocalLyrics(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        mode: LyricsStorage.DeleteMode
    ): Boolean {
        val entries = LyricsIndexStore.read(context)
        val song = SongIdentity(title = title, artist = artist, durationMs = durationMs)
        val entry = LyricsIndexStore.find(entries, song)
        val deleted = entry?.let { deleteIndexedLyrics(context, entries, it, mode) }
        if (deleted is LyricsStorage.DeleteLocalLyricsItemResult.Failed) return false
        if (deleted is LyricsStorage.DeleteLocalLyricsItemResult.Deleted &&
            (mode != LyricsStorage.DeleteMode.WORD_BY_WORD ||
                entry.provenance == LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK)) {
            ManualLyricsSelectionStore.forget(context, song, entry.key)
        }

        val legacyDeleted = mode != LyricsStorage.DeleteMode.WORD_BY_WORD &&
            LyricsFileStore.deleteLegacyPlainLyrics(context, LyricsFileNaming.legacyPlainFileName(title, artist, durationMs))
        return deleted is LyricsStorage.DeleteLocalLyricsItemResult.Deleted || legacyDeleted
    }
}
