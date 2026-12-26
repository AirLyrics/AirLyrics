package com.andsi.airlyrics.app.host

import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.NoCopySpan
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.core.text.scale
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.core.widget.doBeforeTextChanged
import androidx.core.widget.doOnTextChanged
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.interaction.EditableLrcDocument
import com.andsi.airlyrics.app.interaction.EditorMode
import com.andsi.airlyrics.app.interaction.EditorSession
import com.andsi.airlyrics.core.model.ButtonStyle
import com.andsi.airlyrics.core.model.displayText
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.i18n.lyrics.localizedUnisonAttributionTitle
import com.andsi.airlyrics.lyrics.lyricsAttribution
import com.andsi.airlyrics.lyrics.parser.LrcParser
import com.andsi.airlyrics.lyrics.WordByWordBulkText
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.EditableWordByWordDocument
import com.andsi.airlyrics.lyrics.WordByWordTextEditor
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.ui.components.AirTonalButtonTone
import com.andsi.airlyrics.ui.components.CaretEditText
import com.andsi.airlyrics.ui.components.ExpandableSection
import com.andsi.airlyrics.ui.components.SettingsPanelUndoButton
import com.andsi.airlyrics.ui.components.SettingsUndoAction
import com.andsi.airlyrics.ui.components.airTonalButtonStyle
import com.andsi.airlyrics.ui.components.airIconView
import com.andsi.airlyrics.ui.components.applyAirScrollbar
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.components.styleAirTonalButton
import com.andsi.airlyrics.ui.model.ConfirmationAction
import com.andsi.airlyrics.ui.state.confirmOperation
import com.andsi.airlyrics.ui.theme.colorBackground
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorDanger
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorSurfaceLight
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
internal fun MainActivityUiHost.showLocalLyricsEditorSheet(
    session: EditorSession,
    origin: LocalLyricsEditorOrigin? = null,
    onDismissed: (LyricsEditorBottomSheet) -> Unit = {},
): EditorDialogBinding {
    val wordLyrics = session.target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD
    var mode = session.mode
    var showingText = session.showsTextEditor
    var timelineText = session.text.takeUnless { showingText }
    fun timelineDocument(text: String): EditableLrcDocument =
        if (session.target == LyricsStorage.LocalLyricsEditTarget.WORD_BY_WORD) {
            EditableLrcDocument.fromWords(text)
        } else {
            EditableLrcDocument.from(text)
        }

    lateinit var lineEditor: FloatingLineEditor
    val dialog = LyricsEditorBottomSheet(
        this,
        origin,
        lineEditorVisible = { lineEditor.isOpen },
        closeLineEditor = { lineEditor.close() },
    ) {
        if (editorSession.state.value?.id == session.id) editorSession.cancel()
    }
    val sheet = FrameLayout(this).apply {
        clipChildren = false
        clipToPadding = false
        background = GradientDrawable().apply {
            setColor(colorCard)
            val radius = dp(AirUiTokens.Radius.Dialog).toFloat()
            cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
    }
    val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    lateinit var undoEdit: () -> Unit
    val undo = SettingsPanelUndoButton(this) { undoEdit() }.apply {
        setPresentation(showLabel = false, targetBudget = 0)
        setTag(R.id.interaction_anchor, "lyrics.editor.undo")
    }
    val toolbar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    val handle = View(this).apply {
        background = roundedFill(colorStroke, dp(2))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val content = object : LinearLayout(this) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val compact = showingText && MeasureSpec.getSize(heightMeasureSpec) < dp(400)
            header.isVisible = !compact
            handle.isVisible = !compact
            val destination = if (compact) toolbar else header
            if (undo.parent !== destination) {
                (undo.parent as ViewGroup).removeView(undo)
                destination.addView(undo, 1)
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(10), dp(20), dp(20))
    }
    sheet.addView(content, FrameLayout.LayoutParams(-1, -2))
    content.addView(
        handle,
        LinearLayout.LayoutParams(dp(34), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(16)
        },
    )

    val songTitle = TextView(this).apply {
        text = session.item.displayTitle
        textSize = AirUiTokens.TextSize.PageTitle
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(colorTextStrong)
        maxLines = 2
        ViewCompat.setAccessibilityHeading(this, true)
    }
    header.addView(songTitle, LinearLayout.LayoutParams(0, -2, 1f))
    header.addView(undo, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
    val buttons = mutableListOf<View>()
    if (session.item.canDelete) {
        val delete = airIconView(
            R.drawable.ic_air_delete,
            colorDanger,
            getString(R.string.ui_delete_saved_lyrics_action, session.item.displayTitle),
        ).apply {
            setOnClickListener {
                dialog.settleForChildWindow()
                confirmOperation(
                    action = ConfirmationAction.DeleteEditor(session.id),
                    title = getString(R.string.ui_delete_saved_lyrics_confirm, session.item.displayTitle),
                    message = getString(R.string.ui_delete_all_saved_lyrics_message),
                    positiveText = getString(R.string.ui_delete),
                )
            }
        }
        buttons += delete
        header.addView(delete, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
    }
    content.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

    val timelineAvailable = !session.item.isUntimed
    val modeSwitch = LyricsEditorModeSwitch(this, mode, timelineAvailable)
    toolbar.apply {
        addView(modeSwitch.view, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }

    val list = RecyclerView(this).apply {
        applyAirScrollbar(this@showLocalLyricsEditorSheet)
        layoutManager = LinearLayoutManager(this@showLocalLyricsEditorSheet)
        itemAnimator = null
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        setPadding(dp(6), dp(6), dp(6), dp(6))
        clipToPadding = false
    }
    val editorBody = FrameLayout(this).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(AirUiTokens.Radius.Sm).toFloat()
            setColor(colorSurfaceLight)
            setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
        }
        clipToOutline = true
        addView(list, FrameLayout.LayoutParams(-1, -1))
    }
    val overlay = FrameLayout(this).apply {
        visibility = View.GONE
        clipChildren = false
        clipToPadding = false
    }
    val save = sheetButton(getString(R.string.ui_save_changes), AirTonalButtonTone.SELECTED)
    val undoAction = SettingsUndoAction(getString(R.string.ui_undo_last_change))
    fun updateUndo(busy: Boolean) {
        undo.updateAction(if (!busy && editorSession.canUndo) undoAction else null)
    }
    fun enableSave(enabled: Boolean) {
        save.isEnabled = enabled
        save.alpha = if (enabled) 1f else 0.5f
    }
    fun canSaveTimeline(document: EditableLrcDocument) =
        document.rows.none { it.isTimed } || document.rows.any { it.isTimed && it.lyric.isNotBlank() }

    fun onDocumentChanged(document: EditableLrcDocument) {
        enableSave(canSaveTimeline(document))
        val text = document.serialize()
        timelineText = text
        editorSession.edit(text, 0, 0, list.computeVerticalScrollOffset())
        updateUndo(busy = false)
    }

    val rows = LrcRowsAdapter(
        this,
        timelineText?.let(::timelineDocument) ?: EditableLrcDocument.from(""),
        onAction = { row, anchor, insert -> lineEditor.open(row, anchor, insert) },
        onDelete = ::onDocumentChanged,
    )
    list.adapter = rows

    val rawInput = object : CaretEditText(this) {
        var onSelectionChange: (() -> Unit)? = null

        override fun onSelectionChanged(selStart: Int, selEnd: Int) {
            super.onSelectionChanged(selStart, selEnd)
            onSelectionChange?.invoke()
        }
    }
    rawInput.apply {
        isSaveEnabled = session.access == null
        hint = getString(R.string.ui_lyrics)
        contentDescription = getString(R.string.ui_lyrics)
        textSize = AirUiTokens.TextSize.Body
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setHorizontallyScrolling(false)
        setTextColor(colorTextStrong)
        setHintTextColor(colorTextMuted)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setLineSpacing(dp(4).toFloat(), 1f)
        background = null
    }
    val textPane = NestedScrollView(this).apply {
        applyAirScrollbar(this@showLocalLyricsEditorSheet)
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        val translation = session.untimedTranslation?.takeIf { session.item.isUntimed }
        if (translation == null) {
            addView(rawInput, ViewGroup.LayoutParams(-1, -2))
        } else {
            addView(
                LinearLayout(this@showLocalLyricsEditorSheet).apply {
                    orientation = LinearLayout.VERTICAL
                    rawInput.minLines = 8
                    addView(rawInput, LinearLayout.LayoutParams(-1, -2))
                    addView(
                        TextView(this@showLocalLyricsEditorSheet).apply {
                            text = getString(R.string.search_translation)
                            textSize = AirUiTokens.TextSize.Caption
                            setTextColor(colorTextMuted)
                            setPadding(dp(12), dp(8), dp(12), dp(4))
                        },
                    )
                    addView(
                        TextView(this@showLocalLyricsEditorSheet).apply {
                            text = translation
                            textSize = AirUiTokens.TextSize.Body
                            setTextColor(colorTextStrong)
                            setTextIsSelectable(true)
                            setPadding(dp(12), 0, dp(12), dp(12))
                        },
                    )
                },
                ViewGroup.LayoutParams(-1, -2),
            )
        }
    }
    val textMotion = TimecodeTextMotion(textPane, rawInput, dp(AirUiTokens.Motion.InputDialogTravelDp))
    val timecodes = TimecodeToggle(this, sheet) { progress ->
        if (showingText) textMotion.render(progress) else rows.renderTimes(progress)
    }.also {
        rows.setTimesVisible(session.timelineTimes)
        it.showTimes(if (showingText) mode == EditorMode.CODES else session.timelineTimes, animate = false)
        val size = dp(AirUiTokens.Layout.IconTouchSize)
        toolbar.addView(it, LinearLayout.LayoutParams(size, size).apply { marginStart = dp(8) })
        if (!timelineAvailable) {
            it.isEnabled = false
            it.alpha = 0.5f
        } else buttons += it
    }
    if (showingText) {
        list.visibility = View.GONE
        editorBody.addView(textPane, FrameLayout.LayoutParams(-1, -1))
    }
    var animatedPane: View? = null
    val initialRows = if (showingText) session.text.lineSequence().take(9).count() else rows.itemCount
    val preferredEditorHeight = if (!timelineAvailable) dp(280) else dp((initialRows.coerceAtMost(9) * 64).coerceAtLeast(280))
    content.addView(editorBody, LinearLayout.LayoutParams(-1, preferredEditorHeight, 1f))
    val bulkError = TextView(this).apply {
        visibility = if (timelineAvailable && !wordLyrics) View.INVISIBLE else View.GONE
        setText(R.string.ui_lyrics_bulk_empty)
        textSize = AirUiTokens.TextSize.Caption
        setTextColor(colorDanger)
        setPadding(dp(6), dp(6), dp(6), 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    content.addView(bulkError, LinearLayout.LayoutParams(-1, -2))

    val attribution = lyricsAttribution(session.unisonOrigin, session.access) { localizedUnisonAttributionTitle() }
    if (attribution != null) {
        content.addView(
            TextView(this).apply {
                text = attribution.displayText()
                textSize = AirUiTokens.TextSize.Tiny
                setTextColor(colorTextMuted)
                movementMethod = android.text.method.LinkMovementMethod.getInstance()
                setPadding(0, dp(7), 0, 0)
            },
        )
    }
    session.access?.let { access ->
        content.addView(
            TextView(this).apply {
                text = getString(
                    R.string.ui_spicy_expiry,
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(access.expiresAtMs)),
                )
                textSize = AirUiTokens.TextSize.Caption
                setTextColor(colorTextMuted)
            },
        )
    }

    val footer = LinearLayout(this).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    val cancel = sheetButton(getString(R.string.ui_cancel), AirTonalButtonTone.DEFAULT) {
        dialog.dismissEditor()
    }
    buttons += cancel
    buttons += save
    footer.addView(cancel)
    footer.addView(save, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
    content.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

    var restoringText = false
    fun updateSaveAvailability(busy: Boolean) {
        updateUndo(busy)
        val canSave = if (showingText) {
            val text = rawInput.text ?: ""
            WordByWordBulkText.isCleared(text) || WordByWordBulkText.hasLyrics(text)
        } else canSaveTimeline(rows.document)
        enableSave(!busy && canSave)
    }

    val cursorBounds = Rect()
    fun revealTextCursor(offset: Int = rawInput.selectionEnd) {
        val layout = rawInput.layout ?: return
        if (!showingText || (offset < 0)) return
        val line = layout.getLineForOffset(offset.coerceAtMost(rawInput.length()))
        val padding = rawInput.totalPaddingTop
        val margin = dp(8)
        val lineTop = padding + layout.getLineTop(line)
        val lineBottom = padding + layout.getLineBottom(line)
        cursorBounds.left = 0
        cursorBounds.top = (lineTop - margin).coerceAtLeast(0)
        cursorBounds.right = 1
        cursorBounds.bottom = (lineBottom + margin).coerceAtMost(rawInput.height)
        textPane.offsetDescendantRectToMyCoords(rawInput, cursorBounds)
        val scrollY = textPane.scrollY
        val visibleTop = scrollY + textPane.paddingTop
        val visibleBottom = scrollY + (textPane.height - textPane.paddingBottom)
        when {
            cursorBounds.bottom > visibleBottom -> textPane.scrollBy(0, cursorBounds.bottom - visibleBottom)
            cursorBounds.top < visibleTop -> textPane.scrollBy(0, cursorBounds.top - visibleTop)
        }
    }

    var errorShake: ObjectAnimator? = null
    fun clearBulkError() {
        if (bulkError.isVisible) {
            bulkError.animate().cancel()
            errorShake?.cancel()
            bulkError.translationX = 0f
            bulkError.visibility = if (wordLyrics) View.GONE else View.INVISIBLE
        }
    }

    fun showBulkError(lines: List<Int>) {
        val line = lines.firstOrNull()
        val message = when {
            line == null -> getString(R.string.ui_lyrics_bulk_empty)
            wordLyrics && mode == EditorMode.TEXT -> getString(R.string.ui_lyrics_word_structure, line)
            else -> getString(R.string.ui_lyrics_bulk_invalid_line, line)
        }
        val firstDisplay = !bulkError.isVisible
        val changed = firstDisplay || (bulkError.text != message)
        if (bulkError.text != message) bulkError.text = message
        if (firstDisplay) {
            bulkError.visibility = View.VISIBLE
            bulkError.alpha = 1f
            bulkError.translationY = 0f
            if (ValueAnimator.areAnimatorsEnabled()) {
                bulkError.alpha = 0.55f
                bulkError.translationY = -dp(3).toFloat()
                bulkError.animate().alpha(1f).translationY(0f)
                    .setDuration(AirUiTokens.Layout.FastFadeMs).start()
            }
        }

        errorShake?.cancel()
        if (ValueAnimator.areAnimatorsEnabled()) {
            val distance = dp(5).toFloat()
            errorShake = ObjectAnimator.ofFloat(
                bulkError, View.TRANSLATION_X,
                bulkError.translationX, -distance, distance, -distance * 0.45f, 0f,
            ).apply { duration = 225L; start() }
        } else {
            bulkError.translationX = 0f
        }

        if (changed && (line != null)) {
            val text = rawInput.text ?: return
            val offset = sourceNewline.findAll(text).take(line - 1).lastOrNull()?.range?.last?.plus(1) ?: 0
            if ((rawInput.selectionStart != offset) || (rawInput.selectionEnd != offset)) {
                rawInput.setSelection(offset)
            }
            revealTextCursor(offset)
        }
    }

    val saveTextPosition = Runnable {
        val current = editorSession.state.value?.takeIf { it.id == session.id } ?: return@Runnable
        if (showingText && !restoringText) {
            editorSession.edit(current.text, rawInput.selectionStart, rawInput.selectionEnd, textPane.scrollY)
        }
    }
    fun queueTextPosition() {
        if (showingText && !restoringText) {
            textPane.removeCallbacks(saveTextPosition)
            textPane.postDelayed(saveTextPosition, 140L)
        }
    }
    rawInput.onSelectionChange = ::queueTextPosition

    fun captureRaw(changeStart: Int? = null, removed: Int = 0) {
        if (showingText && !restoringText && (editorSession.state.value?.id == session.id)) {
            textPane.removeCallbacks(saveTextPosition)
            editorSession.edit(
                rawInput.text.toString(), rawInput.selectionStart, rawInput.selectionEnd,
                textPane.scrollY, changeStart, removed,
            )
            updateSaveAvailability(editorSession.state.value?.busy == true)
        }
    }
    save.setOnClickListener {
        captureRaw()
        if (save.isEnabled) editorSession.save(::showBulkError)
    }

    var changedStart = 0
    var changedEnd = 0
    var removedCount = 0
    var textReveal: ValueAnimator? = null
    rawInput.doBeforeTextChanged { _, _, _, _ ->
        textReveal?.cancel()
        textReveal = null
        saveTextPosition.run()
    }
    rawInput.doOnTextChanged { _, start, before, count ->
        removedCount = before
        changedStart = start
        changedEnd = start + count
    }
    textPane.setOnScrollChangeListener { _, _, _, _, _ -> queueTextPosition() }
    rawInput.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { interactionUi.snapshot(v) { captureRaw() } }
            override fun onViewDetachedFromWindow(v: View) {
                textPane.removeCallbacks(saveTextPosition)
                interactionUi.forgetSnapshot(v)
            }
        },
    )

    fun showText(next: EditorSession, switchingTimes: Boolean = false) {
        restoringText = true
        rawInput.typeface = if (mode == EditorMode.CODES) Typeface.MONOSPACE else Typeface.DEFAULT
        val displayed = next.displayText
        if (rawInput.text.toString() != displayed) rawInput.setText(displayed)
        val start = next.selectionStart.coerceIn(0, rawInput.length())
        val end = next.selectionEnd.coerceIn(0, rawInput.length())
        rawInput.setSelection(start, end)
        restoringText = false
        textPane.doOnNextLayout {
            if (showingText && (rawInput.selectionStart == start) && (rawInput.selectionEnd == end) &&
                (rawInput.text?.toString() == displayed)
            ) {
                restoringText = true
                textPane.scrollTo(0, next.scrollY)
                if (switchingTimes) revealTextCursor()
                restoringText = false
            }
        }
    }

    fun restoreTimelineScroll(scrollY: Int) {
        list.doOnNextLayout { if (!showingText && (scrollY > 0)) list.scrollBy(0, scrollY) }
    }

    fun captureTimelinePosition() {
        if (showingText) return
        val current = editorSession.state.value?.takeIf { it.id == session.id } ?: return
        editorSession.edit(current.text, 0, 0, list.computeVerticalScrollOffset())
    }
    interactionUi.snapshot(list, ::captureTimelinePosition)

    fun renderDraft(next: EditorSession, undoing: Boolean = false) {
        val paneChanged = showingText != next.showsTextEditor
        val switchingTimes = showingText && next.showsTextEditor && mode != next.mode
        mode = next.mode
        showingText = next.showsTextEditor
        clearBulkError()
        modeSwitch.select(mode)
        if (switchingTimes) {
            textMotion.begin(mode == EditorMode.CODES)
            showText(next, switchingTimes = true)
            updateSaveAvailability(next.busy)
            timecodes.showTimes(mode == EditorMode.CODES)
            return
        }
        textMotion.finish()
        timecodes.showTimes(if (showingText) mode == EditorMode.CODES else next.timelineTimes, animate = false)
        animatedPane?.let { pane ->
            pane.animate().cancel()
            pane.alpha = 1f
            pane.translationX = 0f
        }
        if (showingText) {
            list.visibility = View.GONE
            if (textPane.parent == null) editorBody.addView(textPane, FrameLayout.LayoutParams(-1, -1))
            showText(next)
        } else {
            rawInput.clearFocus()
            getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(rawInput.windowToken, 0)
            editorBody.removeView(textPane)
            list.visibility = View.VISIBLE
            if (timelineText != next.text) {
                timelineText = next.text
                rows.replaceDocument(timelineDocument(next.text), undoing && !paneChanged)
                (list.layoutManager as LinearLayoutManager).scrollToPosition(0)
                restoreTimelineScroll(next.timelineScrollY)
            }
        }
        updateSaveAvailability(next.busy)
        if (paneChanged) {
            animatedPane = (if (showingText) textPane else list).also { revealEditorPane(it, showingText) }
        }
    }

    rawInput.doAfterTextChanged {
        if (it != null && mode == EditorMode.CODES) {
            tintEditorTags(it, changedStart, changedEnd, colorTextMuted)
        }
        if (!restoringText) {
            clearBulkError()
            if (rawInput.isFocused) rawInput.post { if (rawInput.isFocused) revealTextCursor() }
            captureRaw(changedStart, removedCount)
            val draft = editorSession.state.value
            if (draft?.id == session.id && draft.mode != mode) renderDraft(draft)
        }
    }

    fun changeMode(requested: EditorMode) {
        if (mode == requested) return
        if (showingText) captureRaw() else captureTimelinePosition()
        val next = editorSession.switchMode(requested, ::showBulkError)
        if (next == null) {
            modeSwitch.select(mode)
            return
        }
        renderDraft(next)
    }

    undoEdit = {
        if (!lineEditor.isOpen && editorSession.state.value?.id == session.id) {
            textPane.removeCallbacks(saveTextPosition)
            editorSession.undo()?.let { (next, removedText) ->
                val reveal = showingText && next.mode == mode && ValueAnimator.areAnimatorsEnabled()
                renderDraft(next, undoing = true)
                if (reveal && removedText != null) textReveal = rawInput.revealRestoredText(removedText)
                undo.animateUndo()
            }
        }
    }

    modeSwitch.setOnModeClick { requested ->
        if (requested == EditorMode.TIMELINE) changeMode(requested)
        else if (!showingText) {
            val showCodes = editorSession.state.value?.bulkTimes == true
            changeMode(if (showCodes) EditorMode.CODES else EditorMode.TEXT)
        }
    }
    if (timelineAvailable) timecodes.setOnClickListener {
        if (showingText) {
            changeMode(if (mode == EditorMode.CODES) EditorMode.TEXT else EditorMode.CODES)
        } else {
            val shown = editorSession.toggleTimelineTimes() ?: return@setOnClickListener
            rows.setTimesVisible(shown)
            timecodes.showTimes(shown)
        }
    }

    sheet.addView(overlay, FrameLayout.LayoutParams(-1, -1))
    lineEditor = FloatingLineEditor(this, sheet, overlay, rows, { dialog.visibleHeight }, ::onDocumentChanged)
    list.addOnScrollListener(
        object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) captureTimelinePosition()
            }
        },
    )

    sheet.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> lineEditor.reposition() }
    editorBody.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        val height = bottom - top
        val oldHeight = oldBottom - oldTop
        if (showingText && rawInput.isFocused && (height < oldHeight)) {
            editorBody.post { if (rawInput.isFocused) revealTextCursor() }
        }
    }

    dialog.setEditorContent(sheet, content)
    dialog.setOnShowListener {
        if (showingText) showText(session) else restoreTimelineScroll(session.timelineScrollY)
        updateSaveAvailability(session.busy)
        if (origin?.visibleRow() != null) {
            songTitle.isFocusableInTouchMode = true
            songTitle.requestFocus()
        }
    }
    dialog.setOnDismissListener {
        textReveal?.cancel()
        undo.finishAnimation()
        animatedPane?.animate()?.cancel()
        textMotion.finish()
        bulkError.animate().cancel()
        errorShake?.cancel()
        interactionUi.forgetSnapshot(list)
        lineEditor.dispose()
        interactionUi.forget(dialog)
        if (!interactionUi.releasing && !activity.isChangingConfigurations && !activity.isDestroyed &&
            editorSession.state.value?.let { it.id == session.id && it.finished == null } == true
        ) editorSession.cancel()
        dialog.restoreOriginFocus()
        onDismissed(dialog)
    }
    interactionUi.register(dialog, dialog::dismiss)
    dialog.show()
    interactionUi.recede(activity.findViewById(android.R.id.content))
    return EditorDialogBinding(
        session.id,
        dialog,
        setBusy = { busy ->
            rows.enabled = !busy
            rawInput.isEnabled = !busy
            modeSwitch.setInteractive(!busy)
            buttons.forEach { it.isEnabled = !busy; it.alpha = if (busy) 0.55f else 1f }
            updateSaveAvailability(busy)
            dialog.setCancelable(!busy)
            dialog.behavior.isDraggable = !busy
        },
        showBulkError = ::showBulkError,
    )
}

