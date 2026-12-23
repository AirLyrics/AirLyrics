package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.net.Uri
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin
import com.andsi.airlyrics.lyrics.importer.LyricsFormatDetector
import com.andsi.airlyrics.lyrics.importer.LyricsImportParsers
import com.andsi.airlyrics.lyrics.importer.LyricsTextParseResult

internal object LyricsTextStorageOps {
    fun readLyricsTextInfo(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
    ): LyricsStorage.StoredLyricsTextInfo? {
        val indexed = LyricsIndexStore.find(context, title, artist, durationMs)
        if (indexed != null && indexed.lyricsTextFile.isNotBlank()) {
            return LyricsStorage.StoredLyricsTextInfo(
                title = indexed.title,
                artist = indexed.artist,
                durationMs = indexed.durationMs,
                lyricsTextFileName = indexed.lyricsTextFile.substringAfterLast('/'),
                provenance = indexed.provenance,
                providerId = indexed.providerId,
                updatedAt = indexed.updatedAt,
                indexKey = indexed.key,
                album = indexed.album,
                matchedTitle = indexed.matchedTitle,
                matchedArtist = indexed.matchedArtist,
                matchedDurationMs = indexed.matchedDurationMs,
                isUntimed = indexed.isUntimed,
                untimedTranslation = indexed.untimedTranslation,
                unisonOrigin = indexed.unisonOrigin,
            )
        }

        val legacyFileName = LyricsFileNaming.legacyPlainFileName(title, artist, durationMs)
        val legacyExists = LyricsFileStore.readLegacyPlainLyrics(context, title, artist, durationMs) != null

        return if (legacyExists) {
            LyricsStorage.StoredLyricsTextInfo(
                title = title,
                artist = artist,
                durationMs = durationMs,
                lyricsTextFileName = legacyFileName,
                provenance = LyricsStorage.PROVENANCE_LEGACY,
                providerId = "local",
                updatedAt = 0L,
            )
        } else {
            null
        }
    }

    fun readLyricsText(context: Context, title: String, artist: String, durationMs: Long): String? {
        val entry = LyricsIndexStore.find(context, title, artist, durationMs)
        if (entry?.lyricsTextFile?.isNotBlank() == true) {
            val managed = LyricsFileStore.readManagedLyrics(context, entry.lyricsTextFile)
            if (managed != null || entry.isUntimed || entry.unisonOrigin != null) return managed
        }
        return LyricsFileStore.readLegacyPlainLyrics(context, title, artist, durationMs)
    }

