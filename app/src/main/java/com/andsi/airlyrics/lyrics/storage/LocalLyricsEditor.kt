package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser
import com.andsi.airlyrics.lyrics.parser.LrcParser

internal object LocalLyricsEditor {
    fun readItemText(
        context: Context,
        item: LyricsStorage.LocalLyricsItem,
        target: LyricsStorage.LocalLyricsEditTarget,
    ): String? {
        val entry = findEntry(context, item)
        return when (target) {
            LyricsStorage.LocalLyricsEditTarget.PLAIN -> {
                if (!item.hasLyricsText) return null
                if (item.indexKey.isNotBlank()) {
                    val relativeFile = entry?.lyricsTextFile?.takeIf { it.isNotBlank() } ?: return null
                    return LyricsFileStore.readManagedLyrics(context, relativeFile)
                }
                LyricsFileStore.readRootLyricsTextFileByName(context, item.name)
            }
            LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD -> {
                val wordByWordText = entry?.wordByWordFile
                    ?.takeIf { it.isNotBlank() }
                    ?.let { LyricsFileStore.readManagedLyrics(context, it) }
                    ?: return null
                val wordByWordDocument = WordByWordLyricsStorageOps.parseStoredWordByWordText(wordByWordText)
                wordByWordDocument.wordByWordLines.takeIf { it.isNotEmpty() }?.let {
                    WordByWordLrcParser.wordByWordLinesToWordByWordLrc(it, wordByWordDocument.metadataLines)
                }
            }
        }
    }

    fun updateItemTextWithResult(
        context: Context,
        item: LyricsStorage.LocalLyricsItem,
        lyricsText: String,
    ): LyricsStorage.LocalLyricsUpdateResult {
        if (!item.hasLyricsText || LyricsFileNaming.isWordByWordLyricsFile(item.name)) {
            return LyricsStorage.LocalLyricsUpdateResult(saved = false)
        }

        val untimed = item.isUntimed || (item.indexKey.isBlank() && LyricsFileNaming.isUntimedFile(item.name))
        val hasTranslation = untimed && !findEntry(context, item)?.untimedTranslation.isNullOrBlank()
        val validation = if (untimed) LrcParser.StorageValidationResult(lyricsText.isNotBlank() || hasTranslation)
            else LrcParser.validateForStorage(lyricsText)
        if (!validation.isValid) {
            return LyricsStorage.LocalLyricsUpdateResult(
                saved = false,
                invalidLineNumbers = validation.invalidLineNumbers,
            )
        }

        val normalizedLyricsText = if (untimed) lyricsText else LrcParser.normalizeForStorage(lyricsText)
        if (normalizedLyricsText.isBlank() && !hasTranslation) return LyricsStorage.LocalLyricsUpdateResult(saved = false)

        return LyricsStorage.withStorageLock {
            val entry = findEntry(context, item)
            val saved = if (item.indexKey.isNotBlank()) {
                val lyricsTextFileName = entry?.lyricsTextFile
                    ?.takeIf { it.isNotBlank() }
                    ?.substringAfterLast('/')
                    ?: return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = false)
                LyricsFileStore.writeManagedLyrics(context, lyricsTextFileName, normalizedLyricsText)
            } else {
                LyricsFileStore.writeRootPlainLyricsFileByName(context, item.name, normalizedLyricsText)
            }
            if (!saved) return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = false)

            if (entry != null) {
                val now = System.currentTimeMillis()
                val updated = LyricsIndexStore.read(context).map { indexed ->
                    if (indexed.key == entry.key) indexed.copy(updatedAt = now, provenance = LyricsStorage.PROVENANCE_MANUAL_EDIT, providerId = "local") else indexed
                }
                if (!LyricsIndexStore.write(context, updated)) {
                    return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = false)
                }
            }

            LyricsStorage.LocalLyricsUpdateResult(saved = true)
        }
    }

    private fun findEntry(
        context: Context,
        item: LyricsStorage.LocalLyricsItem,
    ): LyricsIndexEntry? {
        if (item.indexKey.isNotBlank()) {
            return LyricsIndexStore.read(context).singleOrNull { it.key == item.indexKey }
        }
        return null
    }
}
