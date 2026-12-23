package com.andsi.airlyrics.app

import android.animation.ValueAnimator
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.media.session.MediaSessionManager
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.view.View
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.R
import com.andsi.airlyrics.core.model.LyricsSettings
import com.andsi.airlyrics.core.model.LyricsSearchSource
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsChange
import com.andsi.airlyrics.lyrics.LyricsChangedBroadcast
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.LyricsRepository
import com.andsi.airlyrics.lyrics.LyricsProvider
import com.andsi.airlyrics.lyrics.LyricsLookupRequest
import com.andsi.airlyrics.lyrics.LyricsLookupCancellationToken
import com.andsi.airlyrics.lyrics.LyricsResultCommitter
import com.andsi.airlyrics.lyrics.UnisonLyricsOrigin
import com.andsi.airlyrics.lyrics.UntimedLyrics
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.testutil.awaitUiCondition
import com.andsi.airlyrics.testutil.descendants
import com.andsi.airlyrics.testutil.resetLyricsStorage
import com.andsi.airlyrics.testutil.seedPlainLyrics
import com.andsi.airlyrics.ui.model.LocalLyricsUiItem
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class MainActivitySavedLyricsUiTest {
    private lateinit var context: Context
    private var activityController: ActivityController<MainActivity>? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        resetLyricsStorage(context)
        clearCurrentMedia()
    }

    @After
    fun tearDown() {
        ShadowChoreographer.setPaused(false)
        activityController?.close()
        clearCurrentMedia()
        resetLyricsStorage(context)
    }

    @Test
    fun autoSaveRefreshesSavedLyricsWithoutMediaOrWindowEvents() {
        val activity = launchActivity().get()
        showSavedLyricsSettings(activity)
        ShadowLooper.idleMainLooper()
        val before = activity.graph.state
        val application = ApplicationProvider.getApplicationContext<Application>()
        fun announcedChanges() =
            shadowOf(application).broadcastIntents.mapNotNull(LyricsChangedBroadcast::readChange)
        val previousChanges = announcedChanges()
        val lyrics = LyricsProviderResult("netease", "NetEase", "[00:01.00]auto saved")
        val title = "Automatically found song"
        var providerCalls = 0
        val provider = object : LyricsProvider {
            override val id = "netease"
            override val name = "NetEase"

            override fun fetch(request: LyricsLookupRequest): Result<LyricsProviderResult?> {
                providerCalls++
                return Result.success(lyrics)
            }
        }
        fun lookup(save: Boolean) = LyricsRepository.lookupLyricsWithProviders(
            context = context,
            onlineLyricsProviders = mapOf(LyricsSearchSource.NETEASE to provider),
            settings = LyricsSettings(listOf(LyricsSearchSource.NETEASE), autoSearchOnline = true, autoSaveLocal = save),
            title = title,
            artist = "Saved artist",
            durationMs = 180_000L,
        ).getOrThrow()

        assertEquals(lyrics.lineLrc, lookup(save = false)?.lineLrc)
        ShadowLooper.idleMainLooper()
        assertTrue(LyricsStorage.listAllLyrics(context).isEmpty())
        assertEquals(before.foreground.lyricsRevision, activity.graph.state.foreground.lyricsRevision)
        assertEquals(before.lyricsChangeSequence, activity.graph.state.lyricsChangeSequence)
        assertEquals(previousChanges, announcedChanges())

        assertEquals(lyrics.lineLrc, lookup(save = true)?.lineLrc)
        ShadowLooper.idleMainLooper()
        assertEquals(title, LyricsStorage.listAllLyrics(context).single().title)
        assertEquals(
            "The saved-lyrics page must receive the committed revision without a media or window event",
            LyricsStorage.currentRevision(),
            activity.graph.state.foreground.lyricsRevision,
        )
        assertEquals(before.lyricsChangeSequence + 1L, activity.graph.state.lyricsChangeSequence)
        val savedChanges = previousChanges + LyricsChange.libraryChanged()
        assertEquals(savedChanges, announcedChanges())

        assertEquals(lyrics.lineLrc, lookup(save = true)?.lineLrc)
        ShadowLooper.idleMainLooper()
        assertEquals(2, providerCalls)
        assertEquals(before.lyricsChangeSequence + 1L, activity.graph.state.lyricsChangeSequence)
        assertEquals(savedChanges, announcedChanges())
    }

    @Test fun reopeningSavedUnisonTextShowsTheSongAndContributorLinks() {
        val song = SongIdentity("Saved song", "Artist", durationMs = 10_000L)
        val keyId = "0123456789abcdef".repeat(4)
        val lyrics = LyricsProviderResult(
            "unison", "Unison", "",
            untimedLyrics = UntimedLyrics("Saved lyrics"),
            unisonOrigin = UnisonLyricsOrigin(42L, "testVideoId", keyId, "Contributor"),
        )
        assertTrue(
            LyricsResultCommitter(context).applySelection(
                song, lyrics, LyricsLookupCancellationToken(song.storageKey(), 1L), approvedRevision = null,
            ),
        )

        val owner = launchActivity()
        val activity = owner.get()
        val host = activity.graph.uiHost
        val item = host.savedLyricsState().lyrics.single()
        assertTrue(host.localLyricsRow(item).performClick())

        fun creditLabel(): TextView? = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
            ?.let { root ->
                descendants(root).filterIsInstance<TextView>().singleOrNull {
                    it.text.toString().endsWith(" · Contributor")
                }
            }

        fun assertCredits() {
            awaitUiCondition { creditLabel() != null }
            val credit = requireNotNull(creditLabel())
            val text = credit.text as Spanned
            assertEquals(
                setOf("https://unison.betterlyrics.org/song/testVideoId", "https://unison.betterlyrics.org/curator/$keyId"),
                text.getSpans(0, text.length, URLSpan::class.java).map { it.url }.toSet(),
            )
            assertTrue(credit.movementMethod is LinkMovementMethod)
        }

        assertCredits()
        val firstDialog = ShadowDialog.getLatestDialog()
        owner.recreate()
        awaitUiCondition { ShadowDialog.getLatestDialog() !== firstDialog && creditLabel() != null }
        assertCredits()
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w1240dp-h775dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun searchBarKeepsItsMeasuredHeightAndReversesFromTheCurrentFrame() {
        val width = 1240
        val height = 775
        val activity = launchSearchPage(width, height)
        val list = savedLyricsList(activity)
        val button = searchButton(activity)
        val input = searchInput(activity)
        val bar = input.parent as View
        val initialListY = drawnY(list)
        val initialHitBounds = Rect().also(button::getHitRect)
        captureFrame(activity, "en-wide-closed")

        assertTrue(button.performClick())
        layoutFrame(activity, width, height)
        val measuredHeight = bar.height
        assertTrue("Opening should commit the search field's full height in one layout", measuredHeight > 0)
        advanceFrames(7)
        layoutFrame(activity, width, height)
        assertEquals("The field should keep the same measured height through its reveal", measuredHeight, bar.height)
        assertEquals(initialHitBounds, Rect().also(button::getHitRect))
        val approaching = drawnY(list)
        captureFrame(activity, "en-wide-field-handoff")

        assertTrue(button.performClick())
        layoutFrame(activity, width, height)
        assertEquals("Reversing should keep the list at the current visible position", approaching, drawnY(list), 1f)
        advanceFrames(30)
        layoutFrame(activity, width, height)
        assertFalse(bar.isShown)
        assertEquals(initialListY, drawnY(list), 1f)
        assertEquals(initialHitBounds, Rect().also(button::getHitRect))
        assertTrue("The close action should return focus to the search button", button.hasFocus())
    }

    @Config(sdk = [34], qualifiers = "en-rUS-w412dp-h820dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun filteringRetainsTheVisiblePositionOfAMatchingSongAtTheHandoff() {
        val activity = launchSearchPage()
        val list = savedLyricsList(activity)
        assertTrue(searchButton(activity).performClick())
        advanceFrames(30)
        layoutFrame(activity)
        assertEquals(3, list.childCount)
        captureFrame(activity, "en-open")
        val oldRow = list.getChildAt(2)
        val oldY = drawnY(oldRow)
        val title = (list.adapter.getItem(2) as LocalLyricsUiItem).title

        searchInput(activity).setText(title)
        awaitResultCount(list, 1)
        layoutFrame(activity)
        assertEquals(title, (list.adapter.getItem(0) as LocalLyricsUiItem).title)
        assertEquals("A surviving song must begin at its previous on-screen position", oldY, drawnY(list.getChildAt(0)), 1f)
        advanceFrames(6)
        layoutFrame(activity)
        captureFrame(activity, "en-filtering")

        advanceFrames(20)
        layoutFrame(activity)
        assertEquals(0f, list.getChildAt(0).translationY, 0f)
        assertTrue("The result should move to the first slot", drawnY(list.getChildAt(0)) < oldY)
        assertEquals(1f, list.getChildAt(0).alpha, 0f)
        assertTrue("Filtering should leave text entry available", searchInput(activity).hasFocus())

        val input = searchInput(activity)
        val close = descendants(activity.window.decorView).single {
            it.contentDescription == activity.getString(R.string.ui_close_search)
        }
        assertTrue(close.performClick())
        assertEquals("Closing should immediately restore the full result set", 3, list.adapter.count)
        advanceFrames(4)
        layoutFrame(activity)
        assertTrue(close.performClick())
        assertEquals("An interrupted close should restore the search text", title, input.text.toString())
        assertEquals(title, (list.adapter.getItem(0) as LocalLyricsUiItem).title)
        assertTrue(input.hasFocus())
    }

    @Config(sdk = [34], qualifiers = "zh-rTW-w320dp-h800dp-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun reducedMotionFadesTheSearchFieldAndEmptyResultsInPlace() {
        val initialScale = ValueAnimator.getDurationScale()
        setAnimationScale(0f)
        try {
            val activity = launchSearchPage(320, 800, listOf("短歌", "一首，在城市醒來之前寫給深夜散步的人", "另一首歌"))
            val input = searchInput(activity)
            val bar = input.parent as View
            val list = savedLyricsList(activity)
            assertTrue(searchButton(activity).performClick())
            layoutFrame(activity, 320, 800)
            val listY = drawnY(list)
            val barY = drawnY(bar)
            val x = IntArray(2).also(bar::getLocationInWindow)[0] + (bar.width - 12)
            val y = barY.toInt() + 8
            val startingColor = framePixel(activity, x, y)
            advanceFrames(5)
            layoutFrame(activity, 320, 800)
            val fadingColor = framePixel(activity, x, y)
            captureFrame(activity, "zh-reduced-opening-frame")
            assertEquals(listY, drawnY(list), 0f)
            assertEquals(barY, drawnY(bar), 0f)
            advanceFrames(12)
            layoutFrame(activity, 320, 800)
            assertEquals(listY, drawnY(list), 0f)
            assertEquals(barY, drawnY(bar), 0f)
            val restingColor = framePixel(activity, x, y)
            assertTrue("The field should fade at the final position", fadingColor != startingColor && fadingColor != restingColor)
            captureFrame(activity, "zh-open")

            input.setText("沒有符合的曲目")
            awaitResultCount(list, 0)
            layoutFrame(activity, 320, 800)
            val hint = descendants(activity.window.decorView).asSequence().filterIsInstance<TextView>().single {
                it.text == activity.getString(R.string.ui_saved_lyrics_no_search_results)
            }
            val hintY = drawnY(hint)
            assertTrue(hint.isShown)
            assertEquals(0f, hint.alpha, 0f)
            advanceFrames(12)
            layoutFrame(activity, 320, 800)
            assertEquals(1f, hint.alpha, 0f)
            assertEquals(hintY, drawnY(hint), 0f)
            assertTrue(input.hasFocus())
            captureFrame(activity, "zh-empty")
        } finally {
            setAnimationScale(initialScale)
        }
    }

    private fun launchSearchPage(
        width: Int = 412,
        height: Int = 820,
        titles: List<String> = listOf("Capella", "Vega", "Arcturus"),
    ): MainActivity {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        for (title in titles) {
            assertTrue(seedPlainLyrics(context, title, "Artist", 180_000, "[00:01.00]A verse"))
        }
        val activity = launchActivity().visible().get()
        showSavedLyricsSettings(activity)
        awaitUiCondition { savedLyricsList(activity).adapter.count == titles.size }
        advanceFrames(3)
        layoutFrame(activity, width, height)
        return activity
    }

    private fun savedLyricsList(activity: MainActivity): ListView =
        descendants(activity.window.decorView).filterIsInstance<ListView>().single()

    private fun searchInput(activity: MainActivity): EditText =
        descendants(activity.window.decorView).filterIsInstance<EditText>().single()

    private fun searchButton(activity: MainActivity): View =
        descendants(activity.window.decorView).single { it.contentDescription == activity.getString(R.string.ui_search) }

    private fun layoutFrame(activity: MainActivity, width: Int = 412, height: Int = 820) {
        val view = activity.window.decorView
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
        view.viewTreeObserver.dispatchOnPreDraw()
    }

    private fun awaitResultCount(list: ListView, count: Int) {
        repeat(20) {
            if (list.adapter.count == count) return
            advanceFrames(1)
        }
        assertEquals(count, list.adapter.count)
    }

    private fun framePixel(activity: MainActivity, x: Int, y: Int): Int {
        val origin = IntArray(2).also(activity.window.decorView::getLocationInWindow)
        val bitmap = renderFrame(activity)
        return bitmap.getPixel(x - origin[0], y - origin[1]).also { bitmap.recycle() }
    }

    private fun captureFrame(activity: MainActivity, name: String) {
        val bitmap = renderFrame(activity)
        File(System.getProperty("java.io.tmpdir"), "airlyrics-saved-search-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }

    private fun renderFrame(activity: MainActivity): Bitmap {
        val root = activity.window.decorView
        return Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
    }

    private fun setAnimationScale(scale: Float) {
        ReflectionHelpers.callStaticMethod<Unit>(
            ValueAnimator::class.java,
            "setDurationScale",
            ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, scale),
        )
    }

    private fun advanceFrames(count: Int) {
        repeat(count) { ShadowLooper.idleMainLooper(16L, TimeUnit.MILLISECONDS) }
    }

    private fun drawnY(view: View): Float = IntArray(2).also(view::getLocationInWindow)[1].toFloat()

    private fun launchActivity(): ActivityController<MainActivity> {
        return Robolectric.buildActivity(MainActivity::class.java)
            .setup()
            .also { activityController = it }
    }

    private fun showSavedLyricsSettings(activity: MainActivity) {
        activity.graph.viewModel.selectPage(Page.SETTINGS)
        activity.graph.viewModel.openSettingsSubPage(SettingsSubPage.SAVED_LYRICS)
        activity.graph.uiInvalidator.rebuildCurrentPage(
            animateContent = false,
            animateTabs = false,
        )
    }

    private fun clearCurrentMedia() {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        shadowOf(manager).clearControllers()
        MediaSourceStore.saveSelectedPackage(context, null)
    }

}
