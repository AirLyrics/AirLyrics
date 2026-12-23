package com.andsi.airlyrics.ui.pages.floating.sections

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.method.SingleLineTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePaddingRelative
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.ButtonStyle
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.i18n.localizedLyricsContentModeTitle
import com.andsi.airlyrics.i18n.localizedLyricsLineModeTitle
import com.andsi.airlyrics.i18n.localizedScriptPreferenceTitle
import com.andsi.airlyrics.ui.components.AdaptiveLabelValueLayout
import com.andsi.airlyrics.ui.components.airIconView
import com.andsi.airlyrics.ui.components.beginFloatingPanelChange
import com.andsi.airlyrics.ui.components.canAnimateFloatingControl
import com.andsi.airlyrics.ui.components.floatingPanelEaseOut
import com.andsi.airlyrics.ui.components.panelResetButton
import com.andsi.airlyrics.ui.model.KeyedOptionItem
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.pages.floating.floatingSectionTitle
import com.andsi.airlyrics.ui.pages.floating.openPanel
import com.andsi.airlyrics.ui.state.FloatingPanelId
import com.andsi.airlyrics.ui.theme.applyAirThemeTint
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorAccentText
import com.andsi.airlyrics.ui.theme.colorStroke
import com.andsi.airlyrics.ui.theme.colorTextMuted
import com.andsi.airlyrics.ui.theme.colorTextStrong
import java.text.NumberFormat
import kotlin.math.abs

internal fun FloatingPageScope.addLyricsDisplaySection(list: LinearLayout) = with(host) {
    list.addView(floatingSectionTitle(getString(R.string.ui_lyrics_display)))
    list.addView(
        settingGrid(
            trackedFloatingTile(
                id = FloatingPanelId.CONTENT,
                title = getString(R.string.ui_content),
                subtitle = localizedLyricsContentModeTitle(contentDisplayMode()) + " · " +
                    localizedScriptPreferenceTitle(scriptPreference()),
                iconRes = R.drawable.ic_air_subtitles,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_content), "") {
                        addContentControls(this)
                    }
                },
            ),
            trackedFloatingTile(
                id = FloatingPanelId.LINE_RANGE,
                title = getString(R.string.ui_line_range),
                subtitle = localizedLyricsLineModeTitle(lineDisplayMode()),
                iconRes = R.drawable.ic_air_line_spacing,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_line_range), "") {
                        addView(
                            liveOptionGrid(
                                LyricsLineDisplayMode.entries.map { mode ->
                                    KeyedOptionItem(
                                        key = mode.key,
                                        title = localizedLyricsLineModeTitle(mode),
                                        selected = mode == lineDisplayMode(),
                                        createIllustration = { button -> lineRangeIllustration(mode, button) },
                                        action = {
                                            setLyricsLineDisplayMode(mode)
                                            applyLyricsDisplaySettingsChanged()
                                        },
                                    )
                                },
                                comfortableLines = 3,
                            ),
                        )
                    }
                },
            ),
            trackedFloatingTile(
                id = FloatingPanelId.ALIGNMENT,
                title = getString(R.string.ui_text_alignment),
                subtitle = localizedGravityTitle(style().gravity),
                iconRes = R.drawable.ic_air_align_center,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_text_alignment), "") {
                        addView(
                            liveOptionGrid(
                                listOf(
                                    KeyedOptionItem("left", getString(R.string.ui_left), style().gravity == (Gravity.START or Gravity.CENTER_VERTICAL)) {
                                        applyFloatingGravity(Gravity.START or Gravity.CENTER_VERTICAL)
                                        refreshFloatingPreview()
                                    },
                                    KeyedOptionItem("center", getString(R.string.ui_center), style().gravity == Gravity.CENTER) {
                                        applyFloatingGravity(Gravity.CENTER)
                                        refreshFloatingPreview()
                                    },
                                    KeyedOptionItem("right", getString(R.string.ui_right), style().gravity == (Gravity.END or Gravity.CENTER_VERTICAL)) {
                                        applyFloatingGravity(Gravity.END or Gravity.CENTER_VERTICAL)
                                        refreshFloatingPreview()
                                    },
                                ),
                            ),
                        )
                    }
                },
            ),
            trackedFloatingTile(
                id = FloatingPanelId.OFFSET,
                title = getString(R.string.ui_lyrics_offset),
                subtitle = currentLyricsOffsetSummary(),
                iconRes = R.drawable.ic_air_sync_alt,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_lyrics_offset), "") {
                        addOffsetControls(this)
                    }
                },
            ),
        ),
    )
}

