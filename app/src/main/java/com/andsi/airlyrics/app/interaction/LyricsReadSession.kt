package com.andsi.airlyrics.app.interaction

import android.content.Context
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class LyricsReadKind { CURRENT, RECENT, SAVED }
internal data class LyricsReadRequest(
    val kind: LyricsReadKind,
    val media: CurrentMediaInfo?,
    val limit: Int,
    val wordEnabled: Boolean,
    val offset: Long,
    val preferOnlineWords: Boolean = false
)
internal data class LyricsReadSnapshot(
    val media: CurrentMediaInfo?,
    val info: LyricsStorage.StoredLyricsTextInfo?,
    val wordByWord: Boolean,
    val wordEnabled: Boolean,
    val offset: Long,
    val current: LyricsStorage.LocalLyricsItem?,
    val items: List<LyricsStorage.LocalLyricsItem>,
    val deletable: LyricsStorage.DeletableLyrics = LyricsStorage.DeletableLyrics()
)

internal class LyricsReadSession(
    context: Context,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val read: suspend (LyricsReadRequest) -> LyricsReadSnapshot = defaultReader(context.applicationContext)
) {
    private val context = context.applicationContext
    private data class Key(val song: SongIdentity?, val sourcePackage: String?, val revision: Long, val directory: String, val offset: Long, val word: Boolean, val limit: Int, val onlineWords: Boolean)
    private data class Entry(val key: Key, val task: Deferred<Result<LyricsReadSnapshot>>)
    private val entries = mutableMapOf<LyricsReadKind, Entry>()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun load(kind: LyricsReadKind, media: CurrentMediaInfo?, limit: Int = 8, force: Boolean = false): Deferred<Result<LyricsReadSnapshot>> {
        val target = media?.takeUnless { it.isEmpty || kind == LyricsReadKind.SAVED }
        val song = target?.toSongIdentity()
        val offset = song?.let { LyricsOffsetStore.getOffsetMs(context, it, target.sourcePackage) } ?: 0L
        val word = LyricsSettingsStore.isWordByWordLyricsEnabled(context)
        val onlineWords = word && LyricsSearchSource.SPICY in LyricsSettingsStore.getLyricsSearchSources(context)
        val key = Key(song, target?.sourcePackage, LyricsStorage.currentRevision(), LyricsStorage.getLyricsDirRawPath(context), offset, word, limit, onlineWords)
        val old = entries[kind]
        if (!force && old?.key == key && !old.task.isCancelled && (!old.task.isCompleted || old.task.getCompleted().isSuccess)) return old.task
        old?.task?.cancel()
        val task = scope.async(dispatcher) {
            try {
                val result = read(LyricsReadRequest(kind, target, limit, word, offset, onlineWords))
                currentCoroutineContext().ensureActive()
                Result.success(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
        entries[kind] = Entry(key, task)
        return task
    }
}

private fun defaultReader(context: Context): suspend (LyricsReadRequest) -> LyricsReadSnapshot = { request ->
    val target = request.media
    val preferred = target?.takeIf { request.preferOnlineWords }?.let {
        LyricsStorage.preferredOnlineWordItem(context, it.title, it.artist, it.durationMs)
    }
    val info = preferred?.let { LyricsStorage.StoredLyricsTextInfo(it.title, it.artist, it.durationMs, it.name, it.provenance, it.providerId, it.modifiedTimeMillis, it.indexKey, it.album) } ?: target?.let { LyricsStorage.readLyricsTextInfo(context, it.title, it.artist, it.durationMs) }
    val hasWord = preferred?.hasWordByWordLyrics ?: (target?.let { LyricsStorage.hasWordByWordLyrics(context, it.title, it.artist, it.durationMs) } == true)
    val current = preferred ?: info?.let {
        LyricsStorage.LocalLyricsItem(it.lyricsTextFileName, it.updatedAt,
            LyricsStorage.localLyricsFileSize(context, it.lyricsTextFileName), it.title, it.artist, it.album,
            it.durationMs, it.indexKey, it.provenance, it.providerId, true, hasWord, it.isUntimed)
    }
    val items = when (request.kind) {
        LyricsReadKind.CURRENT -> emptyList()
        LyricsReadKind.RECENT -> LyricsStorage.listRecentLyrics(context, request.limit)
        LyricsReadKind.SAVED -> LyricsStorage.listAllLyrics(context)
    }
    val deletable = target?.takeIf { request.kind == LyricsReadKind.CURRENT }?.let {
        LyricsStorage.deletableLyrics(context, it.title, it.artist, it.durationMs)
    } ?: LyricsStorage.DeletableLyrics()
    LyricsReadSnapshot(target, info, hasWord, request.wordEnabled, request.offset, current, items, deletable)
}
