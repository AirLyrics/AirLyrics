package com.andsi.airlyrics.lyrics.storage

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

import com.andsi.airlyrics.core.model.SongIdentity
import android.content.Context
import android.net.Uri
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin
import com.andsi.airlyrics.lyrics.WordByWordLine
import java.util.concurrent.atomic.AtomicLong

object LyricsStorage {
    internal val processGeneration: String = java.util.UUID.randomUUID().toString()
    private val storageLock = ReentrantLock()
    private val contentRevision = AtomicLong(0L)

    internal fun <T> withStorageLock(block: () -> T): T = storageLock.withLock { block() }

    internal fun isWaitingForStorage(thread: Thread): Boolean = storageLock.hasQueuedThread(thread)

    internal fun currentRevision(): Long = contentRevision.get()

    internal fun markContentChanged() {
        contentRevision.incrementAndGet()
    }

    internal fun replaceSavedLyrics(
        context: Context,
        item: LocalLyricsItem,
        document: com.andsi.airlyrics.lyrics.importer.BatchLyricsDocument
    ): LyricsReplacementOps.Result = LyricsReplacementOps.replace(context, item, document)

    const val PROVENANCE_PROVIDER_CACHE = "provider_cache"
    const val PROVENANCE_MANUAL_IMPORT = "manual_import"
    const val PROVENANCE_MANUAL_EDIT = "manual_edit"
    const val PROVENANCE_DOWNLOADED = "downloaded"
    // Persisted compatibility contract. Do not change the serialized value.
    const val PROVENANCE_WORD_BY_WORD_FALLBACK = "karaoke_fallback"
    const val PROVENANCE_LEGACY = "legacy"

    enum class DeleteMode { PLAIN, WORD_BY_WORD, ALL }

    enum class DeleteAllSavedLyricsResult { DELETED, NOTHING_TO_DELETE, FAILED }

    sealed class DeleteLocalLyricsItemResult {
        data class Deleted(val target: SongIdentity?) : DeleteLocalLyricsItemResult()
        object NotFound : DeleteLocalLyricsItemResult()
        object Failed : DeleteLocalLyricsItemResult()
    }

    enum class LocalLyricsEditTarget { PLAIN, WORD_BY_WORD }

    sealed class ImportLyricsResult {
        object Saved : ImportLyricsResult()
        object TooLarge : ImportLyricsResult()
        object PlainLyricsAlreadyExists : ImportLyricsResult()
        object WordByWordLyricsAlreadyExists : ImportLyricsResult()
        data class InvalidFormat(
            val invalidLineNumbers: List<Int> = emptyList()
        ) : ImportLyricsResult()
        object ReadFailed : ImportLyricsResult()
        object SaveFailed : ImportLyricsResult()
        object SnapshotFailed : ImportLyricsResult()
        data class RollbackFailed(
            val originalFailureStep: WordByWordImportFailureStep,
            val originalFailureCause: WordByWordImportFailureCause,
            val failedRollbackSteps: List<WordByWordRollbackFailureStep>
        ) : ImportLyricsResult()
    }

    enum class WordByWordImportFailureStep {
        WORD_BY_WORD_FILE_WRITE,
        PLAIN_FALLBACK_FILE_WRITE,
        INDEX_WRITE
    }

    enum class WordByWordImportFailureCause {
        IO_OPERATION_RETURNED_FALSE
    }

    enum class WordByWordRollbackFailureStep {
        RESTORE_INDEX,
        RESTORE_PLAIN_FILE,
        RESTORE_WORD_BY_WORD_FILE
    }

    data class LocalLyricsItem(
        val name: String,
        val modifiedTimeMillis: Long,
        val sizeBytes: Long,
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val durationMs: Long = 0L,
        val indexKey: String = "",
        val provenance: String = PROVENANCE_LEGACY,
        val providerId: String = "local",
        val hasLyricsText: Boolean = true,
        val hasWordByWordLyrics: Boolean = false,
        val isUntimed: Boolean = name.endsWith(".txt", ignoreCase = true)
    ) {
        val displayTitle: String
            get() = title.ifBlank { LyricsFileNaming.friendlyDisplayName(name) }

        val canDelete: Boolean
            get() = indexKey.isNotBlank() || LyricsFileNaming.isSafeLyricsTextBaseName(name)
    }

