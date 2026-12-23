package com.andsi.airlyrics.app.host

import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import com.andsi.airlyrics.app.interaction.EditorNotice
import android.view.View
import com.andsi.airlyrics.R
import com.andsi.airlyrics.lyrics.importer.wordByWordLyricsFormatErrorMessage
import com.andsi.airlyrics.lyrics.importer.plainLyricsFormatErrorMessage
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.ui.components.LocalLyricsRowView
import com.andsi.airlyrics.ui.components.showAirDialog
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.components.showAirInfoDialog
import com.andsi.airlyrics.ui.model.ConfirmationAction
import com.andsi.airlyrics.ui.state.confirmOperation
import com.andsi.airlyrics.ui.state.restoreOperationConfirmation
import com.andsi.airlyrics.ui.model.LocalLyricsUiItem
import com.andsi.airlyrics.ui.model.LocalLyricsUiChange
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.navigation.SettingsSubPage


internal fun MainActivityUiHost.localLyricsRowImpl(
    item: LocalLyricsUiItem,
    onLyricsChanged: ((LocalLyricsUiChange) -> Unit)? = null,
    badgeText: CharSequence? = null,
    onClickIntercept: (() -> Boolean)? = null,
): View {
    return LocalLyricsRowView(
        this,
        onOpen = { row, current ->
            generateSequence(row.parent as? View) { it.parent as? View }
                .filterIsInstance<ResponsivePage>().firstOrNull()?.rememberScrollAnchor(row)
            openLocalLyricsEditorForItem(row, current, onLyricsChanged)
        },
        onClickIntercept = onClickIntercept,
        badgeText = badgeText,
    ).apply { bind(item) }
}

private fun MainActivityUiHost.openLocalLyricsEditorForItem(
    row: LocalLyricsRowView,
    item: LocalLyricsUiItem,
    onLyricsChanged: ((LocalLyricsUiChange) -> Unit)?,
) {
    if (editorSession.state.value?.busy == true) return
    val target = if (item.hasWordByWordLyrics) LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD
        else LyricsStorage.LocalLyricsEditTarget.PLAIN
    editorChangeCallback = onLyricsChanged
    observeEditorSession()
    editorSession.open(item, target)
    editorOrigin = interactions.read("editor")?.getString("id")?.let { id ->
        LocalLyricsEditorOrigin(id, row, row.editorActivation)
    }
}

internal fun MainActivityUiHost.observeEditorSession() {
    if (editorObserverInstalled) return
    editorObserverInstalled = true
    editorSession.restore()
    activity.lifecycleScope.launch {
        var binding: EditorDialogBinding? = null
        activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
            combine(editorSession.state, windowGeneration) { session, _ -> session }.collect { session ->
                if (session == null) {
                    val hadEditor = binding != null
                    if (binding?.dialog?.isClosing != true) {
                        binding?.dialog?.dismiss()
                        binding = null
                    }
                    if (interactions.read("editor") == null) editorOrigin = null
                    if (hadEditor && (savedLyricsDeletionPending != null)) {
                        savedLyricsDeletionPending = null
                        lyricsSettingsContentRefresh?.invoke()
                    }
                    return@collect
                }
                val change = session.finished
                if (change != null) {
                    binding?.dialog?.dismiss()
                    binding = null
                    editorSession.acknowledgeCompletion()
                    val deletedKeys = savedLyricsDeletionPending
                    savedLyricsDeletionPending = null
                    when (change) {
                        LocalLyricsUiChange.SAVED -> showMessage(R.string.ui_saved)
                        LocalLyricsUiChange.DELETED -> {
                            if (deletedKeys != null && currentPage == Page.SETTINGS &&
                                settingsSubPage == SettingsSubPage.SAVED_LYRICS
                            ) {
                                savedLyricsDeletionRefresh?.invoke(deletedKeys)
                            }
                        }
                    }
                    editorChangeCallback?.invoke(change)
                    editorChangeCallback = null
                    return@collect
                }
                if (session.notice == EditorNotice.READ_FAILED && interactions.read("editor") == null) {
                    editorSession.cancel()
                    showAirInfoDialog(getString(R.string.ui_read_failed), getString(R.string.ui_cannot_read_this_lyric_file))
                    return@collect
                }
                if (binding?.id != session.id || binding?.dialog?.isShowing != true) {
                    binding?.dialog?.dismiss()
                    val origin = editorOrigin?.takeIf { it.sessionId == session.id }
                    if (origin != null) editorOrigin = null
                    binding = showLocalLyricsEditorSheet(session, origin) { closed ->
                        if (binding?.dialog === closed) binding = null
                    }
                }
                binding?.setBusy?.invoke(session.busy)
                restoreOperationConfirmation()
                session.notice?.let { notice ->
                    editorSession.consumeNotice()
                    when (notice) {
                        EditorNotice.INVALID -> when {
                            session.bulkEditing -> binding?.showBulkError?.invoke(session.invalidLines)
                            session.target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD ->
                                showWordByWordLyricsFormatErrorDialog(session.invalidLines)
                            else -> showLyricsFormatErrorDialog(session.invalidLines)
                        }
                        EditorNotice.VALID -> showAirDialog(title = getString(R.string.ui_format_looks_good))
                        EditorNotice.READ_FAILED -> showMessage(R.string.ui_read_failed)
                        EditorNotice.DELETE_FAILED -> {
                            if (savedLyricsDeletionPending != null) {
                                savedLyricsDeletionPending = null
                                lyricsSettingsContentRefresh?.invoke()
                            }
                            confirmOperation(
                                ConfirmationAction.DeleteEditor(session.id),
                                getString(R.string.ui_delete_saved_lyrics_failed),
                                session.item.displayTitle,
                                getString(R.string.search_retry),
                            )
                        }
                        EditorNotice.SAVE_FAILED -> showAirDialog(title = getString(R.string.ui_save_failed))
                    }
                }
            }
        }
    }
}

internal data class EditorDialogBinding(
    val id: String,
    val dialog: LyricsEditorBottomSheet,
    val setBusy: (Boolean) -> Unit,
    val showBulkError: (List<Int>) -> Unit,
)

private fun MainActivityUiHost.showLyricsFormatErrorDialog(invalidLineNumbers: List<Int>) {
    showAirDialog(
        title = getString(R.string.ui_invalid_format),
        message = plainLyricsFormatErrorMessage(invalidLineNumbers),
        positiveText = getString(R.string.ui_back_to_edit),
    )
}

private fun MainActivityUiHost.showWordByWordLyricsFormatErrorDialog(invalidLineNumbers: List<Int>) {
    showAirDialog(
        title = getString(R.string.ui_invalid_format),
        message = wordByWordLyricsFormatErrorMessage(invalidLineNumbers),
        positiveText = getString(R.string.ui_back_to_edit),
    )
}
