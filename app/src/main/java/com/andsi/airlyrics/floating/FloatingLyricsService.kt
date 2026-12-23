package com.andsi.airlyrics.floating

import com.andsi.airlyrics.lyrics.LyricsSearchCoordinator
import com.andsi.airlyrics.core.model.SongIdentity
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Color
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.color.AirColorUtils
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.displayscope.DisplayScopeBlockReason
import com.andsi.airlyrics.displayscope.DisplayScopeMonitor
import com.andsi.airlyrics.feedback.AirFeedback
import com.andsi.airlyrics.feedback.ToastAirFeedback
import com.andsi.airlyrics.i18n.LocalizedServiceContext
import com.andsi.airlyrics.i18n.LanguageChangedBroadcast
import com.andsi.airlyrics.lyrics.LyricsChangedBroadcast
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsLookupRunner
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsRepository
import com.andsi.airlyrics.media.CurrentMediaBroadcast
import com.andsi.airlyrics.media.displayText
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.PlaybackClock
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.AppSettingsStore
import com.andsi.airlyrics.settings.store.FloatingLyricsStyleStore
import com.andsi.airlyrics.settings.store.LyricsSettingsStore

open class FloatingLyricsService : Service() {
    internal lateinit var windowController: FloatingLyricsWindow
    private var stylePreviewObservation: AutoCloseable? = null
    private val feedbackDelegate = lazy(LazyThreadSafetyMode.NONE) {
        ToastAirFeedback(
            context = this,
            canShow = { !AppSettingsStore.areStatusPopupsMuted(this) }
        )
    }
    internal val feedback: AirFeedback by feedbackDelegate

    internal val lyricsView
        get() = if (::windowController.isInitialized) windowController.textView else null

    private val renderedStyle
        get() = if (::windowController.isInitialized) windowController.renderedStyle else null

    internal fun isWindowControllerReady(): Boolean = ::windowController.isInitialized

    internal val playbackClock = PlaybackClock(SystemClock::uptimeMillis)
    internal val renderer = FloatingLyricsRenderer(
        textViewProvider = { lyricsView },
        playbackClock = playbackClock,
        contentModeProvider = { LyricsSettingsStore.getContentDisplayMode(this) },
        scriptPreferenceProvider = { LyricsSettingsStore.getScriptPreference(this) },
        lineModeProvider = { LyricsSettingsStore.getLineDisplayMode(this) },
        switchAnimationModeProvider = { LyricsSettingsStore.getSwitchAnimationMode(this) },
        wordByWordAnimationModeProvider = { LyricsSettingsStore.getWordByWordAnimationMode(this) },
        wordByWordLyricsEnabledProvider = { LyricsSettingsStore.isWordByWordLyricsEnabled(this) },
        wordByWordHighlightColorProvider = {
            val style = renderedStyle ?: FloatingLyricsStyleStore.getStyle(this)
            AirColorUtils.multiplyAlpha(
                style.wordByWordHighlightColor,
                Color.alpha(style.textColor)
            )
        },
        noTranslationTextProvider = { getString(R.string.ui_no_translation_for_this_lyric) },
        durationMsProvider = { currentMedia.durationMs },
        glowStyleProvider = { renderedStyle?.glow ?: FloatingLyricsStyleStore.getGlowStyle(this) },
        hideUnsungWordsProvider = { LyricsSettingsStore.hideUnsungWords(this) },
        interludeSettingsProvider = { LyricsSettingsStore.getInterludeSettings(this) }
    )
    internal val syncHandler = Handler(Looper.getMainLooper())
    internal var bluetoothLyrics: BluetoothLyricsRelay? = null
        private set
    internal val lyricsLookupRunner: LyricsLookupRunner by lazy(LazyThreadSafetyMode.NONE) {
        createLyricsLookupRunner()
    }

