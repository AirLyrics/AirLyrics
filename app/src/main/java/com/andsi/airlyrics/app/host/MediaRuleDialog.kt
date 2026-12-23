package com.andsi.airlyrics.app.host

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.media.MediaMetadata
import android.media.session.MediaController
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import androidx.core.view.children
import androidx.core.view.doOnDetach
import androidx.core.view.isEmpty
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.core.widget.doAfterTextChanged
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.media.MediaSongMetadata
import com.andsi.airlyrics.media.defaultMediaSongMetadata
import com.andsi.airlyrics.media.MediaRule
import com.andsi.airlyrics.media.MediaRules
import com.andsi.airlyrics.media.SongField
import com.andsi.airlyrics.ui.components.AdaptiveGridLayout
import com.andsi.airlyrics.ui.components.AirTonalButtonTone
import com.andsi.airlyrics.ui.components.enableSoftPressFeedback
import com.andsi.airlyrics.ui.components.styleAirTonalButton
import com.andsi.airlyrics.ui.components.actionButton
import com.andsi.airlyrics.ui.components.normalText
import com.andsi.airlyrics.ui.components.showAirDialog
import com.andsi.airlyrics.ui.components.smallHint
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorText
import com.andsi.airlyrics.ui.theme.colorTextMuted

private const val TITLE_FIRST = """^(?<title>.+)\s+-\s+(?<artist>.+)$"""