private val sourceNewline = Regex("\\r\\n|\\n|\\r")

private class SourceTagSpan(color: Int) : ForegroundColorSpan(color)

private inline fun restoredRange(before: Int, after: Int, equal: (Int, Int) -> Boolean): IntRange {
    val limit = minOf(before, after)
    var start = 0
    while (start < limit && equal(start, start)) start++
    var suffix = 0
    while (suffix < limit - start && equal(before - suffix - 1, after - suffix - 1)) suffix++
    return start until (after - suffix)
}

private class RestoredTextSpan : CharacterStyle(), NoCopySpan {
    var progress = 0f

    override fun updateDrawState(tp: TextPaint) {
        tp.alpha = (tp.alpha * progress).roundToInt()
    }
}

private fun TextView.revealRestoredText(range: IntRange): ValueAnimator? {
    val current = editableText
    if (range.isEmpty() || range.first < 0 || range.last >= current.length) return null
    val span = RestoredTextSpan()
    current.setSpan(span, range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return ValueAnimator.ofFloat(0f, 1f).apply {
        duration = AirUiTokens.Motion.LayoutChangeMs
        interpolator = EntranceMotion.ease
        addUpdateListener {
            span.progress = it.animatedValue as Float
            invalidate()
        }
        doOnEnd { current.removeSpan(span) }
        start()
    }
}

private fun tintEditorTags(text: Editable, editStart: Int, editEnd: Int, color: Int) {
    var start = editStart.coerceIn(0, text.length)
    var end = editEnd.coerceIn(start, text.length)
    while ((start > 0) && (text[start - 1] != '\n') && (text[start - 1] != '\r')) start--
    while ((end < text.length) && (text[end] != '\n') && (text[end] != '\r')) end++
    text.getSpans(start, end, SourceTagSpan::class.java).forEach(text::removeSpan)
    WordByWordBulkText.sourceTag.findAll(text.substring(start, end)).forEach { match ->
        text.setSpan(
            SourceTagSpan(color),
            start + match.range.first,
            start + match.range.last + 1,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
}

private fun MainActivityUiHost.revealEditorPane(pane: View, towardText: Boolean) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    val fromRight = towardText == (pane.layoutDirection != View.LAYOUT_DIRECTION_RTL)
    pane.translationX = dp(AirUiTokens.Layout.LyricsSlideDistanceDp) * if (fromRight) 1f else -1f
    pane.alpha = 0.84f
    pane.animate().translationX(0f).alpha(1f)
        .setDuration(AirUiTokens.Layout.LyricsFadeMs)
        .setInterpolator(EntranceMotion.ease).start()
}

private fun roundedFill(color: Int, radiusPx: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radiusPx.toFloat()
}

private fun MainActivityUiHost.sheetButton(
    label: String,
    tone: AirTonalButtonTone,
    onClick: (() -> Unit)? = null,
): TextView = TextView(this).apply {
    text = label
    textSize = AirUiTokens.TextSize.Button
    typeface = Typeface.DEFAULT_BOLD
    gravity = Gravity.CENTER
    minHeight = dp(46)
    setPadding(dp(16), dp(10), dp(16), dp(10))
    styleAirTonalButton(this, tone)
    enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
    onClick?.let { action -> setOnClickListener { action() } }
}

private class LrcRowsAdapter(
    private val host: MainActivityUiHost,
    document: EditableLrcDocument,
    private val onAction: (EditableLrcDocument.Row?, View, Boolean) -> Unit,
    private val onDelete: (EditableLrcDocument) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    var document = document
        private set
    private val visibleRows = document.rows.filterTo(mutableListOf(), EditableLrcDocument.Row::isVisible)
    private val pendingInserted = mutableSetOf<EditableLrcDocument.Row>()
    private var list: RecyclerView? = null
    private var expanded: EditableLrcDocument.Row? = null
    var enabled = true
    private var timesVisible = true
    private var timeProgress = 1f

    fun setTimesVisible(visible: Boolean) {
        timesVisible = visible
        val recycler = list ?: return
        for (i in 0 until recycler.childCount) {
            val holder = recycler.getChildViewHolder(recycler.getChildAt(i)) as? RowHolder ?: continue
            val row = visibleRows.getOrNull(holder.bindingAdapterPosition) ?: continue
            holder.describe(row, visible)
        }
    }

    fun renderTimes(progress: Float) {
        timeProgress = progress
        val recycler = list ?: return
        for (i in 0 until recycler.childCount) {
            val holder = recycler.getChildViewHolder(recycler.getChildAt(i)) as? RowHolder ?: continue
            holder.renderTimes(progress)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun replaceDocument(replacement: EditableLrcDocument, undoing: Boolean) {
        val next = replacement.rows.filter(EditableLrcDocument.Row::isVisible)
        if (undoing && ValueAnimator.areAnimatorsEnabled()) {
            val restored = restoredRange(visibleRows.size, next.size) { a, b ->
                val old = visibleRows[a]
                val new = next[b]
                old.timestamp == new.timestamp && old.lyric == new.lyric && old.wordLine == new.wordLine
            }
            list?.doOnPreDraw {
                val recycler = list ?: return@doOnPreDraw
                if (document !== replacement || !recycler.isShown || !ValueAnimator.areAnimatorsEnabled()) return@doOnPreDraw
                for (index in 0 until recycler.childCount) {
                    val row = recycler.getChildAt(index)
                    if (recycler.getChildAdapterPosition(row) !in restored) continue
                    row.alpha = 0f
                    row.translationY = host.dp(6).toFloat()
                    row.animate().alpha(1f).translationY(0f)
                        .setDuration(AirUiTokens.Motion.LayoutChangeMs)
                        .setInterpolator(EntranceMotion.ease).start()
                }
            }
        }
        list?.itemAnimator = null
        document = replacement
        visibleRows.clear()
        visibleRows.addAll(next)
        expanded = null
        pendingInserted.clear()
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = visibleRows.size.coerceAtLeast(1)
    override fun getItemViewType(position: Int): Int = when {
        visibleRows.isEmpty() -> VIEW_TYPE_EMPTY
        visibleRows[position].isTimed -> VIEW_TYPE_TIMED
        else -> VIEW_TYPE_RAW
    }
    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) { list = recyclerView }
    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        pendingInserted.clear()
        list = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val container = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(host.dp(10), host.dp(7), host.dp(10), host.dp(7))
        }
        if (viewType == VIEW_TYPE_EMPTY) {
            val add = actionButton(host, R.string.ui_add_next_line, tone = RowActionTone.ADD) {
                if (enabled && visibleRows.isEmpty()) onAction(null, container, true)
            }.apply {
                minHeight = host.dp(48)
                setPadding(host.dp(6), host.dp(8), host.dp(6), host.dp(8))
            }
            container.addView(add, LinearLayout.LayoutParams(-1, -2))
            return EmptyHolder(rowView(container))
        }
        if (viewType == VIEW_TYPE_RAW) {
            val raw = TextView(host).apply {
                textSize = AirUiTokens.TextSize.Caption
                setTextColor(host.colorTextMuted)
            }
            container.addView(raw, LinearLayout.LayoutParams(-1, -2))
            return RowHolder(rowView(container), raw, null, null)
        }
        val line = LinearLayout(host).apply {
            gravity = Gravity.TOP
            minimumHeight = host.dp(38)
        }
        val time = TextView(host).apply {
            textSize = AirUiTokens.TextSize.Caption
            typeface = Typeface.MONOSPACE
            setTextColor(host.colorTextMuted)
            includeFontPadding = false
        }
        val lyric = TextView(host).apply {
            textSize = AirUiTokens.TextSize.Body
            setTextColor(host.colorTextStrong)
            setLineSpacing(host.dp(3).toFloat(), 1f)
            includeFontPadding = false
        }
        line.addView(time, LinearLayout.LayoutParams(host.dp(92), -2))
        line.addView(lyric, LinearLayout.LayoutParams(0, -2, 1f))
        time.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        lyric.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        container.addView(line, LinearLayout.LayoutParams(-1, -2))

        val actions = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        val edit = actionButton(host, R.string.ui_edit_line) {
            if (enabled) visibleRows.getOrNull(holderPosition(container))?.let { onAction(it, container, false) }
        }
        val delete = actionButton(host, R.string.ui_delete, tone = RowActionTone.DELETE) {
            if (enabled) visibleRows.getOrNull(holderPosition(container))?.let(::delete)
        }.apply { contentDescription = host.getString(R.string.ui_delete_lyric_line) }
        val add = actionButton(host, R.string.ui_add_next_line, tone = RowActionTone.ADD) {
            if (enabled) visibleRows.getOrNull(holderPosition(container))?.let { onAction(it, container, true) }
        }
        val lineHeight = add.paint.fontMetricsInt.run { descent - ascent }
        val actionHeight = maxOf(host.dp(48), lineHeight * 2 + host.dp(8))
        actions.addView(edit, LinearLayout.LayoutParams(0, actionHeight, 1f))
        actions.addView(delete, LinearLayout.LayoutParams(0, actionHeight, 1.2f).apply { marginStart = host.dp(8) })
        actions.addView(add, LinearLayout.LayoutParams(0, actionHeight, 1.3f).apply { marginStart = host.dp(8) })
        actions.layoutParams = FrameLayout.LayoutParams(-1, actionHeight).apply {
            topMargin = host.dp(8)
            bottomMargin = host.dp(8)
        }
        val reveal = ExpandableSection(actions)
        container.addView(reveal, LinearLayout.LayoutParams(-1, -2))
        container.isClickable = true
        container.isFocusable = true
        container.enableSoftPressFeedback(AirUiTokens.Motion.DefaultPressScale)
        container.setOnClickListener {
            if (!enabled) return@setOnClickListener
            val selected = visibleRows.getOrNull(holderPosition(container)) ?: return@setOnClickListener
            val old = expanded
            expanded = if (old === selected) null else selected
            old?.let(::refreshExpansion)
            if (expanded !== old) expanded?.let(::refreshExpansion)
        }
        return RowHolder(rowView(container), lyric, time, reveal)
    }

    private fun rowView(content: LinearLayout): InsertReveal = InsertReveal(host, content).apply {
        layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun holderPosition(view: View): Int =
        (list?.findContainingViewHolder(view)?.bindingAdapterPosition ?: RecyclerView.NO_POSITION)

    private fun refreshExpansion(row: EditableLrcDocument.Row) {
        val recycler = list ?: return
        val index = visibleRows.indexOf(row)
        if (index < 0) return
        val holder = recycler.findViewHolderForAdapterPosition(index) as? RowHolder ?: return
        val open = expanded === row
        holder.reveal?.setExpanded(open) {
            recycler.doOnLayout {
                if (expanded !== row) return@doOnLayout
                val current = recycler.findViewHolderForAdapterPosition(visibleRows.indexOf(row)) as? RowHolder
                current?.scrollActionsIntoView(recycler)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is RowHolder) {
            val row = visibleRows[position]
            holder.bind(row, expanded === row, pendingInserted.remove(row))
            holder.describe(row, timesVisible)
            holder.renderTimes(timeProgress)
        }
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        if (holder !is RowHolder) return
        visibleRows.getOrNull(holder.bindingAdapterPosition)?.let { holder.describe(it, timesVisible) }
        holder.renderTimes(timeProgress)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) { (holder as? RowHolder)?.stopAnimation() }
    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) { (holder as? RowHolder)?.stopAnimation() }

    fun update(row: EditableLrcDocument.Row) {
        visibleRows.indexOf(row).takeIf { it >= 0 }?.let(::notifyItemChanged)
    }

    private fun delete(row: EditableLrcDocument.Row) {
        val visibleIndex = visibleRows.indexOf(row)
        val documentIndex = document.rows.indexOf(row)
        if (visibleIndex < 0 || documentIndex < 0) return
        expanded = null
        pendingInserted.remove(row)
        list?.let { recycler ->
            if (!ValueAnimator.areAnimatorsEnabled()) {
                recycler.itemAnimator = null
            } else if (recycler.itemAnimator == null) {
                recycler.itemAnimator = DefaultItemAnimator().apply {
                    supportsChangeAnimations = false
                    removeDuration = AirUiTokens.Motion.LayoutChangeMs
                    moveDuration = AirUiTokens.Motion.LayoutChangeMs
                }
            }
        }
        document.removeAt(documentIndex)
        visibleRows.removeAt(visibleIndex)
        if (visibleRows.isEmpty()) notifyItemChanged(0) else notifyItemRemoved(visibleIndex)
        onDelete(document)
    }

    fun insertAfter(anchor: EditableLrcDocument.Row?, timestamp: String, lyric: String, wordLine: WordByWordLine? = null) {
        val wasEmpty = visibleRows.isEmpty()
        val added: EditableLrcDocument.Row
        val insertIndex: Int
        if (anchor == null) {
            if (!wasEmpty) return
            added = document.append(timestamp, lyric)
            insertIndex = 0
        } else {
            val documentIndex = document.rows.indexOf(anchor)
            val visibleIndex = visibleRows.indexOf(anchor)
            if (documentIndex < 0 || visibleIndex < 0) return
            added = document.insertAfter(documentIndex, timestamp, lyric)
            insertIndex = visibleIndex + 1
        }
        list?.itemAnimator = null
        added.wordLine = wordLine
        visibleRows.add(insertIndex, added)
        val manager = list?.layoutManager as? LinearLayoutManager
        val visibleInsert = manager != null && insertIndex in
            manager.findFirstVisibleItemPosition()..(manager.findLastVisibleItemPosition() + 1)
        if (visibleInsert) pendingInserted += added
        if (wasEmpty) notifyItemChanged(0) else notifyItemInserted(insertIndex)
        if (visibleInsert) list?.handler?.postDelayed({ pendingInserted.remove(added) }, 400L)
    }

    private class EmptyHolder(view: View) : RecyclerView.ViewHolder(view)

    private companion object {
        const val VIEW_TYPE_RAW = 0
        const val VIEW_TYPE_TIMED = 1
        const val VIEW_TYPE_EMPTY = 2
    }

    class RowHolder(
        private val insertion: InsertReveal,
        private val lyricView: TextView,
        private val timeView: TextView?,
        val reveal: ExpandableSection?,
    ) : RecyclerView.ViewHolder(insertion) {
        private var insertionAnimator: ValueAnimator? = null
        private var startInsertion: Runnable? = null
        fun bind(row: EditableLrcDocument.Row, expanded: Boolean, inserted: Boolean) {
            stopAnimation()
            val lyrics = listOfNotNull(row.lyric, row.wordLine?.translatedText?.takeIf { it.isNotBlank() }).joinToString("\n")
            lyricView.text = if (row.wordLine?.isBackground == true && timeView != null) {
                buildSpannedString {
                    color(timeView.currentTextColor) {
                        scale(AirUiTokens.TextSize.Caption / AirUiTokens.TextSize.Body) {
                            append(lyricView.context.getString(R.string.ui_lyrics_background))
                        }
                    }
                    append("  ")
                    append(lyrics)
                }
            } else lyrics
            timeView?.text = row.timestamp
            reveal?.setExpanded(expanded, animate = false)
            if (inserted) {
                insertion.showProgress(0f)
                val start = Runnable {
                    startInsertion = null
                    animateInsertion()
                }
                startInsertion = start
                itemView.post(start)
            }
        }

        fun describe(row: EditableLrcDocument.Row, showTimes: Boolean) {
            val label = if (row.wordLine?.isBackground == true) {
                lyricView.context.getString(R.string.ui_lyrics_background) + ", " + row.lyric
            } else row.lyric
            val description = when {
                !row.isTimed -> row.raw
                showTimes -> "${row.timestamp}, $label"
                else -> label
            }
            insertion.setRowDescription(description)
        }

        fun renderTimes(progress: Float) {
            val time = timeView ?: return
            val visible = progress > 0f
            val direction = if (time.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
            val shift = direction * time.layoutParams.width * (progress - 1f)
            time.isVisible = visible
            time.translationX = shift
            time.alpha = ((progress * 1.6f) - 0.6f).coerceIn(0f, 1f)
            lyricView.translationX = if (visible) shift else 0f
        }

        private fun animateInsertion() {
            if (!itemView.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
                insertion.showProgress(1f)
                return
            }
            val motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 250L
                interpolator = EntranceMotion.ease
                addUpdateListener { insertion.showProgress(it.animatedValue as Float) }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (insertionAnimator === animation) {
                                insertionAnimator = null
                                insertion.showProgress(1f)
                            }
                        }
                    },
                )
            }
            insertionAnimator = motion
            motion.start()
        }

        fun scrollActionsIntoView(recycler: RecyclerView) {
            val panel = reveal?.takeIf { it.isVisible } ?: return
            val bounds = Rect()
            panel.getDrawingRect(bounds)
            recycler.offsetDescendantRectToMyCoords(panel, bounds)
            val overflow = bounds.bottom - (recycler.height - recycler.paddingBottom)
            if (overflow > 0) {
                if (ValueAnimator.areAnimatorsEnabled()) recycler.smoothScrollBy(0, overflow, null, 190)
                else recycler.scrollBy(0, overflow)
            }
        }

        fun stopAnimation() {
            itemView.animate().cancel()
            itemView.alpha = 1f
            itemView.translationY = 0f
            startInsertion?.let(itemView::removeCallbacks)
            startInsertion = null
            insertionAnimator?.removeAllListeners()
            insertionAnimator?.cancel()
            insertionAnimator = null
            insertion.showProgress(1f)
        }
    }
}