    data class StoredLyricsTextInfo(
        val title: String,
        val artist: String,
        val durationMs: Long,
        val lyricsTextFileName: String,
        val provenance: String,
        val providerId: String,
        val updatedAt: Long,
        val indexKey: String = "",
        val album: String = "",
        val matchedTitle: String = "",
        val matchedArtist: String = "",
        val matchedDurationMs: Long = 0L,
        val isUntimed: Boolean = lyricsTextFileName.endsWith(".txt", ignoreCase = true),
        val untimedTranslation: String? = null,
        val unisonOrigin: UnisonLyricsOrigin? = null,
    ) {
        val friendlyTitle: String
            get() = if (title.isNotBlank()) {
                if (artist.isBlank()) title else "$title - $artist"
            } else {
                lyricsTextFileName
            }
    }

    data class LocalLyricsUpdateResult(
        val saved: Boolean,
        val invalidLineNumbers: List<Int> = emptyList()
    )

    fun listRecentLyrics(context: Context, limit: Int = 8): List<LocalLyricsItem> = withStorageLock {
        (LocalLyricsLister.listRecent(context, limit) + SpicyLyricsCache.forContext(context).list()).sortedByDescending { it.modifiedTimeMillis }.take(limit)
    }

    fun listAllLyrics(context: Context): List<LocalLyricsItem> = withStorageLock {
        (LocalLyricsLister.listAll(context) + SpicyLyricsCache.forContext(context).list()).sortedByDescending { it.modifiedTimeMillis }
    }

    internal fun localLyricsFileSize(context: Context, relativeFile: String): Long = withStorageLock {
        if (relativeFile.startsWith(SpicyLyricsCache.PREFIX)) {
            SpicyLyricsCache.forContext(context)
                .item(relativeFile.removePrefix(SpicyLyricsCache.PREFIX))
                ?.sizeBytes ?: 0L
        } else {
            LyricsFileStore.storedLyricsFileSize(context, relativeFile)
        }
    }

    fun readLocalLyricsItemText(
        context: Context,
        item: LocalLyricsItem,
        target: LocalLyricsEditTarget
    ): String? = withStorageLock {
        if (item.indexKey.startsWith(SpicyLyricsCache.PREFIX)) {
            val result = SpicyLyricsCache.forContext(context).read(item.indexKey.removePrefix(SpicyLyricsCache.PREFIX)) ?: return@withStorageLock null
            if (target == LocalLyricsEditTarget.WORD_BY_WORD) {
                com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser.wordByWordLinesToWordByWordLrc(result.wordByWordLines)
            } else if (result.wordByWordLines.isEmpty()) result.untimedLyrics?.text ?: result.lineLrc else null
        } else LocalLyricsEditor.readItemText(context, item, target)
    }

    internal fun untimedTranslation(context: Context, item: LocalLyricsItem): String? = withStorageLock {
        if (!item.isUntimed) return@withStorageLock null
        if (item.indexKey.startsWith(SpicyLyricsCache.PREFIX))
            SpicyLyricsCache.forContext(context).read(item.indexKey.removePrefix(SpicyLyricsCache.PREFIX))?.untimedLyrics?.translatedText
        else LyricsIndexStore.read(context).singleOrNull { it.key == item.indexKey }?.untimedTranslation
    }

    fun updateLyricsItemTextWithResult(
        context: Context,
        item: LocalLyricsItem,
        lyricsText: String
    ): LocalLyricsUpdateResult {
        if (item.indexKey.startsWith(SpicyLyricsCache.PREFIX)) return SpicyLyricsCache.forContext(context)
            .editPlain(item.indexKey.removePrefix(SpicyLyricsCache.PREFIX), lyricsText)
        return LocalLyricsEditor.updateItemTextWithResult(context, item, lyricsText).also { result ->
            if (result.saved) markContentChanged()
        }
    }

    fun saveLyricsDirUri(context: Context, uri: Uri) {
        withStorageLock { LyricsStoragePaths.saveLyricsDirUri(context, uri) }
    }

