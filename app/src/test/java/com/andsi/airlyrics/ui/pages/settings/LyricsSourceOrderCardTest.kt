package com.andsi.airlyrics.ui.pages.settings

import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.MusixmatchTranslation
import com.andsi.airlyrics.core.model.WordLyricsSource
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.i18n.localizedLyricsSourceCompactTitle
import com.andsi.airlyrics.i18n.localizedLyricsSourceTitle
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.settings.store.QuickFloatingStore
import com.andsi.airlyrics.ui.model.MainUiHost
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.android.controller.ActivityController
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class LyricsSourceOrderCardTest {
    private lateinit var context: Context
    private var activityController: ActivityController<MainActivity>? = null

    private var animationScale = 1f
    private fun setAnimationScale(scale: Float) {
        org.robolectric.util.ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java, "setDurationScale",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale),
        )
    }

    @Before
    fun setUp() {
        animationScale = ValueAnimator.getDurationScale()
        setAnimationScale(1f)
        context = ApplicationProvider.getApplicationContext()
        lyricsPreferences().edit().clear().commit()
        QuickFloatingStore.setDesiredVisible(context, false)
    }

    @After
    fun tearDown() {
        setAnimationScale(animationScale)
        activityController?.close()
        activityController = null
        lyricsPreferences().edit().clear().commit()
        QuickFloatingStore.setDesiredVisible(context, false)
    }

    @Test
    fun toggleOrderedSource_appendsNewSourceAtEnd() {
        assertEquals(
            listOf(LyricsSearchSource.NETEASE, LyricsSearchSource.LRCLIB),
            toggleOrderedLyricsSource(
                selectedSources = listOf(LyricsSearchSource.NETEASE),
                source = LyricsSearchSource.LRCLIB,
            ),
        )
    }

    @Test
    fun toggleOrderedSource_emptySelectionSelectsFirstSource() {
        assertEquals(
            listOf(LyricsSearchSource.LRCLIB),
            toggleOrderedLyricsSource(
                selectedSources = emptyList(),
                source = LyricsSearchSource.LRCLIB,
            ),
        )
    }

    @Test
    fun toggleOrderedSource_removesSourceAndPreservesRemainingOrder() {
        assertEquals(
            listOf(LyricsSearchSource.NETEASE, LyricsSearchSource.LRCLIB),
            toggleOrderedLyricsSource(
                selectedSources = listOf(
                    LyricsSearchSource.NETEASE,
                    LyricsSearchSource.MUSIXMATCH,
                    LyricsSearchSource.LRCLIB,
                ),
                source = LyricsSearchSource.MUSIXMATCH,
            ),
        )
    }

    @Test
    fun toggleOrderedSource_removesLastSelectedSource() {
        val selectedSources = listOf(LyricsSearchSource.LRCLIB)

        assertEquals(
            emptyList<LyricsSearchSource>(),
            toggleOrderedLyricsSource(
                selectedSources = selectedSources,
                source = LyricsSearchSource.LRCLIB,
            ),
        )
    }

    @Test
    fun toggleOrderedSource_reselectingMovesSourceToEnd() {
        val withoutFirst = toggleOrderedLyricsSource(
            selectedSources = listOf(
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
            ),
            source = LyricsSearchSource.NETEASE,
        )

        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.NETEASE,
            ),
            toggleOrderedLyricsSource(
                selectedSources = withoutFirst,
                source = LyricsSearchSource.NETEASE,
            ),
        )
    }

    @Test
    fun orderedSourceOptions_placesSelectedSourcesFirstAndKeepsCanonicalRemainder() {
        val options = listOf(
            LyricsSearchSource.NETEASE,
            LyricsSearchSource.MUSIXMATCH,
            LyricsSearchSource.LRCLIB,
        )

        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.MUSIXMATCH,
            ),
            orderedLyricsSourceOptions(
                selectedSources = listOf(LyricsSearchSource.LRCLIB),
                sourceOptions = options,
            ),
        )
        assertEquals(options, orderedLyricsSourceOptions(emptyList(), options))
    }

    @Test
    fun sourceCard_persistsPriorityAndMovesStableButtonsInDisplayOrder() {
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(LyricsSearchSource.NETEASE),
        )
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, false)
        val activity = launchActivity()
        val host = activity.graph.uiHost
        var card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        var sourceRow = card.requireSourceOrderRow()
        val originalButtons = LyricsSearchSource.onlineSources.associateWith { source ->
            card.requireSourceButton(source)
        }

        assertEquals(LyricsSearchSource.onlineSources, sourceRow.displayedSources())
        assertPriorityButton(originalButtons.getValue(LyricsSearchSource.NETEASE), host, 1)

        val lrclibButton = originalButtons.getValue(LyricsSearchSource.LRCLIB)
        assertFalse(lrclibButton.isSelected)
        assertEquals(
            host.getString(R.string.ui_lyrics_source_not_selected_state),
            ViewCompat.getStateDescription(lrclibButton),
        )
        lrclibButton.performClick()

        assertEquals(
            listOf(
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON,
            ),
            sourceRow.displayedSources(),
        )
        assertSame(lrclibButton, card.requireSourceButton(LyricsSearchSource.LRCLIB))
        assertPriorityButton(lrclibButton, host, 2)

        originalButtons.getValue(LyricsSearchSource.MUSIXMATCH).performClick()
        val allSources = listOf(
            LyricsSearchSource.NETEASE,
            LyricsSearchSource.LRCLIB,
            LyricsSearchSource.MUSIXMATCH,
        )
        assertEquals(allSources, LyricsSettingsStore.getLyricsSearchSources(context))
        assertEquals(allSources + listOf(LyricsSearchSource.SPICY, LyricsSearchSource.APPLE, LyricsSearchSource.UNISON), sourceRow.displayedSources())
        allSources.forEachIndexed { index, source ->
            assertPriorityButton(originalButtons.getValue(source), host, index + 1)
        }
        card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        sourceRow = card.requireSourceOrderRow()
        assertEquals(allSources + listOf(LyricsSearchSource.SPICY, LyricsSearchSource.APPLE, LyricsSearchSource.UNISON), sourceRow.displayedSources())
        allSources.forEachIndexed { index, source ->
            assertPriorityButton(card.requireSourceButton(source), host, index + 1)
        }

        val neteaseButton = card.requireSourceButton(LyricsSearchSource.NETEASE)
        neteaseButton.performClick()
        assertEquals(
            listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.MUSIXMATCH),
            LyricsSettingsStore.getLyricsSearchSources(context),
        )
        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON,
            ),
            sourceRow.displayedSources(),
        )
        assertSame(neteaseButton, card.requireSourceButton(LyricsSearchSource.NETEASE))
        assertFalse(neteaseButton.isSelected)
        assertPriorityButton(card.requireSourceButton(LyricsSearchSource.LRCLIB), host, 1)
        assertPriorityButton(card.requireSourceButton(LyricsSearchSource.MUSIXMATCH), host, 2)

        card.requireSourceButton(LyricsSearchSource.LRCLIB).performClick()
        assertEquals(
            listOf(
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON,
            ),
            sourceRow.displayedSources(),
        )
        val soleSelectedButton = card.requireSourceButton(LyricsSearchSource.MUSIXMATCH)
        soleSelectedButton.performClick()

        assertEquals(
            emptyList<LyricsSearchSource>(),
            LyricsSettingsStore.getLyricsSearchSources(context),
        )
        assertEquals(
            LyricsSearchSource.onlineSources,
            sourceRow.displayedSources(),
        )
        LyricsSearchSource.onlineSources.forEach { source ->
            assertUnselectedButton(card.requireSourceButton(source), host)
        }
        assertFalse(LyricsSettingsStore.isAutoSearchOnlineEnabled(context))
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h640dp-mdpi")
    fun sourceCard_canAddUnisonToTheAutomaticSearchOrder() {
        LyricsSettingsStore.setLyricsSearchSources(context, listOf(LyricsSearchSource.LRCLIB))
        val host = launchActivity().graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        val sourceRow = card.requireSourceOrderRow()
        val button = card.requireSourceButton(LyricsSearchSource.UNISON)
        measureAndLayout(card, host.dp(288))
        sourceRow.scrollTo(sourceRow.getChildAt(0).width, 0)
        assertTrue(button.right <= (sourceRow.scrollX + sourceRow.width))
        val title = button.requireTextView(host.getString(R.string.provider_unison))
        assertEquals(0, title.layout.getEllipsisCount(0))
        assertUnselectedButton(button, host)

        assertTrue(button.performClick())

        val expected = listOf(LyricsSearchSource.LRCLIB, LyricsSearchSource.UNISON)
        assertEquals(expected, LyricsSettingsStore.getSettings(context).lyricsSearchSources)
        val restoredCard = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        assertEquals(expected, restoredCard.requireSourceOrderRow().displayedSources().take(2))
        assertPriorityButton(restoredCard.requireSourceButton(LyricsSearchSource.UNISON), host, 2)
    }

    @Test
    fun sourceCard_emptySelectionClickSelectsPriorityOneAndMovesTileFirst() {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val emptyState = host.lyricsSettingsState().copy(selectedLyricsSources = emptyList())
        val card = createLyricsSourceOrderCard(host, emptyState)

        card.requireSourceButton(LyricsSearchSource.LRCLIB).performClick()

        assertEquals(
            listOf(LyricsSearchSource.LRCLIB),
            LyricsSettingsStore.getLyricsSearchSources(context),
        )
        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON,
            ),
            card.requireSourceOrderRow().displayedSources(),
        )
        assertPriorityButton(card.requireSourceButton(LyricsSearchSource.LRCLIB), host, 1)
    }

    @Test
    fun sourceCard_clickStartsPhysicalReorderAnimationAndSettles() {
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(LyricsSearchSource.NETEASE),
        )
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        val sourceRow = card.requireSourceOrderRow()
        activity.setContentView(card)
        measureAndLayout(card, host.dp(280))

        val target = card.requireSourceButton(LyricsSearchSource.LRCLIB)
        target.performClick()
        assertFalse("Destination must not highlight before layout", target.isSelected)
        measureAndLayout(card, host.dp(280))
        sourceRow.viewTreeObserver.dispatchOnPreDraw()

        assertEquals(
            listOf(
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON,
            ),
            sourceRow.displayedSources(),
        )
        run {
            assertTrue(sourceRow.sourceButtons().any { abs(it.translationX) > 0.5f || abs(it.translationY) > 0.5f })
        }

        assertFalse("Destination must not highlight while moving", target.isSelected)
        advancePastSourceReorder()
        assertPriorityButton(target, host, 2)

        assertTrue(sourceRow.sourceButtons().all { it.translationX == 0f && it.translationY == 0f })
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h620dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sourceRanksFoldAndReopenEvenWhenTilesKeepTheirOrder() = withFrames {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(
            host,
            host.lyricsSettingsState().copy(
                selectedLyricsSources = listOf(LyricsSearchSource.NETEASE, LyricsSearchSource.LRCLIB),
            ),
        )
        activity.setContentView(card)
        advance(320)
        val first = card.requireSourceButton(LyricsSearchSource.NETEASE)
        val second = card.requireSourceButton(LyricsSearchSource.LRCLIB)
        val row = card.requireSourceOrderRow()
        row.savePreview("source-before")
        first.performClick()
        advance(80)
        row.savePreview("source-fold")
        assertTrue(second.requireTextView("2").scaleX in 0f..0.99f)
        advance(64)
        val rank = second.requireTextView("1")
        row.savePreview("source-flip")
        assertTrue("rank width scale during handoff = ${rank.scaleX}", rank.scaleX in 0f..0.99f)
        advance(48)
        row.savePreview("source-open")
        assertTrue(rank.scaleX > 1f)
        advance(192)
        assertPriorityButton(second, host, 1)
        assertEquals(1f, rank.scaleX, 0f)
        assertUnselectedButton(first, host)
        row.savePreview("source-after")

        val order = row.displayedSources()
        first.performClick()
        advance(144)
        assertEquals(order, row.displayedSources())
        val added = first.requireTextView("2")
        assertTrue(added.scaleX in 0f..0.99f)
        first.performClick()
        advance(320)
        assertUnselectedButton(first, host)
        assertPriorityButton(second, host, 1)
        assertEquals(1f, added.scaleX, 0f)
    }

    @Test
    fun sourceCard_reversingSelectionDuringMotionDoesNotApplyStaleHighlight() {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(
            host, host.lyricsSettingsState().copy(selectedLyricsSources = emptyList()),
        )
        val row = card.requireSourceOrderRow()
        activity.setContentView(card)
        measureAndLayout(card, host.dp(280))
        val target = card.requireSourceButton(LyricsSearchSource.LRCLIB)
        target.performClick()
        measureAndLayout(card, host.dp(280))
        row.viewTreeObserver.dispatchOnPreDraw()
        org.robolectric.util.ReflectionHelpers.getField<AnimatorSet>(row, "reorderAnimator")
                .currentPlayTime = 80L
        target.performClick()
        measureAndLayout(card, host.dp(280))
        row.viewTreeObserver.dispatchOnPreDraw()
        advancePastSourceReorder()
        assertUnselectedButton(target, host)
        assertTrue(row.sourceButtons().all { it.translationX == 0f && it.translationY == 0f })
    }

    @Test
    fun sourceCard_disabledAnimationsHighlightImmediately() {
        setAnimationScale(0f)
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(
            host, host.lyricsSettingsState().copy(selectedLyricsSources = emptyList()),
        )
        activity.setContentView(card)
        measureAndLayout(card, host.dp(280))
        val target = card.requireSourceButton(LyricsSearchSource.LRCLIB)
        target.performClick()
        assertPriorityButton(target, host, 1)
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h620dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sourceHint_reversesWithoutJumpingAndCanReopen() = checkHintMotion(recent = false)

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h620dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun recentHint_reversesWithoutJumpingAndCanReopen() = checkHintMotion(recent = true)

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w412dp-h820dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sourceHint_chineseDark() = checkHintMotion(recent = false)

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w412dp-h820dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun recentHint_chineseDark() = checkHintMotion(recent = true)

    private fun checkHintMotion(recent: Boolean) = withFrames { exerciseHint(recent) }

    private fun withFrames(block: () -> Unit) {
        val wasPaused = ShadowChoreographer.isPaused()
        val previousDelay = ShadowChoreographer.getFrameDelay()
        try {
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            block()
        } finally {
            ShadowChoreographer.setFrameDelay(previousDelay)
            ShadowChoreographer.setPaused(wasPaused)
        }
    }

    private fun advance(ms: Long) {
        val main = shadowOf(Looper.getMainLooper())
        var remaining = ms
        while (remaining > 0L) {
            val frame = minOf(16L, remaining)
            main.idleFor(Duration.ofMillis(frame))
            remaining -= frame
        }
    }

    private fun exerciseHint(recent: Boolean) {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = if (recent) createRecentLyricsCard(host).view else createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        measureAndLayout(card, host.resources.displayMetrics.widthPixels - host.dp(32))
        advance(320)
        fun preview(state: String) {
            val locale = host.resources.configuration.locales[0].language
            val name = if (recent) "recent" else "sources"
            card.savePreview("airlyrics-hint-$locale-$name-$state")
        }
        val title = if (recent) R.string.ui_recent_local_lyrics else R.string.ui_plain_lyrics_source
        val message = if (recent) R.string.ui_tap_to_preview_or_edit else R.string.ui_source_settings_hint
        val hint = card.requireTextView(host.getString(message))
        val info = card.descendantsAndSelf().single { it.contentDescription == host.getString(title) }
        assertTrue(info.isFocusable)
        assertFalse(hint.isShown)
        preview("closed")
        assertTrue(info.performClick())
        assertTrue(hint.isShown)
        advance(AirUiTokens.Motion.FeedbackInMs / 2)
        preview("opening")
        assertTrue("Hint clipped while opening", hint.y + hint.height <= (hint.parent as View).height + 1f)
        val entering = hint.alpha
        assertTrue("entering alpha = $entering", entering > 0f && entering < 1f)
        info.performClick()
        assertTrue(hint.isShown)
        assertEquals(entering, hint.alpha, 0.01f)
        advance(48)
        assertTrue(hint.alpha < entering)
        val leaving = hint.alpha
        info.performClick()
        assertEquals(leaving, hint.alpha, 0.01f)
        advance(400)
        assertTrue(hint.isShown)
        assertEquals(1f, hint.alpha, 0f)
        assertEquals(0f, hint.translationY, 0f)
        assertTrue(hint.lineCount > 0)
        for (line in 0 until hint.lineCount) assertEquals(0, hint.layout.getEllipsisCount(line))
        preview("open")
        info.performClick()
        advance(AirUiTokens.Motion.FeedbackOutMs / 2)
        preview("exit")
        assertTrue(hint.alpha > 0f && hint.alpha < 1f)
        advance(400)
        assertFalse(hint.isShown)
        preview("settled")
        info.performClick()
        advance(320)
        val action = if (recent) R.string.ui_refresh_media_status else R.string.ui_search_strategy
        val button = card.descendantsAndSelf().single { it.contentDescription == host.getString(action) }
        assertTrue(button.performClick())
        advance(AirUiTokens.Motion.FeedbackOutMs / 2)
        preview("action-exit")
        assertTrue("Expected a visible exit after the header action", hint.isShown && hint.alpha > 0f && hint.alpha < 1f)
        advance(400)
        assertFalse(hint.isShown)
        if (!recent) requireNotNull(shadowOf(activity.application).latestPopupWindow).dismiss()
        advance(240)
        setAnimationScale(0f)
        info.performClick()
        assertTrue(hint.isShown)
        assertEquals(1f, hint.alpha, 0f)
        assertEquals(0f, hint.translationY, 0f)
        info.performClick()
        assertFalse(hint.isShown)
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w412dp-h820dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun popupExit_backOutsideAndScrollRetreatToSource() = checkPopupExit("zh")

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h620dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun popupExit_narrowWindow() = checkPopupExit("en")

    private fun checkPopupExit(locale: String) = withFrames {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        advance(320)
        val gear = card.descendantsAndSelf().single { it.contentDescription == host.getString(R.string.ui_search_strategy) }
        val source = card.requireSourceButton(LyricsSearchSource.NETEASE)
        val app = shadowOf(activity.application)
        fun checkExit(name: String, close: (View) -> Unit) {
            advance(320)
            val popup = requireNotNull(app.latestPopupWindow)
            val panel = popup.contentView
            assertTrue(popup.isShowing)
            assertEquals(1f, panel.alpha, 0.01f)
            val decor = panel.rootView
            decor.savePreview("airlyrics-$locale-$name-visible")
            close(decor)
            assertFalse("$name did not trigger dismissal", popup.isShowing)
            advance(AirUiTokens.Motion.MenuExitMs / 2)
            assertTrue("$name removed the panel immediately", panel.isAttachedToWindow)
            assertTrue("$name exit alpha = ${panel.alpha}", panel.alpha > 0f && panel.alpha < 1f)
            assertTrue(panel.scaleX < 1f && panel.scaleY < 1f)
            val middle = panel.alpha
            advance(AirUiTokens.Motion.MenuExitMs / 4)
            assertTrue(panel.isAttachedToWindow && (panel.alpha < middle))
            decor.savePreview("airlyrics-$locale-$name-exit")
            advance(320)
            assertFalse(panel.isAttachedToWindow)
            assertFalse(popup.isShowing)
        }
        assertTrue(gear.performClick())
        checkExit("Back") { decor ->
            decor.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            decor.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
        }
        val info = card.descendantsAndSelf().single { it.contentDescription == host.getString(R.string.ui_plain_lyrics_source) }
        val hint = card.requireTextView(host.getString(R.string.ui_source_settings_hint))
        info.performClick()
        advance(320)
        assertTrue(source.performLongClick())
        advance(AirUiTokens.Motion.FeedbackOutMs / 2)
        assertTrue(hint.isShown && hint.alpha > 0f && hint.alpha < 1f)
        checkExit("Outside") { decor ->
            val outside = MotionEvent.obtain(0, 0, MotionEvent.ACTION_OUTSIDE, -1f, -1f, 0)
            try {
                decor.dispatchTouchEvent(outside)
            } finally {
                outside.recycle()
            }
        }
        assertFalse(hint.isShown)
        assertTrue(source.performLongClick())
        checkExit("Scroll") {
            val row = card.requireSourceOrderRow()
            row.scrollTo(host.dp(24), 0)
            assertTrue(row.scrollX > 0)
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(row.viewTreeObserver, "dispatchOnScrollChanged")
        }
        assertTrue(gear.performClick())
        advance(48)
        val interrupted = requireNotNull(app.latestPopupWindow)
        val panel = interrupted.contentView
        val start = panel.alpha
        assertTrue("Opening alpha = $start", start > 0f && start < 1f)
        interrupted.dismiss()
        advance(64)
        assertTrue(panel.alpha > 0f && panel.alpha < start)
        advance(320)
        assertFalse(panel.isAttachedToWindow)
        setAnimationScale(0f)
        gear.performClick()
        advance(64)
        val window = requireNotNull(app.latestPopupWindow)
        assertEquals(1f, window.contentView.scaleX, 0f)
        window.dismiss()
        advance(32)
        assertFalse(window.contentView.isAttachedToWindow)
    }

    private fun View.savePreview(name: String) {
        System.getenv("AIRLYRICS_LAYOUT_PREVIEW_DIR")?.let { directory ->
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            draw(Canvas(bitmap))
            File(directory, "$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            bitmap.recycle()
        }
    }

    @Test
    fun sourceCard_appleOnlyExplainsAccountRequirementWhenEnablingWithoutLogin() {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val feedback = activity.graph.feedback as com.andsi.airlyrics.ui.feedback.SnackbarAirFeedback
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.addContentView(card, card.layoutParams)
        measureAndLayout(card, host.dp(360))
        val apple = card.requireSourceButton(LyricsSearchSource.APPLE)
        apple.performLongClick()
        val popup = requireNotNull(shadowOf(activity.application).latestPopupWindow)
        assertFalse(popup.contentView.hasText(host.getString(R.string.ui_lyrics_source_apple_hint)))
        popup.dismiss()
        assertEquals(null, feedback.activeSnackbar)
        apple.performClick()
        val message = requireNotNull(feedback.activeSnackbar)
        assertTrue(message.view.hasText(host.getString(R.string.ui_lyrics_source_apple_hint)))
        host.dismissMessage()
        apple.performClick()
        assertEquals(null, feedback.activeSnackbar)
    }

    @Test
    fun sourceCard_longPressOpensPersistentSettingsWithoutChangingSelection() {
        val selected = listOf(LyricsSearchSource.NETEASE)
        LyricsSettingsStore.setLyricsSearchSources(context, selected)
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        measureAndLayout(card, host.dp(360))
        shadowOf(Looper.getMainLooper()).idle()
        val target = card.requireSourceButton(LyricsSearchSource.LRCLIB)
        val order = card.requireSourceOrderRow().displayedSources()
        val application = shadowOf(activity.application)

        val hint = card.requireTextView(host.getString(R.string.ui_source_settings_hint))
        assertEquals(View.GONE, hint.visibility)
        val info = card.descendantsAndSelf().single { it.contentDescription == host.getString(R.string.ui_plain_lyrics_source) }
        assertTrue(info.performClick())
        assertEquals(View.VISIBLE, hint.visibility)
        assertEquals(null, target.tooltipText)
        assertTrue(target.performLongClick())
        val popup = requireNotNull(application.latestPopupWindow)
        assertTrue(popup.isShowing)
        assertTrue(popup.isFocusable)
        assertEquals(View.GONE, hint.visibility)
        assertTrue(info.isFocusable)
        val toggle = popup.contentView.descendantsAndSelf().filterIsInstance<CompoundButton>().single()
        val previous = toggle.isChecked
        toggle.performClick()
        assertEquals(!previous, toggle.isChecked)
        assertTrue(popup.contentView.hasText(host.localizedLyricsSourceTitle(target.source)))
        assertEquals(selected, LyricsSettingsStore.getLyricsSearchSources(context))
        assertEquals(order, card.requireSourceOrderRow().displayedSources())
        assertFalse(target.isSelected)
        assertTrue(host.auxiliaryDialogs.isEmpty())

        target.performLongClick()
        assertFalse(popup.isShowing)
        val replacement = requireNotNull(application.latestPopupWindow)
        assertTrue(replacement.isShowing)
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.SECONDS)
        assertTrue(replacement.isShowing)
        assertEquals(!previous, replacement.contentView.descendantsAndSelf().filterIsInstance<CompoundButton>().single().isChecked)
        activity.setContentView(View(activity))
        assertFalse(replacement.isShowing)
    }

    @Test
    fun sourceCard_wordSourcesKeepPriorityAndDoNotChangeOtherSearchPreferences() {
        setNeteaseAsOnlyWordSource()
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val initial = host.lyricsSettingsState().searchOptions
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        measureAndLayout(card, host.dp(320))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(card.requireSourceButton(LyricsSearchSource.NETEASE).performLongClick())
        val popup = requireNotNull(shadowOf(activity.application).latestPopupWindow)
        val content = popup.contentView
        val wordSwitch = content.requireTextView(host.getString(R.string.ui_fetch_word_lyrics)) as CompoundButton
        if (!wordSwitch.isChecked) wordSwitch.performClick()
        val qq = content.requireTextView(host.getString(R.string.provider_qq_music))
        val kugou = content.requireTextView(host.getString(R.string.provider_kugou))
        val netease = content.descendantsAndSelf().filterIsInstance<CompoundButton>()
            .single { it.text.endsWith(host.getString(R.string.ui_netease_cloud_music)) }
        assertFalse(netease.isEnabled)
        kugou.performClick()
        qq.performClick()
        assertTrue(netease.isEnabled)
        netease.performClick()
        wordSwitch.performClick()
        assertFalse(qq.isShown)
        assertEquals(
            initial.copy(
                words = initial.words - LyricsSearchSource.NETEASE,
                wordSources = listOf(WordLyricsSource.KUGOU, WordLyricsSource.QQ),
            ),
            host.lyricsSettingsState().searchOptions,
        )
        wordSwitch.performClick()
        assertTrue(qq.isShown)
        assertEquals(listOf(WordLyricsSource.KUGOU, WordLyricsSource.QQ), host.lyricsSettingsState().searchOptions.wordSources)
        popup.dismiss()
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h620dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sourceCard_englishPopupControlsFitNarrowWindow() = checkSourcePopups("en")

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w412dp-h820dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sourceCard_chinesePopupControlsFitDarkWindow() = checkSourcePopups("zh")

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w412dp-h820dp-night-mdpi")
    fun wordSourcePanelReversesAndRespectsDisabledMotion() = withFrames {
        setNeteaseAsOnlyWordSource()
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        advance(320)
        card.requireSourceButton(LyricsSearchSource.NETEASE).performLongClick()
        val popup = requireNotNull(shadowOf(activity.application).latestPopupWindow)
        val content = popup.contentView
        val toggle = content.requireTextView(host.getString(R.string.ui_fetch_word_lyrics)) as CompoundButton
        val heading = content.requireTextView(host.getString(R.string.ui_word_sources))
        if (toggle.isChecked) toggle.performClick()
        advance(320)
        val closed = content.height
        toggle.performClick()
        advance(64)
        val partial = content.height
        toggle.performClick()
        assertEquals(partial, content.height)
        advance(320)
        assertFalse(heading.isShown)
        assertEquals(closed, content.height)
        toggle.performClick()
        advance(320)
        assertTrue("height $closed -> $partial -> ${content.height}", partial in (closed + 1) until content.height)
        assertTrue(heading.isShown)
        val kugou = content.requireTextView(host.getString(R.string.provider_kugou))
        kugou.performClick()
        assertTrue(kugou.text.startsWith("2  "))
        advance(48)
        assertTrue(kugou.alpha in 0.01f..0.99f)
        advance(240)
        assertEquals(1f, kugou.alpha, 0f)
        setAnimationScale(0f)
        toggle.performClick()
        assertFalse(heading.isShown)
        popup.dismiss()
    }

    @Test
    @Config(sdk = [34], qualifiers = "en-rUS-w320dp-h620dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wordSourcesMoveWithPriorityAndRetargetDuringReorder() = withFrames {
        setNeteaseAsOnlyWordSource()
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        advance(320)
        val anchor = card.requireSourceButton(LyricsSearchSource.NETEASE)
        assertTrue(anchor.performLongClick())
        val popup = requireNotNull(shadowOf(activity.application).latestPopupWindow)
        val content = popup.contentView
        advance(320)
        val master = content.requireTextView(host.getString(R.string.ui_fetch_word_lyrics)) as CompoundButton
        if (!master.isChecked) master.performClick()
        advance(320)
        fun source(name: Int) = content.descendantsAndSelf().filterIsInstance<CompoundButton>()
            .single { it.text.endsWith(host.getString(name)) }
        val netease = source(R.string.ui_netease_cloud_music)
        val qq = source(R.string.provider_qq_music)
        val kugou = source(R.string.provider_kugou)
        fun top(view: View) = IntArray(2).also(view::getLocationInWindow)[1]
        fun order() = listOf(netease, kugou, qq).sortedBy(::top)
        val start = top(qq)
        val destination = top(kugou)
        content.savePreview("word-before")
        qq.performClick()
        advance(80)
        val partial = top(qq)
        content.savePreview("word-moving")
        assertTrue("QQ $start -> $partial -> $destination", partial in (destination + 1) until start)
        qq.performClick()
        assertEquals(partial, top(qq))
        advance(320)
        assertEquals(listOf(netease, kugou, qq), order())
        assertFalse(netease.isEnabled)
        qq.performClick()
        advance(112)
        content.savePreview("word-promote")
        advance(208)
        assertEquals(listOf(netease, qq, kugou), order())
        kugou.performClick()
        advance(320)
        fun digitTop(): Int {
            val preview = Bitmap.createBitmap(content.width, content.height, Bitmap.Config.ARGB_8888)
            content.draw(Canvas(preview))
            val location = IntArray(2).also(qq::getLocationInWindow)
            val left = location[0] - IntArray(2).also(content::getLocationInWindow)[0]
            val y = location[1] - top(content)
            val width = qq.paint.measureText("2 ").toInt()
            val ink = (0 until qq.height).first { dy ->
                (left until left + width).any { x ->
                    android.graphics.Color.red(preview.getPixel(x, y + dy)) < 210
                }
            }
            preview.recycle()
            return ink
        }
        val restingDigit = digitTop()
        val first = top(netease)
        netease.performClick()
        advance(80)
        content.savePreview("word-deselect")
        content.savePreview("word-demote")
        assertTrue(top(netease) in (first + 1) until start)
        advance(16)
        content.savePreview("word-handoff")
        advance(64)
        content.savePreview("word-number-rise")
        val raisedDigit = digitTop()
        assertTrue(qq.text.startsWith("1  "))
        advance(240)
        assertTrue("rank top $restingDigit -> $raisedDigit -> ${digitTop()}", raisedDigit < minOf(restingDigit, digitTop()))
        assertEquals(listOf(qq, kugou, netease), order())
        assertTrue(qq.text.startsWith("1  "))
        assertTrue(kugou.text.startsWith("2  "))
        assertEquals(listOf(WordLyricsSource.QQ, WordLyricsSource.KUGOU), host.lyricsSettingsState().searchOptions.wordSources)
        content.savePreview("word-after")
        popup.dismiss()
        advance(320)
        setAnimationScale(0f)
        anchor.performLongClick()
        advance(32)
        val restored = requireNotNull(shadowOf(activity.application).latestPopupWindow)
        val options = restored.contentView.descendantsAndSelf().filterIsInstance<CompoundButton>()
            .filter { it !== restored.contentView.requireTextView(host.getString(R.string.ui_fetch_word_lyrics)) }.toList()
        assertTrue(options.first().text.endsWith(host.getString(R.string.provider_qq_music)))
        options.first().performClick()
        advance(32)
        assertTrue(top(options[1]) < top(options[2]))
        assertTrue(top(options[2]) < top(options[0]))
        assertFalse(options[1].isEnabled)
        setAnimationScale(1f)
        options[0].performClick()
        advance(64)
        options[2].performClick()
        advance(320)
        assertEquals(
            listOf(WordLyricsSource.KUGOU, WordLyricsSource.QQ, WordLyricsSource.NETEASE),
            host.lyricsSettingsState().searchOptions.wordSources,
        )
        assertTrue(top(options[1]) < top(options[0]))
        assertTrue(top(options[0]) < top(options[2]))
        assertTrue(options.all { it.isChecked && it.isEnabled && it.alpha == 1f })
        restored.dismiss()
    }

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w412dp-h820dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun longPressRevealsSettingsFromTheSourceBeforeContentSettles() = withFrames {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        advance(320)
        card.requireSourceButton(LyricsSearchSource.NETEASE).performLongClick()
        val popup = requireNotNull(shadowOf(activity.application).latestPopupWindow)
        val panel = popup.contentView
        val toggle = panel.requireTextView(host.getString(R.string.ui_fetch_word_lyrics))
        advance(64)
        panel.rootView.savePreview("word-panel-enter")
        assertTrue(panel.alpha in 0.01f..0.99f)
        assertTrue(abs(toggle.translationY) > 0f)
        assertTrue(toggle.alpha < panel.alpha)
        panel.rootView.savePreview("word-panel-layered")
        advance(320)
        assertEquals(0f, toggle.translationY, 0f)
        assertEquals(1f, toggle.alpha, 0f)
        assertTrue(toggle.isEnabled)
        popup.dismiss()
    }

    private fun checkSourcePopups(locale: String) {
        setAnimationScale(0f)
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(LyricsSearchSource.SPICY, LyricsSearchSource.MUSIXMATCH, LyricsSearchSource.NETEASE),
        )
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        val main = shadowOf(Looper.getMainLooper())
        main.idle()
        val app = shadowOf(activity.application)
        fun checkPopup(name: String): View {
            main.idle()
            val window = requireNotNull(app.latestPopupWindow)
            assertTrue(window.isShowing)
            val root = window.contentView
            assertTrue(root.width in 1..host.resources.displayMetrics.widthPixels)
            assertTrue(root.height in 1..host.resources.displayMetrics.heightPixels)
            root.descendantsAndSelf().filterIsInstance<TextView>().filter { it.isShown }.forEach { text ->
                assertTrue(text.text.toString(), text.lineCount > 0)
                for (line in 0 until text.lineCount) {
                    assertEquals(text.text.toString(), 0, text.layout.getEllipsisCount(line))
                }
            }
            root.savePreview("airlyrics-source-$locale-$name")
            return root
        }
        val gear = card.descendantsAndSelf().single { it.contentDescription == host.getString(R.string.ui_search_strategy) }
        assertTrue(gear.performClick())
        checkPopup("global")
        requireNotNull(app.latestPopupWindow).dismiss()

        val initial = host.lyricsSettingsState().searchOptions
        assertTrue(card.requireSourceButton(LyricsSearchSource.SPICY).performLongClick())
        val spicy = checkPopup("spicy")
        spicy.requireTextView(host.getString(R.string.ui_use_spotify_id)).performClick()
        assertEquals(!initial.useSpotifyId, host.lyricsSettingsState().searchOptions.useSpotifyId)
        requireNotNull(app.latestPopupWindow).dismiss()

        assertTrue(card.requireSourceButton(LyricsSearchSource.NETEASE).performLongClick())
        checkPopup("netease")
        requireNotNull(app.latestPopupWindow).dismiss()

        assertTrue(card.requireSourceButton(LyricsSearchSource.MUSIXMATCH).performLongClick())
        val musixmatch = checkPopup("musixmatch")
        val label = musixmatch.requireTextView(host.getString(R.string.ui_translation_language))
        assertTrue((label.parent as View).performClick())
        main.idle()
        val menu = requireNotNull(app.latestPopupWindow)
        menu.contentView.requireTextView(host.getString(R.string.ui_spanish)).performClick()
        assertEquals(
            initial.copy(useSpotifyId = !initial.useSpotifyId, translation = MusixmatchTranslation.SPANISH),
            host.lyricsSettingsState().searchOptions,
        )
    }

    @Test
    fun sourceCard_searchSettingsChangeGlobalPreferencesWithoutSelectingSources() {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(host, host.lyricsSettingsState())
        activity.setContentView(card)
        measureAndLayout(card, host.dp(320))
        shadowOf(Looper.getMainLooper()).idle()
        val gear = card.descendantsAndSelf().single { it.contentDescription == host.getString(R.string.ui_search_strategy) }
        assertTrue(gear.performClick())
        val popup = requireNotNull(shadowOf(activity.application).latestPopupWindow)
        assertTrue(popup.isShowing)
        val switches = popup.contentView.descendantsAndSelf().filterIsInstance<CompoundButton>().toList()
        assertEquals(2, switches.size)
        switches.single { it.text == host.getString(R.string.ui_auto_search) }.performClick()
        assertFalse(LyricsSettingsStore.isAutoSearchOnlineEnabled(context))
        assertTrue(LyricsSettingsStore.isAutoSaveLocalEnabled(context))
        switches.single { it.text == host.getString(R.string.ui_auto_save) }.performClick()
        assertFalse(LyricsSettingsStore.isAutoSaveLocalEnabled(context))
        assertTrue(LyricsSettingsStore.getLyricsSearchSources(context).isEmpty())
        popup.dismiss()
    }

    @Test
    fun sourceCard_scrollsOneRowWithoutTruncatingTitles() {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(
            host,
            host.lyricsSettingsState().copy(
                selectedLyricsSources = LyricsSearchSource.onlineSources,
            ),
        )
        val sourceRow = card.requireSourceOrderRow()

        measureAndLayout(card, host.dp(280))

        val cardLayout = card as ViewGroup
        assertEquals(2, cardLayout.childCount)
        assertSame(sourceRow, cardLayout.getChildAt(1))
        assertEquals(6, sourceRow.sourceButtons().size)
        assertTrue(sourceRow.getChildAt(0).width > sourceRow.width)
        val buttons = LyricsSearchSource.onlineSources.map { source ->
            card.requireSourceButton(source)
        }
        assertEquals(1, buttons.map { it.top }.distinct().size)
        sourceRow.scrollTo(sourceRow.getChildAt(0).width, 0)
        assertTrue(sourceRow.scrollX > 0)
        assertEquals(1, buttons.map { it.measuredHeight }.distinct().size)
        assertEquals(host.dp(AirUiTokens.Layout.LyricsSourceButtonHeight), buttons.first().measuredHeight)
        buttons.forEachIndexed { index, button ->
            val title = button.requireTextView(host.localizedLyricsSourceCompactTitle(button.source))
            val priority = button.requireTextView((index + 1).toString())
            assertEquals(1, title.lineCount)
            assertEquals(0, title.layout.getEllipsisCount(0))
            assertEquals(
                TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    AirUiTokens.TextSize.BodySmall,
                    host.resources.displayMetrics,
                ),
                title.textSize,
                0.01f,
            )
            assertTrue(abs(priority.centerY() - title.centerY()) <= 1f)
        }
    }

    @Test
    fun settingsHomeShowsMissingSourcesWhenAutomaticSearchIsOn() {
        val host = launchActivity().graph.uiHost
        assertTrue(createSettingsHomePage(host).hasText(host.getString(R.string.search_no_sources_selected)))
    }

    @Test
    fun settingsHomeShowsAutomaticSearchOffWithSourcesKeptForManualSearch() {
        LyricsSettingsStore.setLyricsSearchSources(context, listOf(LyricsSearchSource.LRCLIB))
        LyricsSettingsStore.setAutoSearchOnlineEnabled(context, enabled = false)
        val host = launchActivity().graph.uiHost
        assertTrue(createSettingsHomePage(host).hasText(host.getString(R.string.ui_online_fallback_off)))
    }

    @Test
    fun settingsHomeLyricsSummaryUsesSourceNamesWithoutPriorityPunctuation() {
        val sources = LyricsSearchSource.onlineSources
        LyricsSettingsStore.setLyricsSearchSources(context, sources)
        val activity = launchActivity()
        val host = activity.graph.uiHost

        val page = createSettingsHomePage(host)
        val titles = listOf(
            R.string.ui_netease_cloud_music, R.string.provider_musixmatch, R.string.provider_lrclib,
            if (com.andsi.airlyrics.lyrics.providers.SpicyLyricsProvider.isConfigured) R.string.provider_spicy else R.string.provider_spicy_unavailable,
            R.string.provider_apple, R.string.provider_unison,
        )
            .map(host::getString)
        val expectedSummary = "${android.icu.text.ListFormatter.getInstance(host.resources.configuration.locales[0]).format(titles)} · ${host.getString(R.string.ui_auto_save)}"

        assertTrue(page.hasText(expectedSummary))
    }

    @Test
    fun sourceRow_latestOrderCancelsInFlightMotionAndSettlesEveryTile() = assertLatestOrder(true)

    @Test
    fun sourceRow_disabledAnimationsStillSettleLatestOrder() {
        setAnimationScale(0f)
        assertLatestOrder(false)
    }

    private fun assertLatestOrder(expectMotion: Boolean) {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val row = LyricsSourceOrderRow(host)
        val buttons = LyricsSearchSource.onlineSources.associateWith { source ->
            LyricsSourceOptionButton(
                host = host,
                source = source,
                compactTitle = host.localizedLyricsSourceCompactTitle(source),
            ).apply {
                render(selectedPriority = null, fullTitle = host.localizedLyricsSourceTitle(source))
            }
        }
        activity.setContentView(row)
        val initialOrder = LyricsSearchSource.onlineSources.map(buttons::getValue)
        row.setSourceOrder(initialOrder, animate = false)
        measureAndLayout(row, host.dp(280))

        val animatedOrder = listOf(
            LyricsSearchSource.LRCLIB,
            LyricsSearchSource.NETEASE,
            LyricsSearchSource.MUSIXMATCH,
            LyricsSearchSource.SPICY,
            LyricsSearchSource.APPLE,
        ).map(buttons::getValue)
        val target = buttons.getValue(LyricsSearchSource.LRCLIB)
        target.render(1, host.localizedLyricsSourceTitle(target.source), deferHighlight = true)
        row.setSourceOrder(animatedOrder, animate = true)
        measureAndLayout(row, host.dp(280))
        row.viewTreeObserver.dispatchOnPreDraw()
        assertEquals(animatedOrder.map { it.source }, row.displayedSources())
        if (expectMotion) {
            assertTrue(animatedOrder.any { abs(it.translationX) > 0.5f || abs(it.translationY) > 0.5f })
        }

        if (expectMotion) {
            assertFalse(target.isSelected)
            org.robolectric.util.ReflectionHelpers.getField<AnimatorSet>(row, "reorderAnimator")
                .currentPlayTime = 80L
            assertFalse("Highlight must wait for the moving tile", target.isSelected)
        } else {
            assertTrue(target.isSelected)
        }

        val latestOrder = listOf(
            LyricsSearchSource.MUSIXMATCH,
            LyricsSearchSource.LRCLIB,
            LyricsSearchSource.NETEASE,
            LyricsSearchSource.SPICY,
            LyricsSearchSource.APPLE,
        ).map(buttons::getValue)
        row.setSourceOrder(latestOrder, animate = true)
        measureAndLayout(row, host.dp(280))
        row.viewTreeObserver.dispatchOnPreDraw()
        if (expectMotion) {
            assertTrue(latestOrder.any { abs(it.translationX) > 0.5f || abs(it.translationY) > 0.5f })
        }

        advancePastSourceReorder()

        assertTrue(target.isSelected)
        assertEquals(latestOrder.map { it.source }, row.displayedSources())
        assertTrue(latestOrder.all { it.translationX == 0f && it.translationY == 0f })
    }

    @Test
    fun spicyCapabilityMatchesProviderAndUnavailableSelectionCanBeRemoved() {
        val host = launchActivity().graph.uiHost
        for ((key, expected) in listOf("" to false, "invalid" to false, "sl_pk_" to false, "sl_pk_fake-key" to true)) {
            assertEquals(expected, com.andsi.airlyrics.lyrics.providers.SpicyLyricsProvider.isConfigured(key))
            val button = LyricsSourceOptionButton(host, LyricsSearchSource.SPICY, "Spicy") {
                com.andsi.airlyrics.core.model.LyricsSourceCapability.spicyConfigured(key)
            }
            button.render(null, "Spicy")
            assertEquals(expected, button.isEnabled)
            button.render(1, "Spicy")
            assertTrue(button.isEnabled)
            var removed = false
            button.setOnClickListener { removed = true }
            button.performClick()
            assertTrue(removed)
        }
    }

    private fun setNeteaseAsOnlyWordSource() {
        val options = LyricsSettingsStore.getSearchOptions(context)
        LyricsSettingsStore.setSearchOptions(context, options.copy(wordSources = listOf(WordLyricsSource.NETEASE)))
    }

    private fun launchActivity(): MainActivity {
        return Robolectric.buildActivity(MainActivity::class.java)
            .setup()
            .also { activityController = it }
            .get()
    }

    private fun assertPriorityButton(
        button: LyricsSourceOptionButton,
        context: MainUiHost,
        priority: Int,
    ) {
        assertTrue(button.isSelected)
        assertEquals(
            context.getString(R.string.ui_lyrics_source_selected_priority_state, priority),
            ViewCompat.getStateDescription(button),
        )
        assertEquals(context.localizedLyricsSourceTitle(button.source), button.contentDescription)
        assertEquals(Button::class.java.name, button.accessibilityClassName)
        val priorityLabel = button.requireTextView(priority.toString())
        assertTrue(priorityLabel.isShown || priorityLabel.visibility == View.VISIBLE)
    }

    private fun assertUnselectedButton(
        button: LyricsSourceOptionButton,
        context: Context,
    ) {
        assertFalse(button.isSelected)
        assertEquals(
            context.getString(R.string.ui_lyrics_source_not_selected_state),
            ViewCompat.getStateDescription(button),
        )
        assertFalse(button.hasText("1"))
        assertFalse(button.hasText("2"))
        assertFalse(button.hasText("3"))
    }

    private fun measureAndLayout(view: View, width: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        view.layout(0, 0, width, view.measuredHeight)
    }

    private fun advancePastSourceReorder() {
        shadowOf(Looper.getMainLooper()).idleFor(
            AirUiTokens.Motion.LyricsSourceReorderMs + 50L,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun View.requireSourceOrderRow(): LyricsSourceOrderRow =
        descendantsAndSelf().filterIsInstance<LyricsSourceOrderRow>().firstOrNull()
            ?: error("No lyrics source order row found")

    private fun ViewGroup.sourceButtons(): List<LyricsSourceOptionButton> =
        descendantsAndSelf().filterIsInstance<LyricsSourceOptionButton>().toList()

    private fun View.requireSourceButton(source: LyricsSearchSource): LyricsSourceOptionButton =
        descendantsAndSelf()
            .filterIsInstance<LyricsSourceOptionButton>()
            .firstOrNull { it.source == source }
            ?: error("No lyrics source button found for: $source")

    private fun View.requireTextView(expectedText: String): TextView {
        return descendantsAndSelf()
            .filterIsInstance<TextView>()
            .firstOrNull { it.text.toString() == expectedText }
            ?: error("No TextView found with text: $expectedText")
    }

    private fun View.hasText(expectedText: String): Boolean =
        descendantsAndSelf()
            .filterIsInstance<TextView>()
            .any { it.text.toString() == expectedText }

    private fun View.centerY(): Float = (top + bottom) / 2f

    private fun View.descendantsAndSelf(): Sequence<View> = sequence {
        yield(this@descendantsAndSelf)
        if (this@descendantsAndSelf is ViewGroup) {
            for (index in 0 until childCount) {
                yieldAll(getChildAt(index).descendantsAndSelf())
            }
        }
    }

    private fun lyricsPreferences() =
        context.getSharedPreferences("lyrics_settings", Context.MODE_PRIVATE)
}