@SuppressLint("ViewConstructor")
private class InsertReveal(context: Context, private val content: LinearLayout) : FrameLayout(context) {
    private var progress = 1f

    init {
        clipChildren = true
        clipToPadding = true
        addView(content, LayoutParams(-1, -2))
    }

    fun setRowDescription(description: String) { content.contentDescription = description }

    fun showProgress(value: Float) {
        if (progress == value) return
        progress = value
        content.alpha = ((value - 0.4f) / 0.6f).coerceIn(0f, 1f)
        content.translationY = (1f - value) * resources.displayMetrics.density * 8f
        content.pivotY = 0f
        content.scaleY = 1f + (value - 1f) * 0.015f
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(measuredWidth, (measuredHeight * progress.coerceIn(0f, 1f)).roundToInt())
    }
}

private enum class RowActionTone { DEFAULT, ADD, DELETE }

private fun actionButton(
    host: MainActivityUiHost,
    label: Int,
    tone: RowActionTone = RowActionTone.DEFAULT,
    onClick: () -> Unit,
): TextView = TextView(host).apply {
    text = host.getString(label)
    textSize = AirUiTokens.TextSize.BodySmall
    typeface = Typeface.DEFAULT_BOLD
    gravity = Gravity.CENTER
    maxLines = 2
    setPadding(host.dp(6), 0, host.dp(6), 0)
    host.styleAirTonalButton(this, AirTonalButtonTone.DEFAULT, AirUiTokens.Radius.Sm)
    if (tone != RowActionTone.DEFAULT) {
        val base = host.airTonalButtonStyle(AirTonalButtonTone.DEFAULT)
        val tint = if (tone == RowActionTone.ADD) Color.rgb(143, 184, 129) else host.colorDanger
        val dark = host.isDarkTheme()
        val solid = host.buttonStyle() == ButtonStyle.SOLID
        val fillTint = if (tone == RowActionTone.ADD) {
            if (solid) 0.42f else 0.22f
        } else {
            if (solid) 0.24f else 0.16f
        }
        val strokeTint = if (tone == RowActionTone.DELETE) 0.4f else 0.55f
        background = GradientDrawable().apply {
            cornerRadius = host.dp(AirUiTokens.Radius.Sm).toFloat()
            setColor(ColorUtils.blendARGB(base.fillColor, tint, fillTint))
            setStroke(host.dp(base.strokeWidthDp), ColorUtils.blendARGB(base.strokeColor, tint, strokeTint))
        }
        setTextColor(
            if (tone == RowActionTone.ADD) {
                if (dark) Color.rgb(190, 222, 175) else Color.rgb(60, 111, 60)
            } else {
                host.colorDanger
            },
        )
    }
    enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
    setOnClickListener { onClick() }
}

