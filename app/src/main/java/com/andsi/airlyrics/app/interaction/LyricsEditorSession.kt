package com.andsi.airlyrics.app.interaction

import android.content.Context
import com.andsi.airlyrics.app.host.toStorageItem
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.BroadcastLyricsChangedPublisher
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser
import com.andsi.airlyrics.lyrics.importer.BatchLyricsDocument
import com.andsi.airlyrics.lyrics.storage.LyricsFileNaming
import com.andsi.airlyrics.lyrics.storage.LyricsReplacementOps
import com.andsi.airlyrics.lyrics.LyricsAccess
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin
import com.andsi.airlyrics.lyrics.WordByWordBulkText
import com.andsi.airlyrics.lyrics.EditableWordByWordDocument
import com.andsi.airlyrics.lyrics.storage.WordByWordEditorStorage
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.ui.model.LocalLyricsUiChange
import com.andsi.airlyrics.ui.model.LocalLyricsUiItem
import com.andsi.airlyrics.ui.state.MainInteractionState
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_UNDO_STEPS = 20
private const val MAX_UNDO_CHARS = 1_000_000

internal enum class EditorNotice { READ_FAILED, SAVE_FAILED, DELETE_FAILED, VALID, INVALID }
internal enum class EditorMode { TIMELINE, TEXT, CODES }

internal data class EditorSession(
    val id: String,
    val item: LocalLyricsUiItem,
    val target: LyricsStorage.LocalLyricsEditTarget,
    val text: String,
    val selectionStart: Int = 0,
    val selectionEnd: Int = 0,
    val scrollY: Int = 0,
    val busy: Boolean = false,
    val notice: EditorNotice? = null,
    val invalidLines: List<Int> = emptyList(),
    val finished: LocalLyricsUiChange? = null,
    val access: LyricsAccess? = null,
    val untimedTranslation: String? = null,
    val mode: EditorMode = EditorMode.TIMELINE,
    val wordSource: EditableWordByWordDocument? = null,
    val timelineScrollY: Int = 0,
    val timelineTimes: Boolean = true,
    val bulkTimes: Boolean = target != LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD && !item.isUntimed,
    val unisonOrigin: UnisonLyricsOrigin? = null,
) {
    val bulkEditing: Boolean get() = mode != EditorMode.TIMELINE
    val showsTextEditor: Boolean get() = item.isUntimed || bulkEditing
    val hidesLineTimes: Boolean get() = mode == EditorMode.TEXT && target != LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD
    val displayText: String get() = if (hidesLineTimes) LrcTextWithoutTimes.hide(text) else text
    val wordTimeline: Boolean get() = !bulkEditing && (target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD)
}

