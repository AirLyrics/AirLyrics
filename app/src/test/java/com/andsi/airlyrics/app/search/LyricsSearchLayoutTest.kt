package com.andsi.airlyrics.app.search

import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.os.SystemClock
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.view.animation.Transformation
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.BackEventCompat
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.i18n.lyrics.localizedLyricsProviderName
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin
import com.andsi.airlyrics.lyrics.UntimedLyrics
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.providers.AppleLyricsProvider
import com.andsi.airlyrics.lyrics.providers.SpicyLyricsParser
import com.andsi.airlyrics.lyrics.providers.spicyFixture
import com.andsi.airlyrics.lyrics.search.LyricsCandidate
import com.andsi.airlyrics.lyrics.search.ManualLyricsFetchResult
import com.andsi.airlyrics.lyrics.search.ManualWordDetails
import com.andsi.airlyrics.lyrics.search.ManualWordPage
import com.andsi.airlyrics.lyrics.search.ManualWordRecording
import com.andsi.airlyrics.lyrics.search.ManualWordSource
import com.andsi.airlyrics.lyrics.search.ManualWordVersion
import com.andsi.airlyrics.lyrics.search.SpotifyIdLyricsResult
import com.andsi.airlyrics.settings.store.LyricsSettingsStore
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.testutil.descendants
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowContextImpl
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class LyricsSearchLayoutTest {
    private val fixture = LyricsSearchUiFixture()
    @get:Rule val searchUi = fixture.rule

    private val target = SongIdentity("8bit Voyager", "Lime", durationMs = 0)
    private val netease = LyricsSearchSource.NETEASE
    private val spicy = LyricsSearchSource.SPICY
    private val supplier = ManualWordSource.NETEASE
    private val spotifyId = "5l94Up12BJSjhH7Mhr2ji4"
    private val words = listOf(
        WordByWordLine(
            1000, 2000, "你好", listOf(WordByWordSegment("你", 1000, 1400), WordByWordSegment("好", 1400, 2000)),
        ),
    )

    @Config(sdk = [35], qualifiers = "en-rUS-mdpi")
    @Test fun searchWindowEntersFromTheEndAndReturnsWithShortMotion() {
        fixture.launch(emptyList(), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val shadow = shadowOf(activity)
            val open = shadow.getOverriddenActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN)
            val close = shadow.getOverriddenActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE)
            assertNotNull("Search should register a window opening transition", open)
            assertNotNull("Search should register a window closing transition", close)
            val openSearch = AnimationUtils.loadAnimation(activity, requireNotNull(open).enterAnim)
            val retreatSettings = AnimationUtils.loadAnimation(activity, open.exitAnim)
            val returnSettings = AnimationUtils.loadAnimation(activity, requireNotNull(close).enterAnim)
            val closeSearch = AnimationUtils.loadAnimation(activity, close.exitAnim)
            assertEquals(190L, openSearch.computeDurationHint())
            assertEquals(190L, returnSettings.computeDurationHint())
            assertEquals(140L, retreatSettings.computeDurationHint())
            assertEquals(140L, closeSearch.computeDurationHint())

            for (width in listOf(412, 1240)) {
                assertTrue(translationX(openSearch, width, 0) in 1f..30f)
                assertTrue(translationX(retreatSettings, width, 140) in -15f..-1f)
                assertTrue(translationX(returnSettings, width, 0) in -15f..-1f)
                assertTrue(translationX(closeSearch, width, 140) in 1f..30f)
                assertEquals(0f, translationX(openSearch, width, 190), 0.01f)
                assertEquals(0f, translationX(returnSettings, width, 190), 0.01f)
            }
            activity.onBackPressedDispatcher.onBackPressed()
            assertTrue(activity.isFinishing)
        }
    }

    @Config(sdk = [28])
    @Test fun olderAndroidUsesTheSameMotionWhenLaunchingAndClosingSearch() {
        Robolectric.buildActivity(Activity::class.java).setup().use { caller ->
            val activity = caller.get()
            val shadow = shadowOf(activity)
            LyricsSearchActivity.open(activity, target)
            val intent = requireNotNull(shadow.nextStartedActivity)
            assertEquals(LyricsSearchActivity::class.java.name, intent.component?.className)
            assertEquals(target.title, intent.getStringExtra("search.title"))
            assertTrue(
                "Search entry should request a custom animation",
                shadow.pendingTransitionEnterAnimationResourceId > 0,
            )
            val enter = AnimationUtils.loadAnimation(activity, shadow.pendingTransitionEnterAnimationResourceId)
            assertEquals(190L, enter.computeDurationHint())
            assertTrue(translationX(enter, 1240, 0) > 0f)

            fixture.launch(emptyList(), intent).use { controller ->
                val search = controller.get()
                search.onBackPressedDispatcher.onBackPressed()
                assertTrue(search.isFinishing)
                val searchShadow = shadowOf(search)
                assertTrue(
                    "Closing search should request a custom animation",
                    searchShadow.pendingTransitionExitAnimationResourceId > 0,
                )
                val exit = AnimationUtils.loadAnimation(search, searchShadow.pendingTransitionExitAnimationResourceId)
                assertEquals(140L, exit.computeDurationHint())
                assertTrue(translationX(exit, 1240, 140) > 0f)
            }
        }
    }

    private fun translationX(animation: Animation, width: Int, timeMs: Long): Float {
        animation.reset()
        animation.initialize(width, 775, width, 775)
        animation.startTime = 0L
        val frame = Transformation()
        animation.getTransformation(timeMs, frame)
        val values = FloatArray(9)
        frame.matrix.getValues(values)
        return values[Matrix.MTRANS_X]
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun previewFollowsPredictiveBackAndCancellationRestoresItsFrame() {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "Voyager alternate take")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]Preview lyric",
            ),
        )
        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            val rowTitle = visibleTextViews(fixture.row(activity, song.title)).single { it.text == song.title }
            val rowBounds = Rect()
            assertTrue(rowTitle.getGlobalVisibleRect(rowBounds))
            renderPixels(content, "en-list")
            selectRow(activity, song.title)
            val preview = descendants(content).filterIsInstance<LyricsSearchPreviewPanel>().single()
            val heading = visibleTextViews(appBar(content)).single { it.text == song.title }
            val headingBounds = Rect()
            assertTrue(heading.getGlobalVisibleRect(headingBounds))
            assertTrue(preview.isShown)
            val opened = renderPixels(content, "en-preview")

            val back = activity.onBackPressedDispatcher
            back.dispatchOnBackStarted(BackEventCompat(0f, 240f, 0f, BackEventCompat.EDGE_LEFT))
            assertArrayEquals("Starting a drag should preserve the resting preview", opened, renderPixels(content))
            back.dispatchOnBackProgressed(BackEventCompat(64f, 240f, 0.5f, BackEventCompat.EDGE_LEFT))
            val frame = renderPixels(content, "en-return")
            assertFalse("Predictive back should move the preview before it is committed", opened.contentEquals(frame))
            val text = pixelBounds(frame, content.width, heading.currentTextColor)
            assertFalse("The shared title must stay visible throughout the handoff", text.isEmpty)
            val origin = IntArray(2).also(content::getLocationOnScreen)
            val firstCenter = minOf(rowBounds.centerY(), headingBounds.centerY()) - origin[1]
            val lastCenter = maxOf(rowBounds.centerY(), headingBounds.centerY()) - origin[1]
            assertTrue(
                "The one visible title should be between the row and preview",
                text.top > firstCenter && text.bottom < lastCenter,
            )
            assertTrue(preview.isShown)

            back.dispatchOnBackCancelled()
            fixture.layout(content)
            assertTrue(preview.isShown)
            assertArrayEquals(opened, renderPixels(content))

            back.dispatchOnBackStarted(BackEventCompat(0f, 240f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(64f, 240f, 0.7f, BackEventCompat.EDGE_LEFT))
            back.onBackPressed()
            fixture.layout(content)
            assertTrue(fixture.row(activity, song.title).isShown)
            assertFalse(preview.isShown)
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun committingPreviewBackPreservesTheGestureFrameUntilResultsAreLaidOut() {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "Voyager alternate take")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]Preview lyric",
            ),
        )
        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            appBar(content).setExpanded(false, false)
            fixture.layout(content)
            selectRow(activity, song.title)

            val back = activity.onBackPressedDispatcher
            back.dispatchOnBackStarted(BackEventCompat(0f, 240f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(80f, 240f, 0.8f, BackEventCompat.EDGE_LEFT))
            val beforeCommit = renderPixels(content)
            back.onBackPressed()
            fixture.renderPendingState()
            assertFalse(descendants(content).filterIsInstance<LyricsSearchPreviewPanel>().single().isShown)
            val committed = renderPixels(content)
            assertTrue(
                "Committing the gesture should keep the drawn frame until layout",
                beforeCommit.contentEquals(committed),
            )

            fixture.layout(content)
            assertTrue(fixture.row(activity, song.title).isShown)
            assertTrue(appBar(content).bottom <= 1)
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @Test fun fastLyricsPreviewShowsLyricsWithoutLoadingFeedback() = withPreviewFrameClock {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "Voyager alternate take")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]Preview lyric",
            ),
        )
        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            assertTrue(fixture.row(activity, song.title).performClick())
            fixture.renderPendingState()
            fixture.layoutFrame(content)

            val started = SystemClock.uptimeMillis()
            ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
            val elapsed = SystemClock.uptimeMillis() - started
            assertTrue("The simulated wait must stay below 250 ms, was $elapsed ms", elapsed < 250)
            assertTrue("A quick request should keep Loading out of the preview", visibleLoading(content).isEmpty())
            assertFalse(fixture.button(activity, R.string.search_apply_current).isEnabled)

            fixture.finishRequests()
            fixture.layout(content)
            assertTrue(visibleTextViews(content).any { it.text.toString().contains("Preview lyric") })
            assertTrue(visibleLoading(content).isEmpty())
            assertTrue(fixture.button(activity, R.string.search_apply_current).isEnabled)
        }
    }

    @Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h900dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun slowLyricsPreviewShowsLoadingInItsBodyAfterEntryWithoutShiftingTheHeader() = withPreviewFrameClock {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "远航之后在海面等到天亮的另一版录音")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]海面渐渐亮起来",
            ),
        )
        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity, width = 320)
            assertTrue(fixture.row(activity, song.title).performClick())
            fixture.renderPendingState()
            fixture.layoutFrame(content, width = 320)
            val preview = descendants(content).filterIsInstance<LyricsSearchPreviewPanel>().single()
            val scene = descendants(content).filterIsInstance<LyricsSearchSceneLayout>().single()
            val titleHeight = appBar(content).height

            ShadowLooper.idleMainLooper(260, TimeUnit.MILLISECONDS)
            fixture.layoutFrame(content, width = 320)
            assertTrue(scene.paneMotion?.isMoving == true)
            assertTrue("Loading should wait until entry finishes", visibleLoading(content).isEmpty())

            fixture.layout(content, width = 320)
            ShadowLooper.idleMainLooper(144, TimeUnit.MILLISECONDS)
            val loading = visibleLoading(content).single()
            assertTrue(loading in descendants(preview))
            assertEquals(titleHeight, appBar(content).height)
            val loadingBounds = Rect()
            val visible = loading.getGlobalVisibleRect(loadingBounds)
            val bar = appBar(content)
            val behavior = (bar.layoutParams as androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams)
                .behavior as AppBarLayout.Behavior
            assertTrue(
                "Expected drawn Loading, alpha=${loading.alpha}, bounds=$loadingBounds, " +
                    "app bar=${bar.top}..${bar.bottom}, preview=${preview.top}..${preview.bottom}, " +
                    "offset=${behavior.topAndBottomOffset}, scroll range=${bar.totalScrollRange}, " +
                    "phase moving=${scene.paneMotion?.isMoving}",
                visible && loading.alpha > 0f,
            )
            val previewTop = preview.top
            val previewBottom = preview.bottom
            renderPixels(content, "zh-slow-loading-aligned")

            fixture.finishPendingRequests()
            assertTrue(visibleLoading(content).isEmpty())
            assertTrue(visibleTextViews(preview).any { it.text.toString().contains("海面渐渐亮起来") })
            fixture.layout(content, width = 320)
            assertEquals(titleHeight, appBar(content).height)
            assertEquals(previewTop, preview.top)
            assertEquals(previewBottom, preview.bottom)
            renderPixels(content, "zh-slow-lyrics-aligned")
        }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @Test fun leavingThePreviewCancelsItsPendingLoadingFeedback() = withPreviewFrameClock {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "Voyager alternate take")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]Preview lyric",
            ),
        )
        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            assertTrue(fixture.row(activity, song.title).performClick())
            fixture.renderPendingState()
            fixture.layoutFrame(content)
            assertTrue(visibleLoading(content).isEmpty())

            activity.onBackPressedDispatcher.onBackPressed()
            fixture.layout(content)
            fixture.finishRequests()
            fixture.layout(content)
            assertTrue(fixture.row(activity, song.title).isShown)
            assertFalse(descendants(content).filterIsInstance<LyricsSearchPreviewPanel>().single().isShown)
            assertTrue(visibleLoading(content).isEmpty())
        }
    }

    private fun withPreviewFrameClock(test: () -> Unit) {
        val paused = ShadowChoreographer.isPaused()
        val frameDelay = ShadowChoreographer.getFrameDelay()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        try {
            test()
        } finally {
            ShadowChoreographer.setFrameDelay(frameDelay)
            ShadowChoreographer.setPaused(paused)
        }
    }

    private fun visibleLoading(view: View): List<TextView> {
        val label = view.context.getString(R.string.ui_loading)
        return visibleTextViews(view).filter { it.contentDescription == label || it.text == label }
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun previewRespectsAccessibilityFocusDuringBackNavigation() {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "Voyager alternate take")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]Preview lyric",
            ),
        )
        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            val accessibility = activity.getSystemService(AccessibilityManager::class.java)
            // Robolectric exposes both setters with protected getters.
            @Suppress("UsePropertyAccessSyntax")
            shadowOf(accessibility).apply {
                setEnabled(true)
                setTouchExplorationEnabled(true)
            }
            controller.windowFocusChanged(true)
            submitSearch(activity)
            assertEquals(View.VISIBLE, content.windowVisibility)
            val focus = AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS
            val trigger = fixture.row(activity, song.title)
            assertTrue(trigger.performAccessibilityAction(focus, null))
            assertTrue(trigger.createAccessibilityNodeInfo().isAccessibilityFocused)
            selectRow(activity, song.title)
            val lyric = visibleTextViews(content).single { it.text.contains("Preview lyric") }
            assertTrue(lyric.performAccessibilityAction(focus, null))
            assertTrue("Reader must start on the lyric", lyric.createAccessibilityNodeInfo().isAccessibilityFocused)

            val back = activity.onBackPressedDispatcher
            back.dispatchOnBackStarted(BackEventCompat(0f, 240f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(64f, 240f, 0.5f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackCancelled()
            fixture.layout(content)
            assertEquals(View.VISIBLE, content.windowVisibility)
            assertTrue(
                "Cancelling back must keep the reader on the lyric",
                lyric.createAccessibilityNodeInfo().isAccessibilityFocused,
            )
            val preview = descendants(content).filterIsInstance<LyricsSearchPreviewPanel>().single()
            assertEquals(song.title, ViewCompat.getAccessibilityPaneTitle(preview))

            val button = descendants(content).single { it.contentDescription == activity.getString(R.string.ui_back) }
            assertTrue(button.performAccessibilityAction(focus, null))
            assertTrue(button.performClick())
            fixture.layout(content)
            assertTrue(
                "Closing must respect the reader's current focus",
                button.createAccessibilityNodeInfo().isAccessibilityFocused,
            )
        }
    }

    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @Test fun closingPreviewReturnsInputFocusToItsCandidate() {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "Voyager alternate take")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]Preview lyric",
            ),
        )
        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            val trigger = fixture.row(activity, song.title).apply { isFocusableInTouchMode = true }
            assertTrue(trigger.requestFocus())
            selectRow(activity, song.title)
            descendants(content).single { it.contentDescription == activity.getString(R.string.ui_back) }.performClick()
            fixture.layout(content)
            assertTrue("Focus should return to the candidate that opened the preview", trigger.isFocused)
        }
    }

    @Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun reducedMotionPreviewFadesWithoutMovingText() {
        val app = RuntimeEnvironment.getApplication()
        val wasDark = ThemeSettingsStore.isDark(app)
        val durationScale = ValueAnimator.getDurationScale()
        fun durationScale(scale: Float) {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale),
            )
        }
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "远航之后在海面等到天亮的另一版录音")
        setPreview(
            source, song, LyricsProviderResult(
                providerId = source.key, providerName = "LRCLIB", lineLrc = "[00:01.000]海面渐渐亮起来",
            ),
        )
        ThemeSettingsStore.setDark(app, enabled = true)
        durationScale(1f)
        try {
            fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
                val activity = controller.get()
                val content = fixture.content(activity)
                submitSearch(activity, width = 320)
                val results = renderPixels(content, "zh-dark-list")

                selectRow(activity, song.title, width = 320)
                durationScale(0f)
                val opened = renderPixels(content, "zh-dark-preview")
                val back = activity.onBackPressedDispatcher
                back.dispatchOnBackStarted(BackEventCompat(0f, 240f, 0f, BackEventCompat.EDGE_LEFT))
                back.dispatchOnBackProgressed(BackEventCompat(64f, 240f, 0.7f, BackEventCompat.EDGE_LEFT))
                val frame = renderPixels(content, "zh-dark-fade-to-results")
                assertFalse(opened.contentEquals(frame))
                val background = results[0]
                assertTrue(
                    "The preview is gone before the results fade in at their resting positions",
                    frame.indices.all { i -> results[i] != background || frame[i] == background },
                )
                back.dispatchOnBackCancelled()
                fixture.layout(content, width = 320)
                assertArrayEquals(opened, renderPixels(content))
            }
        } finally {
            durationScale(durationScale)
            ThemeSettingsStore.setDark(app, enabled = wasDark)
        }
    }

    private fun renderPixels(view: View, preview: String? = null): IntArray {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        preview?.let {
            File(System.getProperty("java.io.tmpdir"), "airlyrics-search-preview-$it.png").outputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            }
        }
        return IntArray(view.width * view.height).also {
            bitmap.getPixels(it, 0, view.width, 0, 0, view.width, view.height)
            bitmap.recycle()
        }
    }

    private fun pixelBounds(pixels: IntArray, width: Int, color: Int): Rect = Rect().apply {
        pixels.forEachIndexed { index, pixel ->
            if (pixel == color) {
                val x = index % width
                val y = index / width
                union(x, y, x + 1, y + 1)
            }
        }
    }

    @Config(qualifiers = "en-rUS-w1240dp-h775dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun sourceIndicatorStretchesAndReversesFromItsCurrentPosition() = withPreviewFrameClock {
        fixture.launch(listOf(netease, LyricsSearchSource.LRCLIB), fixture.intent(target)).use { controller ->
            val content = fixture.content(controller.get())
            fixture.layout(content, height = 775, width = 1240)
            val tabs = descendants(content).filterIsInstance<TabLayout>().single()
            fun marker(name: String): Rect {
                val pixels = renderPixels(tabs, name)
                val row = pixels.takeLast(tabs.width)
                val background = row.last()
                val left = row.indexOfFirst { it != background }
                val right = row.indexOfLast { it != background }
                assertTrue("The selected source must have an indicator", left >= 0)
                return Rect(left, 0, right + 1, 1)
            }
            val first = marker("source-first")
            requireNotNull(tabs.getTabAt(1)).select()
            repeat(13) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            val middle = marker("source-middle")
            assertTrue("The leading edge should stretch: $first, $middle", middle.width() > first.width())
            requireNotNull(tabs.getTabAt(0)).select()
            assertEquals(middle, marker("source-reverse"))
            repeat(36) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            assertEquals(first, marker("source-rest"))
            assertEquals(0, tabs.selectedTabPosition)
            requireNotNull(tabs.getTabAt(1)).select()
            repeat(25) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            val landing = marker("source-landing")
            repeat(12) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            val settled = marker("source-second")
            assertTrue("The indicator should move to the second tab", settled.centerX() > first.centerX())
            assertEquals("The last moving frame should meet the resting indicator", settled, landing)
        }
    }

    @Config(qualifiers = "en-rUS-w1240dp-h775dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun sourceChangesKeepTheActiveLabelAndPage() = withPreviewFrameClock {
        val lrclib = LyricsSearchSource.LRCLIB
        fixture.launch(listOf(netease, lrclib), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content, height = 775, width = 1240)
            val tabs = descendants(content).filterIsInstance<TabLayout>().single()
            val pager = descendants(content).filterIsInstance<androidx.viewpager2.widget.ViewPager2>().single()
            val active = requireNotNull(tabs.getTabAt(1))
            val label = requireNotNull(active.customView)
            active.select()
            fixture.layout(content, height = 775, width = 1240)
            assertEquals(1, pager.currentItem)
            fun x() = IntArray(2).also(label::getLocationInWindow)[0]
            fun toggle(source: LyricsSearchSource) {
                val sheet = fixture.showSources(activity)
                val picker = descendants(sheet.requireDialog().window!!.decorView)
                val name = activity.localizedLyricsProviderName(source.key)
                assertTrue(picker.single { it.contentDescription == name }.performClick())
                assertTrue(
                    picker.filterIsInstance<MaterialButton>()
                    .single { it.text == activity.getString(R.string.ui_apply) }.performClick(),
                )
                fixture.renderPendingState()
                fixture.layoutFrame(content, height = 775, width = 1240)
            }
            fun frames(count: Int) = repeat(count) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            val right = x()
            val removed = requireNotNull(tabs.getTabAt(0)?.customView)
            toggle(netease)
            frames(4)
            assertTrue(removed.isAttachedToWindow)
            assertTrue(removed.alpha > 0f && removed.alpha < 1f)
            val removal = renderPixels(tabs, "source-removal-frame")
            assertTrue(
                "The indicator must stay at the bottom during removal",
                removal.takeLast(tabs.width).any { it != removal.last() },
            )
            frames(2)
            assertSame("The retained source must keep its label", label, tabs.getTabAt(0)?.customView)
            assertTrue(label.isShown)
            val movingLeft = x()
            frames(30)
            val left = x()
            assertFalse(removed.isAttachedToWindow)
            assertTrue("Expected a slide: $right, $movingLeft, $left", movingLeft in (left + 1) until right)
            assertEquals(0, pager.currentItem)
            assertEquals(0, tabs.selectedTabPosition)
            assertTrue(label.isSelected)
            toggle(netease)
            frames(8)
            assertSame(label, tabs.getTabAt(1)?.customView)
            assertTrue(x() in (left + 1) until right)
            frames(30)
            assertEquals(right, x())
            assertEquals(1, tabs.selectedTabPosition)
            assertEquals(1, pager.currentItem)
            assertTrue(label.isSelected)
            toggle(lrclib)
            frames(35)
            assertEquals(1, tabs.tabCount)
            assertEquals(0, tabs.selectedTabPosition)
            assertEquals(0, pager.currentItem)
            assertFalse(label.isAttachedToWindow)
        }
    }

    @Config(qualifiers = "en-rUS-w320dp-h900dp-mdpi")
    @Test fun sourceChangesPreserveHorizontalScrollAndFadeWithoutMotion() = withPreviewFrameClock {
        val sources = LyricsSearchSource.onlineSources.toList()
        val originalScale = ValueAnimator.getDurationScale()
        fun setScale(value: Float) {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, value),
            )
        }
        fixture.launch(sources, fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content, width = 320)
            val tabs = descendants(content).filterIsInstance<TabLayout>().single()
            fun toggleLast() {
                val picker = descendants(fixture.showSources(activity).requireDialog().window!!.decorView)
                val name = activity.localizedLyricsProviderName(sources.last().key)
                assertTrue(picker.single { it.contentDescription == name }.performClick())
                assertTrue(
                    picker.filterIsInstance<MaterialButton>()
                    .single { it.text == activity.getString(R.string.ui_apply) }.performClick(),
                )
                fixture.renderPendingState()
                fixture.layoutFrame(content, width = 320)
            }
            try {
                setScale(0f)
                tabs.scrollTo(50, 0)
                val scroll = tabs.scrollX
                assertTrue("A narrow source strip must scroll", scroll > 0)
                toggleLast()
                fixture.layout(content, width = 320)
                assertEquals(sources.size - 1, tabs.tabCount)
                assertEquals("Removing the last source must preserve the visible strip", scroll, tabs.scrollX)
                toggleLast()
                repeat(5) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
                val added = requireNotNull(tabs.getTabAt(tabs.tabCount - 1)?.customView)
                assertTrue(added.alpha > 0f && added.alpha < 1f)
                assertEquals(0f, added.translationX)
                assertEquals(1f, added.scaleX)
                fixture.layout(content, width = 320)
                assertEquals(1f, added.alpha)
                assertEquals(scroll, tabs.scrollX)
            } finally {
                setScale(originalScale)
            }
        }
    }

    @Config(qualifiers = "en-rUS-w1240dp-h775dp-land-mdpi")
    @Test fun previewBackRestoresTheQuerySourceAndReadingPositionAfterResize() {
        val lrclib = LyricsSearchSource.LRCLIB
        fixture.access.candidates = (1..24).map { index ->
            LyricsCandidate(lrclib, index.toString(), target.copy(title = "Match $index"), 1.0)
        }
        fixture.access.fetchResult = ManualLyricsFetchResult.Available(
            LyricsProviderResult(providerId = lrclib.key, providerName = "LRCLIB", lineLrc = "[00:01.000]Preview lyric"),
        )
        fixture.launch(listOf(netease, lrclib), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content, height = 775, width = 1240)
            val query = listOf("Edited title", "Edited artist")
            descendants(content).filterIsInstance<EditText>()
                .filter { it.isShown }.zip(query).forEach { (input, text) -> input.setText(text) }
            assertTrue(fixture.button(activity, R.string.search_regular_search).performClick())
            fixture.finishRequests()
            appBar(content).setExpanded(false, false)
            fixture.layout(content, height = 775, width = 1240)
            fun tabs(root: View) = descendants(root).filterIsInstance<TabLayout>().single()
            tabs(content).getTabAt(1)!!.select()
            fixture.layout(content, height = 775, width = 1240)
            val list = wordList(content)
            val manager = list.layoutManager as LinearLayoutManager
            manager.scrollToPositionWithOffset(8, -10)
            fixture.layout(content, height = 775, width = 1240)
            val first = manager.findFirstVisibleItemPosition()
            val firstRow = requireNotNull(manager.findViewByPosition(first))
            val top = firstRow.top
            val title = visibleTextViews(firstRow).first().text.toString()
            assertTrue(first > 0)
            val candidate = requireNotNull(manager.findViewByPosition(first + 1))
            val entry = visibleTextViews(candidate).first().text.toString()

            fun openPreview(current: LyricsSearchActivity, width: Int, height: Int) {
                val root = fixture.content(current)
                assertTrue(fixture.row(current, entry).performClick())
                fixture.finishRequests()
                fixture.layout(root, height, width)
                assertTrue(fixture.button(current, R.string.search_apply_current).isEnabled)
                assertTrue(visibleTextViews(root).any { it.text.toString().contains("Preview lyric") })
            }

            fun assertRestored(current: LyricsSearchActivity, width: Int, height: Int) {
                val root = fixture.content(current)
                fixture.layout(root, height, width)
                assertEquals(1, tabs(root).selectedTabPosition)
                val restored = wordList(root)
                val layout = restored.layoutManager as LinearLayoutManager
                assertEquals(first, layout.findFirstVisibleItemPosition())
                val restoredRow = requireNotNull(layout.findViewByPosition(first))
                assertEquals(title, visibleTextViews(restoredRow).first().text.toString())
                assertEquals(top, restoredRow.top)
                appBar(root).setExpanded(true, false)
                fixture.layout(root, height, width)
                assertEquals(
                    query, descendants(root).filterIsInstance<EditText>()
                    .filter { it.isShown }.map { it.text.toString() },
                )
                appBar(root).setExpanded(false, false)
                fixture.layout(root, height, width)
            }

            openPreview(activity, 1240, 775)
            descendants(content).single { it.contentDescription == activity.getString(R.string.ui_back) }.performClick()
            assertRestored(activity, 1240, 775)
            openPreview(activity, 1240, 775)
            fixture.layout(content, height = 720, width = 550)
            assertTrue("Search preview spills past the resized window", appBar(content).width <= 550)
            RuntimeEnvironment.setQualifiers("en-rUS-w550dp-h720dp-port-mdpi")
            controller.recreate()
            val resized = controller.get()
            fixture.layout(fixture.content(resized), height = 720, width = 550)
            assertTrue(fixture.button(resized, R.string.search_apply_current).isEnabled)
            resized.onBackPressedDispatcher.onBackPressed()
            assertRestored(resized, 550, 720)
        }
    }

    @Test fun formWithoutSourcesRemainsBoundedAtKeyboardHeights() {
        fixture.launch(emptyList(), fixture.intent(target)).use { controller ->
            val content = fixture.content(controller.get())
            val query = descendants(content).asSequence().filterIsInstance<NestedScrollView>()
                .single { it.isShown && descendants(it).any { child -> child is EditText } }
            val appBar = appBar(content)
            for (height in listOf(1000, 300, 180, 1000)) {
                fixture.layout(content, height)
                assertEquals(View.GONE, appBar.visibility)
                assertEquals(View.VISIBLE, query.visibility)
                query.scrollTo(0, 100_000)
                val range = (query.getChildAt(0).height - query.height).coerceAtLeast(0)
                assertEquals(range, query.scrollY)
                query.scrollTo(0, 0)
                assertEquals(0, query.scrollY)
                assertTrue(descendants(query).filterIsInstance<EditText>().any(View::isShown))
            }
        }
    }

    @Test fun selectingSourcesBeforeSearchKeepsTheSameEditedForm() {
        fixture.launch(emptyList(), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            val appBar = appBar(content)
            val query = descendants(content).asSequence().filterIsInstance<NestedScrollView>()
                .single { it.isShown && descendants(it).any { child -> child is EditText } }
            val input = descendants(query).filterIsInstance<EditText>().first()
            input.setText("Edited query")
            fixture.layout(content)

            val sheet = fixture.showSources(activity)
            val picker = descendants(sheet.requireDialog().window!!.decorView)
            val sourceChoice = picker.single {
                it.contentDescription == activity.localizedLyricsProviderName(spicy.key)
            }
            assertTrue(sourceChoice.performClick())
            assertTrue(
                picker.filterIsInstance<MaterialButton>()
                .single { it.text == activity.getString(R.string.ui_apply) }.performClick(),
            )

            for (height in listOf(1000, 300, 180, 1000)) {
                fixture.layout(content, height)
                assertEquals(View.VISIBLE, appBar.visibility)
                assertEquals(View.GONE, query.visibility)
                assertSame(input, descendants(appBar).filterIsInstance<EditText>().first())
                assertEquals("Edited query", input.text.toString())
            }
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun spicyIdEntryIsAvailableBeforeSearchAndOnlyExactRowsHaveBadge() {
        val app = RuntimeEnvironment.getApplication()
        val dark = ThemeSettingsStore.isDark(app)
        ThemeSettingsStore.setDark(app, enabled = true)
        try {
            val song = SongIdentity("8bit Voyager", "Kankitsu", "Groundbreaking Compilation Album", 140000)
            val exact = LyricsCandidate(spicy, spotifyId, song, 0.0, spotifyIdMatch = true)
            val other = LyricsCandidate(spicy, "0X5X6D3kZyDEG8Im1LQaVf", song.copy(title = "8 Bit Voyager (Energy Sound Version)"), 0.9)
            fixture.access.candidates = listOf(other)
            fixture.access.spotifyIdResult = SpotifyIdLyricsResult(
                exact, LyricsProviderResult("spicy", "Spicy", "[00:01.00]Hello"),
            )

            fixture.launch(listOf(spicy), fixture.intent(target).putExtra("search.spotifyId", spotifyId)).use { controller ->
                val activity = controller.get()
                val content = fixture.content(activity)
                fixture.layout(content)
                val fragment = spotifyDialog(activity)
                val dialog = fragment.requireDialog()
                val field = descendants(dialog.window!!.decorView).filterIsInstance<TextInputLayout>().single()
                field.editText!!.setText("spotify:episode:$spotifyId")
                dialog.findViewById<View>(android.R.id.button1).performClick()
                assertTrue(dialog.isShowing)
                assertNotNull(field.error)
                fragment.dismissNow()

                submitSearch(activity)
                val visibleTexts = visibleTextViews(content).map { it.text.toString() }
                assertTrue(visibleTexts.contains(song.title))
                assertTrue(visibleTexts.any { song.artist in it && spotifyId in it })
                assertEquals(
                    1, visibleTextViews(content).count {
                        it.contentDescription == activity.getString(R.string.search_id_match)
                    },
                )
            }
        } finally {
            ThemeSettingsStore.setDark(app, enabled = dark)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun spotifyPreviewKeepsTitleIdAndDisplaysTheActualTimingPrecision() {
        val song = SongIdentity("Fetched song", "Fetched artist", "Fetched album", 10000)
        val candidate = LyricsCandidate(spicy, spotifyId, song, 0.0, spotifyIdMatch = true)
        for ((type, label) in listOf("Line" to R.string.search_line_lyrics, "Syllable" to R.string.search_word_lyrics)) {
            val raw = JSONObject(spicyFixture(type)).apply {
                getJSONObject("track").put("id", spotifyId)
                getJSONObject("response").getJSONObject("Body").put("id", spotifyId)
            }
            val lyrics = SpicyLyricsParser.parse(raw.toString(), "key", System.currentTimeMillis())!!
            fixture.access.spotifyIdResult = SpotifyIdLyricsResult(candidate, lyrics)
            fixture.launch(listOf(spicy), fixture.intent(target)).use { controller ->
                val activity = controller.get()
                val content = fixture.content(activity)
                fixture.layout(content)
                val dialog = spotifyDialog(activity).requireDialog()
                val field = descendants(dialog.window!!.decorView).filterIsInstance<TextInputLayout>().single()
                field.editText!!.setText(spotifyId)
                assertTrue(dialog.findViewById<View>(android.R.id.button1).performClick())
                fixture.finishRequests()
                fixture.layout(content)
                selectRow(activity, song.title)

                val visible = visibleTextViews(content)
                val texts = visible.map { it.text.toString() }
                assertTrue(texts.contains(song.title))
                assertTrue(texts.any { spotifyId in it })
                assertTrue(texts.contains(activity.getString(label)))
                val lyricText = visible.single { it.isTextSelectable }.text.toString()
                if (type == "Line") {
                    assertEquals(lyrics.lineLrc, lyricText)
                    assertFalse(lyricText.contains('<'))
                    assertFalse(texts.contains(activity.getString(R.string.search_word_lyrics)))
                } else {
                    assertTrue(lyricText.contains("<00:01.001>Hel<00:01.432><00:01.567>"))
                    assertTrue(lyricText.endsWith("<00:03.789>"))
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun choosingUnisonShowsLinkedCreditsInTheNarrowPreview() {
        val source = LyricsSearchSource.UNISON
        val song = target.copy(title = "Unison candidate")
        val keyId = "0123456789abcdef".repeat(4)
        setPreview(
            source, song, LyricsProviderResult(
                "unison", "Unison", "[00:01.00]A line",
                unisonOrigin = UnisonLyricsOrigin(42L, "testVideoId", keyId, "Contributor"),
            ),
        )

        fixture.launch(emptyList(), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val sheet = fixture.showSources(activity)
            val picker = descendants(sheet.requireDialog().window!!.decorView)
            val choice = picker.single { it.contentDescription == activity.getString(R.string.provider_unison) }
            assertTrue(choice.performClick())
            assertTrue(
                picker.filterIsInstance<MaterialButton>()
                .single { it.text == activity.getString(R.string.ui_apply) }.performClick(),
            )
            assertTrue(LyricsSettingsStore.getLyricsSearchSources(activity).isEmpty())

            submitSearch(activity, width = 320)
            selectRow(activity, song.title, width = 320)

            val credit = visibleTextViews(fixture.content(activity)).single {
                it.text.toString() == activity.getString(R.string.provider_unison_attribution) + " · Contributor"
            }
            val linked = credit.text as Spanned
            assertEquals(
                setOf("https://unison.betterlyrics.org/song/testVideoId", "https://unison.betterlyrics.org/curator/$keyId"),
                linked.getSpans(0, linked.length, URLSpan::class.java).map { it.url }.toSet(),
            )
            assertTrue(credit.movementMethod is LinkMovementMethod)
            assertTrue(fixture.button(activity, R.string.search_apply_current).isEnabled)
        }
    }

    @Test fun untimedPreviewShowsParagraphsTranslationAndAnEnabledApplyAction() {
        val source = LyricsSearchSource.LRCLIB
        val song = target.copy(title = "Untimed candidate")
        val untimed = UntimedLyrics("First line\n\n第二段", "Translation\n\n译文")
        val lyrics = LyricsProviderResult("lrclib", "LRCLIB", "", untimedLyrics = untimed)
        setPreview(source, song, lyrics)

        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            submitSearch(activity)
            selectRow(activity, song.title)
            val texts = visibleTextViews(fixture.content(activity)).map { it.text.toString() }
            assertTrue(texts.contains(activity.getString(R.string.ui_untimed_lyrics)))
            assertTrue(texts.contains(activity.getString(R.string.search_untimed_notice)))
            assertTrue(texts.contains(untimed.text))
            assertTrue(texts.contains(untimed.translatedText))
            assertTrue(fixture.button(activity, R.string.search_apply_current).isEnabled)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun previewCopiesDisplayedLyricsAndTranslation() = verifyPreviewCopy(400, "Copy lyrics")

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun narrowChinesePreviewCopiesDisplayedLyricsAndTranslation() = verifyPreviewCopy(320, "复制歌词")

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h900dp-mdpi")
    fun copyFailureAppearsBelowItsHeadingAndClearsAfterRetryOrLeavingPreview() {
        val song = target.copy(title = "Preview with translation")
        val lyrics = "[00:01.00]Original lyric"
        val translation = "[00:01.00]歌词译文"
        setPreview(netease, song, LyricsProviderResult("netease", "NetEase", lyrics, translatedLrc = translation))

        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity, width = 320)
            selectRow(activity, song.title, width = 320)
            val clipboard = requireNotNull(activity.getSystemService(ClipboardManager::class.java))
            val serviceContext = Shadow.extract<ShadowContextImpl>(activity.baseContext)
            val failureText = activity.getString(R.string.search_copy_failed)

            fun visibleErrors() = visibleTextViews(content).filter { it.text.toString() == failureText }

            for ((label, expected) in listOf(R.string.search_copy_lyrics to lyrics, R.string.search_copy_translation to translation)) {
                val copy = descendants(content).filterIsInstance<LyricsPreviewCopyButton>()
                    .single { it.isShown && it.contentDescription == activity.getString(label) }
                serviceContext.setSystemService(Context.CLIPBOARD_SERVICE, null)
                assertTrue(copy.performClick())
                fixture.layout(content, width = 320)

                val error = visibleErrors().singleOrNull()
                assertNotNull("Expected one visible copy failure", error)
                val heading = copy.parent as View
                val location = IntArray(2)
                heading.getLocationInWindow(location)
                val headingBottom = location[1] + heading.height
                requireNotNull(error).getLocationInWindow(location)
                assertEquals("Copy failure belongs below the pressed button's heading", headingBottom, location[1])
                assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, error.accessibilityLiveRegion)

                serviceContext.setSystemService(Context.CLIPBOARD_SERVICE, clipboard)
                assertTrue(copy.performClick())
                assertEquals(expected, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
                assertTrue(visibleErrors().isEmpty())
            }

            serviceContext.setSystemService(Context.CLIPBOARD_SERVICE, null)
            val copy = descendants(content).filterIsInstance<LyricsPreviewCopyButton>()
                .single { it.isShown && it.contentDescription == activity.getString(R.string.search_copy_lyrics) }
            assertTrue(copy.performClick())
            assertEquals(1, visibleErrors().size)
            activity.onBackPressedDispatcher.onBackPressed()
            fixture.finishRequests()
            fixture.layout(content, width = 320)

            selectRow(activity, song.title, width = 320)
            assertTrue(visibleErrors().isEmpty())
        }
    }

    @Test fun mockedApplePreviewDisplaysAndCopiesOverlappingVocalsInOrder() {
        val source = LyricsSearchSource.APPLE
        val song = target.copy(title = "Overlapping vocals")
        val response = """
            {
              "ok": true,
              "lrc": "[00:01.00]We go home (oh yeah)",
              "word_by_word": [{
                "start_ms": 1000,
                "end_ms": 4000,
                "text": "We go home (oh yeah)",
                "segments": [
                  {"text": "We ", "start_ms": 1000, "end_ms": 1500},
                  {"text": "go ", "start_ms": 1500, "end_ms": 2000},
                  {"text": "home", "start_ms": 2000, "end_ms": 3000},
                  {"text": "(oh ", "start_ms": 1750, "end_ms": 2500},
                  {"text": "yeah)", "start_ms": 2500, "end_ms": 4000}
                ]
              }]
            }
        """.trimIndent()
        val lyrics = requireNotNull(AppleLyricsProvider.parse(response, song.title, song.artist, song.album, song.durationMs))
        val expected = """
            [00:01.00]<00:01.00>We <00:01.50>go <00:02.00>home<00:03.00>
            [00:01.75]<00:01.75>(oh <00:02.50>yeah)<00:04.00>
        """.trimIndent()
        setPreview(source, song, lyrics)

        fixture.launch(listOf(source), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            submitSearch(activity)
            selectRow(activity, song.title)
            val content = fixture.content(activity)
            val displayed = visibleTextViews(content).single { it.isTextSelectable }
            assertEquals(expected, displayed.text.toString())

            val copy = descendants(content).filterIsInstance<LyricsPreviewCopyButton>()
                .single { it.isShown && it.contentDescription == activity.getString(R.string.search_copy_lyrics) }
            assertTrue(copy.performClick())
            val clipboard = requireNotNull(activity.getSystemService(ClipboardManager::class.java))
            assertEquals(expected, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        }
    }

    private fun verifyPreviewCopy(width: Int, copyLabel: String) {
        val song = target.copy(title = "あのね", durationMs = 199_000)
        val original = "[00:00.64]ただ君を歌う\n[00:04.00]夜空を見上げる\n"
        val translation = "[00:00.64]只想唱你的歌\n[00:04.00]抬头仰望夜空"
        setPreview(netease, song, LyricsProviderResult("netease", "NetEase Lyrics", original, translatedLrc = translation))

        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            val clipboard = activity.getSystemService(ClipboardManager::class.java)!!
            submitSearch(activity, width)
            selectRow(activity, song.title, width)

            val (copyLyrics, copyTranslation) = descendants(content).filterIsInstance<LyricsPreviewCopyButton>()
                .filter { it.isShown }
            assertEquals(copyLabel, copyLyrics.contentDescription)
            assertEquals(activity.getString(R.string.search_copy_translation), copyTranslation.contentDescription)
            for (button in listOf(copyLyrics, copyTranslation)) {
                assertNull(button.tooltipText)
                val row = button.parent as ViewGroup
                assertEquals(row.width, button.right)
                assertTrue(row.getChildAt(0).right <= button.left)
                assertEquals(48, button.width)
                assertEquals(48, button.height)
            }
            assertTrue(copyLyrics.performClick())
            assertEquals(original, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            assertEquals(activity.getString(R.string.search_copied), ViewCompat.getStateDescription(copyLyrics))
            assertNull(ViewCompat.getStateDescription(copyTranslation))

            assertTrue(copyTranslation.performClick())
            assertEquals(translation, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            ShadowLooper.idleMainLooper(1200, TimeUnit.MILLISECONDS)
            assertNull(ViewCompat.getStateDescription(copyLyrics))
            assertNull(ViewCompat.getStateDescription(copyTranslation))
        }
    }

    @Test fun wordSearchEntryPrefillsAllMetadataAndKeepsTheCurrentActivity() {
        val song = target.copy(album = "Fixture album", durationMs = 242000)
        fixture.launch(listOf(netease), fixture.intent(song)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content)
            val dialog = fixture.wordSearchDialog(activity).requireDialog()
            assertNull(shadowOf(activity).nextStartedActivity)
            val views = descendants(dialog.window!!.decorView)
            val fields = views.filterIsInstance<TextInputLayout>()
            assertEquals("8bit Voyager", fields[0].editText!!.text.toString())
            assertEquals("Lime", fields[1].editText!!.text.toString())
            assertEquals("Fixture album", fields[2].editText!!.text.toString())
            assertEquals("4:02", fields[3].editText!!.text.toString())
            assertFalse(fields[2].isShown)
            assertFalse(fields[3].isShown)
            views.filterIsInstance<MaterialButton>()
                .single { it.text.toString() == activity.getString(R.string.search_match_options) }.performClick()
            assertTrue(fields[2].isShown)
            assertTrue(fields[3].isShown)
            assertEquals("Fixture album", fields[2].editText!!.text.toString())
            assertEquals("4:02", fields[3].editText!!.text.toString())
            assertTrue(visibleTextViews(content).any { it.text == activity.getString(R.string.search_try_word_search) })
        }
    }

    @Test
    @Config(qualifiers = "zh-rTW-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wordCatalogueAndPreviewShowSuppliersAndKeepApplyReachable() {
        fixture.access.onWordPage = { provider, query, page ->
            if (provider == supplier) throw IllegalStateException("parse failed")
            ManualWordPage(listOf(ManualWordRecording(provider, "42", query.copy(title = "${provider.key} recording"))), page)
        }
        val lyrics = LyricsProviderResult("qq", "QQ", "[00:01.000]你好", wordByWordLines = words)
        fixture.access.onRecording = { recording ->
            ManualWordDetails(listOf(ManualWordVersion(recording.id, recording.source, recording.song, lyrics)))
        }
        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content)
            fixture.submitWordSearch(activity)
            fixture.finishRequests()
            fixture.layout(content)

            val labels = visibleTextViews(content)
            assertTrue(labels.any { "酷狗" in it.text })
            assertTrue(labels.any { "QQ 音樂" in it.text })
            assertTrue(labels.any { it.text == activity.getString(R.string.search_regular_search) })
            assertTrue(labels.any { it.text == activity.getString(R.string.search_lyrics) })
            val retryLabel = activity.getString(R.string.search_retry)
            assertFalse(labels.filterIsInstance<MaterialButton>().any { it.text.toString() == retryLabel })
            val retryRow = labels.single { it.isClickable && retryLabel in it.text }
            assertTrue(retryRow.height >= 48)
            assertEquals(0f, retryRow.elevation, 0.001f)

            selectRow(activity, "qq recording")
            val wordVersion = visibleTextViews(content).single { "QQ 音樂" in it.text && "逐字" in it.text }
            selectRow(activity, wordVersion.text.toString())
            val apply = fixture.button(activity, R.string.search_apply_current)
            assertTrue(apply.isEnabled)
            val bounds = Rect()
            assertTrue(apply.getGlobalVisibleRect(bounds))
            assertTrue(bounds.height() >= 48 && bounds.bottom <= 900)
            assertTrue(apply.performClick())
            fixture.finishRequests()
            assertEquals(listOf(target to lyrics), fixture.access.applied)
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    @Config(qualifiers = "zh-rTW-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun recordingCatalogueAndIndependentTimingChoicesAreVisible() {
        val recording = ManualWordRecording(supplier, "42", target.copy(title = "Catalogue recording"))
        fixture.access.onWordPage = { provider, _, page ->
            ManualWordPage(if (provider == supplier) listOf(recording) else emptyList(), page, hasMore = provider == supplier)
        }
        val line = ManualWordVersion("42", supplier, recording.song, LyricsProviderResult("netease", "netease", "[00:01.000]你好"))
        fixture.access.onRecording = {
            ManualWordDetails(listOf(line, line.copy(lyrics = line.lyrics.copy(wordByWordLines = words))))
        }
        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content)
            fixture.submitWordSearch(activity)
            fixture.finishRequests()
            fixture.layout(content)
            val catalogueTexts = visibleTextViews(content)
            val recordingTitle = catalogueTexts.single { it.text.toString() == recording.song.title }
            val recordingRow = requireNotNull(wordList(content).findContainingItemView(recordingTitle))
            val provider = activity.localizedLyricsProviderName(supplier.key)
            assertEquals(
                listOf(recording.song.title, "$provider · ${recording.song.artist}"),
                visibleTextViews(recordingRow).map { it.text.toString() }.filter { it.isNotBlank() },
            )
            assertEquals(1, catalogueTexts.count { it.text.toString() == activity.getString(R.string.search_more_songs) })

            selectRow(activity, recording.song.title)
            val versionTexts = visibleTextViews(content).map { it.text.toString() }
            assertTrue(versionTexts.any { activity.getString(R.string.search_version_line) in it })
            assertTrue(versionTexts.any { activity.getString(R.string.search_version_word) in it })
            assertTrue(versionTexts.contains(activity.getString(R.string.search_back_recordings)))
            assertEquals(2, wordList(content).adapter!!.itemCount)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun catalogueKeepsPaginationAtTheEndWithoutRecordingWarnings() {
        val recordings = (1..30).map { index ->
            ManualWordRecording(supplier, index.toString(), target.copy(album = "Album $index"), requiresConfirmation = index == 1)
        }
        fixture.access.onWordPage = { provider, _, page ->
            ManualWordPage(if (provider == supplier) recordings else emptyList(), page, hasMore = provider == supplier)
        }
        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content)
            fixture.submitWordSearch(activity)
            fixture.layout(content)
            assertTrue(descendants(content).filterIsInstance<LyricsLoadingView>().any { it.isShown })
            assertFalse(visibleTextViews(content).any { "Album 1" in it.text })

            fixture.finishRequests()
            appBar(content).setExpanded(false, false)
            fixture.layout(content)
            assertFalse(descendants(content).filterIsInstance<LyricsLoadingView>().any { it.isShown })
            val moreText = activity.getString(R.string.search_more_songs)
            assertFalse(visibleTextViews(content).any { it.text == moreText })
            val list = wordList(content)
            assertFalse(descendants(list).filterIsInstance<ImageButton>().any { it.isShown })

            list.scrollToPosition(list.adapter!!.itemCount - 1)
            fixture.layout(content)
            val footer = visibleTextViews(content).single { it.text == moreText }
            val bounds = Rect()
            assertTrue(footer.getGlobalVisibleRect(bounds))
            assertTrue(bounds.height() >= 48)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun paginationPreservesTheVisibleSongAndOffsetAcrossLoadingAndBackgroundDiffing() =
        verifyPaginationViewport(appendRows = true)

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun anEmptyFinalPageKeepsTheReadingPositionAndShowsTheEndOfResults() =
        verifyPaginationViewport(appendRows = false)

    private fun verifyPaginationViewport(appendRows: Boolean) {
        val firstPage = (1..30).map { index -> ManualWordRecording(supplier, index.toString(), target.copy(title = "Song $index")) }
        val secondPage = if (appendRows) (31..50).map { index ->
            ManualWordRecording(supplier, index.toString(), target.copy(title = "Song $index"))
        } else emptyList()
        fixture.access.onWordPage = { provider, _, page ->
            when {
                provider != supplier -> ManualWordPage(emptyList(), page)
                page == 1 -> ManualWordPage(firstPage, page, hasMore = true)
                else -> ManualWordPage(secondPage, page)
            }
        }
        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            fixture.layout(content)
            fixture.submitWordSearch(activity)
            fixture.finishRequests()
            val appBar = appBar(content)
            appBar.setExpanded(false, false)
            fixture.layout(content)
            val list = wordList(content)
            list.scrollToPosition(list.adapter!!.itemCount - 1)
            fixture.layout(content)
            val manager = list.layoutManager as LinearLayoutManager
            val position = manager.findFirstVisibleItemPosition()
            assertTrue(position in 1 until firstPage.size)
            val id = list.adapter!!.getItemId(position)
            val top = manager.findViewByPosition(position)!!.top
            val title = visibleTextViews(manager.findViewByPosition(position)!!).first().text.toString()
            val appBarBottom = appBar.bottom
            val footer = list.findViewHolderForAdapterPosition(firstPage.size)!!.itemView
            val footerTop = footer.top
            fun assertReadingPosition() {
                assertSame(list, wordList(content))
                assertEquals(position, manager.findFirstVisibleItemPosition())
                assertEquals(id, list.adapter!!.getItemId(position))
                val firstRow = manager.findViewByPosition(position)!!
                assertEquals(title, visibleTextViews(firstRow).first().text.toString())
                assertEquals(top, firstRow.top)
                assertEquals(appBarBottom, appBar.bottom)
            }

            val more = visibleTextViews(footer).single { it.text == activity.getString(R.string.search_more_songs) }
            assertTrue(more.performClick())
            fixture.layout(content)
            assertReadingPosition()
            val progress = descendants(footer).filterIsInstance<LyricsLoadingView>().single { it.isShown }
            assertEquals(footerTop, footer.top)
            assertEquals(1, descendants(content).filterIsInstance<LyricsLoadingView>().count { it.isShown })

            fixture.finishRequests()
            fixture.layout(content)
            assertReadingPosition()
            if (appendRows) {
                assertSame(progress, descendants(footer).filterIsInstance<LyricsLoadingView>().single { it.isShown })
            }
            fixture.finishDiffs()
            fixture.layout(content)
            val expectedCount = firstPage.size + secondPage.size + 1
            assertEquals(expectedCount, list.adapter!!.itemCount)
            assertReadingPosition()
            assertFalse(descendants(content).filterIsInstance<LyricsLoadingView>().any { it.isShown })
            list.scrollToPosition(expectedCount - 1)
            fixture.layout(content)
            val end = visibleTextViews(list).single { it.text == activity.getString(R.string.search_no_more_results) }
            assertFalse(end.isClickable)
            assertFalse(visibleTextViews(list).any { it.text == activity.getString(R.string.search_more_songs) })
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun repeatedSearchKeepsMatchingRowsThroughLoadingAndMovesThemIntoRankOrder() = withPreviewFrameClock {
        fun song(name: String, score: Double) = LyricsCandidate(netease, name, target.copy(title = name), score)
        fixture.access.candidates = listOf(song("First", 1.0), song("Kept", 0.8), song("Removed", 0.5))
        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            val list = wordList(content)
            val kept = fixture.row(activity, "Kept")
            val oldTop = kept.top
            val destination = fixture.row(activity, "First").top
            assertTrue(oldTop > destination)
            fixture.access.candidates = listOf(song("Kept", 1.0), song("First", 0.8), song("Added", 0.6))
            assertTrue(fixture.button(activity, R.string.search_regular_search).performClick())
            fixture.layout(content)
            assertTrue("Keep the existing song visible while refreshing", kept.isShown && kept.alpha > 0f)
            kept.performClick()
            fixture.finishRequests()
            fixture.layout(content)
            assertSame(list, wordList(content))
            assertSame(kept, fixture.row(activity, "Kept"))
            var moving = false
            var entering = false
            observeDiffFrames(content, list) {
                if (kept.isShown && (kept.y > destination) && (kept.y < oldTop) && (kept.alpha == 1f)) moving = true
                val added = visibleTextViews(list).firstOrNull { it.text.toString() == "Added" }
                val row = added?.let(list::findContainingItemView)
                if ((row != null) && (row.alpha > 0f) && (row.alpha < 1f)) entering = true
            }
            assertTrue("The retained song should travel between ranks", moving)
            assertTrue("Inserted songs should fade in", entering)
            assertSame(kept, fixture.row(activity, "Kept"))
            assertEquals(destination.toFloat(), kept.y, 0f)
            assertEquals(1f, fixture.row(activity, "Added").alpha)
            assertFalse(visibleTextViews(list).any { it.text.toString() == "Removed" })
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun newerSearchSupersedesAPendingDiffAndCanFinishEmpty() {
        fun song(name: String) = LyricsCandidate(netease, name, target.copy(title = name), 1.0)
        fixture.access.candidates = listOf(song("Original"))
        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            val original = fixture.row(activity, "Original")
            fixture.access.candidates = listOf(song("Outdated"))
            submitSearch(activity)
            fixture.access.candidates = emptyList()
            assertTrue(fixture.button(activity, R.string.search_regular_search).performClick())
            fixture.layout(content)
            fixture.finishDiffs()
            fixture.layout(content)
            assertSame(original, fixture.row(activity, "Original"))
            assertFalse(visibleTextViews(content).any { it.text == "Outdated" })
            fixture.finishRequests()
            fixture.layout(content)
            assertEquals(0, wordList(content).adapter!!.itemCount)
            assertTrue(visibleTextViews(content).any { it.text == activity.getString(R.string.search_empty) })
            assertFalse(original.isShown)
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h900dp-mdpi")
    fun reducedMotionRefreshFadesInPlace() = withPreviewFrameClock {
        val scale = ValueAnimator.getDurationScale()
        fun setScale(value: Float) {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, value),
            )
        }
        fixture.access.candidates = listOf(LyricsCandidate(netease, "1", target.copy(title = "Before"), 1.0))
        fixture.launch(listOf(netease), fixture.intent(target)).use { controller ->
            val activity = controller.get()
            val content = fixture.content(activity)
            submitSearch(activity)
            val list = wordList(content)
            fixture.access.candidates = listOf(LyricsCandidate(netease, "2", target.copy(title = "After"), 1.0))
            try {
                setScale(0f)
                assertTrue(fixture.button(activity, R.string.search_regular_search).performClick())
                fixture.layout(content)
                fixture.finishRequests()
                fixture.layout(content)
                assertEquals("Results should have faded out", 0f, list.alpha, 0f)
                var fading = false
                observeDiffFrames(content, list) {
                    if (list.isShown && (list.alpha > 0f) && (list.alpha < 1f)) {
                        assertEquals(0f, list.translationY)
                        for (index in 0 until list.childCount) assertEquals(0f, list.getChildAt(index).translationY)
                        fading = true
                    }
                }
                assertTrue("Reduced motion should fade the refreshed list in place", fading)
                assertEquals(1f, list.alpha)
                assertTrue(fixture.row(activity, "After").isShown)
            } finally {
                setScale(scale)
            }
        }
    }

    private fun observeDiffFrames(content: View, list: RecyclerView, onFrame: () -> Unit) {
        val sample = object : Runnable {
            override fun run() {
                onFrame()
                list.postOnAnimation(this)
            }
        }
        list.postOnAnimation(sample)
        try {
            fixture.finishDiffs()
            fixture.layoutFrame(content)
            repeat(24) { ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS) }
            fixture.layout(content)
        } finally {
            list.removeCallbacks(sample)
        }
    }

    private fun submitSearch(activity: LyricsSearchActivity, width: Int = 400) {
        fixture.layout(fixture.content(activity), width = width)
        assertTrue(fixture.button(activity, R.string.search_regular_search).performClick())
        fixture.finishRequests()
        fixture.layout(fixture.content(activity), width = width)
    }

    private fun selectRow(activity: LyricsSearchActivity, title: String, width: Int = 400) {
        assertTrue(fixture.row(activity, title).performClick())
        fixture.finishRequests()
        fixture.layout(fixture.content(activity), width = width)
        fixture.finishDiffs()
        fixture.layout(fixture.content(activity), width = width)
    }

    private fun setPreview(source: LyricsSearchSource, song: SongIdentity, lyrics: LyricsProviderResult) {
        fixture.access.candidates = listOf(LyricsCandidate(source, "42", song, 1.0))
        fixture.access.fetchResult = ManualLyricsFetchResult.Available(lyrics)
    }

    private fun spotifyDialog(activity: LyricsSearchActivity): SpotifyIdSearchDialog {
        assertTrue(fixture.button(activity, R.string.search_try_spotify_id).performClick())
        activity.supportFragmentManager.executePendingTransactions()
        return activity.supportFragmentManager.findFragmentByTag(SpotifyIdSearchDialog.TAG) as SpotifyIdSearchDialog
    }

    private fun appBar(content: View) = descendants(content).filterIsInstance<AppBarLayout>().single()

    private fun wordList(content: View) = descendants(content).filterIsInstance<RecyclerView>()
        .single { it.isShown && it.adapter is ConcatAdapter }

    private fun visibleTextViews(content: View) = descendants(content).filterIsInstance<TextView>().filter { it.isShown }
}
