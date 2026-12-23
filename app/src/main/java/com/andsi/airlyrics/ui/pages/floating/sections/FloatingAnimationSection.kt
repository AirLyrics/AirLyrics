package com.andsi.airlyrics.ui.pages.floating.sections

import com.andsi.airlyrics.ui.state.FloatingPanelId
import android.widget.LinearLayout
import android.widget.TextView
import android.view.View
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import android.graphics.Typeface
import com.andsi.airlyrics.ui.components.AdaptiveLabelValueLayout
import com.andsi.airlyrics.ui.components.actionButton
import com.andsi.airlyrics.ui.components.beginFloatingPanelChange
import com.andsi.airlyrics.ui.components.panelSwitch
import com.andsi.airlyrics.ui.components.panelChoiceRow
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.R
import com.andsi.airlyrics.i18n.localizedLyricsSwitchAnimationTitle
import com.andsi.airlyrics.i18n.localizedWordByWordAnimationTitle
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.model.KeyedOptionItem
import com.andsi.airlyrics.ui.pages.floating.FloatingPageScope
import com.andsi.airlyrics.ui.pages.floating.FloatingPanelNavigation
import com.andsi.airlyrics.ui.pages.floating.FloatingColorPanelContent
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import android.graphics.Color
import com.andsi.airlyrics.ui.pages.floating.floatingSectionTitle
import com.andsi.airlyrics.ui.pages.floating.openPanel
import com.andsi.airlyrics.ui.pages.floating.openStylePanel
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.theme.colorDanger
import com.andsi.airlyrics.ui.theme.colorTextStrong

private const val LOW_INTERVAL_WARNING_SECONDS = 7

