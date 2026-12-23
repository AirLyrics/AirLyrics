package com.andsi.airlyrics.app.host

import com.andsi.airlyrics.floating.FloatingStylePreview
import com.andsi.airlyrics.floating.FloatingLyricsTextView

import com.andsi.airlyrics.app.interaction.DraftReaderContent
import com.andsi.airlyrics.app.interaction.LyricsDraftStore
import com.andsi.airlyrics.app.interaction.MainOperationConfirmations
import com.andsi.airlyrics.app.interaction.toOperationTarget
import com.andsi.airlyrics.ui.model.OperationConfirmations
import com.andsi.airlyrics.ui.model.ReaderContent

import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.session.MediaController
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.core.view.allViews
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import com.andsi.airlyrics.app.interaction.LyricsReadKind
import com.andsi.airlyrics.app.interaction.LyricsReadSnapshot
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.launch
import com.andsi.airlyrics.BuildConfig
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.update.AppUpdateModel
import com.andsi.airlyrics.app.MainGraph
import com.andsi.airlyrics.app.platform.AppNightMode
import com.andsi.airlyrics.app.render.MainActivityViewRefs
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.ButtonStyle
import com.andsi.airlyrics.core.model.FloatingLyricsPreset
import com.andsi.airlyrics.core.model.FloatingLyricsStyle
import com.andsi.airlyrics.core.model.LyricsContentDisplayMode
import com.andsi.airlyrics.core.model.LyricsScriptPreference
import com.andsi.airlyrics.core.model.LyricsLineDisplayMode
import com.andsi.airlyrics.core.model.LyricsSwitchAnimationMode
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.ThemeAccent
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.ui.pages.settings.refreshLanguageSummary
import com.andsi.airlyrics.displayscope.DisplayScopeCapability
import com.andsi.airlyrics.i18n.LanguageSettingsStore
import com.andsi.airlyrics.i18n.lyrics.localizedLocalLyricsMeta
import com.andsi.airlyrics.i18n.lyrics.localizedLocalLyricsSubtitle
import com.andsi.airlyrics.i18n.lyrics.localizedLocalLyricsType
import com.andsi.airlyrics.i18n.lyrics.localizedLyricsProvenance
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.media.MediaArtwork
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.bluetooth.BluetoothLyricsRoutes
import com.andsi.airlyrics.media.mediaArtwork
import com.andsi.airlyrics.media.mediaArtworkRefreshKey
import com.andsi.airlyrics.media.resolveMediaSongMetadata
import com.andsi.airlyrics.media.displayText
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.AppSettingsStore
import com.andsi.airlyrics.settings.store.BluetoothLyricsStore
import com.andsi.airlyrics.settings.store.DisplayScopeStore
import com.andsi.airlyrics.settings.store.FloatingColorSwatchStore
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.settings.store.FloatingLyricsFontStore
import com.andsi.airlyrics.settings.store.LyricsOffsetStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.components.LiveOptionGrid
import com.andsi.airlyrics.ui.model.AppUpdateUi
import com.andsi.airlyrics.ui.model.BluetoothLyricsDeviceUiItem
import com.andsi.airlyrics.ui.model.BluetoothLyricsUiState
import com.andsi.airlyrics.ui.model.CurrentLyricsUiState
import com.andsi.airlyrics.ui.model.CurrentMediaUiInfo
import com.andsi.airlyrics.ui.model.FloatingFocusBubbleHandle
import com.andsi.airlyrics.ui.model.FloatingPreviewHighlightProgress
import com.andsi.airlyrics.ui.model.FloatingPreviewPlayback
import com.andsi.airlyrics.ui.model.FloatingSettingTile
import com.andsi.airlyrics.ui.model.KeyedOptionItem
import com.andsi.airlyrics.ui.model.LanguageOptionUiItem
import com.andsi.airlyrics.ui.model.LanguageSettingsUiState
import com.andsi.airlyrics.ui.model.LocalLyricsUiItem
import com.andsi.airlyrics.ui.model.LocalLyricsUiChange
import com.andsi.airlyrics.ui.model.LyricsSettingsUiState
import com.andsi.airlyrics.ui.model.MainUiActions
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.model.MediaPageState
import com.andsi.airlyrics.ui.model.OptionItem
import com.andsi.airlyrics.ui.model.RecentLyricsUiState
import com.andsi.airlyrics.ui.model.SavedLyricsUiState
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import com.andsi.airlyrics.ui.theme.bindAppearance
import com.andsi.airlyrics.ui.pages.floating.FloatingPageTokens
import com.andsi.airlyrics.ui.pages.floating.FontPanelOperations
import com.andsi.airlyrics.ui.pages.floating.previewTextSizeSp
import com.andsi.airlyrics.ui.refs.FloatingPageRefs
import com.andsi.airlyrics.ui.theme.colorBackground
import com.andsi.airlyrics.ui.widgets.WaterTabHighlightView
import kotlin.math.roundToInt

