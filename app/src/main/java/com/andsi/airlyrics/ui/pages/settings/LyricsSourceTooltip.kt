package com.andsi.airlyrics.ui.pages.settings

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.transition.TransitionValues
import android.transition.Visibility
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsSearchOptions
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.MusixmatchTranslation
import com.andsi.airlyrics.core.model.WordLyricsSource
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.design.tokens.EntranceMotion
import com.andsi.airlyrics.i18n.localizedLyricsSourceTitle
import com.andsi.airlyrics.ui.components.bigText
import com.andsi.airlyrics.ui.components.panelChoiceRow
import com.andsi.airlyrics.ui.components.panelSwitch
import com.andsi.airlyrics.ui.components.smallHint
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.theme.colorCard
import com.andsi.airlyrics.ui.theme.colorStroke

internal class LyricsSourcePopup(private val host: MainUiHost) {
    private var popup: PopupWindow? = null

    fun show(anchor: View, source: LyricsSearchSource? = null) = with(host) {
        popup?.apply {
            exitTransition = null
            dismiss()
        }
        if (!anchor.isAttachedToWindow) return@with
        val settings = lyricsSettingsState()
        val title = source?.let { localizedLyricsSourceTitle(it) } ?: getString(R.string.ui_search_strategy)
        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val side = dp(AirUiTokens.Space.ButtonH)
            setPadding(side, side, side, dp(AirUiTokens.Space.Xl))
            addView(bigText(host, title).apply { ViewCompat.setAccessibilityHeading(this, true) })
            if (source == null) {
                addView(panelSwitch(host, getString(R.string.ui_auto_search), settings.autoSearchOnline) {
                    uiActions.toggleLyricsAutoSearch()
                })
                addView(panelSwitch(host, getString(R.string.ui_auto_save), settings.autoSaveLocal) {
                    uiActions.toggleLyricsAutoSave()
                })
            } else {
                addSourceControls(source, settings.searchOptions)
            }
        }
        val scroll = ScrollView(host).apply {
            addView(content)
            background = GradientDrawable().apply {
                cornerRadius = dp(AirUiTokens.Radius.Sm).toFloat()
                setColor(colorCard)
                setStroke(dp(AirUiTokens.Stroke.Hairline), colorStroke)
            }
            clipToOutline = true
            ViewCompat.setAccessibilityPaneTitle(this, title)
        }
        showAt(anchor, scroll, content)
    }

    private fun LinearLayout.addSourceControls(source: LyricsSearchSource, initial: LyricsSearchOptions) = with(host) {
        var options = initial
        fun save(updated: LyricsSearchOptions) {
            options = updated
            uiActions.setSearchOptions(updated)
        }

        val words = source in options.words
        val priority = if (source == LyricsSearchSource.NETEASE) {
            wordSourceOrder(options.wordSources) { save(options.copy(wordSources = it)) }.apply {
                isVisible = words
            }
        } else null
        addView(panelSwitch(host, getString(R.string.ui_fetch_word_lyrics), words) { enabled ->
            save(options.copy(words = if (enabled) options.words + source else options.words - source))
            priority?.isVisible = enabled
        })
        when (source) {
            LyricsSearchSource.NETEASE -> addView(priority)
            LyricsSearchSource.SPICY -> {
                addView(panelSwitch(host, getString(R.string.ui_use_spotify_id), options.useSpotifyId) {
                    save(options.copy(useSpotifyId = it))
                })
            }
            LyricsSearchSource.MUSIXMATCH -> {
                val languages = MusixmatchTranslation.entries
                addView(panelChoiceRow(
                    getString(R.string.ui_translation_language),
                    languages.map { getString(it.title()) },
                    languages.indexOf(options.translation),
                ) { save(options.copy(translation = languages[it])) })
            }
            else -> Unit
        }
    }

    private fun MainUiHost.wordSourceOrder(
        initial: List<WordLyricsSource>,
        save: (List<WordLyricsSource>) -> Unit,
    ) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(smallHint(host, getString(R.string.ui_word_sources)))
        var selected = initial
        val controls = WordLyricsSource.entries.associateWith { source ->
            panelSwitch(host, getString(source.title()), source in selected) { }
        }
        fun refresh() {
            controls.forEach { (source, button) ->
                val priority = selected.indexOf(source) + 1
                val title = getString(source.title())
                button.text = if (priority == 0) title else "$priority  $title"
                button.isEnabled = (priority == 0) || (selected.size > 1)
            }
        }
        controls.forEach { (source, button) ->
            addView(button)
            button.setOnCheckedChangeListener { _, enabled ->
                selected = if (enabled) selected + source else selected - source
                save(selected)
                refresh()
            }
        }
        refresh()
    }

    private fun showAt(anchor: View, scroll: ScrollView, content: LinearLayout) = with(host) {
        val frame = Rect().also(anchor::getWindowVisibleDisplayFrame)
        val margin = dp(AirUiTokens.SettingsPanel.ControlGap)
        val gap = dp(AirUiTokens.Space.Xl)
        val width = minOf(dp(304), frame.width() - margin * 2).coerceAtLeast(1)
        val position = IntArray(2).also(anchor::getLocationOnScreen)
        val left = (position[0] + (anchor.width - width) / 2)
            .coerceIn(frame.left + margin, maxOf(frame.left + margin, frame.right - margin - width))
        val x = left - position[0] + if (anchor.layoutDirection == View.LAYOUT_DIRECTION_RTL) width - anchor.width else 0
        val above = position[1] - frame.top - margin - gap
        val below = frame.bottom - margin - position[1] - anchor.height - gap
        val heightLimit = maxOf(above, below, 1)
        scroll.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(heightLimit, View.MeasureSpec.AT_MOST),
        )
        fun offset(height: Int) = if (above >= height) -anchor.height - height - gap else gap
        val window = object : PopupWindow(scroll, width, scroll.measuredHeight, true) {
            override fun dismiss() {
                if (!isShowing) return
                scroll.animate().cancel()
                if (!ValueAnimator.areAnimatorsEnabled() || !anchor.isShown || (scroll.alpha == 0f)) {
                    exitTransition = null
                }
                super.dismiss()
            }
        }.apply {
            animationStyle = 0
            enterTransition = null
            exitTransition = sourceExit(anchor, scroll)
            elevation = dp(AirUiTokens.Space.Lg).toFloat()
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val height = minOf(content.height, heightLimit)
            if (window.isShowing && height != window.height) {
                window.update(anchor, x, offset(height), width, height)
            }
        }
        val observer = anchor.viewTreeObserver
        val scrollListener = ViewTreeObserver.OnScrollChangedListener { window.dismiss() }
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                window.exitTransition = null
                window.dismiss()
            }
        }
        window.setOnDismissListener {
            anchor.removeOnAttachStateChangeListener(attachListener)
            if (observer.isAlive) observer.removeOnScrollChangedListener(scrollListener)
            if (popup === window) popup = null
            if (anchor.isAttachedToWindow && anchor.isShown && !anchor.isInTouchMode) anchor.requestFocus()
        }
        popup = window
        window.showAsDropDown(anchor, x, offset(window.height), Gravity.START)
        if (!anchor.isInTouchMode) content.getChildAt(1).requestFocus()
        if (ValueAnimator.areAnimatorsEnabled()) {
            scroll.pivotX = (position[0] + anchor.width / 2f - left).coerceIn(0f, width.toFloat())
            scroll.pivotY = if (above >= window.height) window.height.toFloat() else 0f
            scroll.scaleX = CLOSED_SCALE
            scroll.scaleY = CLOSED_SCALE
            scroll.alpha = 0f
            scroll.animate().scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(140L).setInterpolator(EntranceMotion.ease).start()
        }
        anchor.addOnAttachStateChangeListener(attachListener)
        observer.addOnScrollChangedListener(scrollListener)
    }

    private fun sourceExit(anchor: View, panel: View): Visibility = object : Visibility() {
        override fun onDisappear(root: ViewGroup, view: View, from: TransitionValues?, to: TransitionValues?): ObjectAnimator {
            if (anchor.isAttachedToWindow && (panel.scaleX == 1f)) {
                val origin = IntArray(2).also(anchor::getLocationOnScreen)
                val position = IntArray(2).also(panel::getLocationOnScreen)
                panel.pivotX = (origin[0] + anchor.width / 2f - position[0]).coerceIn(0f, panel.width.toFloat())
                panel.pivotY = if (position[1] < origin[1]) panel.height.toFloat() else 0f
            }
            return ObjectAnimator.ofPropertyValuesHolder(
                panel,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0f),
                PropertyValuesHolder.ofFloat(View.SCALE_X, CLOSED_SCALE),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, CLOSED_SCALE),
            ).apply {
                duration = AirUiTokens.Motion.MenuExitMs
                interpolator = AccelerateDecelerateInterpolator()
            }
        }
    }.apply { mode = Visibility.MODE_OUT }

    private companion object {
        const val CLOSED_SCALE = 0.97f
    }
}

private fun WordLyricsSource.title() = when (this) {
    WordLyricsSource.NETEASE -> R.string.ui_netease_cloud_music
    WordLyricsSource.QQ -> R.string.provider_qq_music
    WordLyricsSource.KUGOU -> R.string.provider_kugou
}

private fun MusixmatchTranslation.title() = when (this) {
    MusixmatchTranslation.APP -> R.string.ui_follow_app
    MusixmatchTranslation.OFF -> R.string.ui_off
    MusixmatchTranslation.CHINESE -> R.string.ui_translation_chinese
    MusixmatchTranslation.ENGLISH -> R.string.ui_english
    MusixmatchTranslation.SPANISH -> R.string.ui_spanish
}