internal fun FloatingPageScope.addAnimationSection(list: LinearLayout) = with(host) {
    list.addView(floatingSectionTitle(getString(R.string.ui_animation)))
    list.addView(
        settingGrid(
            trackedFloatingTile(
                id = FloatingPanelId.ANIMATION,
                title = getString(R.string.ui_switch_animation),
                subtitle = localizedLyricsSwitchAnimationTitle(switchAnimationMode()),
                iconRes = R.drawable.ic_air_lyrics,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_switch_animation), "") {
                        addView(
                            liveOptionGrid(
                                LyricsSwitchAnimationMode.entries.map { mode ->
                                    KeyedOptionItem(
                                        key = mode.key,
                                        title = localizedLyricsSwitchAnimationTitle(mode),
                                        selected = mode == switchAnimationMode(),
                                        action = {
                                            setLyricsSwitchAnimationMode(mode)
                                            applyLyricsAnimationSettingsChanged()
                                        },
                                    )
                                },
                            ),
                        )
                    }
                },
            ),
            trackedFloatingTile(
                id = FloatingPanelId.INTERLUDE_ANIMATION,
                title = getString(R.string.ui_interlude_animation),
                subtitle = interludeAnimationSubtitle(),
                iconRes = R.drawable.ic_air_music_note,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_interlude_animation), "") {
                        addInterludeAnimationControls(this)
                    }
                },
            ),
            trackedFloatingTile(
                id = FloatingPanelId.WORD_BY_WORD,
                title = getString(R.string.ui_word_by_word_lyrics),
                subtitle = wordByWordLyricsSubtitle(),
                iconRes = R.drawable.ic_air_motion,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_word_by_word_lyrics), "") {
                        addWordAnimationControls(this)
                    }
                },
            ),
            trackedFloatingTile(
                id = FloatingPanelId.HIGHLIGHT_COLOR,
                title = getString(R.string.ui_highlight_effects),
                subtitle = highlightEffectsSubtitle(),
                iconRes = R.drawable.ic_air_highlight,
                onClick = { tile ->
                    val navigation = FloatingPanelNavigation()
                    openStylePanel(
                        tile,
                        getString(R.string.ui_highlight_effects),
                        navigation = navigation,
                        restoreDefaults = { current, defaults ->
                            current.copy(
                                wordByWordHighlightColor = AirColorUtils.withAlpha(
                                    defaults.wordByWordHighlightColor, Color.alpha(current.wordByWordHighlightColor),
                                ),
                                glow = defaults.glow,
                            )
                        },
                    ) { edits ->
                        val glowControls = LinearLayout(host).apply {
                            orientation = LinearLayout.VERTICAL
                            visibility = if (style().glow.enabled) View.VISIBLE else View.GONE
                        }
                        val toggle = edits.toggle(
                            title = getString(R.string.ui_glow),
                            read = { it.glow.enabled },
                            write = { enabled -> applyFloatingStyle(style().copy(glow = style().glow.copy(enabled = enabled))) },
                        ) { enabled, userChange ->
                            if (userChange) glowControls.beginFloatingPanelChange()
                            glowControls.visibility = if (enabled) View.VISIBLE else View.GONE
                        }
                        glowControls.addView(
                            edits.slider(
                                title = getString(R.string.ui_glow_strength_short),
                                read = { it.glow.strengthPercent },
                                min = 0, max = 200, suffix = "%", step = 10, compact = true,
                            ) { current, value -> current.copy(glow = current.glow.copy(strengthPercent = value)) },
                        )
                        glowControls.addView(
                            edits.slider(
                                title = getString(R.string.ui_glow_spread_short),
                                read = { it.glow.spreadPercent },
                                min = 50, max = 200, suffix = "%", step = 10, compact = true,
                            ) { current, value -> current.copy(glow = current.glow.copy(spreadPercent = value)) },
                        )
                        val effects = LinearLayout(host).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(toggle)
                            addView(glowControls)
                        }
                        addView(
                            FloatingColorPanelContent(
                                host = host,
                                navigation = navigation,
                                edits = edits,
                                colorLabel = R.string.ui_highlight_color,
                                readColor = FloatingLyricsStyle::wordByWordHighlightColor,
                                withColor = { style, color -> style.copy(wordByWordHighlightColor = color) },
                                onColorChanged = { color ->
                                    applyFloatingWordByWordHighlightColor(color)
                                    refreshFloatingPreview()
                                },
                                additionalControls = effects,
                            ),
                        )
                    }
                },
            ),
        ),
    )
}

private fun FloatingPageScope.addWordAnimationControls(panel: LinearLayout) = with(host) {
    val enabled = wordByWordLyricsEnabled()
    val modes = WordByWordAnimationMode.entries
    val styleRow = panelChoiceRow(
        label = getText(R.string.ui_word_animation),
        options = modes.map { localizedWordByWordAnimationTitle(it) },
        selectedIndex = modes.indexOf(wordByWordAnimationMode()),
    ) { index ->
        setWordByWordAnimationMode(modes[index])
        applyLyricsDisplaySettingsChanged()
    }.apply {
        isVisible = enabled
    }
    val hideUnsung = panelSwitch(host, getString(R.string.ui_hide_unsung_words), hideUnsungWords()) { checked ->
        setHideUnsungWords(checked)
        applyLyricsDisplaySettingsChanged()
    }.apply {
        isVisible = enabled
    }
    panel.addView(
        panelSwitch(host, getString(R.string.ui_enable), enabled) { checked ->
            styleRow.beginFloatingPanelChange()
            styleRow.isVisible = checked
            hideUnsung.isVisible = checked
            applyWordByWordLyricsChanged(checked)
        },
    )
    panel.addView(styleRow)
    panel.addView(hideUnsung)
}

