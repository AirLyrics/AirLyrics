package com.andsi.airlyrics.app.render

import com.andsi.airlyrics.ui.state.bindInteractionScroll
import com.andsi.airlyrics.ui.state.findInteractionScroll
import com.andsi.airlyrics.ui.state.markInteractionAnchors
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.andsi.airlyrics.app.MainGraph
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.layout.AdaptiveWindowLayout
import com.andsi.airlyrics.ui.layout.ResponsivePage
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.navigation.SettingsNavigation
import com.andsi.airlyrics.ui.navigation.SettingsNavigationDirection
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import com.andsi.airlyrics.ui.navigation.prepareTabSelection
import com.andsi.airlyrics.ui.navigation.takeTabSelectionDuration
import com.andsi.airlyrics.ui.navigation.updateTabs
import com.andsi.airlyrics.ui.pages.floating.createFloatingPage
import com.andsi.airlyrics.ui.pages.media.createMediaPage
import com.andsi.airlyrics.ui.pages.media.MediaPageBinding
import com.andsi.airlyrics.ui.pages.media.MediaArtworkMotionState
import com.andsi.airlyrics.ui.pages.media.MediaPlayerEntranceMotion
import com.andsi.airlyrics.ui.pages.settings.createSettingsPage
import com.andsi.airlyrics.ui.refresh.PageRebuildReason
import com.andsi.airlyrics.ui.theme.colorBackground
import com.andsi.airlyrics.ui.theme.bindAppearance

