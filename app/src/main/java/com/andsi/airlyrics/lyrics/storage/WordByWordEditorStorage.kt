package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.EditableWordByWordDocument
import com.andsi.airlyrics.lyrics.importer.BatchLyricsDocument
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser

internal object WordByWordEditorStorage {
    fun read(context: Context, item: LyricsStorage.LocalLyricsItem): String? = LyricsStorage.withStorageLock {
        if (item.indexKey.startsWith(SpicyLyricsCache.PREFIX)) {
            val result = SpicyLyricsCache.forContext(context).read(item.indexKey.removePrefix(SpicyLyricsCache.PREFIX))
                ?: return@withStorageLock null
            return@withStorageLock EditableWordByWordDocument(result.wordByWordLines, translatedLrc = result.translatedLrc)
                .takeIf { it.lines.isNotEmpty() }?.serialize()
        }
        val entry = LyricsIndexStore.read(context).singleOrNull { it.key == item.indexKey }
            ?: return@withStorageLock null
        if (entry.wordByWordFile.isBlank()) return@withStorageLock null
        val text = LyricsFileStore.readManagedLyrics(context, entry.wordByWordFile)
            ?: return@withStorageLock null
        EditableWordByWordDocument.parse(text).takeIf { it.lines.isNotEmpty() }?.serialize()
    }

    fun save(context: Context, item: LyricsStorage.LocalLyricsItem, text: String): LyricsStorage.LocalLyricsUpdateResult {
        val document = EditableWordByWordDocument.parse(text)
        val invalid = document.invalidLines()
        if (invalid.isNotEmpty()) return LyricsStorage.LocalLyricsUpdateResult(saved = false, invalid)
        if (document.lines.isEmpty()) {
            if (!text.trimStart().startsWith("{")) return LyricsStorage.LocalLyricsUpdateResult(saved = false)
            return LyricsReplacementOps.saveEdit(context, item, BatchLyricsDocument(item.name, ""))
        }
        if (document.lines.none { it.segments.isNotEmpty() || it.translatedSegments.isNotEmpty() }) {
            val translations = document.lines.filter { it.translatedText.isNotBlank() }
                .associateBy(keySelector = { it.startMs }) { it.translatedText.lines() }
            val generated = WordByWordLrcParser.wordByWordLinesToLineLrc(document.lines, document.metadata, translations)
            val plain = LrcParser.mergeOriginalAndTranslationForStorage(generated, document.translatedLrc)
            return LyricsReplacementOps.saveEdit(context, item, BatchLyricsDocument(item.name, plain))
        }
        if (item.indexKey.startsWith(SpicyLyricsCache.PREFIX)) {
            return SpicyLyricsCache.forContext(context).editWords(item.indexKey.removePrefix(SpicyLyricsCache.PREFIX), document)
        }
        return LyricsStorage.withStorageLock {
            val entry = LyricsIndexStore.read(context).singleOrNull { it.key == item.indexKey }
                ?: return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = false)
            val oldWords = LyricsFileStore.readManagedLyrics(context, entry.wordByWordFile)
                ?: return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = false)
            if (EditableWordByWordDocument.parse(oldWords) == document)
                return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = true)
            val plainName = entry.lyricsTextFile.substringAfterLast('/').ifBlank {
                LyricsFileNaming.managedLyricsTextFileName(SongIdentity(entry.title, entry.artist, entry.album, entry.durationMs))
            }
            val plainPath = entry.lyricsTextFile.ifBlank { LyricsFileNaming.managedRelativePath(plainName) }
            val oldPlain = LyricsFileStore.readManagedLyrics(context, plainPath)
            if (oldPlain == null && LyricsFileStore.managedLyricsExists(context, plainPath))
                return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = false)
            val indexSnapshot = LyricsIndexStore.captureRaw(context)
            if (indexSnapshot is LyricsIndexStore.RawSnapshot.Unreadable)
                return@withStorageLock LyricsStorage.LocalLyricsUpdateResult(saved = false)
            val vocal = document.lines.filterNot { it.isBackground }
            val translations = vocal.filter { it.translatedText.isNotBlank() }
                .associateBy(keySelector = { it.startMs }) { it.translatedText.lines() }
            val generated = WordByWordLrcParser.wordByWordLinesToLineLrc(vocal, document.metadata, translations)
            val plain = if (!document.translatedLrc.isNullOrBlank()) {
                LrcParser.mergeOriginalAndTranslationForStorage(generated, document.translatedLrc)
            } else if (translations.isNotEmpty()) generated
            else WordByWordLyricsStorageOps.buildGeneratedPlainFallback(
                context, entry,
                com.andsi.airlyrics.lyrics.parser.ParsedWordByWordLyrics(vocal, generated, hasTranslation = false, document.metadata),
            )
            var committed = false
            try {
                check(LyricsFileStore.writeManagedLyrics(context, entry.wordByWordFile.substringAfterLast('/'), document.serialize()))
                check(LyricsFileStore.writeManagedLyrics(context, plainName, plain))
                check(
                    LyricsIndexStore.write(
                        context, LyricsIndexStore.read(context).map {
                            if (it.key == entry.key) it.copy(
                                lyricsTextFile = plainPath,
                                provenance = LyricsStorage.PROVENANCE_WORD_BY_WORD_FALLBACK, providerId = "local",
                                unisonOrigin = it.wordByWordUnisonOrigin,
                                updatedAt = System.currentTimeMillis(),
                            ) else it
                        },
                    ),
                )
                committed = true
                LyricsStorage.markContentChanged()
                LyricsStorage.LocalLyricsUpdateResult(saved = true)
            } finally {
                if (!committed) {
                    check(LyricsFileStore.writeManagedLyrics(context, entry.wordByWordFile.substringAfterLast('/'), oldWords))
                    if (oldPlain == null) check(LyricsFileStore.deleteManagedLyrics(context, plainPath))
                    else check(LyricsFileStore.writeManagedLyrics(context, plainName, oldPlain))
                    check(LyricsIndexStore.restoreRaw(context, indexSnapshot))
                }
            }
        }
    }
}