    fun validateLyricsDir(context: Context, uri: Uri): Boolean = withStorageLock {
        LyricsDirectoryMigration.validate(context, uri)
    }

    internal enum class DirectoryChangeResult { CHANGED, UNCHANGED, TARGET_NOT_EMPTY, FAILED }

    internal fun changeDirectory(context: Context, uri: Uri, checkActive: () -> Unit): DirectoryChangeResult =
        withStorageLock {
            LyricsDirectoryMigration.change(context, uri, checkActive).also {
                if (it == DirectoryChangeResult.CHANGED) markContentChanged()
            }
        }

    fun getLyricsDirRawPath(context: Context): String = LyricsStoragePaths.getLyricsDirRawPath(context)

    fun readLyricsTextInfo(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long
    ): StoredLyricsTextInfo? = withStorageLock {
        ManualLyricsSelectionStore.read(context, SongIdentity(title, artist, durationMs = durationMs))?.info
            ?: LyricsTextStorageOps.readLyricsTextInfo(context, title, artist, durationMs)
            ?: SpicyLyricsCache.forContext(context).item(SpicyLyricsCache.key(title, artist, durationMs))
                ?.let { StoredLyricsTextInfo(it.title, it.artist, it.durationMs, it.name, it.provenance, it.providerId, it.modifiedTimeMillis, it.indexKey, it.album, isUntimed = it.isUntimed) }
    }

    fun preferredOnlineWordItem(context: Context, title: String, artist: String, durationMs: Long): LocalLyricsItem? = withStorageLock {
        if (ManualLyricsSelectionStore.read(context, SongIdentity(title, artist, durationMs = durationMs)) != null) return@withStorageLock null
        val local = LyricsTextStorageOps.readLyricsTextInfo(context, title, artist, durationMs)
        if (local != null && (local.provenance != PROVENANCE_DOWNLOADED || WordByWordLyricsStorageOps.hasWordByWordLyrics(context, title, artist, durationMs))) return@withStorageLock null
        SpicyLyricsCache.forContext(context).item(SpicyLyricsCache.key(title, artist, durationMs))?.takeIf { it.hasWordByWordLyrics }
    }

    fun hasLyricsText(context: Context, title: String, artist: String, durationMs: Long): Boolean {
        return readLyricsText(context, title, artist, durationMs) != null
    }

    fun readLyricsText(context: Context, title: String, artist: String, durationMs: Long): String? = withStorageLock {
        ManualLyricsSelectionStore.read(context, SongIdentity(title, artist, durationMs = durationMs))?.result?.lineLrc
            ?: LyricsTextStorageOps.readLyricsText(context, title, artist, durationMs)
            ?: SpicyLyricsCache.forContext(context).read(SpicyLyricsCache.key(title, artist, durationMs))?.lineLrc
    }

    fun importLyricsTextFromUriWithResult(
        context: Context,
        uri: Uri,
        title: String,
        artist: String,
        durationMs: Long,
        album: String = "",
        overwrite: Boolean = true
    ): ImportLyricsResult {
        return LyricsTextStorageOps.importLyricsTextFromUriWithResult(
            context = context,
            uri = uri,
            title = title,
            artist = artist,
            durationMs = durationMs,
            album = album,
            overwrite = overwrite
        ).also { result ->
            if (result is ImportLyricsResult.Saved || result is ImportLyricsResult.RollbackFailed) {
                if (result is ImportLyricsResult.Saved) {
                    ManualLyricsSelectionStore.forget(context, SongIdentity(title, artist, album, durationMs))
                }
                markContentChanged()
            }
        }
    }

    fun hasWordByWordLyrics(context: Context, title: String, artist: String, durationMs: Long): Boolean = withStorageLock {
        ManualLyricsSelectionStore.read(context, SongIdentity(title, artist, durationMs = durationMs))?.let {
            return@withStorageLock it.result.wordByWordLines.isNotEmpty()
        }
        WordByWordLyricsStorageOps.hasWordByWordLyrics(context, title, artist, durationMs) ||
            (LyricsTextStorageOps.readLyricsTextInfo(context, title, artist, durationMs) == null &&
            SpicyLyricsCache.forContext(context).read(SpicyLyricsCache.key(title, artist, durationMs))?.wordByWordLines?.isNotEmpty() == true)
    }

