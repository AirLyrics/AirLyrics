package com.andsi.airlyrics.app.search

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.andsi.airlyrics.design.tokens.EntranceMotion
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import com.google.android.material.appbar.AppBarLayout
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.*
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.i18n.lyrics.localizedUnisonAttributionTitle
import com.andsi.airlyrics.i18n.lyrics.localizedLyricsLookupMessage
import com.andsi.airlyrics.i18n.lyrics.localizedLyricsProviderName
import com.andsi.airlyrics.lyrics.*
import com.andsi.airlyrics.lyrics.search.*
import com.andsi.airlyrics.media.CurrentMediaReader
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.toSongIdentity
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.components.AirTonalButtonTone
import com.andsi.airlyrics.ui.components.CaretTextInputEditText
import com.andsi.airlyrics.ui.components.applyAirScrollbar
import com.andsi.airlyrics.ui.components.dismissAirDialogImmediately
import com.andsi.airlyrics.ui.components.showAirConfirmDialog
import com.andsi.airlyrics.ui.components.styleAirTonalButton
import com.andsi.airlyrics.ui.components.styleAirTextButton
import com.andsi.airlyrics.ui.state.InteractionUiRegistry
import com.andsi.airlyrics.ui.theme.AirLyricsTheme
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.time.Duration.Companion.seconds

internal class LyricsSearchDependencies(
    val access: LyricsSearchAccess,
    val io: CoroutineDispatcher = Dispatchers.IO,
    val computation: CoroutineDispatcher = Dispatchers.Default,
    val diffExecutor: Executor? = null,
)

private fun manualSearchAccess(context: Context): LyricsSearchAccess {
    val service = ManualLyricsSearch(context)
    return object : LyricsSearchAccess {
        override fun searchCandidates(source: LyricsSearchSource, query: SongIdentity, token: LyricsLookupCancellationToken) =
            service.searchCandidates(source, query, token)

        override fun resolveInternationalTitle(query: SongIdentity, token: LyricsLookupCancellationToken) =
            service.resolveInternationalTitle(query, token)

        override fun fetchCandidateLyrics(candidate: LyricsCandidate, target: SongIdentity, token: LyricsLookupCancellationToken) =
            service.fetchCandidateLyrics(candidate, target, token)

        override fun fetchLyricsBySpotifyTrackId(
            id: String, mediaSong: SongIdentity?, target: SongIdentity, token: LyricsLookupCancellationToken,
        ) = service.fetchLyricsBySpotifyTrackId(id, mediaSong, target, token)

        override fun searchWordRecordings(
            source: ManualWordSource, query: SongIdentity, page: Int, keyword: String, token: LyricsLookupCancellationToken,
        ) = service.searchWordRecordings(source, query, page, keyword, token)

        override fun loadWordRecordingDetails(recording: ManualWordRecording, token: LyricsLookupCancellationToken) =
            service.loadWordRecordingDetails(recording, token)

        override fun loadWordOption(option: ManualWordOption, token: LyricsLookupCancellationToken) =
            service.loadWordOption(option, token)

        override fun protectedRevision(target: SongIdentity) = service.protectedRevision(target)

        override fun apply(
            target: SongIdentity, result: LyricsProviderResult, token: LyricsLookupCancellationToken, approvedRevision: String?,
        ) = service.apply(target, result, token, approvedRevision)
    }
}

class LyricsSearchActivity : AppCompatActivity() {
    internal val interactionUi = InteractionUiRegistry()
    private lateinit var session: LyricsSearchSession
    private val palette by lazy { AirLyricsTheme.palette(ThemeSettingsStore.isDark(this),ThemeSettingsStore.getAccent(this)) }
    private lateinit var titleInput: TextInputEditText
    private lateinit var artistInput: TextInputEditText
    private lateinit var albumInput: TextInputEditText
    private lateinit var albumField: TextInputLayout
    private lateinit var albumSlot: FrameLayout
    private lateinit var albumReveal: LyricsSearchReveal
    private lateinit var form: LinearLayout
    private lateinit var results: LyricsSourcePages
    private lateinit var appBar: AppBarLayout
    private val appBarBehavior = object : AppBarLayout.Behavior() {
        override fun setTopAndBottomOffset(offset: Int): Boolean =
            super.setTopAndBottomOffset(if (inPreview) 0 else offset)
    }
    private lateinit var header: LinearLayout
    private lateinit var queryScroll: NestedScrollView
    private lateinit var previewPanel: LyricsSearchPreviewPanel
    private lateinit var backButton: LyricsSearchBackButton
    private lateinit var paneMotion: LyricsSearchPaneMotion
    private var pendingSourceFocus = false
    private lateinit var sourcesButton: MaterialButton
    private lateinit var headingTitle: TextView
    private lateinit var headingScroll: HorizontalScrollView
    private lateinit var previewDetails: TextView
    private lateinit var previewLoadingLabel: TextView
    private var pendingPreviewLoad: PendingPreviewLoad? = null
    private val revealPreviewLoading = Runnable(::revealPreviewLoadingIfReady)
    private lateinit var previewRetry: MaterialButton
    private lateinit var preview: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var targetText: TextView
    private lateinit var feedback: TextView
    private lateinit var feedbackReveal: LyricsSearchReveal
    private lateinit var applyLoadingReveal: LyricsSearchReveal
    private lateinit var switchButton: MaterialButton
    private lateinit var searchButton: MaterialButton
    private val queryFields = mutableMapOf<SearchQueryField,TextInputLayout>()
    private val resetVisible = mutableMapOf<SearchQueryField,Boolean>()
    private lateinit var applyButton: MaterialButton
    private var updating=false
    private var shownResults: Map<LyricsSearchSource,SourceResults>?=null
    private var shownPreview: SearchPreview?=null
    private var copyFailure: TextView? = null
    private var shownMore: Boolean?=null
    private var shownApplying: Boolean? = null
    private var shownFeedback: String?=null
    private var inPreview=false
    private var pendingPreviewTrigger: PreviewTrigger? = null
    private var previewTrigger: PreviewTrigger? = null
    private var previewReturnInput = SearchPreviewInput.TOUCH