internal class MainActivityUiHost(
    private val graph: MainGraph,
) : MainUiHost(graph.activity, { graph.state }) {
    private val viewRefs: MainActivityViewRefs
        get() = graph.viewRefs

    val editorSession get() = graph.viewModel.editorSession(applicationContext)
    val batchLyricsSession get() = graph.viewModel.batchLyricsSession(applicationContext)
    var batchObserverInstalled = false

    override fun exportSavedLyrics(items: List<LocalLyricsUiItem>) {
        if (batchLyricsSession.beginExport(items)) graph.launchers.selectBatchLyricsExportDestination()
    }

    override fun manageSavedLyrics(items: List<LocalLyricsUiItem>, delete: Boolean) {
        if (batchLyricsSession.begin(items, delete) && !delete) graph.launchers.selectBatchLyricsFiles()
    }
    override val interactions get() = graph.viewModel.interactions
    override val mascotSession get() = graph.viewModel.mascotSession
    override var appUpdates: AppUpdateUi? = null
        private set

    fun bindAppUpdates() {
        // The generated installer flag can differ between build variants.
        @Suppress("SimplifyBooleanWithConstants")
        if (!BuildConfig.APP_UPDATE_INSTALLER_ENABLED || (appUpdates != null)) return
        val model = ViewModelProvider(activity, viewModelFactory {
            initializer { AppUpdateModel(activity.applicationContext) }
        })[AppUpdateModel::class.java]
        appUpdates = model.bind(activity)
    }

    var editorObserverInstalled = false
    var editorChangeCallback: ((LocalLyricsUiChange) -> Unit)? = null
    var editorOrigin: LocalLyricsEditorOrigin? = null
    override val readerContent: ReaderContent by lazy {
        DraftReaderContent(LyricsDraftStore.forSession(applicationContext, interactions, "reader-drafts"))
    }
    override val confirmations: OperationConfirmations by lazy {
        MainOperationConfirmations(
            interactions = interactions,
            editorSessionId = { editorSession.state.value?.id },
            deleteAll = graph.viewModel::deleteAllSavedLyricsIfUnchanged,
            deleteCurrent = graph.viewModel::deleteLyricsForTarget,
            deleteEditor = {
                if (savedLyricsDeletionRefresh != null) {
                    editorSession.state.value?.item?.run {
                        savedLyricsDeletionPending = setOf(indexKey.ifBlank { "root:$name" })
                    }
                }
                editorSession.delete()
            },
        )
    }

    override fun onInteractionsStopped() {
        if (editorObserverInstalled) editorSession.flush()
    }

    override fun onInteractionsDestroyed(finishing: Boolean) {
        editorChangeCallback = null
        editorOrigin = null
        if (finishing && editorObserverInstalled) editorSession.cancel()
    }

    override val actions: MainUiActions
        get() = graph.uiActions

    override val tabViews: MutableMap<Page, TextView>
        get() = viewRefs.tabViews
    override var tabRow: LinearLayout?
        get() = viewRefs.tabRow
        set(value) { viewRefs.tabRow = value }
    override var tabHighlight: WaterTabHighlightView?
        get() = viewRefs.tabHighlight
        set(value) { viewRefs.tabHighlight = value }
    override var floatingPanelBackHandler: (() -> Boolean)?
        get() = viewRefs.floatingPanelBackHandler
        set(value) { viewRefs.floatingPanelBackHandler = value }
    override var contentContainer: FrameLayout?
        get() = viewRefs.contentContainer
        set(value) { viewRefs.contentContainer = value }
    override var floatingPageRefs: FloatingPageRefs?
        get() = viewRefs.floatingPageRefs
        set(value) { viewRefs.floatingPageRefs = value }
    override var lyricsSettingsContentRefresh: (() -> Unit)?
        get() = viewRefs.lyricsSettingsContentRefresh
        set(value) { viewRefs.lyricsSettingsContentRefresh = value }
    override val mediaRefreshHandler
        get() = graph.mediaRefreshHandler

    override fun refreshMediaContent() {
        graph.uiInvalidator.refreshMediaContent()
    }

    override fun rebuildMainView() {
        graph.uiInvalidator.recreateMainView()
    }

    override fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    override fun isDarkTheme(): Boolean = ThemeSettingsStore.isDark(this)
    override fun themeAccent(): ThemeAccent = ThemeSettingsStore.getAccent(this)
    override fun buttonStyle(): ButtonStyle = ThemeSettingsStore.getButtonStyle(this)

    override fun getActiveMediaControllers(): List<MediaController> = graph.mediaSourceController.getActiveControllers()
    override fun mediaPageState(): MediaPageState {
        val controllersByPackage = CurrentMediaReader.selectedControllersByPackage(getActiveMediaControllers())
        val controllers = graph.viewModel.mediaPlayerOrder.reconcile(controllersByPackage)
        val selectedPackage = MediaSourceStore.getSelectedPackage(this)
        val selectedController = CurrentMediaReader.bestController(
            controllersByPackage.values.toList(), selectedPackage
        )
        val song = selectedController?.let { resolveMediaSongMetadata(it.packageName, it.metadata) }
        val artwork = selectedController?.metadata.mediaArtwork()
        return MediaPageState(
            controllers = controllers,
            selectedPackage = selectedPackage,
            selectedController = selectedController,
            selectedTitle = song?.title,
            selectedArtist = song?.artist,
            selectedArtworkBitmap = (artwork as? MediaArtwork.BitmapImage)?.bitmap,
            selectedArtworkUri = (artwork as? MediaArtwork.UriImage)?.uri
        )
    }
    override fun mediaArtworkRefreshKey(bitmap: Bitmap, contentKey: String): String {
        if (bitmap.config != Bitmap.Config.HARDWARE) return bitmap.mediaArtworkRefreshKey(contentKey)
        return try {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)?.let { copy ->
                try { copy.mediaArtworkRefreshKey() } finally { copy.recycle() }
            }
        } catch (_: RuntimeException) {
            null
        } ?: bitmap.mediaArtworkRefreshKey(contentKey)
    }
    override fun getAppName(packageName: String): String = graph.mediaSourceController.getAppName(packageName)
    override fun getPlaybackStateText(state: Int?): String = graph.mediaSourceController.getPlaybackStateText(state)
    override fun runOnAppIo(block: () -> Unit) = graph.runOnAppIo(block)
    override fun runOnMainThread(block: () -> Unit) = graph.runOnMainThread(block)
    override fun currentUiGeneration(): Long = graph.currentUiGeneration()
    override fun runOnStartedUi(expectedGeneration: Long, block: () -> Unit) =
        graph.runOnStartedUi(expectedGeneration, block)
    override fun showMessage(messageRes: Int) = graph.feedback.showMessage(messageRes)
    override fun dismissMessage() = graph.feedback.dismiss()

    override fun refreshMediaButton(): View = refreshMediaButtonImpl()
    override fun mediaSourceCard(controller: MediaController, selected: Boolean): com.andsi.airlyrics.ui.model.MediaSourceCardBinding =
        mediaSourceCardImpl(controller, selected)

    override fun liveOptionGrid(items: List<KeyedOptionItem>, comfortableLines: Int): LinearLayout =
        LiveOptionGrid(this, items, comfortableLines)
    override fun optionButton(item: OptionItem): TextView = optionButtonImpl(item)
    override fun applyOptionButtonState(button: TextView, title: String, selected: Boolean) = applyOptionButtonStateImpl(button, title, selected)
    override fun settingGrid(vararg items: FloatingSettingTile): LinearLayout = settingGridImpl(*items)
    override fun floatingTile(item: FloatingSettingTile): View = floatingTileImpl(item)
    override fun floatingFocusBubble(
        title: String,
        subtitle: String,
        onReset: (() -> Unit)?,
        onClose: () -> Unit,
        onUndo: (() -> Unit)?,
        onInteraction: (() -> Unit)?,
        content: LinearLayout.() -> Unit
    ): FloatingFocusBubbleHandle = floatingFocusBubbleImpl(title, subtitle, onReset, onClose, onUndo, onInteraction, content)
    override fun floatingStyle(): FloatingLyricsStyle = FloatingLyricsStyleStore.getStyle(this)
    override fun floatingStyleDefaults(preset: String) = FloatingLyricsStyleStore.getPresetDefaults(this, preset)
    override fun floatingPresets() = FloatingLyricsStyleStore.presets(this)
    override fun saveFloatingPreset() = FloatingLyricsStyleStore.savePreset(this)
    override fun removeFloatingPreset(preset: FloatingLyricsPreset.Saved) =
        FloatingLyricsStyleStore.removePreset(this, preset)
    override val floatingFontOperations: FontPanelOperations = StoredFontPanelOperations(this)
    override fun floatingCustomFontName(): String? =
        FloatingLyricsFontStore.customFontDisplayName(this, floatingStyle().customFontId)
    override fun selectFloatingFontFile() = graph.viewModel.selectFloatingFontFile()

    override val floatingColorSwatchChanges get() = FloatingColorSwatchStore.changes
    override fun floatingColorSwatches() = FloatingColorSwatchStore.colors(this)
    override fun saveFloatingColorSwatch(color: Int) = FloatingColorSwatchStore.save(applicationContext, color)
    override fun removeFloatingColorSwatch(color: Int) = FloatingColorSwatchStore.remove(applicationContext, color)

    override fun isFloatingPreviewExpanded(): Boolean = FloatingLyricsStyleStore.isPreviewExpanded(this)
    override fun setFloatingPreviewExpanded(expanded: Boolean) = FloatingLyricsStyleStore.setPreviewExpanded(this, expanded)

    override fun floatingDisplaySummary(): String {
        val lockedText = getString(if (uiState.locked) R.string.ui_locked else R.string.ui_draggable)
        val clickThroughText = getString(if (uiState.clickThrough) R.string.ui_click_through else R.string.ui_clickable)
        return listOfNotNull(
            if (overlayPermissionGranted) null else getString(R.string.ui_overlay_permission_required),
            lockedText,
            clickThroughText
        ).joinToString(" · ")
    }

    override fun autoHideWhenPausedEnabled(): Boolean {
        return FloatingLyricsStyleStore.isAutoHideWhenPaused(this)
    }

    override fun autoHideWhenLyricsUnavailableEnabled(): Boolean {
        return FloatingLyricsStyleStore.isAutoHideWhenLyricsUnavailable(this)
    }

    override fun displayScopeSupported(): Boolean = DisplayScopeCapability.isSupported()

    override fun displayScopeEnabled(): Boolean = DisplayScopeStore.isEnabled(this)

    override fun displayScopeSelectedCount(): Int {
        return DisplayScopeStore.selectedPackages(this).size
    }

    override fun hasUsageStatsAccess(): Boolean = uiState.usageStatsGranted

    override fun displayScopeSummary(): String {
        if (!displayScopeSupported()) return getString(R.string.ui_android_10_required)
        if (!displayScopeEnabled()) return getString(R.string.ui_off)
        if (!hasUsageStatsAccess()) return getString(R.string.ui_usage_access_required)
        val selectedCount = displayScopeSelectedCount()
        return resources.getQuantityString(
            R.plurals.ui_selected_apps_count,
            selectedCount,
            selectedCount
        )
    }

    override fun createFloatingPreviewPlayback(
        text: CharSequence,
        style: FloatingLyricsStyle,
        onPlaybackChanged: () -> Unit
    ): FloatingPreviewPlayback {
        val view = FloatingLyricsTextView(this, preview = true).apply {
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            params.setMargins(0, dp(AirUiTokens.Space.Xxl), 0, dp(AirUiTokens.Space.Sm))
            layoutParams = params
            applyFloatingPreviewStyle(style)
        }
        return FloatingPreviewPlaybackController(view, text, onPlaybackChanged)
    }

    override fun hasAnimatedFloatingPreviewHighlight(view: TextView): Boolean =
        hasAnimatedPreviewLyricsHighlight(view)

    override fun animateFloatingPreviewText(view: TextView, durationMs: Long) =
        animatePreviewLyricsText(view, durationMs)

    override fun classicPreviewProgressForLine(lineText: String): (Long) -> FloatingPreviewHighlightProgress =
        createClassicPreviewProgress(lineText)

    override fun applyAnimatedFloatingPreviewHighlight(
        text: android.text.SpannableStringBuilder,
        currentLine: String,
        start: Int,
        color: Int,
        mode: WordByWordAnimationMode,
    ) = applyPreviewLyricsHighlight(text, currentLine, start, color, mode, hideUnsungWords = hideUnsungWords())

    override fun applyAnimatedFloatingPreviewLine(
        text: android.text.SpannableStringBuilder,
        start: Int, end: Int, lineOffset: Int, partIndex: Int, color: Int, animated: Boolean
    ) = applyPreviewLyricsLine(text, start, end, lineOffset, partIndex, color, animated)

    override fun updateFloatingPreviewPlayback(view: TextView, positionMs: Long) {
        val target = view as? FloatingLyricsTextView ?: return
        val text = view.text as? android.text.Spanned ?: return
        if (text.getSpans(0, text.length, com.andsi.airlyrics.floating.SpicyLyricsSpan::class.java).none { it.haloOnly }) return
        target.updateSpicyPlayback({ positionMs }, false)
    }

    override fun TextView.applyFloatingPreviewStyle(style: FloatingLyricsStyle) {
        (this as? FloatingLyricsTextView)?.updateLyricsGlow(style.glow)
        val thumbnailTextSizeSp = previewTextSizeSp(style.textSizeSp, lyricsLineDisplayMode())
        val thumbnailScale = (thumbnailTextSizeSp / style.textSizeSp.coerceAtLeast(1f)).coerceAtMost(1f)
        textSize = thumbnailTextSizeSp
        FloatingLyricsFontStore.applyTypeface(this, style.fontFamily, style.fontWeight, style.customFontId)
        gravity = style.gravity
        textAlignment = View.TEXT_ALIGNMENT_GRAVITY
        setTextColor(style.textColor)
        setLineSpacing(dp(FloatingPageTokens.PREVIEW_LINE_SPACING_EXTRA_DP).toFloat(), 1f)
        setShadowLayer(
            style.shadowRadius * thumbnailScale,
            0f,
            0f,
            AirColorUtils.multiplyAlpha(style.shadowColor, Color.alpha(style.textColor))
        )
        setPadding(
            dp((style.paddingHorizontalDp * thumbnailScale).roundToInt()),
            dp((style.paddingVerticalDp * thumbnailScale).roundToInt()),
            dp((style.paddingHorizontalDp * thumbnailScale).roundToInt()),
            dp((style.paddingVerticalDp * thumbnailScale).roundToInt())
        )
        background = if (style.backgroundEnabled) {
            GradientDrawable().apply {
                cornerRadius = dp((style.cornerRadiusDp * thumbnailScale).roundToInt()).toFloat()
                setColor(AirColorUtils.withAlpha(style.backgroundColor, style.backgroundAlpha))
            }
        } else {
            null
        }
    }

    override fun applyFloatingPreset(preset: String) = graph.floatingController.applyPreset(preset)
    override fun applyFloatingStyle(style: FloatingLyricsStyle) = graph.floatingController.applyStyle(style)

    override fun previewFloatingStyle(source: Any, transform: ((FloatingLyricsStyle) -> FloatingLyricsStyle)?) =
        FloatingStylePreview.update(source, transform)
    override fun applyFloatingTextSize(textSizeSp: Float, refreshPage: Boolean) {
        graph.floatingController.applyTextSize(textSizeSp)
        if (refreshPage) graph.viewModel.notifyFloatingStructureChanged()
    }

    override fun applyFloatingTextColor(color: Int, refreshPage: Boolean) {
        graph.floatingController.applyTextColor(color)
        if (refreshPage) graph.viewModel.notifyFloatingStructureChanged()
    }

    override fun applyFloatingTextAlpha(alpha: Int, refreshPage: Boolean) {
        graph.floatingController.applyTextAlpha(alpha)
        if (refreshPage) graph.viewModel.notifyFloatingStructureChanged()
    }

    override fun applyFloatingBackgroundColor(color: Int, refreshPage: Boolean) {
        graph.floatingController.applyBackgroundColor(color)
        if (refreshPage) graph.viewModel.notifyFloatingStructureChanged()
    }
    override fun applyFloatingBackgroundEnabled(enabled: Boolean) = graph.floatingController.applyBackgroundEnabled(enabled)
    override fun applyFloatingBackgroundAlpha(alpha: Int) = graph.floatingController.applyBackgroundAlpha(alpha)
    override fun applyFloatingBackgroundBlurPercent(percent: Int) = graph.floatingController.applyBackgroundBlurPercent(percent)
    override fun applyFloatingGravity(gravity: Int) = graph.floatingController.applyGravity(gravity)
    override fun applyFloatingShadowRadius(radius: Float) = graph.floatingController.applyShadowRadius(radius)
    override fun applyFloatingShadowColor(color: Int) = graph.floatingController.applyShadowColor(color)
    override fun applyFloatingMaxWidthPercent(percent: Int) = graph.floatingController.applyMaxWidthPercent(percent)
    override fun applyFloatingPaddingHorizontal(paddingDp: Int) = graph.floatingController.applyPaddingHorizontal(paddingDp)
    override fun applyFloatingPaddingVertical(paddingDp: Int) = graph.floatingController.applyPaddingVertical(paddingDp)
    override fun applyFloatingCornerRadius(radiusDp: Int) = graph.floatingController.applyCornerRadius(radiusDp)
    override fun applyFloatingWordByWordHighlightColor(color: Int) = graph.floatingController.applyWordByWordHighlightColor(color)
    override fun lyricsContentDisplayMode(): LyricsContentDisplayMode = LyricsSettingsStore.getContentDisplayMode(this)
    override fun lyricsScriptPreference(): LyricsScriptPreference =
        LyricsSettingsStore.getScriptPreference(this)

    override fun lyricsLineDisplayMode(): LyricsLineDisplayMode = LyricsSettingsStore.getLineDisplayMode(this)
    override fun lyricsSwitchAnimationMode(): LyricsSwitchAnimationMode = LyricsSettingsStore.getSwitchAnimationMode(this)
    override fun lyricsInterludeSettings() = LyricsSettingsStore.getInterludeSettings(this)
    override fun setInterludeAnimationEnabled(enabled: Boolean) =
        LyricsSettingsStore.setInterludeAnimationEnabled(this, enabled)

    override fun setInterludeMinimumIntervalSeconds(seconds: Int) =
        LyricsSettingsStore.setInterludeMinimumIntervalSeconds(this, seconds)

    override fun wordByWordAnimationMode() = LyricsSettingsStore.getWordByWordAnimationMode(this)
    override fun setWordByWordAnimationMode(mode: WordByWordAnimationMode) = LyricsSettingsStore.setWordByWordAnimationMode(this, mode)
    override fun hideUnsungWords() = LyricsSettingsStore.hideUnsungWords(this)
    override fun setHideUnsungWords(enabled: Boolean) = LyricsSettingsStore.setHideUnsungWords(this, enabled)
    override fun wordByWordLyricsEnabled(): Boolean = LyricsSettingsStore.isWordByWordLyricsEnabled(this)
    override fun setLyricsContentDisplayMode(mode: LyricsContentDisplayMode) = LyricsSettingsStore.setContentDisplayMode(this, mode)
    override fun setLyricsLineDisplayMode(mode: LyricsLineDisplayMode) = LyricsSettingsStore.setLineDisplayMode(this, mode)
    override fun setLyricsScriptPreference(preference: LyricsScriptPreference) {
        LyricsSettingsStore.setScriptPreference(this, preference)
    }

    override fun setLyricsSwitchAnimationMode(mode: LyricsSwitchAnimationMode) = LyricsSettingsStore.setSwitchAnimationMode(this, mode)
    override fun setWordByWordLyricsEnabled(enabled: Boolean) = LyricsSettingsStore.setWordByWordLyricsEnabled(this, enabled)
    override fun notifyFloatingStyleChanged() = graph.floatingController.notifyStyleChanged()
    override fun notifyFloatingTextChanged() = graph.floatingController.notifyTextChanged()

    override fun settingsHomeHeader(): View = settingsHomeHeaderImpl().apply {
        markHeading(getString(R.string.ui_settings), SettingsSubPage.HOME)
    }

    private fun View.markHeading(title: String, page: SettingsSubPage) {
        allViews.filterIsInstance<TextView>().firstOrNull { it.text == title }?.transitionName = page.name
    }

    override fun settingsBackHeader(title: String, subtitle: String, titleAction: View?, inlineTitleAction: View?): View =
        settingsBackHeaderImpl(title, subtitle, titleAction, inlineTitleAction).apply {
            markHeading(title, settingsSubPage)
            markHeading(getString(R.string.ui_settings), SettingsSubPage.HOME)
        }
    override fun themeToggleButton(): View = themeToggleButtonImpl()
    override fun settingsCategoryCard(
        title: String,
        subtitle: String,
        status: String,
        iconRes: Int,
        onClick: () -> Unit
    ): View = settingsCategoryCardImpl(title, subtitle, status, iconRes, onClick)
    override fun localLyricsRow(
        item: LocalLyricsUiItem,
        onLyricsChanged: ((LocalLyricsUiChange) -> Unit)?,
        badgeText: CharSequence?,
        onClickIntercept: (() -> Boolean)?
    ): View = localLyricsRowImpl(item, onLyricsChanged, badgeText, onClickIntercept)
    override fun permissionSummary(): String = permissionSummaryImpl()
    override fun getAppVersionName(): String = getAppVersionNameImpl()
    override fun openUrl(url: String) = openUrlImpl(url)
    override fun reloadFloatingLyricsAfterLanguageChanged() =
        reloadFloatingLyricsAfterLanguageChangedImpl()

    override fun hasNotificationPermission(): Boolean = uiState.postNotificationsGranted
    override fun hasNotificationListenerAccess(): Boolean = uiState.notificationListenerGranted

    private val readGenerations = mutableMapOf<LyricsReadKind, Long>()

    private fun loadLyrics(kind: LyricsReadKind, force: Boolean, deliver: (LyricsReadSnapshot, Boolean) -> Unit) {
        val generation = (readGenerations[kind] ?: 0L) + 1
        readGenerations[kind] = generation
        val uiGeneration = currentUiGeneration()
        val task = graph.viewModel.lyricsReads(applicationContext).load(kind, graph.viewModel.currentMediaInfo(), force = force)
        activity.lifecycleScope.launch {
            val result = task.await()
            runOnStartedUi(uiGeneration) {
                if (readGenerations[kind] == generation) {
                    val snapshot = result.getOrElse {
                        showMessage(R.string.ui_read_failed)
                        LyricsReadSnapshot(null, null, wordByWord = false, wordEnabled = false, 0L, null, emptyList())
                    }
                    deliver(snapshot, result.isSuccess)
                }
            }
        }
    }

    override fun loadCurrentLyrics(force: Boolean, deliver: (CurrentLyricsUiState, Boolean) -> Unit) =
        loadLyrics(LyricsReadKind.CURRENT, force) { data, readSucceeded ->
            val (media, info, wordByWord, wordEnabled, offset, _, _, deletable) = data
            deliver(
                CurrentLyricsUiState(
                    media?.toUiInfo(),
                    info?.let { localizedLyricsProvenance(it) },
                    info?.friendlyTitle,
                    deletable.all,
                    wordByWord,
                    wordEnabled,
                    offset,
                    media?.toOperationTarget(),
                    deletable.plain,
                    deletable.wordByWord,
                    usesPlayerOffset = media != null && LyricsOffsetStore.usesPlayerOffset(this, media.sourcePackage),
                ),
                readSucceeded,
            )
        }

    override fun loadRecentLyrics(force: Boolean, deliver: (RecentLyricsUiState, Boolean) -> Unit) =
        loadLyrics(LyricsReadKind.RECENT, force) { data, readSucceeded ->
            deliver(RecentLyricsUiState(data.current?.let(::toUiItem), data.items.map(::toUiItem), data.media?.toUiInfo()), readSucceeded)
        }

    override fun loadSavedLyrics(force: Boolean, deliver: (SavedLyricsUiState) -> Unit) =
        loadLyrics(LyricsReadKind.SAVED, force) { data, _ -> deliver(SavedLyricsUiState(data.items.map(::toUiItem))) }

    override fun currentLyricsState(): CurrentLyricsUiState {
        val media = graph.viewModel.currentMediaInfo()
        val offsetMs = media?.let { LyricsOffsetStore.getOffsetMs(this, it.toSongIdentity(), it.sourcePackage) } ?: 0L
        val localInfo = media?.let {
            LyricsStorage.readLyricsTextInfo(
                context = this,
                title = it.title,
                artist = it.artist,
                durationMs = it.durationMs
            )
        }
        val hasLocalWordByWordLyrics = media?.let {
            LyricsStorage.hasWordByWordLyrics(
                context = this,
                title = it.title,
                artist = it.artist,
                durationMs = it.durationMs
            )
        } == true
        val deletable = media?.let {
            LyricsStorage.deletableLyrics(this, it.title, it.artist, it.durationMs)
        } ?: LyricsStorage.DeletableLyrics()
        return CurrentLyricsUiState(
            media = media?.toUiInfo(),
            localSourceText = localInfo?.let { localizedLyricsProvenance(it) },
            plainLyricsTitle = localInfo?.friendlyTitle,
            canRemoveAllLyrics = deletable.all,
            canRemovePlainLyrics = deletable.plain,
            canRemoveWordByWordLyrics = deletable.wordByWord,
            hasLocalWordByWordLyrics = hasLocalWordByWordLyrics,
            wordByWordLyricsEnabled = LyricsSettingsStore.isWordByWordLyricsEnabled(this),
            offsetMs = offsetMs,
            usesPlayerOffset = media != null && LyricsOffsetStore.usesPlayerOffset(this, media.sourcePackage),
            operationTarget = media?.toOperationTarget()
        )
    }

    override fun recentLyricsState(limit: Int): RecentLyricsUiState {
        val media = graph.viewModel.currentMediaInfo()?.takeUnless { it.isEmpty }
        return RecentLyricsUiState(
            currentItem = currentLocalLyricsItem(media),
            recentLyrics = LyricsStorage.listRecentLyrics(this, limit).map { toUiItem(it) },
            media = media?.toUiInfo()
        )
    }

    override fun savedLyricsState(): SavedLyricsUiState {
        return SavedLyricsUiState(
            lyrics = LyricsStorage.listAllLyrics(this).map { toUiItem(it) }
        )
    }

    override fun lyricsSettingsState(): LyricsSettingsUiState {
        return LyricsSettingsUiState(
            selectedLyricsSources = LyricsSettingsStore.getLyricsSearchSources(this),
            lyricsSourceOptions = LyricsSearchSource.onlineSources,
            autoSearchOnline = LyricsSettingsStore.isAutoSearchOnlineEnabled(this),
            autoSaveLocal = LyricsSettingsStore.isAutoSaveLocalEnabled(this),
            lyricsDirectoryPath = LyricsStorage.getLyricsDirRawPath(this),
            searchOptions = LyricsSettingsStore.getSearchOptions(this),
        )
    }

    override fun languageSettingsState(): LanguageSettingsUiState {
        return LanguageSettingsUiState(
            displayName = LanguageSettingsStore.currentDisplayName(this),
            currentMode = LanguageSettingsStore.getMode(this),
            options = listOf(
                LanguageOptionUiItem(
                    mode = LanguageSettingsStore.MODE_SYSTEM,
                    title = getString(R.string.ui_follow_system),
                    subtitle = LanguageSettingsStore.systemLanguageName(this)
                ),
                LanguageOptionUiItem(
                    mode = LanguageSettingsStore.MODE_ZH_CN,
                    title = getString(R.string.ui_chinese_simplified)
                ),
                LanguageOptionUiItem(
                    mode = LanguageSettingsStore.MODE_ZH_TW,
                    title = getString(R.string.ui_chinese_traditional)
                ),
                LanguageOptionUiItem(
                    mode = LanguageSettingsStore.MODE_EN,
                    title = getString(R.string.ui_english)
                ),
                LanguageOptionUiItem(
                    mode = LanguageSettingsStore.MODE_ES,
                    title = getString(R.string.ui_spanish)
                ),
                LanguageOptionUiItem(
                    mode = LanguageSettingsStore.MODE_JA,
                    title = getString(R.string.ui_japanese)
                )
            )
        )
    }

    override fun setLanguageMode(mode: String) {
        val sameLanguage = LanguageSettingsStore.matchesCurrentLanguage(this, mode)
        LanguageSettingsStore.setMode(this, mode)
        if (sameLanguage) refreshLanguageSummary()
    }

    override fun areStatusPopupsMuted(): Boolean = AppSettingsStore.areStatusPopupsMuted(this)

    override fun setStatusPopupsMuted(muted: Boolean) {
        AppSettingsStore.setStatusPopupsMuted(this, muted)
        if (muted) graph.feedback.dismiss()
    }

    override fun bluetoothLyricsState(): BluetoothLyricsUiState {
        val enabled = BluetoothLyricsStore.isEnabled(this)
        val permitted = BluetoothLyricsRoutes.hasPermission(this)
        val devices = if (enabled && permitted) BluetoothLyricsRoutes.pairedDevices(this) else emptyList()
        val selected = BluetoothLyricsStore.selectedDevices(this)
        return BluetoothLyricsUiState(enabled, permitted, devices.map { (address, name) ->
            BluetoothLyricsDeviceUiItem(address, name, address in selected)
        })
    }

    override fun setBluetoothLyricsEnabled(enabled: Boolean) = BluetoothLyricsStore.setEnabled(this, enabled)

    override fun setBluetoothLyricsDevice(address: String, selected: Boolean) =
        BluetoothLyricsStore.setDeviceSelected(this, address, selected)

    override fun requestBluetoothAccess() = graph.launchers.requestBluetoothAccess()

    private var lastLocales = resources.configuration.locales
    private var lastDarkTheme = isDarkTheme()

    fun toggleThemeMode() {
        // MainActivity handles uiMode changes without recreation.
        AppNightMode.setDark(this, enabled = !isDarkTheme())
        onAppearanceConfigurationChanged()
    }

    fun onAppearanceConfigurationChanged() {
        val dark = isDarkTheme()
        val locales = resources.configuration.locales
        if (lastLocales != locales) {
            lastLocales = locales
            lastDarkTheme = dark
            appearance.transition(animate = false)
            if (currentPage == Page.SETTINGS && settingsSubPage == SettingsSubPage.SYSTEM && auxiliaryDialogs.isEmpty()) {
                graph.uiInvalidator.rebuildCurrentPage(animateContent = false, animateTabs = false)
                languageTextMotion.reveal()
            } else {
                rebuildMainView()
            }
            return
        }
        if (lastDarkTheme == dark) return
        lastDarkTheme = dark
        val settingsHome = currentPage == Page.SETTINGS && settingsSubPage == SettingsSubPage.HOME
        appearance.transition(animate = settingsHome && contentContainer?.isAttachedToWindow == true)
        if (!settingsHome) rebuildMainView()
    }

    fun selectThemeAccent(accent: ThemeAccent) {
        if (accent == themeAccent()) return
        applyPaletteChange {
            ThemeSettingsStore.setAccent(this, accent)
        }
    }

    fun selectButtonStyle(style: ButtonStyle) {
        if (style == buttonStyle()) return
        applyPaletteChange {
            ThemeSettingsStore.setButtonStyle(this, style)
        }
    }

    private fun applyPaletteChange(updateSetting: () -> Unit) {
        updateSetting()
        appearance.transition(
            animate = contentContainer?.isAttachedToWindow == true,
            durationMs = AirUiTokens.Motion.LayoutChangeMs,
        )
    }

    @Suppress("DEPRECATION")
    fun applySystemBarsTheme() {
        val lightTheme = !isDarkTheme()
        activity.window.setBackgroundDrawable(colorBackground.toDrawable())
        bindAppearance(activity.window.decorView) { decor ->
            val backgroundColor = colorBackground
            decor.setBackgroundColor(backgroundColor)
            activity.findViewById<View>(android.R.id.content)?.setBackgroundColor(backgroundColor)
            val lightBars = appearance.frame.darkFraction < 0.5f
            WindowCompat.getInsetsController(activity.window, decor).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
        }

        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        activity.enableEdgeToEdge(
            statusBarStyle = if (lightTheme) {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            } else {
                SystemBarStyle.dark(Color.TRANSPARENT)
            },
            navigationBarStyle = if (lightTheme) {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            } else {
                SystemBarStyle.dark(Color.TRANSPARENT)
            }
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activity.window.isStatusBarContrastEnforced = false
            activity.window.isNavigationBarContrastEnforced = false
        }
    }
}