    fun saveLyricsText(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        lyricsText: String,
        album: String = "",
        provenance: String = LyricsStorage.PROVENANCE_DOWNLOADED,
        providerId: String = "local",
        overwrite: Boolean = true,
        matchedTitle: String = "",
        matchedArtist: String = "",
        matchedDurationMs: Long = 0L,
        isUntimed: Boolean = false,
        untimedTranslation: String? = null,
        unisonOrigin: UnisonLyricsOrigin? = null,
    ): Boolean {
        val identity = SongIdentity(title = title, artist = artist, album = album, durationMs = durationMs)
        val normalizedKey = identity.storageKey()
        val indexEntries = LyricsIndexStore.read(context)
        val existing = LyricsIndexStore.find(indexEntries, identity)
        if (existing?.lyricsTextFile?.isNotBlank() == true && !overwrite) return false
        if (indexEntries.any { it.key == normalizedKey && it != existing }) return false

        val now = System.currentTimeMillis()
        val fileName = LyricsFileNaming.managedLyricsTextFileName(identity, isUntimed)
        val relativeFile = LyricsFileNaming.managedRelativePath(fileName)
        val snapshot = LyricsIndexStore.captureRaw(context)
        if (snapshot is LyricsIndexStore.RawSnapshot.Unreadable) return false
        val oldTarget = LyricsFileStore.readManagedLyrics(context, relativeFile)
        if (oldTarget == null && LyricsFileStore.managedLyricsExists(context, relativeFile)) return false
        val obsolete = existing?.lyricsTextFile?.takeIf { it.isNotBlank() && it != relativeFile }
        val oldSource = obsolete?.let { LyricsFileStore.readManagedLyrics(context, it) }
        if (obsolete != null && oldSource == null && LyricsFileStore.managedLyricsExists(context, obsolete)) return false
        if (!LyricsFileStore.writeManagedLyrics(context, fileName, lyricsText)) return false

        val entries = indexEntries.filterNot { it.key == existing?.key }.toMutableList()

        entries += LyricsIndexEntry(
            key = normalizedKey,
            title = title.trim(),
            artist = artist.trim(),
            album = album.trim(),
            durationMs = durationMs,
            lyricsTextFile = relativeFile,
            wordByWordFile = existing?.wordByWordFile.orEmpty(),
            provenance = provenance,
            providerId = providerId,
            wordByWordProviderId = existing?.wordByWordProviderId.orEmpty(),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            matchedTitle = matchedTitle.ifBlank { existing?.matchedTitle.orEmpty() },
            matchedArtist = matchedArtist.ifBlank { existing?.matchedArtist.orEmpty() },
            matchedDurationMs = matchedDurationMs.takeIf { it > 0L } ?: existing?.matchedDurationMs ?: 0L,
            isUntimed = isUntimed,
            untimedTranslation = untimedTranslation.takeIf { isUntimed },
            unisonOrigin = unisonOrigin,
            wordByWordUnisonOrigin = existing?.wordByWordUnisonOrigin,
        )

        var committed = false
        try {
            if (!LyricsIndexStore.write(context, entries)) return false
            if (obsolete != null && LyricsFileStore.managedLyricsExists(context, obsolete) &&
                !LyricsFileStore.deleteManagedLyrics(context, obsolete)) return false
            committed = true
            return true
        } finally {
            if (!committed) {
                if (oldTarget == null) {
                    if (LyricsFileStore.managedLyricsExists(context, relativeFile)) check(LyricsFileStore.deleteManagedLyrics(context, relativeFile))
                } else check(LyricsFileStore.writeManagedLyrics(context, fileName, oldTarget))
                if (obsolete != null && oldSource != null)
                    check(LyricsFileStore.writeManagedLyrics(context, obsolete.substringAfterLast('/'), oldSource))
                check(LyricsIndexStore.restoreRaw(context, snapshot))
            }
        }
    }

    fun importLyricsTextFromUriWithResult(
        context: Context,
        uri: Uri,
        title: String,
        artist: String,
        durationMs: Long,
        album: String = "",
        overwrite: Boolean = true,
    ): LyricsStorage.ImportLyricsResult {
        if (WordByWordLyricsStorageOps.hasWordByWordLyrics(context, title, artist, durationMs)) {
            return LyricsStorage.ImportLyricsResult.WordByWordLyricsAlreadyExists
        }

        val plainImportText = when (val result = LyricsFileStore.readTextFromUriWithResult(context, uri)) {
            is LyricsFileStore.ReadTextResult.Success -> result.text
            LyricsFileStore.ReadTextResult.TooLarge -> return LyricsStorage.ImportLyricsResult.TooLarge
            LyricsFileStore.ReadTextResult.Failed -> return LyricsStorage.ImportLyricsResult.ReadFailed
        }
        val format = LyricsFormatDetector.detect(context, uri, plainImportText)
        val normalizedLyricsText = when (
            val result = LyricsImportParsers.parseLyricsText(format, plainImportText)
        ) {
            is LyricsTextParseResult.Success -> result.value
            is LyricsTextParseResult.InvalidFormat -> {
                return LyricsStorage.ImportLyricsResult.InvalidFormat(result.invalidLineNumbers)
            }
        }

        return LyricsStorage.withStorageLock {
            if (WordByWordLyricsStorageOps.hasWordByWordLyrics(context, title, artist, durationMs)) {
                return@withStorageLock LyricsStorage.ImportLyricsResult.WordByWordLyricsAlreadyExists
            }

            if (saveLyricsText(
                context = context,
                title = title,
                artist = artist,
                durationMs = durationMs,
                lyricsText = normalizedLyricsText,
                album = album,
                provenance = LyricsStorage.PROVENANCE_MANUAL_IMPORT,
                providerId = "local",
                overwrite = overwrite,
                isUntimed = format == com.andsi.airlyrics.lyrics.importer.LyricsDocumentFormat.TXT,
            )) {
                LyricsStorage.ImportLyricsResult.Saved
            } else {
                LyricsStorage.ImportLyricsResult.SaveFailed
            }
        }
    }
}
