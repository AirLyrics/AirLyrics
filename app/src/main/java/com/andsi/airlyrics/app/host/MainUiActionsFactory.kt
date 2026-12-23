package com.andsi.airlyrics.app.host

import com.andsi.airlyrics.app.search.LyricsSearchActivity
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.app.MainGraph
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.ui.components.playTinyPulse
import com.andsi.airlyrics.ui.model.MainUiActions

internal fun MainGraph.createMainUiActions(): MainUiActions {
    return MainUiActions(
        openLyricsSearch = {
            CurrentMediaReader.readSelectedCurrentMedia(activity, MediaSourceStore.getSelectedPackage(activity))
                ?.let { LyricsSearchActivity.open(activity, it.toSongIdentity(), it.spotifyTrackId) }
        },
        selectPage = viewModel::selectPage,
        openSettingsSubPage = viewModel::openSettingsSubPage,
        setSavedLyricsSearchOpen = viewModel::setSavedLyricsSearchOpen,
        updateSavedLyricsSearchQuery = viewModel::updateSavedLyricsSearchQuery,
        setMediaRefreshState = viewModel::setMediaRefreshState,
        toggleThemeMode = uiHost::toggleThemeMode,
        selectThemeAccent = uiHost::selectThemeAccent,
        selectButtonStyle = uiHost::selectButtonStyle,
        toggleFloatingFromNav = ::toggleFloatingFromNav,
        showFloatingLyrics = ::showFloatingLyrics,
        hideFloatingLyrics = ::hideFloatingLyrics,
        toggleLock = ::toggleFloatingLock,
        toggleClickThrough = ::toggleFloatingClickThrough,
        setAutoHideWhenPaused = floatingController::setAutoHideWhenPaused,
        setAutoHideWhenLyricsUnavailable = floatingController::setAutoHideWhenLyricsUnavailable,
        toggleDisplayScope = ::toggleDisplayScope,
        chooseDisplayScopeApps = { displayScopeWorkflow.showAppPicker() },
        reloadFloatingLyrics = floatingController::reloadLyrics,
        usesPlayerOffset = lyricsWorkflow::usesPlayerOffset,
        setUsePlayerOffset = lyricsWorkflow::setUsePlayerOffset,
        currentLyricsOffsetMs = lyricsWorkflow::currentLyricsOffsetMs,
        beginOffsetEdit = lyricsWorkflow::beginOffsetEdit,
        resetLyricsOffsetForCurrentMedia = lyricsWorkflow::resetLyricsOffsetForCurrentMedia,
        requestOverlayPermission = viewModel::requestOverlayPermission,
        requestNotificationPermission = viewModel::requestNotificationPermission,
        openNotificationListenerSettings = viewModel::openNotificationListenerSettings,
        openUsageAccessSettings = viewModel::openUsageAccessSettings,
        selectLyricsDirectory = viewModel::selectLyricsDirectory,
        copyLyricsDirectory = ::copyLyricsDirectory,
        importLyricsForCurrentMedia = viewModel::requestLyricsImport,
        toggleLyricsAutoSearch = {
            val enabled = !LyricsSettingsStore.isAutoSearchOnlineEnabled(activity)
            LyricsSettingsStore.setAutoSearchOnlineEnabled(activity, enabled)
            floatingController.reloadLyrics()
            enabled
        },
        toggleLyricsAutoSave = {
            val enabled = !LyricsSettingsStore.isAutoSaveLocalEnabled(activity)
            LyricsSettingsStore.setAutoSaveLocalEnabled(activity, enabled)
            enabled
        },
        setSearchOptions = { LyricsSettingsStore.setSearchOptions(activity, it) },
        setLyricsSources = { lyricsSearchSources ->
            LyricsSettingsStore.setLyricsSearchSources(activity, lyricsSearchSources)
            floatingController.reloadLyrics()
        },
        selectMediaSource = { packageName, sourceCard ->
            mediaSourceController.selectSource(packageName)
            uiHost.updateMediaSourceSelectionVisualsImpl(packageName)
            scheduleMediaPageRefresh()
            playTinyPulse(sourceCard)
        },
    )
}
