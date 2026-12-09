package com.andsi.airlyrics.ui.pages.settings

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.andsi.airlyrics.ui.state.confirmOperation
import com.andsi.airlyrics.ui.model.ConfirmationAction
import com.andsi.airlyrics.apple.AppleMusicSessionStore
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import com.andsi.airlyrics.ui.theme.colorAccent
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.i18n.localizedLyricsSourceCompactTitle
import com.andsi.airlyrics.i18n.localizedLyricsSourceTitle
import com.andsi.airlyrics.ui.components.*
import com.andsi.airlyrics.ui.layout.ResponsiveColumns
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.model.LyricsSettingsUiState
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.design.tokens.AirUiTokens

internal fun createLyricsSettingsPage(activity: MainUiHost): View  = with(activity) createLyricsSettingsPage@ {
    val container = pageContainer(activity, animateChanges = false)
    val settings = lyricsSettingsState()

    container.addView(settingsBackHeader(getString(R.string.ui_lyrics)).apply {
        setTag(R.id.interaction_anchor, "lyrics.settings.heading")
    })
    val cards = ResponsiveColumns(activity)

    val currentLyricsCard = createCurrentLyricsCard(activity)
    cards.addLeading(currentLyricsCard.view)

    cards.addView(
        card(activity) {
            addView(bigText(activity, getString(R.string.ui_search_strategy)))

            val autoSearchButton = actionButton(activity, getString(if (settings.autoSearchOnline) R.string.ui_online_fallback_on else R.string.ui_online_fallback_off)) { }
            autoSearchButton.setOnClickListener {
                val enabled = uiActions.toggleLyricsAutoSearch()
                autoSearchButton.setText(if (enabled) R.string.ui_online_fallback_on else R.string.ui_online_fallback_off)
                playLocalRefreshFeedback(activity, autoSearchButton, null, getString(R.string.ui_updated))
            }
            addView(autoSearchButton)

            val autoSaveButton = actionButton(activity, getString(if (settings.autoSaveLocal) R.string.ui_auto_save_on else R.string.ui_auto_save_off)) { }
            autoSaveButton.setOnClickListener {
                val enabled = uiActions.toggleLyricsAutoSave()
                autoSaveButton.setText(if (enabled) R.string.ui_auto_save_on else R.string.ui_auto_save_off)
                playLocalRefreshFeedback(activity, autoSaveButton, null, getString(R.string.ui_updated))
            }
            addView(autoSaveButton)
        }
    )

    cards.addView(createLyricsSourceOrderCard(activity, settings))

    cards.addView(
        card(activity) {
            isFocusable = true
            enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
            setOnClickListener {
                uiActions.openSettingsSubPage(SettingsSubPage.APPLE_ACCOUNT)
            }
            addView(adaptiveHeader(
                bigText(activity, getString(R.string.ui_apple_account)),
                endIcon = airIconView(R.drawable.ic_air_chevron_right, colorAccent)
            ))
            addView(normalText(activity, AppleMusicSessionStore.load(activity)
                ?.let { getString(R.string.ui_apple_logged_in_as, it.storefront.uppercase()) }
                ?: getString(R.string.ui_apple_not_logged_in)))
        }
    )

    val directoryLabel = getString(R.string.ui_save_folder)
    val directoryPath = normalText(activity, directoryLabel + settings.lyricsDirectoryPath)
    cards.addView(
        card(activity) {
            addView(bigText(activity, getString(R.string.ui_local_lyrics_folder)))
            addView(directoryPath)
            addView(smallHint(activity, getString(R.string.ui_lyrics_folder_scope_hint)))
            addView(actionButton(activity, getString(R.string.ui_choose_lyrics_save_folder)) {
                uiActions.selectLyricsDirectory()
            })
            addView(actionButton(activity, getString(R.string.ui_copy_lyrics_save_folder)) {
                uiActions.copyLyricsDirectory()
            })
        }
    )

    val recentLyricsCard = createRecentLyricsCard(activity)
    cards.addLeading(recentLyricsCard.view)

    cards.addView(
        card(activity) {
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL

                addView(bigText(activity, getString(R.string.ui_delete_all_saved_lyrics)).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                })
                addView(dangerActionButton(activity, getString(R.string.ui_delete)) {
                    activity.confirmOperation(
                        action = ConfirmationAction.DeleteAll,
                        title = getString(R.string.ui_delete_all_saved_lyrics_confirm),
                        message = getString(R.string.ui_delete_all_saved_lyrics_message),
                        positiveText = getString(R.string.ui_delete)
                    )
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).setMargins(
                        dp(AirUiTokens.Space.Xxl),
                        0,
                        0,
                        0
                    )
                })
            })
        }
    )

    lyricsSettingsContentRefresh = {
        val latestPath = directoryLabel + lyricsSettingsState().lyricsDirectoryPath
        if (directoryPath.text != latestPath) directoryPath.text = latestPath
        currentLyricsCard.refreshContent()
        recentLyricsCard.refreshContent()
    }

    listOf("current", "search", "sources", "apple_account", "directory", "recent", "delete").forEachIndexed { index, name ->
        cards.getChildAt(index).setTag(R.id.interaction_anchor, "lyrics.settings.$name")
    }
    container.addView(cards)
    return ResponsivePage(activity, container, "scroll.SETTINGS.LYRICS")
}

internal fun createLyricsSourceOrderCard(
    activity: MainUiHost,
    settings: LyricsSettingsUiState
): View = with(activity) {
    card(activity) {
        var selectedSources = settings.selectedLyricsSources.distinct()

        addView(bigText(activity, getString(R.string.ui_plain_lyrics_source)))
        lateinit var refreshSourceOptions: (Boolean) -> Unit
        val sourceButtons = settings.lyricsSourceOptions.associateWith { source ->
            LyricsSourceOptionButton(
                host = activity,
                source = source,
                compactTitle = localizedLyricsSourceCompactTitle(source)
            ).apply {
                setOnClickListener {
                    val updatedSources = toggleOrderedLyricsSource(
                        selectedSources = selectedSources,
                        source = source
                    )
                    selectedSources = updatedSources
                    uiActions.setLyricsSources(selectedSources)
                    refreshSourceOptions(true)
                    playTinyPulse(this)
                }
            }
        }
        val sourceGrid = LyricsSourceOrderRow(activity)
        refreshSourceOptions = { animateOrder ->
            sourceButtons.forEach { (source, button) ->
                val selectedIndex = selectedSources.indexOf(source)
                button.render(
                    selectedPriority = (selectedIndex + 1).takeIf { selectedIndex >= 0 },
                    fullTitle = localizedLyricsSourceTitle(source),
                    deferHighlight = animateOrder
                )
            }
            val displayedSources = orderedLyricsSourceOptions(
                selectedSources = selectedSources,
                sourceOptions = settings.lyricsSourceOptions
            )
            sourceGrid.setSourceOrder(
                orderedButtons = displayedSources.map(sourceButtons::getValue),
                animate = animateOrder
            )
        }

        addView(sourceGrid)
        refreshSourceOptions(false)
    }
}

internal fun toggleOrderedLyricsSource(
    selectedSources: List<LyricsSearchSource>,
    source: LyricsSearchSource
): List<LyricsSearchSource> {
    val normalizedSources = selectedSources.distinct()
    return if (source in normalizedSources) {
        normalizedSources - source
    } else {
        normalizedSources + source
    }
}