private fun FloatingPageScope.addInterludeAnimationControls(panel: LinearLayout) = with(host) {
    val settings = lyricsInterludeSettings()
    val minimumSeconds = LyricsInterludeSettings.MIN_INTERVAL_SECONDS
    var intervalSeconds = settings.minimumIntervalSeconds
    val intervalControls = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        isVisible = settings.enabled
    }
    val intervalValue = TextView(host).apply {
        textSize = AirUiTokens.TextSize.Button
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        host.bindAppearance(this) { it.setTextColor(host.colorTextStrong) }
    }
    val lowIntervalWarning = TextView(host).apply {
        text = getString(R.string.ui_interlude_low_interval_warning)
        textSize = AirUiTokens.TextSize.BodySmall
        setPadding(0, host.dp(AirUiTokens.Space.Lg), 0, 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        host.bindAppearance(this) { it.setTextColor(host.colorDanger) }
    }
    val stepper = LinearLayout(host).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun updateIntervalControls() {
        intervalValue.text = interludeIntervalText(intervalSeconds)
        lowIntervalWarning.isVisible = intervalSeconds <= LOW_INTERVAL_WARNING_SECONDS
        val minimumButton = stepper.getChildAt(0)
        val maximumButton = stepper.getChildAt(2)
        minimumButton.isEnabled = intervalSeconds > minimumSeconds
        maximumButton.isEnabled = intervalSeconds < Int.MAX_VALUE
        minimumButton.alpha = if (minimumButton.isEnabled) 1f else AirUiTokens.Button.DisabledAlpha
        maximumButton.alpha = if (maximumButton.isEnabled) 1f else AirUiTokens.Button.DisabledAlpha
    }

    fun changeInterval(delta: Int) {
        val seconds = (intervalSeconds.toLong() + delta)
            .coerceIn(minimumSeconds.toLong(), Int.MAX_VALUE.toLong()).toInt()
        if (seconds == intervalSeconds) return
        setInterludeMinimumIntervalSeconds(seconds)
        intervalSeconds = seconds
        updateIntervalControls()
        refreshFloatingSettingTiles()
        notifyFloatingTextChanged()
    }

    fun stepButton(symbol: String, @StringRes description: Int, delta: Int) = actionButton(host, symbol) {
        changeInterval(delta)
    }.apply {
        contentDescription = getText(description)
        layoutParams = LinearLayout.LayoutParams(dp(AirUiTokens.Layout.IconTouchSize), WRAP_CONTENT)
        setPadding(0, 0, 0, 0)
    }

    stepper.addView(stepButton("−", R.string.ui_interlude_decrease_interval, -1))
    stepper.addView(
        intervalValue, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f).apply {
            marginStart = dp(AirUiTokens.Space.Xl)
            marginEnd = dp(AirUiTokens.Space.Xl)
        },
    )
    stepper.addView(stepButton("+", R.string.ui_interlude_increase_interval, 1))
    updateIntervalControls()

    val intervalLabel = TextView(host).apply {
        setText(R.string.ui_interlude_minimum_interval)
        textSize = AirUiTokens.TextSize.Button
        host.bindAppearance(this) { it.setTextColor(host.colorTextStrong) }
    }
    val intervalRow = AdaptiveLabelValueLayout(
        context = host,
        labelView = intervalLabel,
        valueView = stepper,
        horizontalGapPx = dp(AirUiTokens.SettingsPanel.ControlGap),
        verticalGapPx = dp(AirUiTokens.Space.Lg),
        trailingGapPx = 0,
    )
    val effectRow = panelChoiceRow(
        label = getText(R.string.ui_interlude_effect),
        options = listOf(getText(R.string.ui_interlude_dots)),
        selectedIndex = 0,
    )
    panel.addView(
        panelSwitch(host, getString(R.string.ui_enable), settings.enabled) { enabled ->
            setInterludeAnimationEnabled(enabled)
            intervalControls.beginFloatingPanelChange()
            intervalControls.isVisible = enabled
            refreshFloatingPreview()
            notifyFloatingTextChanged()
        },
    )
    intervalControls.addView(intervalRow)
    intervalControls.addView(lowIntervalWarning)
    intervalControls.addView(effectRow)
    panel.addView(intervalControls)
}