    protected open fun createLyricsLookupRunner(): LyricsLookupRunner {
        return LyricsLookupRunner(threadNamePrefix = "AirLyrics-LyricsRepository")
    }

    internal open fun lookupLyricsForMedia(
        media: CurrentMediaInfo,
        settings: LyricsSettings,
        cancellationToken: LyricsLookupCancellationToken
    ): Result<LyricsProviderResult?> {
        return LyricsRepository.lookupLyricsForPlayback(
            context = this,
            settings = settings,
            title = media.title,
            artist = media.artist,
            album = media.album,
            durationMs = media.durationMs,
            spotifyTrackId = media.spotifyTrackId,
            cancellationToken = cancellationToken,
            onOnlineLookup = {
                syncHandler.post {
                    if (cancellationToken.isCancellationRequested ||
                        (activeLyricsLookupRequestKey?.value != cancellationToken.requestKey)
                    ) return@post
                    renderer.show { getString(R.string.ui_searching_online_again) + "\n" + media.displayText }
                }
            },
        )
    }

    private var manualSearchObservation: AutoCloseable? = null
    internal val networkRetry = LyricsNetworkRetry()
    internal var currentMedia: CurrentMediaInfo = CurrentMediaInfo.Empty
    internal var lastPlaybackLyricsKey: PlaybackLyricsKey? = null
    internal var lastLookupSpotifyTrackId: String? = null
    internal var automaticOnlineLookupSuppressedSong: SongIdentity? = null
    internal var activeLyricsLookupRequestKey: LyricsLookupRequestKey? = null
    internal var selectedSourcePackage: String? = null
    internal val autoHideState = FloatingAutoHideState(SystemClock::uptimeMillis)
    internal var autoHiddenForDisplayScope = false
    internal var displayScopeBlockReason: DisplayScopeBlockReason? = null
    internal var displayScopeVisiblePackages: Set<String> = emptySet()
    internal var displayScopeUsageAccessGranted = false
    internal var displayScopeVisibilitySnapshotAvailable = false
    internal var displayScopeObservationActive = false
    internal var displayScopeMonitor: DisplayScopeMonitor? = null
    internal var mediaRestoreAttempt = 0
    internal val mediaSnapshotGate = MediaSnapshotGate()
    internal var ruleFallbackLookup: Runnable? = null

    internal val syncRunnable = object : Runnable {
        override fun run() {
            if (!shouldSyncLyrics()) return

            renderer.tick()
            scheduleNextLyricsSync()
        }
    }

    internal val mediaRestoreRunnable = Runnable {
        restoreCurrentMediaOrRetry()
    }

    internal val autoHideRunnable = Runnable {
        reevaluateAutoHide()
    }

    internal val currentMediaRefreshRunnable = Runnable {
        refreshSelectedCurrentMediaInfo()
        scheduleSelectedCurrentMediaInfoRefresh()
    }

    private val mediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            CurrentMediaBroadcast.readMediaSourceLost(intent)?.let { sourcePackage ->
                handleMediaSourceLost(sourcePackage)
                return
            }

