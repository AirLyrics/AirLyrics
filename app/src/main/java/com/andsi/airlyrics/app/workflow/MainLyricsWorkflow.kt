package com.andsi.airlyrics.app.workflow

import com.andsi.airlyrics.app.state.PendingLyricsImport
import com.andsi.airlyrics.app.state.toBundle
import com.andsi.airlyrics.app.state.toPendingLyricsImport
import android.app.Dialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainGraph
import com.andsi.airlyrics.app.state.LyricsImportType
import com.andsi.airlyrics.app.state.PendingLyricsOverwrite
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.i18n.localizedAssetText
import com.andsi.airlyrics.media.displayText
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.components.playTinyPulse
import com.andsi.airlyrics.ui.components.showAirDialog
import com.andsi.airlyrics.ui.components.showAirConfirmDialog
import com.andsi.airlyrics.ui.components.showLyricsFormatGuideDialog
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.ui.theme.colorOnAccent
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong

internal class MainLyricsWorkflow(
    private val graph: MainGraph,
) {
    private val activity
        get() = graph.activity
    private val state
        get() = graph.state
    private val uiHost
        get() = graph.uiHost
    private val feedback
        get() = graph.feedback

    private var importDialog: Dialog? = null
    private var formatDialog: Dialog? = null
    private var overwriteDialog: Dialog? = null

    fun restoreInteractionDialogs() {
        uiHost.interactions.read("importChoices")?.let { saved ->
            saved.getBundle("request")?.toPendingLyricsImport()?.let {
                showImportLyricsDialog(it.target, saved.getBoolean("plain"), saved.getBoolean("word"))
            }
        }
        if (uiHost.interactions.read("formatGuide") != null) showLyricsFormatGuideDialog()
    }

    fun restorePendingOverwriteConfirmation() {
        state.pendingLyricsOverwrite?.let(::showOverwriteConfirmation)
    }

    fun showOverwriteConfirmation(request: PendingLyricsOverwrite) {
        if (overwriteDialog?.isShowing == true) return
        val importAsWordByWord = request.type == LyricsImportType.WORD_BY_WORD
        val overwriteMessage = request.target.displayText + "\n\n" + activity.getString(
            if (importAsWordByWord) {
                R.string.ui_word_by_word_overwrite_message
            } else {
                R.string.ui_overwrite_plain_lyrics_msg
            },
        )
        overwriteDialog = uiHost.showAirConfirmDialog(
            title = activity.getString(
                if (importAsWordByWord) {
                    R.string.ui_overwrite_local_word_by_word_lyrics
                } else {
                    R.string.ui_overwrite_plain_lyrics
                },
            ),
            message = overwriteMessage,
            positiveText = activity.getString(R.string.ui_overwrite),
            onPositive = {
                if (!activity.isDestroyed) graph.viewModel.confirmLyricsOverwrite(request)
            },
            onNegative = {
                if (!activity.isDestroyed) graph.viewModel.clearPendingLyricsOverwrite(request)
            },
        )
    }

    fun handleLyricsDirectorySelected(uri: Uri) {
        val permissionGranted = runCatching {
            activity.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.isSuccess

        if (!permissionGranted) {
            feedback.showError(R.string.ui_lyrics_folder_permission_failed)
            return
        }

        graph.viewModel.setLyricsDirectory(uri)
    }

    fun usesPlayerOffset(): Boolean? = graph.viewModel.currentMediaInfo()?.sourcePackage
        ?.takeIf { it.isNotBlank() }?.let { LyricsOffsetStore.usesPlayerOffset(activity, it) }

    fun setUsePlayerOffset(enabled: Boolean) {
        val media = graph.viewModel.currentMediaInfo() ?: return
        LyricsOffsetStore.setUsePlayerOffset(activity, media.sourcePackage, enabled)
        graph.floatingController.applyLyricsOffset(LyricsOffsetStore.getOffsetMs(activity, media.toSongIdentity(), media.sourcePackage))
    }

    fun currentLyricsOffsetMs(): Long? {
        val media = graph.viewModel.currentMediaInfo() ?: return null
        return LyricsOffsetStore.getOffsetMs(activity, media.toSongIdentity(), media.sourcePackage)
    }

    fun beginOffsetEdit(): ((Long) -> Unit)? {
        val target = graph.viewModel.currentMediaInfo() ?: return null
        val player = LyricsOffsetStore.usesPlayerOffset(activity, target.sourcePackage)
        return apply@{ offsetMs ->
            val media = graph.viewModel.currentMediaInfo() ?: return@apply
            if (media.sourcePackage != target.sourcePackage) return@apply
            if (player != usesPlayerOffset()) return@apply
            if (!player && !media.toSongIdentity().matchesRecording(target.toSongIdentity())) return@apply
            val saved = LyricsOffsetStore.setOffsetMs(activity, media.toSongIdentity(), offsetMs, media.sourcePackage)
            graph.floatingController.applyLyricsOffset(saved)
        }
    }

    fun resetLyricsOffsetForCurrentMedia(): Boolean {
        val media = graph.viewModel.currentMediaInfo() ?: return false
        LyricsOffsetStore.resetOffset(activity, media.toSongIdentity(), media.sourcePackage)
        graph.floatingController.applyLyricsOffset(0L)
        return true
    }

    fun showImportLyricsDialog(
        target: SongIdentity,
        plainImportEnabled: Boolean,
        wordByWordImportEnabled: Boolean,
    ) {
        if (importDialog?.isShowing == true) return
        uiHost.interactions.write("importChoices") {
            putBundle("request", PendingLyricsImport(target, LyricsImportType.PLAIN).toBundle())
            putBoolean("plain", plainImportEnabled); putBoolean("word", wordByWordImportEnabled)
        }
        lateinit var dialog: Dialog

        fun launchImport(type: LyricsImportType) {
            graph.viewModel.beginLyricsImport(target, type)
            dialog.dismiss()
        }

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                uiHost.dp(AirUiTokens.Space.PageH),
                uiHost.dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
                uiHost.dp(AirUiTokens.Space.PageH),
                uiHost.dp(AirUiTokens.Space.Sm),
            )

            addView(
                TextView(activity).apply {
                    text = target.displayText
                    textSize = AirUiTokens.TextSize.Button
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(uiHost.colorTextStrong)
                    setPadding(0, 0, 0, uiHost.dp(AirUiTokens.Space.Xl))
                },
            )

            addView(
                importLyricsChoiceRow(
                    title = activity.getString(R.string.ui_lyrics_import_formats),
                    subtitle = if (plainImportEnabled) {
                        null
                    } else {
                        activity.getString(R.string.ui_plain_lrc_blocked_by_word_by_word)
                    },
                    primary = true,
                    rowEnabled = plainImportEnabled,
                ) { launchImport(LyricsImportType.PLAIN) },
            )

            addView(
                importLyricsChoiceRow(
                    title = activity.getString(R.string.ui_word_by_word_lyrics_lrc_file),
                    subtitle = if (wordByWordImportEnabled) {
                        null
                    } else {
                        activity.getString(R.string.ui_word_by_word_blocked_by_plain_lrc)
                    },
                    primary = false,
                    rowEnabled = wordByWordImportEnabled,
                ) { launchImport(LyricsImportType.WORD_BY_WORD) },
            )

            addView(
                importLyricsChoiceRow(
                    title = activity.getString(R.string.ui_lyrics_format_guide),
                    subtitle = activity.getString(R.string.ui_view_lrc_examples_hint),
                    primary = false,
                ) { showLyricsFormatGuideDialog() },
            )
        }

        dialog = uiHost.showAirDialog(
            title = activity.getString(R.string.ui_choose_import_type),
            positiveText = null,
            negativeText = activity.getString(R.string.ui_cancel),
            body = { addView(content) },
            onUserDismiss = { uiHost.interactions.remove("importChoices") },
        )
        importDialog = dialog
    }

    private fun importLyricsChoiceRow(
        title: String,
        subtitle: String?,
        primary: Boolean,
        rowEnabled: Boolean = true,
        onClick: () -> Unit,
    ): TextView {
        return TextView(activity).apply {
            text = subtitle?.let {
                activity.getString(R.string.ui_title_subtitle, title, it)
            } ?: title
            textSize = AirUiTokens.TextSize.Button
            typeface = Typeface.DEFAULT_BOLD
            val usePrimary = primary && rowEnabled
            isEnabled = rowEnabled
            alpha = if (rowEnabled) 1f else 0.68f
            setTextColor(
                when {
                    !rowEnabled -> uiHost.colorTextMuted
                    usePrimary -> uiHost.colorOnAccent
                    else -> uiHost.colorTextStrong
                },
            )
            setLineSpacing(uiHost.dp(AirUiTokens.Space.Xxs).toFloat(), 1f)
            setPadding(
                uiHost.dp(AirUiTokens.Space.ButtonH),
                uiHost.dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
                uiHost.dp(AirUiTokens.Space.ButtonH),
                uiHost.dp(AirUiTokens.Space.Xxl + AirUiTokens.Space.Xxs),
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(0, uiHost.dp(AirUiTokens.Space.Xl), 0, 0)
            }
            background = GradientDrawable().apply {
                cornerRadius = uiHost.dp(AirUiTokens.Radius.Sm).toFloat()
                if (usePrimary) {
                    setColor(uiHost.colorAccent)
                } else {
                    setColor(uiHost.colorSurfaceLight)
                    setStroke(uiHost.dp(AirUiTokens.Stroke.Hairline), uiHost.colorStroke)
                }
            }
            if (rowEnabled) {
                enableSoftPressFeedback(0.97f)
                setOnClickListener {
                    onClick()
                    playTinyPulse(this)
                }
            }
        }
    }

    private fun showLyricsFormatGuideDialog() {
        if (formatDialog?.isShowing == true) return
        val lrcGuide = activity.localizedAssetText(
            baseName = "help/lyrics_format",
            fallback = activity.getString(R.string.ui_lyrics_format_lrc_guide_body),
        )
        val ttmlGuide = activity.localizedAssetText(
            baseName = "help/lyrics_format_ttml",
            fallback = activity.getString(R.string.ui_lyrics_format_ttml_guide_body),
        )

        formatDialog = uiHost.showLyricsFormatGuideDialog(
            lrcGuide = lrcGuide,
            ttmlGuide = ttmlGuide,
        )
    }
}