internal fun MainUiHost.showMediaRule(controller: MediaController, anchor: View, onSaved: () -> Unit) {
    val host = this
    val source = controller.packageName
    val saved = MediaRules[source]
    var field = saved?.field ?: SongField.TITLE
    var preset = when (saved?.expression) {
        null, MediaRule.EXAMPLE -> MediaRule.EXAMPLE
        TITLE_FIRST -> TITLE_FIRST
        else -> null
    }
    val gap = dp(AirUiTokens.Space.Xl)
    val touchSize = dp(AirUiTokens.Layout.IconTouchSize)
    val tint = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(colorAccentText, colorTextMuted),
    )
    fun CompoundButton.styleOption() {
        minimumHeight = touchSize
        setPaddingRelative(gap, gap, 0, gap)
        setTextColor(colorText)
        buttonTintList = tint
        setLineSpacing(0f, 1.12f)
    }

    fun heading(label: Int) = normalText(host, getString(label)).apply {
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(AirUiTokens.Space.CardV), 0, gap)
    }

    val fields = SongField.entries.associateWith { option ->
        RadioButton(host).apply {
            id = View.generateViewId()
            styleOption()
            isChecked = field == option
        }
    }
    lateinit var motion: MediaRuleMotion
    fun songRow() = normalText(host, "").apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        val inset = dp(AirUiTokens.Space.CardV)
        setPaddingRelative(inset, gap + dp(AirUiTokens.Space.Sm), inset, gap + dp(AirUiTokens.Space.Sm))
        setLineSpacing(gap.toFloat(), 1f)
        minimumHeight = touchSize
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = gap }
    }
    val original = normalText(host, "").apply { setLineSpacing(gap.toFloat(), 1f) }
    val alternatives = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
    }
    val summaryLabel = smallHint(host, "")
    val help = smallHint(host, "")
    val standard = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        addView(summaryLabel)
        addView(original)
        addView(help)
        setPadding(0, 0, 0, dp(AirUiTokens.Space.CardV))
    }
    val editor = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    val customHint = smallHint(host, getString(R.string.media_rule_custom_hint))
    val fallback = smallHint(host, getString(R.string.media_rule_fallback))
    val result = normalText(host, "").apply {
        setLineSpacing(gap.toFloat(), 1f)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val input = EditText(host).apply {
        hint = getString(R.string.media_rule_regex)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setText(saved?.expression ?: MediaRule.EXAMPLE)
        setSelectAllOnFocus(true)
    }
    lateinit var dialog: Dialog
    fun applyRule(rule: MediaRule?) {
        MediaRules.save(host, source, rule)
        onSaved()
        refreshMediaContent()
        dialog.dismiss()
    }

    val confirmation = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    val selectedSong = songRow().also { styleAirTonalButton(it, AirTonalButtonTone.SELECTED) }
    val question = normalText(host, getString(R.string.media_rule_confirm, getAppName(source))).apply {
        setPadding(0, dp(AirUiTokens.Space.CardV), 0, gap)
    }
    val actions = AdaptiveGridLayout(host, 2, gap, gap)
    lateinit var back: View
    var origin: View? = null
    var choice: MediaRule? = null
    var draft: MediaRule? = null
    fun modeButton(label: Int) = RadioButton(host).apply {
        id = View.generateViewId()
        styleOption()
        setText(label)
    }
    val player = modeButton(R.string.media_rule_player)
    val custom = modeButton(R.string.media_rule_split)
    val modes = RadioGroup(host).apply {
        addView(player)
        addView(custom)
        check(if (saved == null) player.id else custom.id)
    }
    val save = actionButton(host, getString(R.string.ui_save)) {
        when {
            choice != null -> applyRule(choice)
            player.isChecked -> applyRule(null)
            else -> draft?.let(::applyRule)
        }
    }
    fun refreshActions() {
        val choosing = choice != null
        val manual = custom.isChecked
        standard.isVisible = !choosing && !manual
        modes.isVisible = !choosing
        alternatives.isVisible = !choosing && !manual
        editor.isVisible = !choosing && manual
        confirmation.isVisible = choosing
        actions.isVisible = choosing || manual || (saved != null)
        back.isVisible = choosing
        save.isEnabled = choosing || !manual || (draft != null)
        save.alpha = if (save.isEnabled) 1f else 0.5f
    }

    fun selectChoice(rule: MediaRule?, description: CharSequence = "") {
        choice = rule
        selectedSong.text = description
        refreshActions()
    }

    fun returnToOptions() {
        val target = origin?.takeIf { it.isAttachedToWindow }
        val restoreFocus = back.hasFocus() || save.hasFocus()
        val incoming = alternatives.children.toList() + listOf(original, modes)
        motion.change(selectedSong, target, incoming) {
            selectChoice(null)
            if (restoreFocus) (target ?: if (custom.isChecked) custom else player).requestFocus()
        }
        origin = null
    }
    back = normalText(host, getString(R.string.ui_back)).apply {
        gravity = Gravity.CENTER
        minimumHeight = touchSize
        setPadding(gap, gap, gap, gap)
        isFocusable = true
        enableSoftPressFeedback()
        setOnClickListener { returnToOptions() }
    }

    fun update() {
        val metadata = controller.metadata
        val expression = preset ?: input.text.toString()
        val changed = field != (saved?.field ?: SongField.TITLE) || expression != (saved?.expression ?: MediaRule.EXAMPLE)
        help.isVisible = saved == null && (changed || alternatives.isEmpty())
        help.setText(if (changed) R.string.media_rule_unsaved else R.string.media_rule_help)
        val rule = MediaRule.compile(field, expression)
        draft = rule
        refreshActions()
        val song = rule?.extract(metadata)
        fallback.isVisible = song == null && rule != null
        result.text = when {
            rule == null -> getString(R.string.media_rule_invalid)
            song != null -> getString(R.string.media_rule_preview, song.title, song.artist)
            else -> original.text
        }
    }

    fun MediaSongMetadata.description(): CharSequence {
        val song = title.orEmpty().ifBlank { "—" }
        val performer = artist.orEmpty().ifBlank { "—" }
        val text = getString(R.string.media_rule_preview, song, performer)
        return SpannableString(text).apply {
            val end = text.indexOf('\n')
            if (end >= song.length) {
                setSpan(StyleSpan(Typeface.BOLD), end - song.length, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    val presets = SongField.entries.flatMap { option ->
        listOf(MediaRule.EXAMPLE, TITLE_FIRST).map { expression ->
            requireNotNull(MediaRule.compile(option, expression))
        }
    }

    fun updateFields() {
        val metadata = controller.metadata
        val song = defaultMediaSongMetadata(source, metadata)
        summaryLabel.setText(R.string.media_rule_default)
        original.text = song.description()
        alternatives.removeAllViews()
        val seen = mutableSetOf(song)
        for (rule in presets) {
            val candidate = rule.extract(metadata) ?: continue
            if (!seen.add(candidate)) continue
            if (alternatives.isEmpty()) {
                alternatives.addView(heading(R.string.media_rule_alternatives))
            }
            val description = candidate.description()
            val option = songRow().apply {
                text = description
                isFocusable = true
                styleAirTonalButton(this)
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_air_chevron_right, 0)
                TextViewCompat.setCompoundDrawableTintList(this, ColorStateList.valueOf(colorTextMuted))
                compoundDrawablePadding = gap
                enableSoftPressFeedback()
                setOnClickListener { row ->
                    val keyboard = row.hasFocus()
                    origin = row
                    motion.change(row, selectedSong, listOf(question, actions)) {
                        selectChoice(rule, description)
                        if (keyboard) back.requestFocus()
                    }
                }
            }
            if (choice === rule) origin = option
            alternatives.addView(option)
        }
        choice?.let { rule ->
            val next = rule.extract(metadata)
            if (next == null) selectChoice(null) else selectedSong.text = next.description()
        }
        fields.forEach { (option, button) ->
            val label = when (option) {
                SongField.TITLE -> R.string.media_rule_title
                SongField.ARTIST -> R.string.media_rule_artist
                SongField.ALBUM -> R.string.media_rule_album
            }
            val value = metadata?.getString(option.key).orEmpty().ifBlank { "—" }
            button.text = getString(R.string.media_rule_field, getString(label), value)
        }
        update()
    }

    fun selectFormat(expression: String?) {
        preset = expression
        input.isVisible = expression == null
        customHint.isVisible = expression == null
        if (expression != null) input.clearFocus()
        update()
    }

    val title = getString(R.string.media_rule_title)
    val artist = getString(R.string.media_rule_artist)
    val formats = listOf(
        "$artist - $title" to MediaRule.EXAMPLE,
        "$title - $artist" to TITLE_FIRST,
        getString(R.string.media_rule_regex) to null,
    )
    dialog = showAirDialog(
        title = getAppName(source),
        positiveText = null,
        showCloseButton = true,
        revealFrom = anchor,
        body = {
            motion = MediaRuleMotion(this)
            addView(standard)
            addView(modes)
            addView(editor)
            confirmation.clipChildren = false
            confirmation.addView(selectedSong)
            confirmation.addView(question)
            addView(confirmation)
            actions.addView(back)
            actions.addView(save)
            addView(actions)
            addView(alternatives)
            refreshActions()
            with(editor) {
                addView(heading(R.string.media_rule_source))
                addView(
                    RadioGroup(host).apply {
                        fields.forEach { (option, button) ->
                            button.setOnClickListener {
                                field = option
                                update()
                            }
                            addView(button)
                        }
                    },
                )
                addView(heading(R.string.media_rule_format))
                addView(
                    RadioGroup(host).apply {
                        formats.forEach { (label, expression) ->
                            val button = RadioButton(host).apply {
                                id = View.generateViewId()
                                styleOption()
                                text = label
                                isChecked = preset == expression
                                setOnClickListener {
                                    motion.change(null, null, listOf(input, customHint)) { selectFormat(expression) }
                                }
                            }
                            addView(button)
                        }
                    },
                )
                addView(customHint)
                addView(input)
                addView(heading(R.string.media_rule_result))
                addView(fallback)
                addView(result)
            }
        },
    )
    modes.setOnCheckedChangeListener { _, id ->
        val manual = id == custom.id
        motion.change(null, null, if (manual) listOf(editor, actions) else listOf(standard)) {
            refreshActions()
        }
        if (!manual) input.clearFocus()
    }
    input.doAfterTextChanged { update() }
    val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = updateFields()
    }
    dialog.window?.decorView?.let { decor ->
        controller.registerCallback(callback)
        decor.doOnDetach { controller.unregisterCallback(callback) }
    }
    selectFormat(preset)
    updateFields()
}