private class FloatingLineEditor(
    private val host: MainActivityUiHost,
    private val sheet: FrameLayout,
    private val overlay: FrameLayout,
    private val rows: LrcRowsAdapter,
    private val viewportHeight: () -> Int,
    private val onChanged: (EditableLrcDocument) -> Unit,
) {
    private val document: EditableLrcDocument get() = rows.document
    private var card: LineEditorCard? = null
    private var anchor: View? = null
    private var errorBubble: TextView? = null
    private var errorAnchor: View? = null
    private var closing = false
    private val restingMinHeight = sheet.minimumHeight

    init {
        overlay.setBackgroundColor(ColorUtils.setAlphaComponent(host.colorBackground, 120))
        overlay.setOnClickListener { if (!hideErrorBubble()) close() }
    }

    fun open(row: EditableLrcDocument.Row?, anchor: View, insert: Boolean) {
        if (card != null || (!insert && row == null)) return
        this.anchor = anchor
        if (document.isWordByWord) {
            openWords(row, insert)
            return
        }
        val form = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(12))
        }
        val timestamp = ValidatedLineField(host, host.getString(R.string.ui_lyrics_time_hint), singleLine = true).apply {
            input.setText((row?.timestamp ?: "[00:00.00]").removeSurrounding("[", "]"))
        }
        val lyric = ValidatedLineField(host, host.getString(R.string.ui_lyrics), singleLine = false).apply {
            input.setText(if (insert) "" else row?.lyric.orEmpty())
            input.minLines = 2
            input.maxLines = 3
            input.gravity = Gravity.TOP or Gravity.START
        }
        form.addView(timestamp.view, LinearLayout.LayoutParams(-1, -2))
        form.addView(lyric.view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(7) })
        val footer = LinearLayout(host).apply { gravity = Gravity.END }
        val cancel = host.sheetButton(host.getString(R.string.ui_cancel), AirTonalButtonTone.DEFAULT) { close() }
            .apply { makeCompact(host) }
        val confirm = host.sheetButton(host.getString(R.string.ui_confirm_line), AirTonalButtonTone.SELECTED) {
            val tag = EditableLrcDocument.normalizedTimestamp(timestamp.input.text.toString())
                ?: return@sheetButton
            val text = EditableLrcDocument.normalizedLyric(lyric.input.text.toString())
            if (!EditableLrcDocument.canStoreAsOneRow(tag, text)) return@sheetButton
            if (!insert && row != null && tag == row.timestamp && text == row.lyric) {
                close()
                return@sheetButton
            }
            if (insert) {
                rows.insertAfter(row, tag, text)
            } else if (row != null) {
                document.update(document.rows.indexOf(row), tag, text)
                rows.update(row)
            }
            onChanged(document)
            close()
        }.apply { makeCompact(host) }
        footer.addView(cancel)
        footer.addView(confirm, LinearLayout.LayoutParams(-2, -2).apply { marginStart = host.dp(8) })
        form.addView(footer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(9) })

        fun validateInputs() {
            val timeResult = LrcParser.validateTimeTag(
                EditableLrcDocument.timeTagInput(timestamp.input.text.toString()),
            )
            val timeError = when (timeResult) {
                LrcParser.TimeTagValidation.VALID -> null
                LrcParser.TimeTagValidation.INVALID_FORMAT -> host.getString(R.string.ui_lyrics_time_error)
                LrcParser.TimeTagValidation.SECONDS_OUT_OF_RANGE -> host.getString(R.string.ui_lyrics_seconds_error)
            }
            val text = EditableLrcDocument.normalizedLyric(lyric.input.text.toString())
            val tagForText = EditableLrcDocument.normalizedTimestamp(timestamp.input.text.toString())
                ?: row?.timestamp.orEmpty()
            val lyricError = if (EditableLrcDocument.canStoreAsOneRow(tagForText, text)) null
                else host.getString(R.string.ui_lyrics_one_line_error)
            timestamp.showError(timeError)
            lyric.showError(lyricError)
            val currentError = when (errorAnchor) {
                timestamp.errorIcon -> timeError
                lyric.errorIcon -> lyricError
                else -> null
            }
            if (errorBubble != null) {
                if (currentError == null) hideErrorBubble()
                else errorBubble?.apply {
                    if (this.text.toString() != currentError) {
                        this.text = currentError
                        post { errorAnchor?.let { icon -> positionErrorBubble(this, icon) } }
                    }
                }
            }
            confirm.isEnabled = timeError == null && lyricError == null
            confirm.alpha = if (confirm.isEnabled) 1f else 0.5f
        }
        timestamp.errorIcon.setOnClickListener {
            timestamp.errorMessage?.let { message -> toggleErrorBubble(timestamp.errorIcon, message) }
        }
        lyric.errorIcon.setOnClickListener {
            lyric.errorMessage?.let { message -> toggleErrorBubble(lyric.errorIcon, message) }
        }
        timestamp.input.setOnClickListener { hideErrorBubble() }
        lyric.input.setOnClickListener { hideErrorBubble() }
        timestamp.input.doAfterTextChanged { validateInputs() }
        lyric.input.doAfterTextChanged { validateInputs() }
        validateInputs()

        showForm(form)
    }

    private fun openWords(row: EditableLrcDocument.Row?, insert: Boolean) {
        val start = if (insert) row?.wordLine?.endMs ?: 0L else row?.wordLine?.startMs ?: 0L
        val baseline = if (insert) WordByWordLine(
            start, start + 400, "",
            listOf(WordByWordSegment("", start, start + 400)),
        ) else row?.wordLine ?: return
        val form = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(host.dp(12), host.dp(12), host.dp(12), host.dp(12))
        }
        fun field(label: Int, text: String, singleLine: Boolean = true) =
            ValidatedLineField(host, host.getString(label), singleLine).apply {
                input.setText(text)
                input.minHeight = host.dp(48)
            }
        val lineText = field(R.string.ui_lyrics_line_text, WordByWordTextEditor.rawLine(baseline), singleLine = false).apply {
            input.minLines = 2
            input.maxLines = 3
            input.gravity = Gravity.TOP or Gravity.START
        }
        fun label(text: CharSequence) = TextView(host).apply {
            this.text = text
            textSize = AirUiTokens.TextSize.Caption
            setTextColor(host.colorTextMuted)
            setPadding(0, 0, 0, host.dp(4))
        }
        fun labeled(input: ValidatedLineField) = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(input.input.hint), LinearLayout.LayoutParams(-1, -2))
            addView(input.view, LinearLayout.LayoutParams(-1, -2))
        }
        fun times(parent: LinearLayout, a: ValidatedLineField, b: ValidatedLineField) {
            parent.addView(
                LinearLayout(host).apply {
                    addView(labeled(a), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(labeled(b), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = host.dp(8) })
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        }
        val title = label(host.getString(R.string.ui_lyrics_line_text)).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = host.dp(48)
            setPadding(0, 0, host.dp(6), 0)
        }
        form.addView(title, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = host.dp(6) })
        val preview = object : androidx.appcompat.widget.AppCompatTextView(host) {
            var tapOffset: Int? = null

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_UP) tapOffset = getOffsetForPosition(event.x, event.y)
                return super.onTouchEvent(event)
            }

            override fun performClick(): Boolean = super.performClick().also { tapOffset = null }
        }.apply {
            textSize = AirUiTokens.TextSize.Body
            setTextColor(host.colorTextStrong)
            setPadding(host.dp(12), host.dp(9), host.dp(12), host.dp(9))
            minHeight = host.dp(48)
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
            background = lineText.input.background?.constantState?.newDrawable()?.mutate()
            isFocusable = true
            isVisible = !baseline.isLineOnly
        }
        val lineActions = LinearLayout(host).apply { gravity = Gravity.END }
        form.addView(preview, LinearLayout.LayoutParams(-1, -2))
        lineText.view.isVisible = baseline.isLineOnly
        form.addView(lineText.view, LinearLayout.LayoutParams(-1, -2))
        form.addView(lineActions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(6) })
        val tokenList = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        form.addView(tokenList, LinearLayout.LayoutParams(-1, -2))
        data class TokenFields(
            val text: ValidatedLineField, val start: ValidatedLineField,
            val end: ValidatedLineField, val view: LinearLayout, val heading: TextView,
        )
        val tokens = mutableListOf<TokenFields>()
        var validate: () -> Unit = {}
        var syncingText = false
        var appliedLine = baseline
        var confirmedRaw = WordByWordTextEditor.rawLine(baseline)
        var plainEditing = false
        var draft: WordByWordLine? = null
        fun editedLine(): WordByWordLine? {
            val segments = tokens.map {
                WordByWordSegment(
                    it.text.input.text.toString(),
                    EditableWordByWordDocument.parseTime(it.start.input.text.toString()) ?: return null,
                    EditableWordByWordDocument.parseTime(it.end.input.text.toString()) ?: return null,
                )
            }
            return WordByWordTextEditor.withSegments(appliedLine, segments)
        }
        fun syncWholeText() {
            if (syncingText) return
            val edited = editedLine() ?: return
            confirmedRaw = WordByWordTextEditor.rawLine(edited)
            draft = if (plainEditing) edited else null
            val value = if (plainEditing) edited.text else confirmedRaw
            if (lineText.input.text.toString() != value) {
                syncingText = true
                lineText.input.setText(value)
                syncingText = false
            }
        }
        fun watch(input: ValidatedLineField) {
            input.errorIcon.setOnClickListener {
                input.errorMessage?.let { toggleErrorBubble(input.errorIcon, it) }
            }
            input.input.setOnClickListener { hideErrorBubble() }
            input.input.doAfterTextChanged {
                if (!syncingText) {
                    syncWholeText()
                    validate()
                }
            }
        }
        fun numberToken(index: Int, fields: TokenFields) {
            val label = host.getString(R.string.ui_lyrics_word_text, index + 1)
            fields.heading.text = label
            fields.text.input.hint = label
            fields.text.input.contentDescription = label
            fields.start.input.contentDescription = "$label, ${host.getString(R.string.ui_lyrics_word_start)}"
            fields.end.input.contentDescription = "$label, ${host.getString(R.string.ui_lyrics_word_end)}"
        }
        fun revealWords(view: View) {
            if (!tokenList.isLaidOut || !ValueAnimator.areAnimatorsEnabled()) return
            view.alpha = 0f
            view.translationY = host.dp(6).toFloat()
            view.animate().alpha(1f).translationY(0f)
                .setDuration(AirUiTokens.Motion.LayoutChangeMs).setInterpolator(EntranceMotion.ease).start()
        }
        fun addToken(segment: WordByWordSegment) {
            val text = field(R.string.ui_text, segment.text)
            val a = field(R.string.ui_lyrics_word_start, EditableWordByWordDocument.formatTime(segment.startMs))
            val b = field(R.string.ui_lyrics_word_end, EditableWordByWordDocument.formatTime(segment.endMs))
            val container = LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, host.dp(14), 0, 0)
            }
            val heading = label(host.getString(R.string.ui_text))
            container.addView(heading, LinearLayout.LayoutParams(-1, -2))
            container.addView(text.view, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = host.dp(7) })
            times(container, a, b)
            val fields = TokenFields(text, a, b, container, heading)
            container.addView(
                host.sheetButton(host.getString(R.string.ui_delete_word), AirTonalButtonTone.DEFAULT) {
                    hideErrorBubble(animate = false)
                    tokens.remove(fields)
                    if (form.isLaidOut && ValueAnimator.areAnimatorsEnabled()) {
                        TransitionManager.beginDelayedTransition(
                            form,
                            TransitionSet().apply {
                                addTransition(Fade(Fade.OUT).addTarget(container))
                                addTransition(ChangeBounds())
                                duration = AirUiTokens.Motion.LayoutChangeMs
                                interpolator = EntranceMotion.ease
                            },
                        )
                    }
                    tokenList.removeView(container)
                    tokens.forEachIndexed(::numberToken)
                    syncWholeText()
                    validate()
                }.apply { minHeight = host.dp(48) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(4) },
            )
            tokens += fields
            tokenList.addView(container, LinearLayout.LayoutParams(-1, -2))
            watch(text)
            watch(a)
            watch(b)
            numberToken(tokens.lastIndex, fields)
        }
        baseline.segments.forEach(::addToken)
        val addWord = host.sheetButton(host.getString(R.string.ui_add_word), AirTonalButtonTone.DEFAULT) {
            val a = tokens.lastOrNull()?.end?.input?.text?.toString()?.let(EditableWordByWordDocument::parseTime)
                ?: appliedLine.startMs
            val b = a + 400
            addToken(WordByWordSegment("", a, b))
            syncWholeText()
            validate()
            revealWords(tokens.last().view)
            tokens.last().text.input.requestFocus()
        }.apply { minHeight = host.dp(48) }
        form.addView(addWord, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(10) })
        fun hasPendingLineChanges(): Boolean {
            if (!plainEditing) return lineText.input.text.toString() != confirmedRaw
            return draft == null || draft != editedLine()
        }
        fun restoreLineFields() {
            syncingText = true
            draft = if (plainEditing) editedLine() else null
            lineText.input.setText(draft?.text ?: confirmedRaw)
            syncingText = false
        }
        fun parsedLine(): WordByWordLine? {
            if (plainEditing) return draft
            val source = draft ?: editedLine()?.takeIf {
                EditableWordByWordDocument(listOf(it)).invalidLines().isEmpty()
            } ?: appliedLine
            return WordByWordTextEditor.parseRawLine(source, lineText.input.text.toString())
        }
        fun displayLine(codes: Boolean, tappedOffset: Int? = null) {
            val input = lineText.input
            val raw = input.text.toString()
            val line = if (preview.isVisible) editedLine() else parsedLine()
            if (line == null) {
                lineText.errorMessage?.let { toggleErrorBubble(lineText.errorIcon, it) }
                return
            }
            val value = if (codes) WordByWordTextEditor.rawLine(line) else line.text
            fun mappedOffset(position: Int): Int = when {
                tappedOffset != null -> tappedOffset
                preview.isVisible -> 0
                codes -> WordByWordTextEditor.rawOffset(value, position)
                else -> WordByWordTextEditor.plainOffset(raw, position)
            }.coerceIn(0, value.length)
            val startOffset = mappedOffset(input.selectionStart)
            val endOffset = mappedOffset(input.selectionEnd)
            plainEditing = !codes
            draft = line
            preview.isVisible = false
            lineText.view.isVisible = true
            syncingText = true
            input.setText(value)
            input.setSelection(startOffset, endOffset)
            syncingText = false
            validate()
            if (tappedOffset != null) {
                input.requestFocus()
                input.post {
                    if (input.hasFocus()) host.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
                }
            }
        }
        preview.setOnClickListener { displayLine(codes = false, tappedOffset = preview.tapOffset ?: preview.length()) }
        if (!baseline.isLineOnly) {
            title.isFocusable = true
            title.setOnClickListener { displayLine(preview.isVisible || plainEditing) }
        }
        val resetLine = host.sheetButton(host.getString(R.string.ui_lyrics_reset_line), AirTonalButtonTone.DEFAULT) {
            restoreLineFields()
            validate()
        }.apply { minHeight = host.dp(48) }
        val updateWords = host.sheetButton(host.getString(R.string.ui_lyrics_update_words), AirTonalButtonTone.SELECTED) {
            val updated = parsedLine() ?: return@sheetButton
            syncingText = true
            hideErrorBubble(animate = false)
            tokenList.removeAllViews()
            tokens.clear()
            appliedLine = updated
            confirmedRaw = WordByWordTextEditor.rawLine(updated)
            updated.segments.forEach(::addToken)
            syncingText = false
            restoreLineFields()
            validate()
            revealWords(tokenList)
        }.apply { minHeight = host.dp(48) }
        lineActions.addView(resetLine, LinearLayout.LayoutParams(0, -2, 1f))
        lineActions.addView(updateWords, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = host.dp(8) })
        lineText.errorIcon.setOnClickListener {
            lineText.errorMessage?.let { toggleErrorBubble(lineText.errorIcon, it) }
        }
        lineText.input.setOnClickListener { hideErrorBubble() }
        lineText.input.doOnTextChanged { text, offset, removed, _ ->
            if (!syncingText && plainEditing && text != null) {
                val previous = draft
                val base = previous ?: editedLine() ?: appliedLine
                draft = if (previous == null) {
                    WordByWordTextEditor.editPlain(base, text.toString(), 0, base.text.length)
                } else WordByWordTextEditor.editPlain(base, text.toString(), offset, removed)
            }
        }
        lineText.input.doAfterTextChanged { text ->
            if (!plainEditing && text != null) tintEditorTags(text, 0, text.length, host.colorTextMuted)
            if (!syncingText) validate()
        }
        val footer = LinearLayout(host).apply { gravity = Gravity.END }
        footer.addView(host.sheetButton(host.getString(R.string.ui_cancel), AirTonalButtonTone.DEFAULT) { close() })
        val confirm = host.sheetButton(host.getString(R.string.ui_confirm_line), AirTonalButtonTone.SELECTED) {
            if (!plainEditing && hasPendingLineChanges()) return@sheetButton
            val line = (if (plainEditing) draft else editedLine()) ?: return@sheetButton
            if (EditableWordByWordDocument(listOf(line)).invalidLines().isNotEmpty()) return@sheetButton
            if (insert) rows.insertAfter(row, "[${EditableWordByWordDocument.formatTime(line.startMs)}]", line.text, line)
            else if (row != null) {
                if (line == baseline) { close(); return@sheetButton }
                document.updateWord(row, line)
                rows.update(row)
            }
            onChanged(document)
            close()
        }
        footer.addView(confirm, LinearLayout.LayoutParams(-2, -2).apply { marginStart = host.dp(8) })
        footer.setPadding(host.dp(12), host.dp(4), host.dp(12), host.dp(12))
        validate = {
            val formatError = host.getString(R.string.ui_lyrics_time_error)
            val rangeError = host.getString(R.string.ui_lyrics_word_time_error)
            val text = lineText.input.text.toString()
            val textError = when {
                text.isBlank() -> host.getString(R.string.ui_lyrics_line_empty)
                '\n' in text || '\r' in text -> host.getString(R.string.ui_lyrics_one_line_error)
                plainEditing && draft == null -> host.getString(R.string.ui_lyrics_plain_line_error)
                parsedLine() == null -> host.getString(R.string.ui_lyrics_raw_line_error)
                else -> null
            }
            lineText.showError(textError)
            val pending = hasPendingLineChanges()
            if (pending && preview.isVisible) {
                preview.isVisible = false
                lineText.view.isVisible = true
            }
            val codes = lineText.view.isVisible && !plainEditing
            lineActions.isVisible = codes || pending
            val lineValid = textError == null
            updateWords.isEnabled = pending && lineValid
            resetLine.isEnabled = pending
            updateWords.alpha = if (updateWords.isEnabled) 1f else 0.5f
            resetLine.alpha = if (resetLine.isEnabled) 1f else 0.5f
            fun enableWordEditing(view: View) {
                view.isEnabled = !pending
                if (view is ViewGroup) for (i in 0 until view.childCount) enableWordEditing(view.getChildAt(i))
            }
            val canEditWords = !pending
            if (tokenList.isEnabled != canEditWords) {
                enableWordEditing(tokenList)
                tokenList.animate().cancel()
                tokenList.translationY = 0f
                tokenList.alpha = if (pending) 0.5f else 1f
            }
            addWord.isEnabled = canEditWords
            addWord.alpha = if (pending) 0.5f else 1f
            var previousStart = -1L
            tokens.forEach { fields ->
                val tokenStart = EditableWordByWordDocument.parseTime(fields.start.input.text.toString())
                val tokenEnd = EditableWordByWordDocument.parseTime(fields.end.input.text.toString())
                fields.text.showError(
                    if (fields.text.input.text.isNullOrBlank())
                    host.getString(R.string.ui_lyrics_word_empty) else null,
                )
                fields.start.showError(
                    if (tokenStart == null) formatError else if (
                        tokenStart < previousStart
                    ) rangeError else null,
                )
                fields.end.showError(
                    if (tokenEnd == null) formatError else if (
                        tokenStart != null && tokenEnd <= tokenStart
                    ) rangeError else null,
                )
                if (tokenStart != null) previousStart = tokenStart
            }
            hideErrorBubble(animate = false)
            val edited = if (plainEditing) draft else editedLine()
            if (preview.isVisible) preview.text = edited?.text ?: tokens.joinToString("") { it.text.input.text.toString() }
            confirm.isEnabled = (!pending || plainEditing) && lineValid && edited != null &&
                EditableWordByWordDocument(listOf(edited)).invalidLines().isEmpty()
            confirm.alpha = if (confirm.isEnabled) 1f else 0.5f
        }
        validate()
        showForm(form, footer)
    }

    private fun showForm(form: LinearLayout, footer: View? = null) {
        val editorCard = LineEditorCard(host).apply {
            orientation = LinearLayout.VERTICAL
            clipToOutline = true
            background = GradientDrawable().apply {
                cornerRadius = host.dp(20).toFloat()
                setColor(host.colorSurfaceLight)
                setStroke(host.dp(1), host.colorStroke)
            }
            elevation = host.dp(16).toFloat()
            isClickable = true
            isFocusableInTouchMode = true
            setOnClickListener { hideErrorBubble() }
            addView(
                NestedScrollView(host).apply {
                    applyAirScrollbar(host)
                    addView(form)
                },
                LinearLayout.LayoutParams(-1, -2, 1f),
            )
            if (footer != null) addView(footer, LinearLayout.LayoutParams(-1, -2))
        }
        card = editorCard
        overlay.removeAllViews()
        overlay.visibility = View.VISIBLE
        overlay.alpha = 0f
        val cardWidth = (sheet.width - host.dp(32)).coerceAtLeast(1).coerceAtMost(host.dp(304))
        overlay.addView(
            editorCard,
            FrameLayout.LayoutParams(cardWidth, -2, Gravity.TOP or Gravity.END).apply {
                rightMargin = host.dp(16)
            },
        )
        editorCard.alpha = 0f
        editorCard.scaleX = 0.94f
        editorCard.scaleY = 0.94f
        editorCard.translationX = host.dp(8).toFloat()
        editorCard.post {
            if (closing || (card !== editorCard)) return@post
            reposition()
            if (ValueAnimator.areAnimatorsEnabled()) {
                overlay.animate().alpha(1f).setDuration(160).start()
                editorCard.animate().translationX(0f).alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(180).setInterpolator(OvershootInterpolator(0.72f)).start()
            } else {
                overlay.alpha = 1f
                editorCard.translationX = 0f
                editorCard.alpha = 1f
                editorCard.scaleX = 1f
                editorCard.scaleY = 1f
            }
        }
    }

    fun reposition() {
        val editorCard = card ?: return
        if (document.isWordByWord && !closing) {
            val available = viewportHeight() - host.dp(24)
            val height = available.coerceIn(host.dp(80), host.dp(640)).coerceAtLeast(restingMinHeight)
            if (sheet.minimumHeight != height) sheet.minimumHeight = height
        }
        if (sheet.width == 0 || sheet.height == 0) return
        val params = editorCard.layoutParams as FrameLayout.LayoutParams
        val width = (sheet.width - host.dp(32)).coerceAtLeast(1).coerceAtMost(host.dp(304))
        if (params.width != width) {
            params.width = width
            editorCard.layoutParams = params
        }
        editorCard.maxHeightPx = (sheet.height - host.dp(24)).coerceAtLeast(host.dp(48))
        val source = anchor ?: return
        if (closing || !source.isAttachedToWindow) return
        val sheetPosition = IntArray(2)
        val anchorPosition = IntArray(2)
        sheet.getLocationOnScreen(sheetPosition)
        source.getLocationOnScreen(anchorPosition)
        val centered = anchorPosition[1] - sheetPosition[1] + source.height / 2 - editorCard.height / 2
        val top = centered.coerceIn(host.dp(12), (sheet.height - editorCard.height - host.dp(12)).coerceAtLeast(host.dp(12)))
        if (params.topMargin != top) {
            params.topMargin = top
            editorCard.layoutParams = params
        }
        errorBubble?.post {
            val bubble = errorBubble ?: return@post
            val bubbleAnchor = errorAnchor ?: return@post
            positionErrorBubble(bubble, bubbleAnchor)
        }
    }

    private fun toggleErrorBubble(icon: View, message: String) {
        if (errorAnchor === icon) {
            hideErrorBubble()
            return
        }
        hideErrorBubble(animate = false)
        val bubble = TextView(host).apply {
            text = message
            textSize = AirUiTokens.TextSize.BodySmall
            setTextColor(host.colorTextStrong)
            maxWidth = (sheet.width - host.dp(24)).coerceAtMost(host.dp(220))
            setPadding(host.dp(12), host.dp(9), host.dp(12), host.dp(9))
            background = GradientDrawable().apply {
                cornerRadius = host.dp(AirUiTokens.Radius.Sm).toFloat()
                setColor(host.colorCard)
                setStroke(host.dp(1), ColorUtils.blendARGB(host.colorStroke, host.colorDanger, 0.16f))
            }
            elevation = host.dp(24).toFloat()
            isClickable = true
            alpha = 0f
            scaleX = 0.97f
            scaleY = 0.97f
            setOnClickListener { hideErrorBubble() }
        }
        overlay.addView(bubble, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        errorBubble = bubble
        errorAnchor = icon
        bubble.post {
            if (errorBubble !== bubble) return@post
            positionErrorBubble(bubble, icon)
            if (ValueAnimator.areAnimatorsEnabled()) {
                bubble.translationY = host.dp(4) * if (bubble.pivotY == 0f) -1f else 1f
                bubble.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(140)
                    .setInterpolator(EntranceMotion.ease).start()
            } else { bubble.alpha = 1f; bubble.scaleX = 1f; bubble.scaleY = 1f }
        }
    }

    private fun positionErrorBubble(bubble: TextView, icon: View) {
        if (sheet.width == 0 || sheet.height == 0) return
        val screen = IntArray(2)
        val iconPosition = IntArray(2)
        sheet.getLocationOnScreen(screen)
        icon.getLocationOnScreen(iconPosition)
        val margin = host.dp(12)
        val preferredLeft = iconPosition[0] - screen[0] + icon.width - bubble.width + host.dp(8)
        val left = preferredLeft.coerceIn(margin, (sheet.width - bubble.width - margin).coerceAtLeast(margin))
        val above = iconPosition[1] - screen[1] - bubble.height - host.dp(8)
        val below = iconPosition[1] - screen[1] + icon.height + host.dp(8)
        val top = (if (above >= margin) above else below)
            .coerceIn(margin, (sheet.height - bubble.height - margin).coerceAtLeast(margin))
        bubble.pivotX = (iconPosition[0] - screen[0] + icon.width / 2f - left).coerceIn(0f, bubble.width.toFloat())
        bubble.pivotY = if (above >= margin) bubble.height.toFloat() else 0f
        val params = bubble.layoutParams as FrameLayout.LayoutParams
        if ((params.leftMargin != left) || (params.topMargin != top)) {
            params.leftMargin = left
            params.topMargin = top
            bubble.layoutParams = params
        }
    }

    private fun hideErrorBubble(animate: Boolean = true): Boolean {
        val bubble = errorBubble ?: return false
        errorBubble = null
        errorAnchor = null
        bubble.animate().cancel()
        if (animate && ValueAnimator.areAnimatorsEnabled() && bubble.isAttachedToWindow) {
            bubble.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(120)
                .withEndAction { overlay.removeView(bubble) }.start()
        } else overlay.removeView(bubble)
        return true
    }

    val isOpen: Boolean get() = card != null

    fun close(): Boolean {
        val editorCard = card ?: return false
        if (closing) return true
        closing = true
        hideErrorBubble(animate = false)
        (host.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(editorCard.windowToken, 0)
        editorCard.clearFocus()
        editorCard.animate().cancel()
        overlay.animate().cancel()
        fun finish() {
            overlay.removeAllViews()
            overlay.visibility = View.GONE
            overlay.alpha = 1f
            card = null
            anchor = null
            sheet.minimumHeight = restingMinHeight
            closing = false
        }
        if (ValueAnimator.areAnimatorsEnabled() && editorCard.isAttachedToWindow) {
            overlay.animate().alpha(0f).setDuration(170).start()
            editorCard.animate().translationX(host.dp(8).toFloat()).alpha(0f)
                .scaleX(0.97f).scaleY(0.97f)
                .setDuration(150).setInterpolator(AccelerateInterpolator())
                .withEndAction(::finish).start()
        } else finish()
        return true
    }

    fun dispose() {
        hideErrorBubble(animate = false)
        card?.animate()?.cancel()
        overlay.animate().cancel()
        overlay.removeAllViews()
        card = null
        anchor = null
        sheet.minimumHeight = restingMinHeight
    }
}

private fun TextView.makeCompact(host: MainActivityUiHost) {
    minHeight = host.dp(38)
    setPadding(host.dp(12), host.dp(7), host.dp(12), host.dp(7))
}

private class LineEditorCard(context: Context) : LinearLayout(context) {
    var maxHeightPx = Int.MAX_VALUE
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST))
    }
}