private fun MainActivityUiHost.currentLocalLyricsItem(media: com.andsi.airlyrics.media.model.CurrentMediaInfo?): LocalLyricsUiItem? {
    media ?: return null
    val info = LyricsStorage.readLyricsTextInfo(
        context = this,
        title = media.title,
        artist = media.artist,
        durationMs = media.durationMs
    ) ?: return null
    val hasWordByWordLyrics = LyricsStorage.hasWordByWordLyrics(
        context = this,
        title = media.title,
        artist = media.artist,
        durationMs = media.durationMs
    )
    return toUiItem(
        LyricsStorage.LocalLyricsItem(
            name = info.lyricsTextFileName,
            modifiedTimeMillis = info.updatedAt,
            sizeBytes = LyricsStorage.localLyricsFileSize(this, info.lyricsTextFileName),
            title = info.title,
            artist = info.artist,
            album = info.album,
            durationMs = info.durationMs,
            indexKey = info.indexKey,
            provenance = info.provenance,
            providerId = info.providerId,
            hasLyricsText = true,
            hasWordByWordLyrics = hasWordByWordLyrics,
            isUntimed = info.isUntimed,
        ),
    )
}

private fun MainActivityUiHost.toUiItem(item: LyricsStorage.LocalLyricsItem): LocalLyricsUiItem {
    return LocalLyricsUiItem(
        name = item.name,
        modifiedTimeMillis = item.modifiedTimeMillis,
        sizeBytes = item.sizeBytes,
        title = item.title,
        artist = item.artist,
        album = item.album,
        durationMs = item.durationMs,
        indexKey = item.indexKey,
        provenance = item.provenance,
        providerId = item.providerId,
        hasLyricsText = item.hasLyricsText,
        hasWordByWordLyrics = item.hasWordByWordLyrics,
        isUntimed = item.isUntimed,
        canDelete = item.canDelete,
        displayTitle = item.displayTitle,
        subtitle = localizedLocalLyricsSubtitle(item),
        typeText = localizedLocalLyricsType(item),
        metaText = localizedLocalLyricsMeta(item)
    )
}

internal fun LocalLyricsUiItem.toStorageItem(): LyricsStorage.LocalLyricsItem {
    return LyricsStorage.LocalLyricsItem(
        name = name,
        modifiedTimeMillis = modifiedTimeMillis,
        sizeBytes = sizeBytes,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        indexKey = indexKey,
        provenance = provenance.ifBlank { LyricsStorage.PROVENANCE_LEGACY },
        providerId = providerId,
        hasLyricsText = hasLyricsText,
        hasWordByWordLyrics = hasWordByWordLyrics,
        isUntimed = isUntimed
    )
}

private fun com.andsi.airlyrics.media.model.CurrentMediaInfo.toUiInfo(): CurrentMediaUiInfo {
    return CurrentMediaUiInfo(
        displayText = displayText,
        isEmpty = isEmpty
    )
}