private fun FloatingPageScope.addContentControls(content: LinearLayout) = with(host) {
    val modes = listOf(
        LyricsContentDisplayMode.ORIGINAL_ONLY,
        LyricsContentDisplayMode.TRANSLATION_ONLY,
        LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
        LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL,
    )
    content.addView(
        liveOptionGrid(
            modes.map { mode ->
                val title = when (mode) {
                    LyricsContentDisplayMode.ORIGINAL_ONLY -> R.string.ui_content_original
                    LyricsContentDisplayMode.TRANSLATION_ONLY -> R.string.ui_content_translation
                    LyricsContentDisplayMode.ORIGINAL_WITH_TRANSLATION,
                    LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL,
                    -> R.string.ui_content_both
                }
                KeyedOptionItem(
                    key = mode.key,
                    title = getString(title),
                    selected = mode == contentDisplayMode(),
                    accessibilityLabel = localizedLyricsContentModeTitle(mode),
                    mirrorContent = mode == LyricsContentDisplayMode.TRANSLATION_WITH_ORIGINAL,
                ) {
                    setLyricsContentDisplayMode(mode)
                    applyLyricsDisplaySettingsChanged()
                }
            },
            comfortableLines = 2,
        ),
    )

    val scriptLabel = TextView(host).apply {
        text = getString(R.string.ui_script_preference)
        textSize = AirUiTokens.TextSize.Button
        host.bindAppearance(this) { it.setTextColor(colorTextStrong) }
    }
    val scriptValue = TextView(host).apply {
        text = localizedScriptPreferenceTitle(scriptPreference())
        textSize = AirUiTokens.TextSize.Body
        host.bindAppearance(this) { it.setTextColor(colorTextMuted) }
    }
    val chevron = airIconView(R.drawable.ic_air_chevron_right, colorTextMuted).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        rotation = 90f
        layoutParams = LinearLayout.LayoutParams(dp(AirUiTokens.Layout.IconSize), dp(AirUiTokens.Layout.IconSize))
        host.bindAppearance(this) { it.imageTintList = ColorStateList.valueOf(colorTextMuted) }
    }
    val scriptRow = AdaptiveLabelValueLayout(
        context = host,
        labelView = scriptLabel,
        valueView = scriptValue,
        trailingView = chevron,
        horizontalGapPx = dp(AirUiTokens.SettingsPanel.ControlGap),
        verticalGapPx = dp(AirUiTokens.Space.Lg),
        trailingGapPx = dp(AirUiTokens.Space.Sm),
    ).apply {
        minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
        setPadding(0, dp(AirUiTokens.Space.Xl), 0, dp(AirUiTokens.Space.Xl))
        isFocusable = true
        ViewCompat.setScreenReaderFocusable(this, true)
    }

    lateinit var scriptOptions: LinearLayout
    fun setScriptChoicesExpanded(expanded: Boolean) {
        scriptOptions.beginFloatingPanelChange()
        if (!expanded && scriptOptions.hasFocus()) scriptRow.requestFocus()
        scriptOptions.isVisible = expanded
        chevron.rotation = if (expanded) -90f else 90f
    }
    scriptOptions = liveOptionGrid(
        LyricsScriptPreference.entries.map { preference ->
            KeyedOptionItem(
                preference.key, localizedScriptPreferenceTitle(preference), preference == scriptPreference(),
            ) {
                setLyricsScriptPreference(preference)
                scriptValue.text = localizedScriptPreferenceTitle(preference)
                setScriptChoicesExpanded(false)
                applyLyricsDisplaySettingsChanged()
            }
        },
    ).apply {
        isVisible = false
    }
    scriptRow.setOnClickListener { setScriptChoicesExpanded(!scriptOptions.isVisible) }
    content.addView(
        View(host).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(AirUiTokens.Stroke.Hairline)).apply {
                topMargin = dp(AirUiTokens.Space.Xl)
            }
            host.bindAppearance(this) { it.setBackgroundColor(colorStroke) }
        },
    )
    content.addView(scriptRow)
    content.addView(scriptOptions)
}

internal fun MainUiHost.timingColor(offset: Long): Int = when {
    offset < 0 -> if (isDarkTheme()) 0xFFFF929C.toInt() else 0xFFB52540.toInt()
    offset > 0 -> if (isDarkTheme()) 0xFF82BCFF.toInt() else 0xFF145BB6.toInt()
    else -> colorTextMuted
}

private fun offsetSign(ms: Long) = when {
    ms < 0 -> "−"
    ms > 0 -> "+"
    else -> ""
}

private class OffsetDisplay(private val display: (CharSequence) -> String) : SingleLineTransformationMethod() {
    override fun getTransformation(source: CharSequence, view: View): CharSequence = display(source)
}

