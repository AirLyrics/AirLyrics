package com.andsi.airlyrics.ui.pages.settings

import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.core.model.LyricsSearchSource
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.android.controller.ActivityController
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
class LyricsSourceOrderCardTest {
    private lateinit var context: Context
    private var activityController: ActivityController<MainActivity>? = null

    private var animationScale = 1f
    private fun setAnimationScale(scale: Float) {
        org.robolectric.util.ReflectionHelpers.callStaticMethod<Unit>(ValueAnimator::class.java, "setDurationScale",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale))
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
                source = LyricsSearchSource.LRCLIB
            )
        )
    }

    @Test
    fun toggleOrderedSource_emptySelectionSelectsFirstSource() {
        assertEquals(
            listOf(LyricsSearchSource.LRCLIB),
            toggleOrderedLyricsSource(
                selectedSources = emptyList(),
                source = LyricsSearchSource.LRCLIB
            )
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
                    LyricsSearchSource.LRCLIB
                ),
                source = LyricsSearchSource.MUSIXMATCH
            )
        )
    }

    @Test
    fun toggleOrderedSource_removesLastSelectedSource() {
        val selectedSources = listOf(LyricsSearchSource.LRCLIB)

        assertEquals(
            emptyList<LyricsSearchSource>(),
            toggleOrderedLyricsSource(
                selectedSources = selectedSources,
                source = LyricsSearchSource.LRCLIB
            )
        )
    }

    @Test
    fun toggleOrderedSource_reselectingMovesSourceToEnd() {
        val withoutFirst = toggleOrderedLyricsSource(
            selectedSources = listOf(
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH
            ),
            source = LyricsSearchSource.NETEASE
        )

        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.NETEASE
            ),
            toggleOrderedLyricsSource(
                selectedSources = withoutFirst,
                source = LyricsSearchSource.NETEASE
            )
        )
    }

    @Test
    fun orderedSourceOptions_placesSelectedSourcesFirstAndKeepsCanonicalRemainder() {
        val options = listOf(
            LyricsSearchSource.NETEASE,
            LyricsSearchSource.MUSIXMATCH,
            LyricsSearchSource.LRCLIB
        )

        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.MUSIXMATCH
            ),
            orderedLyricsSourceOptions(
                selectedSources = listOf(LyricsSearchSource.LRCLIB),
                sourceOptions = options
            )
        )
        assertEquals(options, orderedLyricsSourceOptions(emptyList(), options))
    }

    @Test
    fun sourceCard_persistsPriorityAndMovesStableButtonsInDisplayOrder() {
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(LyricsSearchSource.NETEASE)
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
            ViewCompat.getStateDescription(lrclibButton)
        )
        lrclibButton.performClick()

        assertEquals(
            listOf(
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON
            ),
            sourceRow.displayedSources()
        )
        assertSame(lrclibButton, card.requireSourceButton(LyricsSearchSource.LRCLIB))
        assertPriorityButton(lrclibButton, host, 2)

        originalButtons.getValue(LyricsSearchSource.MUSIXMATCH).performClick()
        val allSources = listOf(
            LyricsSearchSource.NETEASE,
            LyricsSearchSource.LRCLIB,
            LyricsSearchSource.MUSIXMATCH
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
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON
            ),
            sourceRow.displayedSources()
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
                LyricsSearchSource.UNISON
            ),
            sourceRow.displayedSources()
        )
        val soleSelectedButton = card.requireSourceButton(LyricsSearchSource.MUSIXMATCH)
        soleSelectedButton.performClick()

        assertEquals(
            emptyList<LyricsSearchSource>(),
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        assertEquals(
            LyricsSearchSource.onlineSources,
            sourceRow.displayedSources()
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
        assertTrue(button.right <= sourceRow.scrollX + sourceRow.width)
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
            LyricsSettingsStore.getLyricsSearchSources(context)
        )
        assertEquals(
            listOf(
                LyricsSearchSource.LRCLIB,
                LyricsSearchSource.NETEASE,
                LyricsSearchSource.MUSIXMATCH,
                LyricsSearchSource.SPICY,
                LyricsSearchSource.APPLE,
                LyricsSearchSource.UNISON
            ),
            card.requireSourceOrderRow().displayedSources()
        )
        assertPriorityButton(card.requireSourceButton(LyricsSearchSource.LRCLIB), host, 1)
    }

    @Test
    fun sourceCard_clickStartsPhysicalReorderAnimationAndSettles() {
        LyricsSettingsStore.setLyricsSearchSources(
            context,
            listOf(LyricsSearchSource.NETEASE)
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
                LyricsSearchSource.UNISON
            ),
            sourceRow.displayedSources()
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
    fun sourceCard_reversingSelectionDuringMotionDoesNotApplyStaleHighlight() {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(
            host, host.lyricsSettingsState().copy(selectedLyricsSources = emptyList())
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
            host, host.lyricsSettingsState().copy(selectedLyricsSources = emptyList())
        )
        activity.setContentView(card)
        measureAndLayout(card, host.dp(280))
        val target = card.requireSourceButton(LyricsSearchSource.LRCLIB)
        target.performClick()
        assertPriorityButton(target, host, 1)
    }

    @Test
    fun sourceCard_longPressShowsThemedTooltipWithoutChangingSelection() {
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

        assertEquals(null, target.tooltipText)
        assertTrue(target.performLongClick())
        val popup = requireNotNull(application.latestPopupWindow)
        assertTrue(popup.isShowing)
        assertFalse(popup.isFocusable)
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
        assertFalse(replacement.isShowing)
    }

    @Test
    fun sourceCard_scrollsOneRowWithoutTruncatingTitles() {
        val activity = launchActivity()
        val host = activity.graph.uiHost
        val card = createLyricsSourceOrderCard(
            host,
            host.lyricsSettingsState().copy(
                selectedLyricsSources = LyricsSearchSource.onlineSources
            )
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
                    host.resources.displayMetrics
                ),
                title.textSize,
                0.01f
            )
            assertTrue(abs(priority.centerY() - title.centerY()) <= 1f)
        }
    }

    @Test
    fun settingsHomeLyricsSummaryUsesSourceNamesWithoutPriorityPunctuation() {
        val sources = LyricsSearchSource.onlineSources
        LyricsSettingsStore.setLyricsSearchSources(context, sources)
        val activity = launchActivity()
        val host = activity.graph.uiHost

        val page = createSettingsHomePage(host)
        val titles = listOf(R.string.ui_netease_cloud_music, R.string.provider_musixmatch, R.string.provider_lrclib,
            if (com.andsi.airlyrics.lyrics.providers.SpicyLyricsProvider.isConfigured) R.string.provider_spicy else R.string.provider_spicy_unavailable,
            R.string.provider_apple, R.string.provider_unison)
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
                compactTitle = host.localizedLyricsSourceCompactTitle(source)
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
            LyricsSearchSource.APPLE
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
            LyricsSearchSource.APPLE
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

    private fun launchActivity(): MainActivity {
        return Robolectric.buildActivity(MainActivity::class.java)
            .setup()
            .also { activityController = it }
            .get()
    }

    private fun assertPriorityButton(
        button: LyricsSourceOptionButton,
        context: MainUiHost,
        priority: Int
    ) {
        assertTrue(button.isSelected)
        assertEquals(
            context.getString(R.string.ui_lyrics_source_selected_priority_state, priority),
            ViewCompat.getStateDescription(button)
        )
        assertEquals(context.localizedLyricsSourceTitle(button.source), button.contentDescription)
        assertEquals(Button::class.java.name, button.accessibilityClassName)
        val priorityLabel = button.requireTextView(priority.toString())
        assertTrue(priorityLabel.isShown || priorityLabel.visibility == View.VISIBLE)
    }

    private fun assertUnselectedButton(
        button: LyricsSourceOptionButton,
        context: Context
    ) {
        assertFalse(button.isSelected)
        assertEquals(
            context.getString(R.string.ui_lyrics_source_not_selected_state),
            ViewCompat.getStateDescription(button)
        )
        assertFalse(button.hasText("1"))
        assertFalse(button.hasText("2"))
        assertFalse(button.hasText("3"))
    }

    private fun measureAndLayout(view: View, width: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        view.layout(0, 0, width, view.measuredHeight)
    }

    private fun advancePastSourceReorder() {
        shadowOf(Looper.getMainLooper()).idleFor(
            AirUiTokens.Motion.LyricsSourceReorderMs + 50L,
            TimeUnit.MILLISECONDS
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