internal class LyricsEditorSession(
    context: Context,
    private val interactions: MainInteractionState,
    private val scope: CoroutineScope,
    private val drafts: LyricsDraftStore = LyricsDraftStore.forSession(context, interactions, "editor-drafts"),
) {
    private val context = context.applicationContext
    private val current = MutableStateFlow<EditorSession?>(null)
    val state = current.asStateFlow()
    private var pendingWrite: Job? = null
    private var loading: Job? = null
    private var operation: Job? = null
    private var restored = false
    private var expiryJob: Job? = null
    private var bulkValidation: CachedBulkValidation? = null
    data class UndoEntry(val session: EditorSession, val removedText: IntRange?)

    private val history = ArrayDeque<UndoEntry>()
    val canUndo: Boolean get() = history.isNotEmpty()

    init { drafts.prune(interactions.read("editor")?.getString("id")) }

    fun restore() {
        if (restored) return
        restored = true
        val saved = interactions.read("editor") ?: return
        val item = saved.getBundle("item")?.toEditorItem() ?: return
        val target = LyricsStorage.LocalLyricsEditTarget.entries.find { it.name == saved.getString("target") } ?: return
        val id = saved.getString("id") ?: return
        loading = scope.launch {
            val draft = if (item.provenance == LyricsStorage.PROVENANCE_PROVIDER_CACHE) null else withContext(Dispatchers.IO) {
                runCatching { drafts.readDraft(id).get() }.getOrNull()
            }
            val session = loadEditor(id, item, target, draft?.text)
            if (session == null) {
                interactions.remove("editor")
                current.value = EditorSession(id, item, target, "", notice = EditorNotice.READ_FAILED)
            } else {
                current.value = session.copy(
                    selectionStart = saved.getInt("start"),
                    selectionEnd = saved.getInt("end"),
                    scrollY = saved.getInt("scroll"),
                    notice = if ((draft == null) && (item.provenance != LyricsStorage.PROVENANCE_PROVIDER_CACHE)) {
                        EditorNotice.READ_FAILED
                    } else null,
                    mode = when {
                        draft?.bulkEditing != true -> EditorMode.TIMELINE
                        target != LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD ->
                            if (saved.getBoolean("bulkTimes", true)) EditorMode.CODES else EditorMode.TEXT
                        draft.wordSource == null -> EditorMode.CODES
                        else -> EditorMode.TEXT
                    },
                    wordSource = draft?.wordSource?.let(EditableWordByWordDocument::parse),
                    timelineTimes = saved.getBoolean("timelineTimes", true),
                    bulkTimes = saved.getBoolean("bulkTimes", session.bulkTimes),
                    timelineScrollY = saved.getInt("timelineScroll", if (item.isUntimed) 0 else saved.getInt("scroll")),
                )
                watchExpiry()
            }
        }
    }

    fun open(
        item: LocalLyricsUiItem,
        target: LyricsStorage.LocalLyricsEditTarget,
        onSessionCreated: (String) -> Unit,
    ) {
        if (current.value?.busy == true) return
        cancel()
        restored = true
        val id = UUID.randomUUID().toString()
        interactions.write("editor") {
            putString("id", id); putBundle("item", item.toEditorBundle()); putString("target", target.name)
        }
        onSessionCreated(id)
        loading = scope.launch {
            val session = loadEditor(id, item, target)
            if (session == null) {
                interactions.remove("editor")
                current.value = null
                return@launch
            }
            current.value = session
            watchExpiry()
            flush()
        }
    }

    private suspend fun loadEditor(
        id: String,
        item: LocalLyricsUiItem,
        target: LyricsStorage.LocalLyricsEditTarget,
        draftText: String? = null,
    ): EditorSession? = withContext(Dispatchers.IO) {
        LyricsStorage.withStorageLock {
            val access = LyricsStorage.restrictedLyricsAccess(context, item.indexKey)
            if (item.provenance == LyricsStorage.PROVENANCE_PROVIDER_CACHE && access == null) {
                return@withStorageLock null
            }
            val text = draftText ?: runCatching { readText(item, target) }.getOrNull() ?: return@withStorageLock null
            EditorSession(
                id, item, target, text,
                access = access,
                untimedTranslation = LyricsStorage.untimedTranslation(context, item.toStorageItem()),
                unisonOrigin = LyricsStorage.unisonOriginForItem(context, item.indexKey, target),
            )
        }
    }

    private fun readText(item: LocalLyricsUiItem, target: LyricsStorage.LocalLyricsEditTarget): String? =
        if (target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD)
            WordByWordEditorStorage.read(context, item.toStorageItem())
        else LyricsStorage.readLocalLyricsItemText(context, item.toStorageItem(), target)

    fun edit(text: String, start: Int, end: Int, scroll: Int, changeStart: Int? = null, removed: Int = 0) {
        val old = current.value ?: return
        if (old.busy || old.finished != null) return
        val hiddenEdit = old.hidesLineTimes && changeStart != null
        val draftText = when {
            !old.hidesLineTimes -> text
            changeStart == null -> old.text
            else -> LrcTextWithoutTimes.edit(old.text, text, changeStart, removed)
        }
        val reveal = hiddenEdit && WordByWordBulkText.hasExplicitTime(text)
        fun selection(offset: Int): Int {
            val position = offset.coerceIn(0, text.length)
            if (!reveal) return position
            val plain = LrcTextWithoutTimes.mapOffset(text, position, toCodes = false)
            return LrcTextWithoutTimes.mapOffset(draftText, plain, toCodes = true)
        }
        val next = if (old.showsTextEditor) {
            val source = old.wordSource
            old.copy(
                wordSource = if (source != null && changeStart != null && old.text != text) {
                    WordByWordBulkText.applyEdit(source, old.text, text, changeStart, removed)
                } else source,
                text = draftText,
                mode = if (reveal) EditorMode.CODES else old.mode,
                bulkTimes = reveal || old.bulkTimes,
                selectionStart = selection(start),
                selectionEnd = selection(end),
                scrollY = scroll.coerceAtLeast(0),
            )
        } else {
            old.copy(text = text, timelineScrollY = scroll.coerceAtLeast(0))
        }
        if (next == old) return
        if (next.text != old.text) {
            val removedText = changeStart?.let { it until (it + removed) }
            history.addLast(UndoEntry(old, removedText))
            while ((history.size > MAX_UNDO_STEPS) ||
                ((history.size > 1) && (history.sumOf { entry -> entry.session.text.length } > MAX_UNDO_CHARS))
            ) {
                history.removeFirst()
            }
        }
        current.value = next
        saveMetadata(next)
        if (next.text != old.text) {
            bulkValidation = null
            pendingWrite?.cancel()
            pendingWrite = scope.launch { delay(300.milliseconds); flush() }
        }
    }

    fun undo(): UndoEntry? {
        val active = current.value ?: return null
        if (active.busy || active.finished != null) return null
        val (previous, removedText) = history.removeLastOrNull() ?: return null
        val restored = previous.copy(timelineTimes = active.timelineTimes, notice = null, invalidLines = emptyList())
        bulkValidation = null
        current.value = restored
        flush()
        return UndoEntry(restored, removedText)
    }

    fun toggleTimelineTimes(): Boolean? {
        val old = current.value ?: return null
        if (old.busy || old.mode != EditorMode.TIMELINE || old.finished != null) return null
        val next = old.copy(timelineTimes = !old.timelineTimes)
        current.value = next
        saveMetadata(next)
        return next.timelineTimes
    }

    fun switchMode(mode: EditorMode, onInvalid: (List<Int>) -> Unit): EditorSession? {
        val session = current.value ?: return null
        if (session.item.isUntimed || session.busy || session.finished != null || session.mode == mode) return null
        val wordLyrics = session.target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD
        val validation = if (session.bulkEditing && (wordLyrics || mode == EditorMode.TIMELINE)) {
            cachedBulkValidation(session)
        } else null
        val untimed = validation?.replacement?.isUntimed == true
        if (untimed && mode == EditorMode.TIMELINE) return null
        val timeline = if (validation != null) {
            validation.timelineText ?: run {
                onInvalid(validation.invalidLines)
                return null
            }
        } else session.text
        val document = if (wordLyrics && !untimed && mode != EditorMode.TIMELINE)
            EditableWordByWordDocument.parse(timeline) else null
        val text = when {
            document == null -> timeline
            mode == EditorMode.TEXT -> WordByWordBulkText.lyrics(document)
            else -> WordByWordBulkText.format(document)
        }
        fun mapped(offset: Int): Int = when {
            !session.bulkEditing -> offset
            !wordLyrics && mode != EditorMode.TIMELINE ->
                LrcTextWithoutTimes.mapOffset(text, offset, toCodes = mode == EditorMode.CODES)
            document == null -> offset
            mode == EditorMode.CODES -> WordByWordBulkText.mapOffset(session.text, text, offset, toCodes = true)
            else -> WordByWordBulkText.mapOffset(text, session.text, offset, toCodes = false)
        }
        val start = mapped(session.selectionStart)
        val next = session.copy(
            mode = mode, text = text,
            wordSource = when {
                mode != EditorMode.TEXT -> null
                untimed -> EditableWordByWordDocument(emptyList())
                else -> document
            },
            bulkTimes = if (mode == EditorMode.TIMELINE) session.mode == EditorMode.CODES else mode == EditorMode.CODES,
            selectionStart = start,
            selectionEnd = if (session.selectionEnd == session.selectionStart) start else mapped(session.selectionEnd),
            notice = null, invalidLines = emptyList(),
        )
        bulkValidation = null
        current.value = next
        flush()
        return next
    }

    private data class BulkValidation(
        val timelineText: String?,
        val canSave: Boolean,
        val invalidLines: List<Int> = emptyList(),
        val replacement: BatchLyricsDocument? = null,
    )

    private data class CachedBulkValidation(val id: String, val text: String, val result: BulkValidation)

    private fun cachedBulkValidation(session: EditorSession): BulkValidation {
        bulkValidation?.let { (id, text, result) ->
            if ((id == session.id) && (text == session.text)) return result
        }
        return validateBulk(session).also { bulkValidation = CachedBulkValidation(session.id, session.text, it) }
    }

    private fun validateBulk(session: EditorSession): BulkValidation {
        val text = session.text
        val source = session.wordSource
        val item = session.item
        val managed = item.indexKey.isNotBlank()
        val wordEditor = session.target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD
        if (WordByWordBulkText.isCleared(text)) {
            val timeline = if (wordEditor) {
                val empty = source?.copy(lines = emptyList()) ?: WordByWordBulkText.parse(text).document
                empty?.serialize()
            } else text
            return BulkValidation(timeline, canSave = true, replacement = BatchLyricsDocument(item.name, ""))
        }
        if (source != null && source.lines.isNotEmpty() && !WordByWordBulkText.hasExplicitTime(text)) {
            val (document, invalid) = WordByWordBulkText.editLyrics(source, text)
            return BulkValidation(document?.serialize(), !document?.lines.isNullOrEmpty(), invalid)
        }
        val hasLyrics = WordByWordBulkText.hasLyrics(text)
        if (!wordEditor && !hasLyrics) return BulkValidation(text, canSave = false)
        if (managed && hasLyrics && !WordByWordBulkText.hasTimingSyntax(text)) {
            val replacement = if (item.isUntimed) null else BatchLyricsDocument(item.name, text, isUntimed = true)
            return BulkValidation(text, canSave = true, replacement = replacement)
        }
        if (wordEditor) {
            val (document, invalid) = WordByWordBulkText.parseEdit(text)
            return BulkValidation(document?.serialize(), !document?.lines.isNullOrEmpty(), invalid)
        }
        if (managed && WordByWordLrcParser.hasWordTiming(text)) {
            val validation = WordByWordLrcParser.validateForStorage(text)
            if (!validation.isValid) return BulkValidation(null, canSave = false, validation.invalidLineNumbers)
            val parsed = WordByWordLrcParser.parseImport(text)
            val replacement = BatchLyricsDocument(item.name, parsed.lineLrc, parsed.wordByWordLines, parsed.metadataLines)
            return BulkValidation(text, canSave = true, replacement = replacement)
        }
        val (canSave, invalidLines) = LrcParser.validateForStorage(text)
        if (item.isUntimed || (!managed && LyricsFileNaming.isUntimedFile(item.name))) {
            val replacement = if (canSave && managed)
                BatchLyricsDocument(item.name, LrcParser.normalizeForStorage(text)) else null
            return BulkValidation(text, canSave = true, replacement = replacement)
        }
        return BulkValidation(text.takeIf { invalidLines.isEmpty() }, canSave, invalidLines)
    }

    private fun saveMetadata(session: EditorSession) {
        interactions.write("editor") {
            putString("id", session.id); putBundle("item", session.item.toEditorBundle())
            putString("target", session.target.name)
            putInt("start", session.selectionStart); putInt("end", session.selectionEnd); putInt("scroll", session.scrollY)
            putInt("timelineScroll", session.timelineScrollY)
            putBoolean("timelineTimes", session.timelineTimes)
            putBoolean("bulkTimes", session.bulkTimes)
        }
    }

    fun flush() {
        pendingWrite?.cancel()
        pendingWrite = null
        val session = current.value ?: return
        if ((session.finished != null) || (interactions.read("editor") == null)) return
        saveMetadata(session)
        if (session.item.provenance != LyricsStorage.PROVENANCE_PROVIDER_CACHE) {
            drafts.write(session.id, session.text, session.bulkEditing, session.wordSource)
        }
    }

    fun cancel() {
        if (current.value?.busy == true) return
        loading?.cancel(); pendingWrite?.cancel(); expiryJob?.cancel()
        history.clear()
        bulkValidation = null
        interactions.read("editor")?.getString("id")?.let(drafts::delete)
        interactions.remove("editor")
        if (interactions.read("confirmation")?.getString("operation") == "DELETE_EDITOR") interactions.remove("confirmation")
        current.value = null
    }

    private fun watchExpiry() {
        expiryJob?.cancel()
        val session = current.value ?: return
        val access = session.access ?: return
        expiryJob = scope.launch {
            delay((access.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0).milliseconds)
            if (current.value?.id == session.id) {
                operation?.cancel()
                current.value = current.value?.copy(busy = false)
                cancel()
                withContext(Dispatchers.IO) { LyricsStorage.pruneOnlineCache(context) }
            }
        }
    }

    fun consumeNotice() { current.value = current.value?.copy(notice = null, invalidLines = emptyList()) }
    fun acknowledgeCompletion() {
        history.clear()
        expiryJob?.cancel()
        expiryJob = null
        bulkValidation = null
        current.value = null
    }

    fun check() = operate { session ->
        val result = if (session.wordTimeline) {
            val document = EditableWordByWordDocument.parse(session.text)
            val invalid = document.invalidLines()
            LyricsStorage.LocalLyricsUpdateResult(invalid.isEmpty(), invalid)
        } else {
            val validation = validateBulk(session)
            LyricsStorage.LocalLyricsUpdateResult(validation.canSave, validation.invalidLines)
        }
        session.copy(notice = if (result.saved) EditorNotice.VALID else EditorNotice.INVALID, invalidLines = result.invalidLineNumbers)
    }

    fun save(onBulkInvalid: ((List<Int>) -> Unit)? = null) {
        val snapshot = current.value ?: return
        if (snapshot.busy || (snapshot.finished != null) || (operation?.isActive == true)) return
        val validation = if (snapshot.wordTimeline) null else cachedBulkValidation(snapshot)
        if ((validation != null) && (!validation.canSave || (validation.timelineText == null))) {
            if (!WordByWordBulkText.hasLyrics(snapshot.text)) return
            if (onBulkInvalid != null) onBulkInvalid(validation.invalidLines)
            else current.value = snapshot.copy(notice = EditorNotice.INVALID, invalidLines = validation.invalidLines)
            return
        }
        operate { session ->
            val text = validation?.timelineText ?: session.text
            val item = session.item.toStorageItem()
            val replacement = validation?.replacement
            val result = when {
                replacement != null -> LyricsReplacementOps.saveEdit(context, item, replacement)
                session.target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD ->
                    WordByWordEditorStorage.save(context, item, text)
                else -> LyricsStorage.updateLyricsItemTextWithResult(context, item, text)
            }
            if (result.saved) {
                BroadcastLyricsChangedPublisher(context).publish(SongIdentity(session.item.title, session.item.artist, session.item.album, session.item.durationMs))
                session.copy(finished = LocalLyricsUiChange.SAVED)
            } else session.copy(notice = if (result.invalidLineNumbers.isNotEmpty()) EditorNotice.INVALID else EditorNotice.SAVE_FAILED, invalidLines = result.invalidLineNumbers)
        }
    }

    fun delete() = operate(EditorNotice.DELETE_FAILED) { session ->
        when (val result = LyricsStorage.deleteLocalLyricsItem(context, session.item.toStorageItem())) {
            is LyricsStorage.DeleteLocalLyricsItemResult.Deleted -> {
                BroadcastLyricsChangedPublisher(context).publishDeleted(result.target)
                session.copy(finished = LocalLyricsUiChange.DELETED)
            }
            else -> session.copy(notice = EditorNotice.DELETE_FAILED)
        }
    }

    private fun operate(failure: EditorNotice = EditorNotice.SAVE_FAILED, block: (EditorSession) -> EditorSession) {
        val snapshot = current.value ?: return
        if (snapshot.busy || snapshot.finished != null || operation?.isActive == true) return
        if (snapshot.access?.isExpired() == true) { cancel(); return }
        flush()
        current.value = snapshot.copy(busy = true)
        operation = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { block(snapshot) }.getOrElse { snapshot.copy(notice = failure) }
            }.copy(busy = false)
            if (result.finished != null) {
                pendingWrite?.cancel()
                interactions.remove("editor")
                drafts.delete(result.id)
            }
            current.value = result
        }
    }
}
