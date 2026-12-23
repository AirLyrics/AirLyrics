package com.andsi.airlyrics.ui.pages.floating

import android.graphics.Color
import android.text.SpannableStringBuilder
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.view.doOnLayout
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.FloatingLyricsFontFamily
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.i18n.localizedFloatingFontFamilyTitle
import com.andsi.airlyrics.i18n.localizedFloatingFontWeightTitle
import com.andsi.airlyrics.i18n.localizedFloatingGravityTitle
import com.andsi.airlyrics.i18n.localizedFloatingPresetTitle
import com.andsi.airlyrics.i18n.localizedLyricsContentModeTitle
import com.andsi.airlyrics.i18n.localizedLyricsLineModeTitle
import com.andsi.airlyrics.i18n.localizedLyricsSwitchAnimationTitle
import com.andsi.airlyrics.i18n.localizedOffsetDescription
import com.andsi.airlyrics.i18n.localizedScriptPreferenceTitle
import com.andsi.airlyrics.i18n.localizedWordByWordAnimationTitle
import com.andsi.airlyrics.ui.components.FloatingPanelOverlay
import com.andsi.airlyrics.ui.components.SettingTileLayout
import com.andsi.airlyrics.ui.components.pageContainer
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.model.FloatingSettingTile
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.pages.floating.sections.addAnimationSection
import com.andsi.airlyrics.ui.pages.floating.sections.addAppearanceSection
import com.andsi.airlyrics.ui.pages.floating.sections.addBehaviorSection
import com.andsi.airlyrics.ui.pages.floating.sections.addLyricsDisplaySection
import com.andsi.airlyrics.ui.refs.FloatingPageRefs
import com.andsi.airlyrics.ui.state.FloatingPanelId