private fun FloatingPageScope.addOffsetControls(content: LinearLayout) = with(host) {
    val controlGap = dp(AirUiTokens.SettingsPanel.ControlGap)
    val touchSize = dp(AirUiTokens.Layout.IconTouchSize)
    val locale = resources.configuration.locales[0]
    val decimal = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    var currentMs: Long? = null
    var previewMs: Long? = null
    fun number() = TextView(host).apply {
        textSize = AirUiTokens.TextSize.Title
        typeface = Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
        minimumHeight = touchSize
        minimumWidth = kotlin.math.ceil(paint.measureText("−300.00")).toInt()
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        textDirection = View.TEXT_DIRECTION_LTR
    }
    val outgoing = number().apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    val statusText = number().apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        transformationMethod = OffsetDisplay {
            (previewMs ?: currentMs)?.let { offsetSign(it) + decimal.format(abs(it) / 1_000.0) } ?: "—"
        }
        host.bindAppearance(this) { it.setTextColor(timingColor(currentMs ?: 0L)) }
    }
    val unit = TextView(host).apply {
        text = getString(R.string.ui_offset_step_seconds, "").trim()
        textSize = AirUiTokens.TextSize.BodySmall
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        host.bindAppearance(this) { it.setTextColor(colorTextMuted) }
    }
    val readout = LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(
            FrameLayout(host).apply {
                addView(outgoing, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(statusText, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            },
        )
        addView(unit, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(AirUiTokens.Space.Sm) })
    }
    lateinit var slider: OffsetSlider
    val scopeSwitch = SwitchCompat(host).apply {
        contentDescription = host.getText(R.string.ui_offset_scope_player)
        minimumWidth = touchSize
        minimumHeight = touchSize
        applyAirThemeTint(host)
        setOnCheckedChangeListener { _, checked ->
            if (uiActions.usesPlayerOffset() == checked) return@setOnCheckedChangeListener
            if (isEnabled) {
                slider.cancelDrag()
                uiActions.setUsePlayerOffset(checked)
                refreshLyricsOffset()
            }
        }
    }
    fun scopeLabel(@StringRes label: Int, player: Boolean) = TextView(host).apply {
        setText(label)
        textSize = AirUiTokens.TextSize.BodySmall
        minimumHeight = touchSize
        minimumWidth = touchSize
        gravity = Gravity.CENTER
        setPaddingRelative(dp(AirUiTokens.Space.Xxs), 0, dp(AirUiTokens.Space.Xxs), 0)
        host.bindAppearance(this) {
            it.setTextColor(
                ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
                    intArrayOf(colorAccentText, colorTextMuted),
                ),
            )
        }
        setOnClickListener { scopeSwitch.isChecked = player }
    }
    val songButton = scopeLabel(R.string.ui_offset_scope_song, player = false)
    val playerButton = scopeLabel(R.string.ui_offset_scope_player, player = true)
    val selector = LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(songButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f))
        addView(scopeSwitch)
        addView(playerButton, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f))
    }
    content.addView(
        object : LinearLayout(host) {
            init {
                setPadding(0, 0, 0, controlGap)
                addView(readout, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
                addView(selector, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.END })
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec)
                selector.measure(MeasureSpec.UNSPECIFIED, heightMeasureSpec)
                val statusWidth = width - selector.measuredWidth - controlGap
                val readoutWidth = statusText.minimumWidth + unit.paint.measureText(unit.text.toString()) + dp(AirUiTokens.Space.Sm)
                val stacked = statusWidth < readoutWidth
                orientation = if (stacked) VERTICAL else HORIZONTAL
                val params = readout.layoutParams as LayoutParams
                params.width = if (stacked) MATCH_PARENT else 0
                params.weight = if (stacked) 0f else 1f
                params.marginEnd = if (stacked) 0 else controlGap
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        },
    )

    fun directionLabel(@StringRes title: Int, direction: Long) = TextView(host).apply {
        text = getString(title)
        textSize = AirUiTokens.TextSize.Caption
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.12f
        gravity = if (direction < 0) Gravity.START else Gravity.END
        host.bindAppearance(this) { it.setTextColor(timingColor(direction)) }
    }
    content.addView(
        LinearLayout(host).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(directionLabel(R.string.ui_offset_late, -1), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(directionLabel(R.string.ui_offset_fast, 1), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        },
    )

    slider = OffsetSlider(
        host, preview = { ms ->
            previewMs = ms
            outgoing.animate().cancel()
            outgoing.alpha = 0f
            statusText.animate().cancel()
            statusText.alpha = 1f
            statusText.translationY = 0f
            statusText.text = currentLyricsOffsetSummary(ms)
            statusText.contentDescription = statusText.text
            statusText.setTextColor(timingColor(ms))
            ViewCompat.setStateDescription(slider, statusText.text)
        },
        refresh = ::refreshLyricsOffset,
    )
    content.addView(slider, LinearLayout.LayoutParams(MATCH_PARENT, touchSize))

    val resetButton = panelResetButton(host, R.string.ui_reset_current_song_offset) {
        slider.cancelDrag()
        if (!uiActions.resetLyricsOffsetForCurrentMedia()) {
            showMessage(R.string.ui_please_play_and_select_a_song_first)
        }
        refreshLyricsOffset()
    }
    content.updatePaddingRelative(bottom = 0)
    content.addView(resetButton)
    renderLyricsOffsetControls = render@{ summary, offsetMs ->
        val playerScope = uiActions.usesPlayerOffset()
        songButton.isEnabled = playerScope != null
        playerButton.isEnabled = playerScope != null
        scopeSwitch.isEnabled = playerScope != null
        scopeSwitch.isChecked = playerScope == true
        songButton.isSelected = !scopeSwitch.isChecked
        playerButton.isSelected = scopeSwitch.isChecked
        val resetLabel = getText(if (playerScope == true) R.string.ui_reset_player_offset else R.string.ui_reset_current_song_offset)
        if (resetButton.text != resetLabel) resetButton.text = resetLabel
        val scopeLabel = if (scopeSwitch.isChecked) playerButton.text else songButton.text
        resetButton.contentDescription = "$resetLabel · $scopeLabel"
        slider.show(offsetMs, summary)
        if (slider.isDragging) return@render
        val wasPreviewing = previewMs != null
        previewMs = null
        if (wasPreviewing || statusText.text != summary || currentMs != offsetMs) {
            val previous = currentMs
            val roll = previous != null && offsetMs != null && previous != offsetMs && statusText.canAnimateFloatingControl()
            outgoing.animate().cancel()
            statusText.animate().cancel()
            outgoing.text = if (roll && !wasPreviewing) statusText.layout?.text else null
            outgoing.setTextColor(statusText.currentTextColor)
            currentMs = offsetMs
            statusText.text = summary
            statusText.contentDescription = summary
            statusText.setTextColor(timingColor(offsetMs ?: 0L))
            unit.isVisible = offsetMs != null
            val increasing = offsetMs != null && previous != null && offsetMs > previous
            val distance = minOf(statusText.textSize, host.dp(8).toFloat())
            val travel = if (increasing) -distance else distance
            outgoing.translationY = statusText.translationY
            outgoing.alpha = if (roll) statusText.alpha else 0f
            statusText.translationY = if (roll) travel * (if (wasPreviewing) 0.25f else 1f) else 0f
            statusText.alpha = if (!roll) 1f else if (wasPreviewing) 0.7f else 0f
            if (roll) {
                outgoing.animate().translationY(-travel).alpha(0f)
                    .setDuration(AirUiTokens.Motion.PressUpMs).setInterpolator(floatingPanelEaseOut).start()
                statusText.animate().translationY(0f).alpha(1f)
                    .setDuration(AirUiTokens.Motion.ChildEnterMs).setInterpolator(floatingPanelEaseOut).start()
            }
        }
        resetButton.isEnabled = offsetMs != null && offsetMs != 0L
    }
    refreshLyricsOffset()
}