    private data class PendingPreviewLoad(val candidate: LyricsCandidate, val showAfter: Long)

    private data class PreviewTrigger(
        val key: SearchPreviewRowKey,
        val optionKey: String? = null,
        val input: SearchPreviewInput = SearchPreviewInput.TOUCH,
        val inputFocused: Boolean = false,
    ) {
        fun matches(candidate: LyricsCandidate, state: LyricsSearchState): Boolean {
            if (key == candidate.previewKey) return true
            val version = candidate.wordVersion ?: return false
            return key.source == candidate.source && optionKey != null &&
                state.results[key.source]?.wordDetail?.options?.get(optionKey)?.version?.key == version.key
        }
    }
    private var currentSong: SongIdentity?=null
    private var currentSpotifyTrackId: String?=null
    private var confirmation: Dialog? = null
    private var confirmationRevision: String?=null
    private var missingSourcesDialog: MissingSourcesDialog?=null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial=readTarget(savedInstanceState ?: intent.extras) ?: run { finish(); return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_OPEN,
                R.anim.lyrics_search_open_enter,
                R.anim.lyrics_search_open_exit,
            )
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.lyrics_search_close_enter,
                R.anim.lyrics_search_close_exit,
            )
        }
        val app = applicationContext
        val dependencies = dependenciesFactory?.invoke(app)
        session = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return LyricsSearchSession(
                        target = initial,
                        sources = LyricsSettingsStore.getLyricsSearchSources(app).toSet(),
                        access = dependencies?.access ?: manualSearchAccess(app),
                        io = dependencies?.io ?: Dispatchers.IO,
                        initialSpotifyTrackId = (savedInstanceState ?: intent.extras)?.getString("search.spotifyId"),
                        computation = dependencies?.computation ?: Dispatchers.Default,
                    ) as T
                }
            },
        )[LyricsSearchSession::class.java]
        supportFragmentManager.setFragmentResultListener(LyricsSourcesSheet.RESULT,this) { _,result ->
            val selected=result.getStringArrayList(LyricsSourcesSheet.KEYS).orEmpty()
                .mapNotNull(LyricsSearchSource::fromKeyOrNull)
                .filter { it in LyricsSearchSource.onlineSources }.toSet()
            if(selected.isNotEmpty()) {
                session.setSources(selected)
            }
        }
        supportFragmentManager.setFragmentResultListener(SpotifyIdSearchDialog.RESULT,this) { _,result ->
            result.getString(SpotifyIdSearchDialog.ID)?.let {
                pendingSourceFocus=true
                session.searchSpotifyId(it)
            }
        }
        supportFragmentManager.setFragmentResultListener(WordLyricsSearchDialog.RESULT,this) { _,result ->
            val state=session.state.value
            if(result.getString(WordLyricsSearchDialog.TARGET)==state.target.storageKey()) {
                val query=SongIdentity(
                    result.getString(WordLyricsSearchDialog.TITLE).orEmpty(),
                    result.getString(WordLyricsSearchDialog.ARTIST).orEmpty(),
                    result.getString(WordLyricsSearchDialog.ALBUM).orEmpty(),
                    result.getLong(WordLyricsSearchDialog.DURATION),
                )
                pendingSourceFocus=true
                session.searchWordLyrics(query)
            }
        }
        val initialScroll = if (session.state.value.previewCandidate != null) session.previewScroll else session.resultsScroll
        buildUi(dependencies?.diffExecutor)
        render(session.state.value)
        scroll.post {
            if (session.state.value.previewCandidate != null) scroll.scrollTo(0, initialScroll)
            else if (session.state.value.results.isNotEmpty()) appBar.setExpanded(initialScroll == 0, false)
        }
        onBackPressedDispatcher.addCallback(
            this,
            object:OnBackPressedCallback(true) {
                override fun handleOnBackStarted(backEvent: BackEventCompat) {
                    val state = session.state.value
                    if (!state.applying && state.previewCandidate != null && !imeVisible()) paneMotion.beginBack()
                }

                override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                    paneMotion.updateBack(backEvent.progress)
                }

                override fun handleOnBackCancelled() = paneMotion.cancelBack()

                override fun handleOnBackPressed() = navigateBack()
            },
        )
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { session.state.collect(::render) }
                launch {
                    while (true) {
                        val media=CurrentMediaReader.readSelectedCurrentMedia(
                            this@LyricsSearchActivity,
                            MediaSourceStore.getSelectedPackage(this@LyricsSearchActivity),
                        )
                        currentSong=media?.toSongIdentity()
                        currentSpotifyTrackId=media?.spotifyTrackId
                        renderTarget(session.state.value)
                        delay(1.seconds)
                    }
                }
            }
        }
    }

    internal fun sourceCapsule(): MaterialButton? = if (::sourcesButton.isInitialized) sourcesButton else null

    private fun showSources() {
        if (session.state.value.applying || supportFragmentManager.isStateSaved ||
            supportFragmentManager.findFragmentByTag(LyricsSourcesSheet.TAG) != null) return
        currentFocus?.clearFocus()
        WindowCompat.getInsetsController(window,window.decorView).hide(WindowInsetsCompat.Type.ime())
        // showNow reserves the fragment identity before a second tap can enqueue another window.
        LyricsSourcesSheet.create(session.state.value.sources,session.sourceOrder)
            .showNow(supportFragmentManager,LyricsSourcesSheet.TAG)
    }

    private fun imeVisible() =
        ViewCompat.getRootWindowInsets(window.decorView)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    private fun openPreview(candidate: LyricsCandidate, anchor: SearchPreviewAnchor, input: SearchPreviewInput) {
        pendingPreviewTrigger = if (candidate.recording != null) null else PreviewTrigger(
            candidate.previewKey,
            candidate.wordOption?.key,
            input,
            inputFocused = anchor.row.hasFocus() || input == SearchPreviewInput.KEYBOARD,
        )
        session.preview(candidate)
    }

    private fun navigateBack(input: SearchPreviewInput = SearchPreviewInput.TOUCH) {
        val state = session.state.value
        if (state.applying) {
            paneMotion.cancelBack()
            return
        }
        if (imeVisible()) {
            paneMotion.cancelBack()
            WindowCompat.getInsetsController(window,window.decorView).hide(WindowInsetsCompat.Type.ime())
            currentFocus?.clearFocus()
            return
        }
        if (state.previewCandidate != null || state.preview != null || state.previewLoading) {
            previewReturnInput = input
            session.backToResults()
        } else if (state.results[LyricsSearchSource.NETEASE]?.wordDetail!=null) {
            pendingPreviewTrigger = null
            session.backToWordRecordings()
        } else if (state.results.isNotEmpty() && (pendingSourceFocus || session.resultsScroll > 0 || appBar.top < 0)) {
            pendingSourceFocus=false
            appBar.setExpanded(true,ValueAnimator.areAnimatorsEnabled())
        } else {
            finish()
        }
    }

    private fun buildUi(diffExecutor: Executor?) {
        WindowCompat.setDecorFitsSystemWindows(window,false)
        WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars=!ThemeSettingsStore.isDark(this@LyricsSearchActivity)
            isAppearanceLightNavigationBars=isAppearanceLightStatusBars
        }
        val panel=LyricsSearchSceneLayout(this).apply {
            setPadding(dp(20),0,dp(20),0)
            setBackgroundColor(palette.background)
        }
        appBar=AppBarLayout(this).apply {
            setBackgroundColor(palette.background)
            elevation=0f
            stateListAnimator=null
        }
        header=column().apply { setPadding(0,dp(12),0,0) }
        appBar.addView(
            header,AppBarLayout.LayoutParams(-1,-2).apply {
                scrollFlags=AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
            },
        )
        panel.addView(
            appBar,CoordinatorLayout.LayoutParams(-1,-2).apply {
                behavior = appBarBehavior
            },
        )
        queryScroll=NestedScrollView(this).apply {
            applyAirScrollbar(palette)
            isFillViewport=true
            isNestedScrollingEnabled=false
            visibility=View.GONE
        }
        panel.addView(queryScroll,CoordinatorLayout.LayoutParams(-1,-1))
        appBar.addOnOffsetChangedListener { _,offset ->
            if(!inPreview && session.state.value.results.isNotEmpty()) session.resultsScroll=-offset
        }
        val panelParams = FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)
        val root=object: FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                val width = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
                val height = MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom
                val wide = width >= dp(840)
                panelParams.width = if (wide) dp(760) else LayoutParams.MATCH_PARENT
                panelParams.height = if (wide && height >= dp(480)) (height * 0.9f).toInt() else LayoutParams.MATCH_PARENT
                super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            }
        }.apply {
            setBackgroundColor(palette.surface)
            addView(panel, panelParams)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v,insets ->
            val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            insets
        }
        backButton=LyricsSearchBackButton(this).apply {
            setImageResource(R.drawable.ic_air_arrow_back)
            imageTintList = ColorStateList.valueOf(palette.accent)
            background = null
            contentDescription = getString(R.string.ui_back)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { navigateBack(input) }
        }
        headingTitle=text(getString(R.string.search_lyrics),22f).apply {
            setTypeface(typeface,Typeface.BOLD)
            setSingleLine()
        }
        headingScroll=HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled=false
            isHorizontalFadingEdgeEnabled=true
            setFadingEdgeLength(dp(16))
            addView(headingTitle,FrameLayout.LayoutParams(-2,-2))
        }
        sourcesButton=button(R.string.search_sources) { showSources() }.apply {
            insetTop=0
            insetBottom=0
            minWidth=dp(48)
            minimumHeight=dp(48)
            shapeAppearanceModel=shapeAppearanceModel.toBuilder()
                .setAllCornerSizes(com.google.android.material.shape.RelativeCornerSize(0.5f)).build()
            textSize=14f
            setPadding(dp(14),dp(8),dp(14),dp(8))
        }
        header.addView(LyricsSearchHeading(this,backButton,headingScroll,sourcesButton))
        targetText=text("")
        header.addView(targetText)
        switchButton=button(R.string.search_switch_target) { currentSong?.let { session.switchTarget(it,currentSpotifyTrackId) } }
        header.addView(switchButton)
        form=column().apply { setPadding(0,0,0,dp(12)) }
        header.addView(form)
        titleInput=input(R.string.search_title,SearchQueryField.TITLE,R.string.search_restore_title).also { form.addView(it.second) }.first
        artistInput=input(R.string.search_artist,SearchQueryField.ARTIST,R.string.search_restore_artist).also { form.addView(it.second) }.first
        form.addView(
            textAction(R.string.search_more) { session.toggleMore() }.apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2)
            },
        )
        val album=input(R.string.search_album,SearchQueryField.ALBUM,R.string.search_restore_album);albumInput=album.first;albumField=album.second
        albumSlot=FrameLayout(this).apply {
            addView(albumField,FrameLayout.LayoutParams(-1,-2))
        }
        form.addView(albumSlot,LinearLayout.LayoutParams(-1,0))
        albumReveal=LyricsSearchReveal(albumSlot,albumField,dp(8),280,dp(6).toFloat(),0.52f)
        searchButton=button(R.string.search_regular_search) {
            if(session.state.value.sources.isEmpty()) {
                showMissingSourcesDialog()
            } else {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(titleInput.windowToken,0)
                titleInput.clearFocus();artistInput.clearFocus();albumInput.clearFocus()
                pendingSourceFocus=true
                session.search()
                appBar.post { focusSourcesIfReady() }
            }
        }.apply {
            setIconResource(R.drawable.ic_air_search)
            styleAirTonalButton(AirTonalButtonTone.PRIMARY)
        }
        form.addView(searchButton)
        val watcher=object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {
                if(!updating) session.editQuery(titleInput.text.toString(),artistInput.text.toString(),albumInput.text.toString())
            }
            override fun afterTextChanged(s:Editable?) {}
        }
        listOf(titleInput,artistInput,albumInput).forEach {
            it.addTextChangedListener(watcher)
            it.setOnEditorActionListener { _,action,_ -> if(action==EditorInfo.IME_ACTION_SEARCH) { searchButton.performClick();true } else false }
        }
        feedback=text("").apply { accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val feedbackSlot=FrameLayout(this).apply { addView(feedback,FrameLayout.LayoutParams(-1,-2)) }
        header.addView(feedbackSlot,LinearLayout.LayoutParams(-1,0))
        // Motion Prompt #159 · MIT License (c) 2026 Shohei Ohtaki · https://showheyohtaki.github.io/motion-prompt/#159
        feedbackReveal=LyricsSearchReveal(feedbackSlot,feedback,0,150,dp(5).toFloat(),0.1f)
        val applyLoading = LyricsLoadingView(this, palette)
        val applyLoadingSlot = FrameLayout(this).apply { addView(applyLoading, FrameLayout.LayoutParams(-1, -2)) }
        header.addView(applyLoadingSlot, LinearLayout.LayoutParams(-1, 0))
        applyLoadingReveal = LyricsSearchReveal(applyLoadingSlot, applyLoading, 0, 150, dp(4).toFloat(), 0f)
        results = LyricsSourcePages(
            this, palette, session, ::errorText, ::showSpotifyIdSearch, ::showWordLyricsSearch, diffExecutor, ::openPreview,
        )
        panel.addView(
            results,CoordinatorLayout.LayoutParams(-1,-1).apply {
                behavior=AppBarLayout.ScrollingViewBehavior()
            },
        )
        previewPanel=LyricsSearchPreviewPanel(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(0,0,0,dp(12))
            setBackgroundColor(palette.background)
        }
        panel.addView(
            previewPanel,CoordinatorLayout.LayoutParams(-1,-1).apply {
                behavior=AppBarLayout.ScrollingViewBehavior()
            },
        )
        scroll=ScrollView(this).apply {
            applyAirScrollbar(palette)
            isFillViewport=true
        }
        val previewContent = column()
        previewDetails = text("", 15f).apply { setTextColor(palette.textMuted) }
        previewContent.addView(previewDetails)
        preview = column()
        previewLoadingLabel = LyricsLoadingView(this, palette).apply {
            visibility = View.INVISIBLE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        previewContent.addView(
            FrameLayout(this).apply {
                addView(preview, FrameLayout.LayoutParams(-1, -2))
                addView(previewLoadingLabel, FrameLayout.LayoutParams(-1, -2))
            },
        )
        scroll.addView(previewContent)
        previewPanel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        previewRetry=textAction(R.string.search_retry) {
            session.state.value.previewCandidate?.let(session::preview)
        }
        previewPanel.addView(previewRetry)
        applyButton=button(R.string.search_apply_current) { session.apply() }.apply {
            styleAirTonalButton(AirTonalButtonTone.PRIMARY)
        }
        previewPanel.addView(applyButton)
        scroll.setOnScrollChangeListener { _,_,y,_,_ -> if(inPreview) session.previewScroll=y }
        paneMotion=LyricsSearchPaneMotion(panel,results,previewPanel,headingTitle,palette.background,::settlePreview)
        panel.paneMotion = paneMotion
        setContentView(root)
    }

    private fun settlePreview(visible: Boolean) {
        val trigger = previewTrigger
        if (visible) {
            revealPreviewLoadingIfReady()
            if (trigger?.inputFocused == true && currentFocus?.isShown != true) backButton.requestFocus()
        } else {
            preview.animate().cancel()
            preview.alpha=1f
            preview.translationY=0f
            preview.removeAllViews()
            shownPreview=null
            previewRetry.visibility=View.GONE
            previewTrigger = null
            if (trigger?.inputFocused == true) results.previewAnchor(trigger.key)?.row?.requestFocus()
        }
    }

    private fun updatePreviewLoading(candidate: LyricsCandidate?) {
        if (pendingPreviewLoad?.candidate != candidate) {
            previewLoadingLabel.removeCallbacks(revealPreviewLoading)
            previewLoadingLabel.animate().cancel()
            previewLoadingLabel.visibility = View.INVISIBLE
            pendingPreviewLoad = candidate?.let {
                PendingPreviewLoad(it, SystemClock.uptimeMillis() + PREVIEW_LOADING_DELAY_MS)
            }
            if (pendingPreviewLoad != null) {
                previewLoadingLabel.postDelayed(revealPreviewLoading, PREVIEW_LOADING_DELAY_MS)
            }
        }
        revealPreviewLoadingIfReady()
    }

    private fun revealPreviewLoadingIfReady() {
        val pending = pendingPreviewLoad ?: return
        if (SystemClock.uptimeMillis() < pending.showAfter || paneMotion.isMoving ||
            previewLoadingLabel.isVisible || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        val state = session.state.value
        if (!state.previewLoading || state.previewCandidate != pending.candidate) return

        val fade = ValueAnimator.areAnimatorsEnabled()
        previewLoadingLabel.alpha = if (fade) 0f else 1f
        previewLoadingLabel.visibility = View.VISIBLE
        if (fade) previewLoadingLabel.animate().alpha(1f).setDuration(PREVIEW_LOADING_FADE_MS).start()
    }

    private fun render(state:LyricsSearchState) {
        if(state.saved) { finish();return }
        val candidate = state.previewCandidate
        val showPreview = candidate != null
        val changed = inPreview != showPreview
        if (changed || shownPreview != state.preview) clearCopyFailure()
        val title = candidate?.song?.title?.ifBlank { getString(R.string.search_spotify_track) } ?: getString(R.string.search_lyrics)
        if (changed) {
            if (candidate != null) {
                val trigger = pendingPreviewTrigger?.takeIf { it.matches(candidate, state) } ?: PreviewTrigger(candidate.previewKey)
                pendingPreviewTrigger = null
                paneMotion.prepareOpen(results.previewAnchor(trigger.key), title, trigger.input, trigger.key == previewTrigger?.key)
                previewTrigger = trigger
                results.capturePositions()
            } else {
                paneMotion.prepareReturn(previewReturnInput)
                previewReturnInput = SearchPreviewInput.TOUCH
            }
        }
        inPreview = showPreview
        updating=true
        listOf(titleInput to state.query.title,artistInput to state.query.artist,albumInput to state.query.album).forEach { (view,value) ->
            if(view.text.toString()!=value) {
                view.setText(value)
                view.setSelection(value.length)
            }
            view.isEnabled=!state.applying
        }
        val sourceCount = state.sources.size
        sourcesButton.text = getString(R.string.search_sources_count, sourceCount)
        sourcesButton.isEnabled=!state.applying
        sourcesButton.visibility=if(state.previewCandidate==null) View.VISIBLE else View.GONE
        ViewCompat.setStateDescription(
            sourcesButton,
            resources.getQuantityString(R.plurals.search_sources_selection_count, sourceCount, sourceCount),
        )
        updating=false
        if(shownMore!=state.moreConditions) {
            if(!state.moreConditions && albumInput.hasFocus()) albumInput.clearFocus()
            albumReveal.setExpanded(state.moreConditions,shownMore!=null && !showPreview)
            shownMore=state.moreConditions
        }
        form.visibility=if(!showPreview) View.VISIBLE else View.GONE
        renderResetIcons(state)
        // Selected source pages provide nested scrolling even before the first query.
        // With no sources, bound the form to the viewport so keyboard input remains reachable.
        val queryOnly=!showPreview && state.sources.isEmpty()
        val headerParent=if(queryOnly) queryScroll else appBar
        if(header.parent !== headerParent) {
            (header.parent as? ViewGroup)?.removeView(header)
            if(queryOnly) {
                queryScroll.addView(header,FrameLayout.LayoutParams(-1,-2))
                session.resultsScroll=0
                pendingSourceFocus=false
            } else {
                appBar.addView(header,AppBarLayout.LayoutParams(-1,-2))
            }
            appBar.setExpanded(true,false)
        }
        queryScroll.visibility=if(queryOnly) View.VISIBLE else View.GONE
        appBar.visibility=if(queryOnly) View.GONE else View.VISIBLE
        val headerParams=header.layoutParams as? AppBarLayout.LayoutParams
        val flags=if(showPreview) 0 else AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL
        if(headerParams!=null && headerParams.scrollFlags!=flags) {
            headerParams.scrollFlags=flags
            header.layoutParams=headerParams
        }
        if (changed) {
            if (showPreview) {
                // Clear the results offset before the fixed preview header and its contents are laid out.
                appBarBehavior.topAndBottomOffset = 0
                scroll.post { scroll.scrollTo(0, session.previewScroll) }
            }
            appBar.setExpanded(showPreview || (session.resultsScroll <= 0), false)
        }
        if(headingTitle.text.toString()!=title) {
            headingTitle.text=title
            headingScroll.scrollTo(0,0)
        }
        previewDetails.text=state.previewCandidate?.let { candidateDetails(it) }.orEmpty()
        previewRetry.visibility=if(showPreview && !state.previewLoading && state.preview==null) View.VISIBLE else View.GONE
        searchButton.isEnabled=!state.applying && listOf(state.query.title,state.query.artist,state.query.album).any { it.isNotBlank() }
        applyButton.isEnabled=state.canApply
        val busy=state.applying || state.previewLoading
        val animateStatus = !changed && !paneMotion.isMoving
        applyLoadingReveal.setExpanded(state.applying, shownApplying != null && animateStatus)
        shownApplying = state.applying
        val message=when {
            busy -> ""
            state.error!=null -> errorText(state.error)
            showPreview && state.preview==null -> getString(unavailableMessage(state.previewUnavailableReason))
            else -> ""
        }
        val messageChanged=shownFeedback!=message
        if(messageChanged && message.isNotEmpty()) {
            if(shownFeedback!=null) feedbackReveal.prepareAnnouncement()
            feedback.text=message
            feedbackReveal.contentChanged()
        }
        feedbackReveal.setExpanded(message.isNotEmpty(), shownFeedback != null && animateStatus)
        shownFeedback=message
        renderTarget(state)
        val hadRenderedResults=shownResults!=null
        val hadResults=shownResults?.isNotEmpty()==true
        val displayed=state.sources.associateWith { state.results[it] ?: SourceResults(searched=false) }
        if(shownResults!=displayed) { shownResults=displayed;results.render(displayed) }
        if(pendingSourceFocus) appBar.post { focusSourcesIfReady() }
        if(showPreview && shownPreview!=state.preview) {
            shownPreview=state.preview
            preview.animate().cancel()
            preview.alpha=1f
            preview.translationY=0f
            preview.removeAllViews()
            state.preview?.takeIf { it.lyrics.hasUsableLyrics() }?.let { p ->
                val heading = getString(
                    when (p.lyrics.precision) {
                        LyricsPrecision.TEXT -> R.string.ui_untimed_lyrics
                        LyricsPrecision.LINE -> R.string.search_line_lyrics
                        LyricsPrecision.WORD -> R.string.search_word_lyrics
                    },
                )
                val content = when (p.lyrics.precision) {
                    LyricsPrecision.TEXT -> p.lyrics.untimedLyrics!!.text
                    LyricsPrecision.LINE -> p.lyrics.lineLrc
                    LyricsPrecision.WORD -> com.andsi.airlyrics.lyrics.parser.WordByWordLrcParser
                        .wordByWordLinesToWordByWordLrc(p.lyrics.wordByWordLines)
                }
                preview.addView(previewHeading(heading, R.string.search_copy_lyrics, content))
                if (p.lyrics.isUntimed) preview.addView(
                    text(getString(R.string.search_untimed_notice)).apply {
                        setTextColor(palette.textMuted)
                    },
                )
                val attribution = lyricsAttribution(p.lyrics.unisonOrigin, p.lyrics.access) { localizedUnisonAttributionTitle() }
                if (attribution != null) {
                    preview.addView(
                        text("").apply {
                            text = attribution.displayText()
                            movementMethod = LinkMovementMethod.getInstance()
                        },
                    )
                }
                preview.addView(text(content).apply { setTextIsSelectable(true) })
                (p.lyrics.untimedLyrics?.translatedText ?: p.lyrics.translatedLrc)
                    ?.takeIf { it.isNotBlank() }?.let { translation ->
                        preview.addView(
                            previewHeading(
                                getString(R.string.search_translation), R.string.search_copy_translation, translation,
                            ),
                        )
                        preview.addView(text(translation).apply { setTextIsSelectable(true) })
                    }
                if(!changed && !paneMotion.isMoving && preview.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) {
                    preview.alpha=0f
                    preview.translationY=dp(7).toFloat()
                    preview.animate().alpha(1f).translationY(0f).setDuration(185)
                        .setInterpolator(EntranceMotion.ease).start()
                }
            }
        }
        if (showPreview) ViewCompat.setAccessibilityPaneTitle(previewPanel, title)
        paneMotion.show(
            showPreview, state.sources.isNotEmpty(), previewTrigger?.key?.let { key ->
                { results.previewAnchor(key) }
            },
        )
        updatePreviewLoading(candidate.takeIf { state.previewLoading })
        if(hadRenderedResults && !hadResults && state.results.isNotEmpty() && !showPreview &&
            results.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) {
            results.alpha=0f
            results.translationY=dp(8).toFloat()
            results.animate().alpha(1f).translationY(0f).setDuration(180)
                .setInterpolator(EntranceMotion.ease).start()
        }
        val revision = state.confirmationRevision
        if (revision != confirmationRevision) {
            if (revision == null) confirmation?.dismiss() else confirmation?.dismissAirDialogImmediately()
            confirmationRevision = revision
            confirmation = revision?.let { pendingRevision ->
                showAirConfirmDialog(
                    interactionUi = interactionUi,
                    palette = palette,
                    dark = ThemeSettingsStore.isDark(this),
                    title = getString(R.string.search_apply),
                    message = getString(R.string.search_replace_local),
                    positiveText = getString(R.string.search_apply),
                    onNegative = {
                        if (session.state.value.confirmationRevision == pendingRevision) session.dismissConfirmation()
                    },
                    onPositive = {
                        if (session.state.value.confirmationRevision == pendingRevision) session.apply(pendingRevision)
                    },
                )
            }
        }
    }
    internal fun onSourcesPickerDismissed() {
        if (::appBar.isInitialized) appBar.post { focusSourcesIfReady() }
    }

    private fun focusSourcesIfReady() {
        if ((supportFragmentManager.findFragmentByTag(LyricsSourcesSheet.TAG) as? LyricsSourcesSheet)
                ?.dialog?.isShowing == true) return
        if(!pendingSourceFocus || inPreview || session.state.value.results.isEmpty()) return
        pendingSourceFocus=false
        appBar.setExpanded(false,ValueAnimator.areAnimatorsEnabled())
    }

    private fun showSpotifyIdSearch() {
        if (supportFragmentManager.findFragmentByTag(SpotifyIdSearchDialog.TAG) != null) return
        SpotifyIdSearchDialog.create(session.state.value.results[LyricsSearchSource.SPICY]?.spotifyId)
            .show(supportFragmentManager,SpotifyIdSearchDialog.TAG)
    }

    private fun showWordLyricsSearch() {
        if(supportFragmentManager.findFragmentByTag(WordLyricsSearchDialog.TAG)!=null) return
        val state=session.state.value
        val query=state.results[LyricsSearchSource.NETEASE]?.wordQuery ?: state.query
        WordLyricsSearchDialog.create(query,state.target.storageKey())
            .show(supportFragmentManager,WordLyricsSearchDialog.TAG)
    }

    private fun showMissingSourcesDialog() {
        if(missingSourcesDialog?.isShowing==true) return
        missingSourcesDialog=MissingSourcesDialog(
            this,palette,ThemeSettingsStore.isDark(this),interactionUi.maxShowingDimAmount(),
        ).apply {
            setOnDismissListener {
                interactionUi.forget(this)
                if(missingSourcesDialog===this) missingSourcesDialog=null
            }
            interactionUi.register(this, ::dismissImmediately)
            show()
            interactionUi.recede(this@LyricsSearchActivity.findViewById(android.R.id.content))
        }
    }

    private fun renderTarget(state:LyricsSearchState) {
        val changed=currentSong?.let { !it.matchesTitleArtistAndDurationIfKnown(state.target) }==true
        targetText.text = listOfNotNull(
            listOf(state.target.title, state.target.artist).filter { it.isNotBlank() }.joinToString(" · "),
            getString(R.string.search_previous_song).takeIf { changed },
        ).joinToString("\n")
        val showPreview=state.previewCandidate!=null
        targetText.visibility=if(showPreview) View.GONE else View.VISIBLE
        switchButton.visibility=if(changed && !showPreview) View.VISIBLE else View.GONE
        switchButton.isEnabled=!state.applying
    }
    private fun candidateDetails(candidate:LyricsCandidate,provider:String=candidate.providerKey):String {
        val song=candidate.song
        val duration=if(song.durationMs>0) String.format(Locale.ROOT,"%d:%02d",song.durationMs/60000,song.durationMs/1000%60) else ""
        val album=song.album.takeUnless { it.trim().equals(song.title.trim(),ignoreCase=true) }.orEmpty()
        return listOf(
            listOf(song.artist,album).filter { it.isNotBlank() }.joinToString(" · "),
            listOfNotNull(
                duration,localizedLyricsProviderName(provider),
                candidate.id.takeIf { candidate.spotifyIdMatch },
            ).filter { it.isNotBlank() }.joinToString(" · "),
        ).filter { it.isNotBlank() }.joinToString("\n")
    }
    private fun unavailableMessage(reason:LyricsUnavailableReason?)=when(reason) {
        LyricsUnavailableReason.SOURCE_EMPTY -> R.string.search_source_empty
        LyricsUnavailableReason.INSTRUMENTAL -> R.string.search_no_content
        LyricsUnavailableReason.NO_TIMELINE -> R.string.search_no_timeline
        LyricsUnavailableReason.UNSUPPORTED_FORMAT -> R.string.search_unsupported_format
        LyricsUnavailableReason.NO_USABLE_LINES -> R.string.search_no_usable_lines
        LyricsUnavailableReason.UNKNOWN,null -> R.string.search_no_content
    }
    private fun errorText(error:Throwable)=if(error is LyricsLookupException) localizedLyricsLookupMessage(error) else getString(R.string.search_failed)
    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun text(value:String,size:Float=15f)=TextView(this).apply {
        text=value;textSize=size;setTextColor(palette.textStrong);setPadding(0,dp(8),0,dp(8))
    }
    private fun clearCopyFailure() {
        copyFailure?.isVisible = false
        copyFailure = null
    }

    private fun previewHeading(title: String, copyLabel: Int, lyrics: String): View {
        val headingColor = ColorUtils.blendARGB(palette.accent, palette.textStrong, 0.45f)
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                text(title, 17f).apply {
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(headingColor)
                    setPaddingRelative(0, dp(6), dp(8), dp(6))
                    ViewCompat.setAccessibilityHeading(this, true)
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
        }
        val failure = text(getString(R.string.search_copy_failed), AirUiTokens.TextSize.BodySmall).apply {
            setTextColor(palette.textMuted)
            setPadding(0, 0, 0, dp(AirUiTokens.Space.Sm))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        val copy = LyricsPreviewCopyButton(this, copyLabel, headingColor, palette.accent)
        copy.setOnClickListener {
            clearCopyFailure()
            if (copyPreviewLyrics(title, lyrics)) {
                copy.showCopied()
            } else {
                copyFailure = failure
                failure.isVisible = true
                failure.doOnLayout {
                    if (copyFailure === failure) {
                        failure.requestRectangleOnScreen(Rect(0, 0, failure.width, failure.height), true)
                    }
                }
            }
        }
        val size = dp(AirUiTokens.Layout.IconTouchSize)
        row.addView(copy, LinearLayout.LayoutParams(size, size))

        return column().apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
            addView(row, LinearLayout.LayoutParams(-1, -2))
            addView(failure, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun copyPreviewLyrics(title: String, lyrics: String): Boolean = try {
        val clipboard = getSystemService(ClipboardManager::class.java)
        @Suppress("UsePropertyAccessSyntax")
        clipboard?.setPrimaryClip(ClipData.newPlainText(title, lyrics))
        clipboard != null
    } catch (_: RuntimeException) {
        false
    }
    private fun input(label:Int,queryField:SearchQueryField,resetLabel:Int):Pair<TextInputEditText,TextInputLayout> {
        val edit = CaretTextInputEditText(this).apply {
            setSingleLine()
            setTextColor(palette.textStrong)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(dp(12), dp(26), dp(12), dp(10))
            minimumHeight = dp(64)
        }
        val field=TextInputLayout(this).apply {
            hint=getString(label);boxBackgroundMode=TextInputLayout.BOX_BACKGROUND_FILLED
            boxBackgroundColor=palette.background
            defaultHintTextColor=ColorStateList.valueOf(palette.textMuted)
            addView(edit);layoutParams=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) }
            endIconMode=TextInputLayout.END_ICON_CUSTOM
            setEndIconDrawable(R.drawable.ic_air_reset)
            setEndIconTintList(ColorStateList.valueOf(ColorUtils.blendARGB(palette.accent,palette.textStrong,0.35f)))
            setEndIconContentDescription(resetLabel)
            isEndIconCheckable=false
            setEndIconOnClickListener { session.restoreQuery(queryField) }
            isEndIconVisible=false
        }
        queryFields[queryField]=field
        return edit to field
    }
    private fun renderResetIcons(state:LyricsSearchState) {
        queryFields.forEach { (key,field) ->
            val changed=key.value(state.query)!=key.value(state.target)
            val icon=field.findViewById<View>(com.google.android.material.R.id.text_input_end_icon)
            icon.isEnabled=!state.applying && changed
            if(resetVisible[key]!=changed) {
                val wasVisible=resetVisible[key]
                resetVisible[key]=changed
                icon.animate().cancel()
                icon.animate().withEndAction(null)
                val animate=wasVisible!=null && field.isLaidOut && field.isShown && ValueAnimator.areAnimatorsEnabled()
                if(!animate) {
                    field.isEndIconVisible=changed
                    icon.alpha=1f
                    icon.scaleX=1f
                    icon.scaleY=1f
                    icon.rotation=0f
                } else if(changed) {
                    if(!field.isEndIconVisible) {
                        icon.alpha=0f
                        icon.scaleX=0.86f
                        icon.scaleY=0.86f
                        icon.rotation=-12f
                    }
                    field.isEndIconVisible=true
                    icon.animate().alpha(1f).scaleX(1f).scaleY(1f).rotation(0f)
                        .setInterpolator(OvershootInterpolator(1.1f)).setDuration(220).start()
                } else {
                    icon.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).rotation(8f)
                        .setInterpolator(AccelerateInterpolator()).setDuration(150)
                        .withEndAction {
                            if(resetVisible[key]==false) {
                                field.isEndIconVisible=false
                                icon.alpha=1f
                                icon.scaleX=1f
                                icon.scaleY=1f
                                icon.rotation=0f
                            }
                        }.start()
                }
            }
        }
    }
    private fun textAction(label:Int,action:()->Unit)=button(label,action).apply {
        styleAirTextButton()
        gravity=Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(4),0,dp(12),0)
    }
    private fun button(label:Int,action:()->Unit)=button(getString(label),action)
    private fun button(label:String,action:()->Unit)=MaterialButton(this).apply {
        text=label;isAllCaps=false;cornerRadius=dp(20);minHeight=dp(48)
        letterSpacing = 0f
        stateListAnimator = null
        elevation = 0f
        styleAirTonalButton()
        setOnClickListener { action() }
    }
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    override fun onSaveInstanceState(outState:Bundle) {
        if (::session.isInitialized) {
            writeTarget(outState,session.state.value.target)
            outState.putString("search.spotifyId",session.state.value.spotifyTrackId)
            if (!inPreview) results.capturePositions()
        }
        super.onSaveInstanceState(outState)
    }
    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.lyrics_search_close_enter, R.anim.lyrics_search_close_exit)
        }
    }

    override fun onDestroy() {
        interactionUi.destroy()
        if (::previewLoadingLabel.isInitialized) updatePreviewLoading(null)
        if(::paneMotion.isInitialized) paneMotion.finish()
        if(::albumReveal.isInitialized) albumReveal.finish()
        if(::feedbackReveal.isInitialized) feedbackReveal.finish()
        if (::applyLoadingReveal.isInitialized) applyLoadingReveal.finish()
        if(::results.isInitialized) results.dispose()
        super.onDestroy()
    }

    companion object {
        private const val PREVIEW_LOADING_DELAY_MS = 250L
        private const val PREVIEW_LOADING_FADE_MS = 120L

        @Volatile
        internal var dependenciesFactory: ((Context) -> LyricsSearchDependencies)? = null

        internal fun open(activity: Activity, target: SongIdentity, spotifyTrackId: String? = null) {
            if (target.title.isBlank()) return
            val extras = Bundle().apply {
                writeTarget(this, target)
                putString("search.spotifyId", spotifyTrackId)
            }
            activity.startActivity(Intent(activity, LyricsSearchActivity::class.java).putExtras(extras))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                activity.overridePendingTransition(R.anim.lyrics_search_open_enter, R.anim.lyrics_search_open_exit)
            }
        }
        private fun writeTarget(bundle:Bundle,target:SongIdentity) {
            bundle.putString("search.title",target.title);bundle.putString("search.artist",target.artist)
            bundle.putString("search.album",target.album);bundle.putLong("search.duration",target.durationMs)
        }
        private fun readTarget(bundle:Bundle?):SongIdentity? {
            val title=bundle?.getString("search.title")?.takeIf { it.isNotBlank() } ?: return null
            return SongIdentity(title,bundle.getString("search.artist").orEmpty(),bundle.getString("search.album").orEmpty(),bundle.getLong("search.duration"))
        }
    }
}