internal class FloatingPageScope(
    internal val host: MainUiHost,
) {
    private val rootFrame = FrameLayout(host).apply { isMotionEventSplittingEnabled = false }
    internal val tileBin = FloatingTileBin(this, rootFrame)
    private var backgroundPage: ResponsivePage? = null
    private var backgroundInteractionState: Pair<Int, Int>? = null
    private val root = pageContainer(host, animateChanges = false)

    internal var openingPanelId: FloatingPanelId? = null
    internal var restoringPanel = false
    internal val panelOpeners = mutableMapOf<FloatingPanelId, () -> Unit>()
    private val tileHintSamples by lazy { host.resources.getStringArray(R.array.ui_floating_tile_hints).toList() }
    private val pendingTileHints = ArrayDeque<String>()
    private var lastTileHint: String? = null

    internal var previewHandle: FloatingPreviewCardHandle? = null
    private var previewSwitchLoop: FloatingPreviewSwitchLoop? = null
    private var previewClassicLoop: FloatingPreviewClassicLoop? = null
    private var previewStyleForAnimation: FloatingLyricsStyle? = null
    internal var focusOverlay: FloatingPanelOverlay? = null
    internal var panelPresentation: FloatingPanelPresentation? = null
    internal val retiringPanels = mutableSetOf<FloatingPanelPresentation>()
    internal var panelBackCallback: OnBackPressedCallback? = null
    internal var activeBubble: LinearLayout? = null
    internal var activeStylePanel: FloatingStylePanelEdits? = null
    internal var activePanelNavigation: FloatingPanelNavigation? = null
    internal var activeDisplayScopePanelRefresh: (() -> Unit)? = null
    internal var renderLyricsOffsetControls: ((String, Long?) -> Unit)? = null
    internal val pageRefs = FloatingPageRefs()
    internal var previewExpanded = host.isFloatingPreviewExpanded()

    init {
        host.floatingPageRefs = pageRefs
        pageRefs.refreshPreview = ::refreshFloatingPreview
        pageRefs.refreshLyricsOffset = ::refreshLyricsOffset
        pageRefs.refreshDisplayScopeControls = ::refreshDisplayScopeControls
    }

    internal fun createView(): View = with(host) {
        val createdPreviewHandle = createFloatingPreviewCard(
            isExpanded = { previewExpanded },
            setExpanded = { expanded ->
                previewExpanded = expanded
                setFloatingPreviewExpanded(expanded)
            },
            style = ::style,
            isWordByWordLyricsEnabled = ::wordByWordLyricsEnabled,
            plainPreviewText = { previewLyricsText(style()) },
            wordByWordPreviewText = { wordByWordPreviewText(style()) },
            onPlaybackChanged = ::syncPreviewAnimations,
            onExpansionFrame = { backgroundPage?.renderHeaderExpansion() },
        )
        previewHandle = createdPreviewHandle
        val isLyricPreviewVisible = {
            createdPreviewHandle.isPreviewVisible() && !createdPreviewHandle.playback.showingInterlude
        }
        val shouldRepeatLyrics = { !createdPreviewHandle.playback.loopsWithInterlude }
        previewClassicLoop = FloatingPreviewClassicLoop(
            view = createdPreviewHandle.lyricTextView,
            sampleLine = {
                currentPreviewLyricLine().original.takeIf {
                    wordByWordLyricsEnabled() &&
                        host.wordByWordAnimationMode() == WordByWordAnimationMode.CLASSIC &&
                        contentDisplayMode() != LyricsContentDisplayMode.TRANSLATION_ONLY
                }
            },
            highlightColor = {
                val previewStyle = previewStyleForAnimation ?: style()
                AirColorUtils.multiplyAlpha(
                    previewStyle.wordByWordHighlightColor,
                    Color.alpha(previewStyle.textColor),
                )
            },
            progressForLine = host::classicPreviewProgressForLine,
            onPositionChanged = { position -> host.updateFloatingPreviewPlayback(createdPreviewHandle.lyricTextView, position) },
            shouldRepeat = shouldRepeatLyrics,
            isVisible = isLyricPreviewVisible,
        )
        previewSwitchLoop = FloatingPreviewSwitchLoop(
            view = createdPreviewHandle.lyricTextView,
            shouldAnimate = {
                switchAnimationMode() != LyricsSwitchAnimationMode.NONE &&
                    switchAnimationMode() != LyricsSwitchAnimationMode.SPICY &&
                    !hasAnimatedPreview()
            },
            play = ::playPreviewSwitchAnimation,
            shouldRepeat = shouldRepeatLyrics,
            isVisible = isLyricPreviewVisible,
        )
        createdPreviewHandle.cardView.setTag(R.id.interaction_anchor, "floating.preview")
        val list = pageContainer(host, animateChanges = false).apply {
            setPadding(0, dp(FloatingPageTokens.LIST_PADDING_TOP_DP), 0, dp(56))
            addAppearanceSection(this)
            addLyricsDisplaySection(this)
            addAnimationSection(this)
            addBehaviorSection(this)
        }

        list.setTag(R.id.interaction_anchor, "floating.settings")
        root.addView(list)
        val page = ResponsivePage(
            host,
            root,
            key = "scroll.FLOATING.root",
            onHeaderScroll = tileBin::onScroll,
            pinnedHeader = ResponsivePage.Header(
                view = createdPreviewHandle.cardView,
                isExpanded = createdPreviewHandle.isExpanded,
                expansionFraction = createdPreviewHandle.expansionFraction,
            ),
        )
        backgroundPage = page
        rootFrame.addView(
            page,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        tileBin.install(page, list)
        val overlay = FloatingPanelOverlay(host).apply {
            visibility = View.GONE
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        focusOverlay = overlay
        rootFrame.addView(overlay)
        installBackHandler(overlay)
        rootFrame.addOnLayoutChangeListener { _, left, top, right, bottom, oldL, oldT, oldR, oldB ->
            val oldWidth = oldR - oldL
            val widthChanged = right - left != oldWidth
            val heightChanged = bottom - top != oldB - oldT
            if (oldWidth > 0 && (widthChanged || heightChanged)) {
                retiringPanels.toList().forEach(FloatingPanelPresentation::settleForLayout)
                panelPresentation?.settleForLayout()
            }
        }

        tileBin.restorePanel()
        rootFrame.doOnLayout {
            val id = interactions.panel ?: return@doOnLayout
            restoringPanel = true
            try { panelOpeners[id]?.invoke() } finally { restoringPanel = false }
        }
        return@with rootFrame
    }

    internal fun setBackgroundBlockedByPanel(blocked: Boolean) {
        val page = backgroundPage ?: return
        tileBin.blockByPanel(blocked)
        if (blocked || tileBin.isOpen) {
            if (backgroundInteractionState != null) return
            backgroundInteractionState = page.descendantFocusability to page.importantForAccessibility
            page.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            page.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            backgroundInteractionState?.let { (focus, accessibility) ->
                page.descendantFocusability = focus
                page.importantForAccessibility = accessibility
            }
            backgroundInteractionState = null
        }
    }

    internal fun onOff(value: Boolean): String {
        return host.getString(if (value) R.string.ui_on else R.string.ui_off)
    }

    internal fun localizedPresetTitle(key: String): String {
        return host.localizedFloatingPresetTitle(key)
    }

    internal fun localizedGravityTitle(gravity: Int): String {
        return host.localizedFloatingGravityTitle(gravity)
    }

    internal fun localizedFontFamilyTitle(fontFamily: FloatingLyricsFontFamily): String {
        return host.localizedFloatingFontFamilyTitle(fontFamily)
    }

    internal fun fontFamilySubtitle(fontFamily: FloatingLyricsFontFamily = style().fontFamily): String {
        return if (fontFamily == FloatingLyricsFontFamily.CUSTOM) {
            host.floatingCustomFontName() ?: localizedFontFamilyTitle(fontFamily)
        } else {
            localizedFontFamilyTitle(fontFamily)
        }
    }

    internal fun fontWeightSubtitle(fontWeight: Int = style().fontWeight): String {
        return localizedFloatingFontWeightTitle(fontWeight)
    }

    internal fun fontOpacitySubtitle(textColor: Int = style().textColor): String {
        return "${alphaToOpacityPercent(Color.alpha(textColor))}%"
    }

    internal fun style() = host.floatingStyle()

    internal fun contentDisplayMode() = host.lyricsContentDisplayMode()
    internal fun scriptPreference() = host.lyricsScriptPreference()

    internal fun lineDisplayMode() = host.lyricsLineDisplayMode()

    internal fun switchAnimationMode() = host.lyricsSwitchAnimationMode()

    internal fun interludeIntervalText(seconds: Int): String =
        host.getString(R.string.ui_interlude_interval_value, seconds)

    internal fun interludeAnimationSubtitle(): String {
        val settings = host.lyricsInterludeSettings()
        return if (settings.enabled) interludeIntervalText(settings.minimumIntervalSeconds)
        else host.getString(R.string.ui_off)
    }

    internal fun wordByWordLyricsEnabled() = host.wordByWordLyricsEnabled()

    internal fun wordByWordLyricsSubtitle(): String {
        return if (wordByWordLyricsEnabled()) {
            host.localizedWordByWordAnimationTitle(host.wordByWordAnimationMode())
        } else {
            host.getString(R.string.ui_off)
        }
    }

    internal fun autoHideSummary(): String {
        return listOfNotNull(
            host.getString(R.string.ui_auto_hide_when_paused)
                .takeIf { host.autoHideWhenPausedEnabled() },
            host.getString(R.string.ui_auto_hide_when_lyrics_unavailable)
                .takeIf { host.autoHideWhenLyricsUnavailableEnabled() },
        ).joinToString(" · ").ifEmpty { host.getString(R.string.ui_off) }
    }

    internal fun previewLyricsText(previewStyle: FloatingLyricsStyle): CharSequence {
        val lines = visiblePreviewLyricLines()
        val result = SpannableStringBuilder(
            formattedPreviewLyrics(
                mode = contentDisplayMode(),
                lines = lines,
                textColor = previewStyle.textColor,
                scriptPreference = scriptPreference(),
            ),
        )
        if (switchAnimationMode() != LyricsSwitchAnimationMode.SPICY && !previewStyle.glow.enabled) return result
        val currentIndex = lines.indexOfFirst { it.isCurrent }
        var cursor = 0
        for ((index, line) in lines.withIndex()) {
            val rendered = com.andsi.airlyrics.core.text.LyricsDisplayPolicy.render(
                contentDisplayMode(), line.original, line.translation, scriptPreference(),
            )
            rendered.forEachDisplayPart { partIndex, part ->
                val start = result.indexOf(part, cursor)
                if (start >= 0) {
                    host.applyAnimatedFloatingPreviewLine(
                        result, start, start + part.length,
                        index - currentIndex, partIndex,
                        AirColorUtils.multiplyAlpha(previewStyle.wordByWordHighlightColor, Color.alpha(previewStyle.textColor)),
                        animated = switchAnimationMode() == LyricsSwitchAnimationMode.SPICY,
                    )
                    cursor = start + part.length
                }
            }
        }
        return result
    }

    internal fun wordByWordPreviewText(previewStyle: FloatingLyricsStyle): CharSequence {
        val currentLine = currentPreviewLyricLine()
        val visibleLines = visiblePreviewLyricLines()
        val result = SpannableStringBuilder(
            formattedPreviewLyrics(
                mode = contentDisplayMode(),
                lines = visibleLines,
                textColor = previewStyle.textColor,
                scriptPreference = scriptPreference(),
            ),
        )
        if (contentDisplayMode() != LyricsContentDisplayMode.TRANSLATION_ONLY) {
            val currentLineStart = result.toString().indexOf(currentLine.original)
            val mode = host.wordByWordAnimationMode()
            if (currentLineStart >= 0 && (mode != WordByWordAnimationMode.CLASSIC ||
                previewStyle.glow.enabled || host.hideUnsungWords())
            ) {
                host.applyAnimatedFloatingPreviewHighlight(
                    result,
                    currentLine.original,
                    currentLineStart,
                    AirColorUtils.multiplyAlpha(previewStyle.wordByWordHighlightColor, Color.alpha(previewStyle.textColor)),
                    mode = mode,
                )
            }
        }
        return result
    }

    private fun visiblePreviewLyricLines(): List<FloatingPreviewLyricLine> {
        val previous = FloatingPreviewLyricLine(
            original = host.getString(R.string.ui_previous_lyric_preview),
            translation = host.getString(R.string.ui_previous_lyric_preview_translation),
            isCurrent = false,
        )
        val current = currentPreviewLyricLine()
        val next = FloatingPreviewLyricLine(
            original = host.getString(R.string.ui_next_lyric_preview),
            translation = host.getString(R.string.ui_next_lyric_preview_translation),
            isCurrent = false,
        )
        return when (lineDisplayMode()) {
            LyricsLineDisplayMode.CURRENT_ONLY -> listOf(current)
            LyricsLineDisplayMode.PREVIOUS_AND_CURRENT -> listOf(previous, current)
            LyricsLineDisplayMode.CURRENT_AND_NEXT -> listOf(current, next)
            LyricsLineDisplayMode.PREVIOUS_CURRENT_NEXT -> listOf(previous, current, next)
        }
    }

    private fun currentPreviewLyricLine(): FloatingPreviewLyricLine {
        return FloatingPreviewLyricLine(
            original = host.getString(R.string.ui_this_is_a_lyric_preview),
            translation = host.getString(R.string.ui_this_is_a_lyric_preview_translation),
            isCurrent = true,
        )
    }

    internal fun nextTileHint(): String {
        if (restoringPanel) return tileHintSamples.random()
        if (pendingTileHints.isEmpty()) {
            pendingTileHints.addAll(tileHintSamples.shuffled())
            if ((pendingTileHints.size > 1) && (pendingTileHints.first() == lastTileHint)) {
                pendingTileHints.addLast(pendingTileHints.removeFirst())
            }
        }
        return pendingTileHints.removeFirst().also { lastTileHint = it }
    }

    internal fun trackedFloatingTile(
        id: FloatingPanelId,
        title: String,
        subtitle: String,
        iconRes: Int,
        enabled: Boolean = true,
        onClick: (View) -> Unit,
    ): FloatingSettingTile {
        return FloatingSettingTile(
            title = title,
            subtitle = subtitle,
            iconRes = iconRes,
            enabled = enabled,
            onClick = { view ->
                openingPanelId = id
                onClick(view)
            },
            onViewCreated = { view ->
                tileBin.register(id, view as SettingTileLayout)
                view.setTag(R.id.interaction_anchor, "panel:${id.name}")
                panelOpeners[id] = {
                    if (enabled) {
                        openingPanelId = id
                        onClick(view)
                    }
                }
            },
            onSubtitleViewCreated = { subtitleView ->
                pageRefs.registerTileSubtitle(title, subtitleView)
                if (title == host.getString(R.string.ui_display_control)) {
                    pageRefs.displayControlSubtitle = subtitleView
                }
            },
        )
    }

    internal fun refreshPresetTile(key: String) {
        updateFloatingTileSubtitle(host.getString(R.string.ui_skin_preset), localizedPresetTitle(key))
    }

    internal fun refreshFloatingSettingTiles() {
        val latestStyle = style()
        refreshPresetTile(latestStyle.presetName)
        updateFloatingTileSubtitle(host.getString(R.string.ui_text_color), compactColorSummary(latestStyle.textColor))
        updateFloatingTileSubtitle(host.getString(R.string.ui_background_bubble), host.getString(if (latestStyle.backgroundEnabled) R.string.ui_on else R.string.ui_off))
        updateFloatingTileSubtitle(host.getString(R.string.ui_font_size), "${latestStyle.textSizeSp.toInt()} sp")
        updateFloatingTileSubtitle(host.getString(R.string.ui_font), fontFamilySubtitle(latestStyle.fontFamily))
        updateFloatingTileSubtitle(host.getString(R.string.ui_font_weight), fontWeightSubtitle(latestStyle.fontWeight))
        updateFloatingTileSubtitle(host.getString(R.string.ui_font_opacity), fontOpacitySubtitle(latestStyle.textColor))
        updateFloatingTileSubtitle(host.getString(R.string.ui_shadow_stroke), host.getString(R.string.ui_radius) + " ${latestStyle.shadowRadius.toInt()}")
        updateFloatingTileSubtitle(host.getString(R.string.ui_window_layout), host.getString(R.string.ui_width) + " ${latestStyle.maxWidthPercent}%")
        val contentSubtitle = host.localizedLyricsContentModeTitle(contentDisplayMode()) + " · " +
            host.localizedScriptPreferenceTitle(scriptPreference())
        updateFloatingTileSubtitle(host.getString(R.string.ui_content), contentSubtitle)
        updateFloatingTileSubtitle(host.getString(R.string.ui_line_range), host.localizedLyricsLineModeTitle(lineDisplayMode()))
        updateFloatingTileSubtitle(host.getString(R.string.ui_text_alignment), localizedGravityTitle(latestStyle.gravity))
        refreshLyricsOffset()
        updateFloatingTileSubtitle(host.getString(R.string.ui_switch_animation), host.localizedLyricsSwitchAnimationTitle(switchAnimationMode()))
        updateFloatingTileSubtitle(host.getString(R.string.ui_interlude_animation), interludeAnimationSubtitle())
        updateFloatingTileSubtitle(host.getString(R.string.ui_word_by_word_lyrics), wordByWordLyricsSubtitle())
        updateFloatingTileSubtitle(host.getString(R.string.ui_highlight_effects), highlightEffectsSubtitle(latestStyle))
        updateFloatingTileSubtitle(host.getString(R.string.ui_display_control), host.floatingDisplaySummary())
        updateFloatingTileSubtitle(
            host.getString(R.string.ui_auto_hide),
            autoHideSummary(),
        )
        updateFloatingTileSubtitle(host.getString(R.string.ui_display_scope), host.displayScopeSummary())
        activeStylePanel?.updateActions(latestStyle)
    }

    private fun refreshDisplayScopeControls() {
        updateFloatingTileSubtitle(
            host.getString(R.string.ui_display_scope),
            host.displayScopeSummary(),
        )
        activeDisplayScopePanelRefresh?.invoke()
    }

    private fun updateFloatingTileSubtitle(title: String, subtitle: String) {
        pageRefs.tileSubtitles[title]?.text = subtitle
    }

    internal fun applyLyricsDisplaySettingsChanged() {
        renderFloatingPreview(style())
        refreshFloatingSettingTiles()
        // Content/text settings never change window geometry, so only ask the overlay to
        // re-render its text. Re-applying the style also updates the window layout and shows up
        // as a flash while a panel is open.
        host.notifyFloatingTextChanged()
    }

    internal fun applyLyricsAnimationSettingsChanged() {
        renderFloatingPreview(style())
        if (switchAnimationMode() == LyricsSwitchAnimationMode.SPICY || !hasAnimatedPreview()) playPreviewSwitchAnimation()
        syncPreviewAnimations()
        refreshFloatingSettingTiles()
        host.notifyFloatingStyleChanged()
    }

    internal fun applyWordByWordLyricsChanged(enabled: Boolean) {
        host.setWordByWordLyricsEnabled(enabled)
        renderFloatingPreview(style())
        refreshFloatingSettingTiles()
        host.uiActions.reloadFloatingLyrics()
    }

    internal fun currentLyricsOffsetSummary(offsetMs: Long? = host.uiActions.currentLyricsOffsetMs()): String =
        offsetMs?.let { host.localizedOffsetDescription(it) } ?: host.getString(R.string.ui_waiting_for_current_song)

    internal fun refreshLyricsOffset() {
        val offsetMs = host.uiActions.currentLyricsOffsetMs()
        val summary = currentLyricsOffsetSummary(offsetMs)
        updateFloatingTileSubtitle(host.getString(R.string.ui_lyrics_offset), summary)
        renderLyricsOffsetControls?.invoke(summary, offsetMs)
    }

    internal fun refreshFloatingPreview() {
        val latestStyle = style()
        renderFloatingPreview(latestStyle)
        refreshFloatingSettingTiles()
    }

    internal fun highlightEffectsSubtitle(current: FloatingLyricsStyle = style()): String =
        compactColorSummary(current.wordByWordHighlightColor)

    internal fun renderFloatingStylePreview(style: FloatingLyricsStyle) {
        val previous = previewStyleForAnimation
        if (previous == style) return
        if (previous?.textColor != style.textColor ||
            previous.wordByWordHighlightColor != style.wordByWordHighlightColor ||
            previous.glow.enabled != style.glow.enabled
        ) {
            renderFloatingPreview(style)
        } else {
            previewStyleForAnimation = style
            applyPreviewAppearance(style)
        }
    }

    private fun applyPreviewAppearance(style: FloatingLyricsStyle) {
        val preview = previewHandle ?: return
        preview.setRotationDegrees(style.rotationDegrees)
        preview.setWidthPercent(style.maxWidthPercent)
        with(host) { preview.lyricTextView.applyFloatingPreviewStyle(style) }
        preview.bodyView.requestLayout()
    }

    internal fun renderFloatingPreview(latestStyle: FloatingLyricsStyle) {
        previewStyleForAnimation = latestStyle
        previewHandle?.updateText(
            if (wordByWordLyricsEnabled()) wordByWordPreviewText(latestStyle)
            else previewLyricsText(latestStyle),
        )
        applyPreviewAppearance(latestStyle)
        syncPreviewAnimations()
    }

    private fun hasAnimatedPreview(): Boolean {
        if (previewClassicLoop?.hasTarget == true) return true
        val view = previewHandle?.lyricTextView ?: return false
        return host.hasAnimatedFloatingPreviewHighlight(view)
    }

    private fun syncPreviewAnimations() {
        previewHandle?.let { preview ->
            preview.playback.syncVisibility(
                visible = preview.isPreviewVisible(),
                interludeEnabled = host.lyricsInterludeSettings().enabled,
                collapsing = !preview.isExpanded() && (preview.expansionFraction() > 0f),
            )
        }
        previewClassicLoop?.sync()
        previewSwitchLoop?.sync()
    }

}