private class ValidatedLineField(
    private val host: MainActivityUiHost,
    hintText: String,
    singleLine: Boolean,
) {
    var errorMessage: String? = null
        private set

    val view = FrameLayout(host)
    val input = CaretEditText(host).apply {
        hint = hintText
        contentDescription = hintText
        textSize = AirUiTokens.TextSize.Body
        setTextColor(host.colorTextStrong)
        setHintTextColor(host.colorTextMuted)
        minHeight = host.dp(40)
        setPadding(host.dp(12), host.dp(9), host.dp(42), host.dp(9))
        background = inputBackground(null)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            if (singleLine) 0 else InputType.TYPE_TEXT_FLAG_MULTI_LINE
        isSingleLine = singleLine
        if (!singleLine) setHorizontallyScrolling(false)
    }
    val errorIcon = ImageView(host).apply {
        setImageResource(R.drawable.ic_air_error)
        imageTintList = ColorStateList.valueOf(host.colorDanger)
        visibility = View.GONE
        isClickable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        setPadding(host.dp(7), host.dp(7), host.dp(7), host.dp(7))
    }

    init {
        view.addView(input, FrameLayout.LayoutParams(-1, -2))
        view.addView(
            errorIcon,
            FrameLayout.LayoutParams(host.dp(38), host.dp(38), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                rightMargin = host.dp(2)
            },
        )
    }

    fun showError(message: String?) {
        if (message == errorMessage) return
        errorMessage = message
        input.background = inputBackground(message)
        errorIcon.visibility = if (message == null) View.GONE else View.VISIBLE
        errorIcon.contentDescription = message
    }

    private fun inputBackground(error: String?) = GradientDrawable().apply {
        cornerRadius = host.dp(AirUiTokens.Radius.Sm).toFloat()
        setColor(host.colorCard)
        setStroke(host.dp(1), if (error == null) host.colorStroke else host.colorDanger)
    }
}
