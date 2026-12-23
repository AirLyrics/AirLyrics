package com.andsi.airlyrics.ui.pages.settings

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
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

    container.addView(
        settingsBackHeader(getString(R.string.ui_lyrics)).apply {
            setTag(R.id.interaction_anchor, "lyrics.settings.heading")
        },
    )
    val cards = ResponsiveColumns(activity)

    val currentLyricsCard = createCurrentLyricsCard(activity)
    cards.addLeading(currentLyricsCard.view)

    cards.addView(createLyricsSourceOrderCard(activity, settings))

    cards.addView(
        card(activity) {
            isFocusable = true
            enableSoftPressFeedback(AirUiTokens.Motion.StrongPressScale)
            setOnClickListener {
                uiActions.openSettingsSubPage(SettingsSubPage.APPLE_ACCOUNT)
            }
            addView(
                adaptiveHeader(
                    bigText(activity, getString(R.string.ui_apple_account)),
                    endIcon = airIconView(R.drawable.ic_air_chevron_right, colorAccent),
                ),
            )
            addView(
                normalText(
                    activity, AppleMusicSessionStore.load(activity)
                    ?.let { getString(R.string.ui_apple_logged_in_as, it.storefront.uppercase()) }
                    ?: getString(R.string.ui_apple_not_logged_in),
                ),
            )
        },
    )

    val directoryLabel = getString(R.string.ui_save_folder)
    val directoryPath = normalText(activity, directoryLabel + settings.lyricsDirectoryPath)
    cards.addView(
        card(activity) {
            addView(bigText(activity, getString(R.string.ui_local_lyrics_folder)))
            addView(directoryPath)
            addView(smallHint(activity, getString(R.string.ui_lyrics_folder_scope_hint)))
            addView(
                actionButton(activity, getString(R.string.ui_choose_lyrics_save_folder)) {
                    uiActions.selectLyricsDirectory()
                },
            )
            addView(
                actionButton(activity, getString(R.string.ui_copy_lyrics_save_folder)) {
                    uiActions.copyLyricsDirectory()
                },
            )
        },
    )

    val recentLyricsCard = createRecentLyricsCard(activity)
    cards.addLeading(recentLyricsCard.view)

    cards.addView(
        card(activity) {
            addView(
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL

                    addView(
                        bigText(activity, getString(R.string.ui_delete_all_saved_lyrics)).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                0,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                1f,
                            )
                        },
                    )
                    addView(
                        dangerActionButton(activity, getString(R.string.ui_delete)) {
                            activity.confirmOperation(
                                action = ConfirmationAction.DeleteAll,
                                title = getString(R.string.ui_delete_all_saved_lyrics_confirm),
                                message = getString(R.string.ui_delete_all_saved_lyrics_message),
                                positiveText = getString(R.string.ui_delete),
                            )
                        }.apply {
                            (layoutParams as LinearLayout.LayoutParams).setMargins(
                                dp(AirUiTokens.Space.Xxl),
                                0,
                                0,
                                0,
                            )
                        },
                    )
                },
            )
        },
    )

    lyricsSettingsContentRefresh = {
        val latestPath = directoryLabel + lyricsSettingsState().lyricsDirectoryPath
        if (directoryPath.text != latestPath) directoryPath.text = latestPath
        currentLyricsCard.refreshContent()
        recentLyricsCard.refreshContent()
    }

    listOf("current", "search", "apple_account", "directory", "recent", "delete").forEachIndexed { index, name ->
        cards.getChildAt(index).setTag(R.id.interaction_anchor, "lyrics.settings.$name")
    }
    container.addView(cards)
    return ResponsivePage(activity, container, "scroll.SETTINGS.LYRICS")
}

internal fun createLyricsSourceOrderCard(
    activity: MainUiHost,
    settings: LyricsSettingsUiState,
): View = with(activity) {
    card(activity) {
        var selectedSources = settings.selectedLyricsSources.distinct()

        val popup = LyricsSourcePopup(activity)
        val configure = airIconView(R.drawable.ic_air_settings, colorAccent, getString(R.string.ui_search_strategy)).apply {
            minimumWidth = dp(AirUiTokens.Layout.IconTouchSize)
            minimumHeight = dp(AirUiTokens.Layout.IconTouchSize)
            isFocusable = true
            enableSoftPressFeedback()
        }
        val header = LyricsSettingsHeader(activity, R.string.ui_plain_lyrics_source, R.string.ui_source_settings_hint, configure)
        addView(header)
        configure.setOnClickListener {
            header.closeHint()
            popup.show(it)
        }
        lateinit var refreshSourceOptions: (Boolean) -> Unit
        val sourceButtons = settings.lyricsSourceOptions.associateWith { source ->
            LyricsSourceOptionButton(
                host = activity,
                source = source,
                compactTitle = localizedLyricsSourceCompactTitle(source),
            ).apply {
                setOnLongClickListener {
                    header.closeHint()
                    popup.show(it, source)
                    true
                }
                ViewCompat.replaceAccessibilityAction(
                    this, AccessibilityActionCompat.ACTION_LONG_CLICK, getString(R.string.ui_source_settings),
                ) { view, _ -> view.performLongClick() }
                setOnClickListener {
                    val updatedSources = toggleOrderedLyricsSource(
                        selectedSources = selectedSources,
                        source = source,
                    )
                    val enablingApple = (source == LyricsSearchSource.APPLE) && (source in updatedSources)
                    if (enablingApple && (AppleMusicSessionStore.load(activity) == null)) {
                        showMessage(R.string.ui_lyrics_source_apple_hint)
                    }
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
                    deferHighlight = animateOrder,
                )
            }
            val displayedSources = orderedLyricsSourceOptions(
                selectedSources = selectedSources,
                sourceOptions = settings.lyricsSourceOptions,
            )
            sourceGrid.setSourceOrder(
                orderedButtons = displayedSources.map(sourceButtons::getValue),
                animate = animateOrder,
            )
        }

        sourceGrid.setTag(R.id.interaction_anchor, "lyrics.settings.sources")
        addView(sourceGrid)
        refreshSourceOptions(false)
    }
}

internal fun toggleOrderedLyricsSource(
    selectedSources: List<LyricsSearchSource>,
    source: LyricsSearchSource,
): List<LyricsSearchSource> {
    val normalizedSources = selectedSources.distinct()
    return if (source in normalizedSources) {
        normalizedSources - source
    } else {
        normalizedSources + source
    }
}