private fun MainUiHost.lineRangeIllustration(mode: LyricsLineDisplayMode, button: TextView): Drawable {
    val lines = when (mode) {
        LyricsLineDisplayMode.CURRENT_ONLY -> listOf(0)
        LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(-1, 0)
        LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(0, 1)
        LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(-1, 0, 1)
    }
    val lineSpacing = dp(AirUiTokens.Space.Lg).toFloat()
    val currentHalfWidth = dp(AirUiTokens.Space.ButtonH).toFloat()
    val adjacentHalfWidth = dp(AirUiTokens.Space.Xxl).toFloat()
    return object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = dp(AirUiTokens.Space.Xs).toFloat()
            strokeCap = Paint.Cap.ROUND
        }
        private var drawableAlpha = 255

        override fun draw(canvas: Canvas) {
            val centerX = bounds.exactCenterX()
            val centerY = bounds.exactCenterY() - (lines.first() + lines.last()) * lineSpacing / 2
            val solidSelection = button.isSelected && buttonStyle() == ButtonStyle.SOLID
            for (line in lines) {
                val current = line == 0
                val halfWidth = if (current) currentHalfWidth else adjacentHalfWidth
                val y = centerY + line * lineSpacing
                paint.color = when {
                    solidSelection && current -> button.currentTextColor
                    solidSelection -> ColorUtils.setAlphaComponent(button.currentTextColor, 153)
                    current -> colorAccentText
                    else -> colorTextMuted
                }
                paint.alpha = paint.alpha * drawableAlpha / 255
                canvas.drawLine(centerX - halfWidth, y, centerX + halfWidth, y, paint)
            }
        }

        override fun setAlpha(alpha: Int) {
            drawableAlpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }.apply {
        setBounds(0, 0, dp(36), dp(18))
    }
}
