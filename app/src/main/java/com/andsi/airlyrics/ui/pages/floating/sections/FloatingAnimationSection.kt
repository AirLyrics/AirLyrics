package com.andsi.airlyrics.ui.pages.floating.sections

import com.andsi.airlyrics.ui.state.FloatingPanelId
import android.widget.LinearLayout
import android.widget.TextView
import android.view.View
import android.view.Gravity
import android.graphics.Typeface
import com.andsi.airlyrics.ui.components.panelSectionLabel
import com.andsi.airlyrics.ui.components.beginFloatingPanelChange
import com.andsi.airlyrics.ui.components.panelSwitch
import com.andsi.airlyrics.ui.components.horizontalButtons
import com.andsi.airlyrics.ui.components.normalText
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.R
import com.andsi.airlyrics.i18n.localizedLyricsSwitchAnimationTitle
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
                        addView(liveOptionGrid(
                            LyricsSwitchAnimationMode.entries.map { mode ->
                                KeyedOptionItem(
                                    key = mode.key,
                                    title = localizedLyricsSwitchAnimationTitle(mode),
                                    selected = mode == switchAnimationMode(),
                                    action = {
                                        setLyricsSwitchAnimationMode(mode)
                                        applyLyricsAnimationSettingsChanged()
                                    }
                                )
                            }
                        ))
                    }
                }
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
                }
            ),
            trackedFloatingTile(
                id = FloatingPanelId.WORD_BY_WORD,
                title = getString(R.string.ui_word_by_word_lyrics),
                subtitle = wordByWordLyricsSubtitle(),
                iconRes = R.drawable.ic_air_motion,
                onClick = { tile ->
                    openPanel(tile, getString(R.string.ui_word_by_word_lyrics), "") {
                        addView(panelSwitch(host, getString(R.string.ui_word_by_word_lyrics), wordByWordLyricsEnabled()) { enabled ->
                            applyWordByWordLyricsChanged(enabled)
                        })
                        addView(panelSectionLabel(host, getString(R.string.ui_word_animation)))
                        addView(liveOptionGrid(WordByWordAnimationMode.entries.map { mode ->
                            KeyedOptionItem(mode.key,
                                getString(if (mode == WordByWordAnimationMode.CLASSIC) R.string.ui_animation_classic else R.string.ui_animation_spicy),
                                wordByWordAnimationMode() == mode) {
                                setWordByWordAnimationMode(mode)
                                applyLyricsDisplaySettingsChanged()
                            }
                        }))
                    }
                }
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
                                    defaults.wordByWordHighlightColor, Color.alpha(current.wordByWordHighlightColor)
                                ),
                                glow = defaults.glow
                            )
                        }
                    ) { edits ->
                        val glowControls = LinearLayout(host).apply {
                            orientation = LinearLayout.VERTICAL
                            visibility = if (style().glow.enabled) View.VISIBLE else View.GONE
                        }
                        val toggle = edits.toggle(
                            title = getString(R.string.ui_glow),
                            read = { it.glow.enabled },
                            write = { enabled -> applyFloatingStyle(style().copy(glow = style().glow.copy(enabled = enabled))) }
                        ) { enabled, userChange ->
                            if (userChange) glowControls.beginFloatingPanelChange()
                            glowControls.visibility = if (enabled) View.VISIBLE else View.GONE
                        }
                        fun refreshGlow() {
                            previewFloatingGlow(style().glow)
                            refreshFloatingSettingTiles()
                        }
                        glowControls.addView(edits.slider(
                            title = getString(R.string.ui_glow_strength_short),
                            read = { it.glow.strengthPercent },
                            min = 0, max = 200, suffix = "%", step = 10, compact = true,
                            preview = { previewFloatingGlow(it.glow) },
                            refreshPreview = ::refreshGlow
                        ) { current, value -> current.copy(glow = current.glow.copy(strengthPercent = value)) })
                        glowControls.addView(edits.slider(
                            title = getString(R.string.ui_glow_spread_short),
                            read = { it.glow.spreadPercent },
                            min = 50, max = 200, suffix = "%", step = 10, compact = true,
                            preview = { previewFloatingGlow(it.glow) },
                            refreshPreview = ::refreshGlow
                        ) { current, value -> current.copy(glow = current.glow.copy(spreadPercent = value)) })
                        val effects = LinearLayout(host).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(toggle)
                            addView(glowControls)
                        }
                        addView(FloatingColorPanelContent(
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
                            additionalControls = effects
                        ))
                    }
                }
            )
        )
    )
}

private fun FloatingPageScope.addInterludeAnimationControls(panel: LinearLayout) = with(host) {
    val settings = lyricsInterludeSettings()
    val minimumSeconds = LyricsInterludeSettings.MIN_INTERVAL_SECONDS
    var intervalSeconds = settings.minimumIntervalSeconds
    val intervalControls = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        visibility = if (settings.enabled) View.VISIBLE else View.GONE
    }
    val intervalValue = normalText(host, interludeIntervalText(intervalSeconds)).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        fontFeatureSettings = "tnum"
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val lowIntervalWarning = TextView(host).apply {
        text = getString(R.string.ui_interlude_low_interval_warning)
        textSize = AirUiTokens.TextSize.BodySmall
        setPadding(0, host.dp(AirUiTokens.Space.Lg), 0, 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        host.bindAppearance(this) { setTextColor(host.colorDanger) }
    }
    lateinit var stepButtons: LinearLayout

    fun updateIntervalControls() {
        intervalValue.text = interludeIntervalText(intervalSeconds)
        lowIntervalWarning.visibility =
            if (intervalSeconds <= LOW_INTERVAL_WARNING_SECONDS) View.VISIBLE else View.GONE
        stepButtons.getChildAt(0).apply {
            isEnabled = intervalSeconds > minimumSeconds
            alpha = if (isEnabled) 1f else AirUiTokens.Button.DisabledAlpha
        }
        stepButtons.getChildAt(1).apply {
            isEnabled = intervalSeconds < Int.MAX_VALUE
            alpha = if (isEnabled) 1f else AirUiTokens.Button.DisabledAlpha
        }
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

    stepButtons = horizontalButtons(host,
        "−" to { changeInterval(-1) },
        "+" to { changeInterval(1) }
    ).apply {
        getChildAt(0).contentDescription = getString(R.string.ui_interlude_decrease_interval)
        getChildAt(1).contentDescription = getString(R.string.ui_interlude_increase_interval)
    }
    updateIntervalControls()

    panel.addView(panelSwitch(host, getString(R.string.ui_show_interlude_dots), settings.enabled) { enabled ->
        setInterludeAnimationEnabled(enabled)
        intervalControls.beginFloatingPanelChange()
        intervalControls.visibility = if (enabled) View.VISIBLE else View.GONE
        refreshFloatingSettingTiles()
        notifyFloatingTextChanged()
    })
    intervalControls.addView(panelSectionLabel(host, getString(R.string.ui_interlude_minimum_interval)))
    intervalControls.addView(intervalValue)
    intervalControls.addView(stepButtons)
    intervalControls.addView(lowIntervalWarning)
    panel.addView(intervalControls)
}