            CurrentMediaBroadcast.readMediaUpdate(intent)?.let(::applyCurrentMediaInfo)
        }
    }

    private val lyricsChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            LyricsChangedBroadcast.readChange(intent)?.let(::handleLyricsChanged)
        }
    }

    private var localizedContentLanguageTags: String? = null

    private val languageChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshLocalizedContent()
        }
    }

    private fun refreshLocalizedContent() {
        val languageTags = resources.configuration.locales.toLanguageTags()
        if (languageTags == localizedContentLanguageTags) return
        localizedContentLanguageTags = languageTags
        if (feedbackDelegate.isInitialized()) feedback.dismiss()
        renderer.refresh()
        refreshQuickControls()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocalizedServiceContext.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        localizedContentLanguageTags = resources.configuration.locales.toLanguageTags()

        selectedSourcePackage = MediaSourceStore.getSelectedPackage(this)
        displayScopeMonitor = DisplayScopeMonitor(this, ::applyDisplayScopeSnapshot)
        windowController = FloatingLyricsWindow(
            this,
            onPreviewStyleChanged = { previous, current ->
                if (previous.textColor != current.textColor ||
                    previous.wordByWordHighlightColor != current.wordByWordHighlightColor ||
                    previous.glow.enabled != current.glow.enabled
                ) {
                    renderer.refresh(preserveTextAnimation = true)
                }
            },
        ) { visible ->
            if (!visible) {
                syncHandler.removeCallbacks(mediaRestoreRunnable)
                mediaRestoreAttempt = 0
                stopSelectedMediaObservation()
                stopLyricsSync()
            }
            broadcastWindowVisibility(visible)
        }

        stylePreviewObservation = FloatingStylePreview.observe(windowController::previewStyle)
        bluetoothLyrics = BluetoothLyricsRelay(this)
        prepareDisplayScopeStateForServiceStart()
        startForeground(FloatingServiceNotification.NOTIFICATION_ID, FloatingServiceNotification.create(this, currentQuickControlState()))
        networkRetry.start(this)
        registerMediaReceiver()
        registerLyricsChangedReceiver()
        ContextCompat.registerReceiver(
            this,
            languageChangedReceiver,
            LanguageChangedBroadcast.filter(),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        runCatching {
            handleCommand(intent, startId)
            bluetoothLyrics?.refresh()
        }.onFailure {
            // Keep the overlay's current truth intact for non-window command failures.
            // WindowManager operations already hide/broadcast from FloatingLyricsWindow.
            refreshQuickControls(getString(R.string.ui_overlay_update_failed))
        }

        return START_STICKY
    }

    private fun registerMediaReceiver() {
        ContextCompat.registerReceiver(
            this,
            mediaReceiver,
            CurrentMediaBroadcast.mediaStatusFilter(),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun registerLyricsChangedReceiver() {
        manualSearchObservation = LyricsSearchCoordinator.observe { song ->
            syncHandler.post {
                val currentSong = currentMedia.toSongIdentity()
                if (manualSearchObservation != null && !currentMedia.isEmpty &&
                    currentSong.storageKey() == song.storageKey()) {
                    if (LyricsSearchCoordinator.manualMode(currentSong) == null) reloadCurrentLyrics()
                    else showManualLyricsSearch(currentSong)
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            lyricsChangedReceiver,
            LyricsChangedBroadcast.lyricsChangedFilter(),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::windowController.isInitialized) {
            windowController.onConfigurationChanged()
            refreshLocalizedContent()
        }
    }

    override fun onDestroy() {
        bluetoothLyrics?.close()
        bluetoothLyrics = null
        stylePreviewObservation?.close()
        stylePreviewObservation = null
        manualSearchObservation?.close()
        manualSearchObservation = null
        if (feedbackDelegate.isInitialized()) feedback.dismiss()
        stopLyricsSync()
        renderer.clear()
        clearAutoHideVisibilityState()
        syncHandler.removeCallbacks(mediaRestoreRunnable)
        stopSelectedMediaObservation()
        displayScopeMonitor?.close()
        displayScopeMonitor = null
        activeLyricsLookupRequestKey = null
        networkRetry.stop()
        lyricsLookupRunner.shutdown()
        runCatching { unregisterReceiver(mediaReceiver) }
        runCatching { unregisterReceiver(lyricsChangedReceiver) }
        runCatching { unregisterReceiver(languageChangedReceiver) }
        if (::windowController.isInitialized) {
            windowController.hide(notifyVisibilityChanged = false)
        }
        broadcastWindowVisibility(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        internal const val CURRENT_MEDIA_REFRESH_INTERVAL_MS = 1_000L
        internal val MEDIA_RESTORE_RETRY_DELAYS_MS = longArrayOf(
            250L,
            750L,
            2_000L,
            5_000L
        )
    }
}