internal class MainViewRenderer(
    private val graph: MainGraph
) : UiInvalidator {
    private var renderedPage: Page = Page.MEDIA
    private var renderedSettingsSubPage: SettingsSubPage? = null
    private val mediaPlayerEntrance = MediaPlayerEntranceMotion()
    private val mediaArtworkMotion = MediaArtworkMotionState()
    private val pageTransition = MainPageTransition()
    private val settingsPageTransition = SettingsPageTransition()
    private var mediaPageBinding: MediaPageBinding? = null

    private val host
        get() = graph.uiHost
    private val state
        get() = graph.state

    fun createMainView(): View {
        val content = FrameLayout(host)
        content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                pageTransition.cancel()
                settingsPageTransition.cancel()
            }
        })
        host.contentContainer = content
        graph.viewRefs.feedbackAnchor = content
        return AdaptiveWindowLayout(host, content).apply {
            host.bindAppearance(this) { it.setBackgroundColor(host.colorBackground) }
            addOnLayoutChangeListener { _, left, top, right, bottom, oldL, oldT, oldR, oldB ->
                val widthChanged = right - left != oldR - oldL
                val heightChanged = bottom - top != oldB - oldT
                if (widthChanged || heightChanged) pageTransition.cancel()
            }
        }
    }

    override fun rebuildCurrentPage(
        animateContent: Boolean,
        animateTabs: Boolean,
        reason: PageRebuildReason?,
        settingsNavigation: SettingsNavigation?
    ) {
        val container = host.contentContainer ?: return
        host.appearance.finish()
        settingsPageTransition.cancel(settleIncoming = false)
        graph.beginPageRebuild()
        rememberRenderedPageScroll()

        val oldPage = renderedPage
        val outgoingPage = container.getChildAt(container.childCount - 1)
        val pageNavigation = animateContent && outgoingPage != null && state.currentPage != oldPage &&
            (reason == null || reason == PageRebuildReason.PAGE_NAVIGATION)
        val settingsRoute = settingsNavigation?.takeIf {
            reason == PageRebuildReason.SETTINGS_NAVIGATION &&
                oldPage == Page.SETTINGS && state.currentPage == Page.SETTINGS &&
                it.from == renderedSettingsSubPage && it.to == state.settingsSubPage
        }
        val laidOut = container.isAttachedToWindow && container.width > 0 && container.height > 0
        val shouldAnimatePage = pageNavigation && laidOut
        val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
        val shouldAnimateSettings = settingsRoute != null && outgoingPage != null && laidOut && !reducedMotion
        if (shouldAnimatePage) {
            pageTransition.pauseForReplacement()
        } else {
            pageTransition.cancel(settleIncoming = !shouldAnimateSettings)
        }
        val duration = if (pageNavigation) host.takeTabSelectionDuration() else AirUiTokens.Motion.MainTabTouchMs
        val vertical = host.tabRow?.orientation == LinearLayout.VERTICAL
        val reverseAxis = !vertical && container.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val forward = (state.currentPage.ordinal > oldPage.ordinal) != reverseAxis

        mediaPageBinding?.finish()
        mediaPageBinding = null
        graph.viewRefs.clearPageRefs()
        if (!shouldAnimatePage && !shouldAnimateSettings) container.removeAllViews()
        if (state.currentPage != Page.MEDIA) mediaPlayerEntrance.finishActive()
        val tabMotion = if (shouldAnimatePage && animateTabs && !reducedMotion) host.prepareTabSelection() else null
        if (tabMotion == null) refreshTabs(animate = animateTabs && !pageNavigation)
        if (state.currentPage != Page.FLOATING) {
            host.floatingPanelBackHandler = null
        }

        val pageView = when (state.currentPage) {
            Page.MEDIA -> {
                val mediaState = host.mediaPageState()
                if (mediaState.selectedController == null) mediaArtworkMotion.presented(null, null)
                mediaPlayerEntrance.updatePackages(mediaState.controllers.mapTo(mutableSetOf()) { it.packageName })
                createMediaPage(host, animateContent && !pageNavigation, mediaState, mediaPlayerEntrance, mediaArtworkMotion) {
                    mediaPageBinding = it
                }
            }
            Page.FLOATING -> createFloatingPage(host)
            Page.SETTINGS -> createSettingsPage(
                host,
                animateChildren = shouldAnimateSettings &&
                    settingsRoute.to == SettingsSubPage.ABOUT &&
                    settingsRoute.direction == SettingsNavigationDirection.PUSH
            )
        }

        val scrollKey = "scroll.${state.currentPage.name}.${if (state.currentPage == Page.SETTINGS) state.settingsSubPage.name else "root"}"
        pageView.markInteractionAnchors(scrollKey)
        if (!pageView.hasResponsivePage()) pageView.findInteractionScroll()?.let { host.bindInteractionScroll(it, scrollKey) }
        container.addView(pageView)
        if (shouldAnimatePage) {
            val distance = host.dp(AirUiTokens.Layout.PageEnterDistance).toFloat() *
                if (duration == AirUiTokens.Motion.MainTabTouchMs) 1f else 0.5f
            pageTransition.start(
                container = container,
                outgoing = outgoingPage,
                incoming = pageView,
                vertical = vertical,
                distance = if (forward) distance else -distance,
                durationMs = duration,
                reducedMotion = reducedMotion,
                tabs = tabMotion,
                triggerLabel = host.tabViews[state.currentPage]
            )
        } else if (shouldAnimateSettings) {
            settingsPageTransition.start(container, outgoingPage, pageView, settingsRoute, host.colorBackground, host::dp)
        }
        renderedPage = state.currentPage
        renderedSettingsSubPage = if (state.currentPage == Page.SETTINGS) state.settingsSubPage else null
    }

    override fun refreshMediaContent() {
        if (state.currentPage != Page.MEDIA) return
        val container = host.contentContainer ?: return
        val latest = host.mediaPageState()
        val binding = mediaPageBinding
        if (renderedPage == Page.MEDIA && binding?.view?.parent === container && binding.update(latest)) {
            return
        }
        rebuildCurrentPage(animateContent = false, animateTabs = false)
    }

    override fun refreshTabs(animate: Boolean) {
        updateTabs(host, animate = animate)
    }

    override fun refreshFloatingChrome(animateQuickStatus: Boolean) {
        updateTabs(host, animate = false, animateQuickStatus = animateQuickStatus)
        refreshFloatingControls()
    }

    override fun refreshFloatingControls() {
        val refs = graph.viewRefs.floatingPageRefs ?: return
        refs.displayControlSubtitle?.text = host.floatingDisplaySummary()
        refs.dragLockSwitch?.isChecked = host.uiState.locked
        refs.clickThroughSwitch?.isChecked = host.uiState.clickThrough
        refs.refreshLyricsOffset?.invoke()
    }

    override fun refreshFloatingPreview() {
        graph.viewRefs.floatingPageRefs?.refreshPreview?.invoke()
    }

    override fun refreshFloatingDisplayScope() {
        graph.viewRefs.floatingPageRefs?.refreshDisplayScopeControls?.invoke()
    }

    override fun refreshLyricsSettingsContent() {
        host.lyricsSettingsContentRefresh?.invoke()
    }

    override fun recreateMainView() {
        finishPageTransition()
        rememberRenderedPageScroll()
        graph.feedback.dismiss()
        host.auxiliaryRestoreJob?.cancel()
        host.interactionUi.releaseWindows()
        host.auxiliaryDialogs.clear()
        host.activeConfirmationId = null
        graph.uiHost.applySystemBarsTheme()
        graph.activity.setContentView(createMainView())
        graph.uiHost.applySystemBarsTheme()
        rebuildCurrentPage()
        host.windowGeneration.value += 1L
        graph.restoreInteractionWindows()
    }

    private fun rememberRenderedPageScroll() {
        host.interactionUi.capture()
    }

    fun finishPageTransition() {
        pageTransition.cancel()
        settingsPageTransition.cancel()
    }
}

private fun View.hasResponsivePage(): Boolean = this is ResponsivePage ||
    (this is ViewGroup && (0 until childCount).any { getChildAt(it).hasResponsivePage() })