    fun readWordByWordLyrics(context: Context, title: String, artist: String, durationMs: Long): List<WordByWordLine> = withStorageLock {
        ManualLyricsSelectionStore.read(context, SongIdentity(title, artist, durationMs = durationMs))?.let {
            return@withStorageLock it.result.wordByWordLines
        }
        WordByWordLyricsStorageOps.readWordByWordLyrics(context, title, artist, durationMs)
    }

    internal fun readPlaybackWords(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        unisonOrigin: UnisonLyricsOrigin?,
    ): List<WordByWordLine> = withStorageLock {
        val cachedOrigin = LyricsIndexStore.find(context, title, artist, durationMs)?.wordByWordUnisonOrigin
        if (cachedOrigin == unisonOrigin) readWordByWordLyrics(context, title, artist, durationMs)
        else emptyList()
    }

    fun importWordByWordLyricsFromUriWithResult(
        context: Context,
        uri: Uri,
        title: String,
        artist: String,
        durationMs: Long,
        album: String = "",
        overwrite: Boolean = true
    ): ImportLyricsResult {
        return WordByWordLyricsStorageOps.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = uri,
            title = title,
            artist = artist,
            durationMs = durationMs,
            album = album,
            overwrite = overwrite,
            managedLyricsIo = AndroidManagedLyricsIo,
            indexIo = AndroidLyricsIndexIo
        ).also { result ->
            if (result is ImportLyricsResult.Saved || result is ImportLyricsResult.RollbackFailed) {
                if (result is ImportLyricsResult.Saved) {
                    ManualLyricsSelectionStore.forget(context, SongIdentity(title, artist, album, durationMs))
                }
                markContentChanged()
            }
        }
    }

    internal fun importWordByWordLyricsFromUriWithResult(
        context: Context,
        uri: Uri,
        title: String,
        artist: String,
        durationMs: Long,
        album: String = "",
        overwrite: Boolean = true,
        managedLyricsIo: ManagedLyricsIo,
        indexIo: LyricsIndexIo = AndroidLyricsIndexIo
    ): ImportLyricsResult {
        return WordByWordLyricsStorageOps.importWordByWordLyricsFromUriWithResult(
            context = context,
            uri = uri,
            title = title,
            artist = artist,
            durationMs = durationMs,
            album = album,
            overwrite = overwrite,
            managedLyricsIo = managedLyricsIo,
            indexIo = indexIo
        ).also { result ->
            if (result is ImportLyricsResult.Saved || result is ImportLyricsResult.RollbackFailed) {
                if (result is ImportLyricsResult.Saved) {
                    ManualLyricsSelectionStore.forget(context, SongIdentity(title, artist, album, durationMs))
                }
                markContentChanged()
            }
        }
    }

    data class DeletableLyrics(val plain: Boolean = false, val wordByWord: Boolean = false) {
        val all: Boolean get() = plain && wordByWord
    }

    fun deletableLyrics(context: Context, title: String, artist: String, durationMs: Long): DeletableLyrics = withStorageLock {
        val song = SongIdentity(title, artist, durationMs = durationMs)
        val entries = LyricsIndexStore.read(context).filter { it.matchesTitleAndArtist(song) }
        val cached = SpicyLyricsCache.forContext(context).read(SpicyLyricsCache.key(title, artist, durationMs))
        val cachedWords = cached?.wordByWordLines?.isNotEmpty() == true
        DeletableLyrics(
            plain = (cached != null && !cachedWords) || entries.any {
                it.provenance != PROVENANCE_WORD_BY_WORD_FALLBACK && it.lyricsTextFile.isNotBlank() &&
                    LyricsFileStore.managedLyricsExists(context, it.lyricsTextFile)
            } || LyricsFileStore.readLegacyPlainLyrics(context, title, artist, durationMs) != null,
            wordByWord = cachedWords || entries.any {
                it.wordByWordFile.isNotBlank() && LyricsFileStore.managedLyricsExists(context, it.wordByWordFile)
            }
        )
    }

    fun deleteLocalLyrics(
        context: Context,
        title: String,
        artist: String,
        durationMs: Long,
        mode: DeleteMode = DeleteMode.ALL
    ): Boolean = withStorageLock {
        val cache = SpicyLyricsCache.forContext(context)
        val key = SpicyLyricsCache.key(title, artist, durationMs)
        val payload = cache.read(key)
        val cacheMode = if (payload?.wordByWordLines?.isNotEmpty() == true) DeleteMode.WORD_BY_WORD else DeleteMode.PLAIN
        val cached = (mode == DeleteMode.ALL || (payload != null && mode == cacheMode)) && cache.delete(key)
        val deleted = LocalLyricsDeleteOps.deleteLocalLyrics(context, title, artist, durationMs, mode) || cached
        if (deleted) {
            ManualLyricsSelectionStore.read(context, SongIdentity(title, artist, durationMs = durationMs))
            markContentChanged()
        }
        deleted
    }

    fun deleteLocalLyricsItem(
        context: Context,
        item: LocalLyricsItem
    ): DeleteLocalLyricsItemResult = withStorageLock {
        if (item.indexKey.startsWith(SpicyLyricsCache.PREFIX)) {
            return@withStorageLock if (SpicyLyricsCache.forContext(context).delete(item.indexKey.removePrefix(SpicyLyricsCache.PREFIX))) {
                val song = SongIdentity(item.title, item.artist, item.album, item.durationMs)
                ManualLyricsSelectionStore.forget(context, song, item.indexKey)
                DeleteLocalLyricsItemResult.Deleted(song)
            } else DeleteLocalLyricsItemResult.NotFound
        }
        val result = LocalLyricsDeleteOps.deleteLocalLyricsItem(context, item)
        if (result is DeleteLocalLyricsItemResult.Deleted) {
            ManualLyricsSelectionStore.forget(context, SongIdentity(item.title, item.artist, item.album, item.durationMs), item.indexKey)
        }
        if (result !is DeleteLocalLyricsItemResult.NotFound) markContentChanged()
        result
    }

    fun deleteAllSavedLyrics(context: Context): DeleteAllSavedLyricsResult = withStorageLock {
        val cache = SpicyLyricsCache.forContext(context)
        val hadCache = cache.list().isNotEmpty()
        if (!cache.clear()) return@withStorageLock DeleteAllSavedLyricsResult.FAILED
        val localResult = LocalLyricsDeleteOps.deleteAllSavedLyrics(context)
        val result = if (hadCache && localResult == DeleteAllSavedLyricsResult.NOTHING_TO_DELETE) DeleteAllSavedLyricsResult.DELETED else localResult
        if (result != DeleteAllSavedLyricsResult.NOTHING_TO_DELETE) markContentChanged()
        result
    }
    fun restrictedLyricsAccess(context: Context, itemKey: String): com.andsi.airlyrics.lyrics.LyricsAccess? =
        if (itemKey.startsWith(SpicyLyricsCache.PREFIX)) SpicyLyricsCache.forContext(context).read(itemKey.removePrefix(SpicyLyricsCache.PREFIX))?.access else null

    internal fun unisonOriginForItem(
        context: Context,
        itemKey: String,
        target: LocalLyricsEditTarget,
    ): UnisonLyricsOrigin? = withStorageLock {
        if (itemKey.isBlank()) return@withStorageLock null
        val entry = LyricsIndexStore.read(context).singleOrNull { it.key == itemKey }
        when (target) {
            LocalLyricsEditTarget.PLAIN -> entry?.unisonOrigin
            LocalLyricsEditTarget.WORD_BY_WORD -> entry?.wordByWordUnisonOrigin
        }
    }

    fun pruneOnlineCache(context: Context) = SpicyLyricsCache.forContext(context).prune()

    fun scheduleCacheMaintenance(context: Context) {
        val app = context.applicationContext
        Thread({
            runCatching { pruneOnlineCache(app) }
        }, "AirLyrics-CacheCleanup").apply { isDaemon = true }.start()
        val scheduler = app.getSystemService(android.app.job.JobScheduler::class.java)
        val job = android.app.job.JobInfo.Builder(7301, android.content.ComponentName(app, SpicyCacheCleanupService::class.java))
            .setPeriodic(24 * 60 * 60 * 1000L).build()
        runCatching { scheduler?.schedule(job) }
    }

}
