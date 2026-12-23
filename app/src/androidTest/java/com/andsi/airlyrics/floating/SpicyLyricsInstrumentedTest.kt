package com.andsi.airlyrics.floating

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.io.PlatformTestStorageRegistry
import com.andsi.airlyrics.test.ExtendedInstrumentationTest
import com.andsi.airlyrics.test.HardwareFrameTest
import com.andsi.airlyrics.test.InstrumentationFailureDiagnostics
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.core.model.LyricsGlowStyle
import com.andsi.airlyrics.core.model.LyricsInterludeSettings
import com.andsi.airlyrics.core.model.WordByWordAnimationMode
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.media.PlaybackClock
import com.andsi.airlyrics.lyrics.WordByWordSegment
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@androidx.test.filters.SdkSuppress(minSdkVersion = 29)
@ExtendedInstrumentationTest
@HardwareFrameTest
@RunWith(AndroidJUnit4::class)
class SpicyLyricsInstrumentedTest {
    @get:Rule val diagnostics = InstrumentationFailureDiagnostics()

    @Test fun hardwareFramesAnimateAndPauseWithoutRelayout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var view: FloatingLyricsTextView
            lateinit var renderer: FloatingLyricsRenderer
            val playbackClock = PlaybackClock(SystemClock::uptimeMillis)
            var mode = WordByWordAnimationMode.SPICY
            scenario.onActivity { activity ->
                view = FloatingLyricsTextView(activity).apply {
                    textSize = 28f
                    includeFontPadding = false
                    maxHeight = activity.resources.displayMetrics.heightPixels
                    gravity = Gravity.CENTER
                    setPadding(40, 40, 40, 40)
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.rgb(25, 30, 40))
                }
                activity.setContentView(view)
                renderer = FloatingLyricsRenderer(
                    textViewProvider = { view },
                    playbackClock = playbackClock,
                    wordByWordLyricsEnabledProvider = { true },
                    wordByWordAnimationModeProvider = { mode },
                )
                renderer.parseAndShow(
                    "", wordByWordLines = listOf(
                        WordByWordLine(
                            0, 6000,
                            "Hello 星光 e\u0301 🎵 A longer held note", listOf(
                                WordByWordSegment("Hello", 0, 450), WordByWordSegment("星光", 450, 1600),
                                WordByWordSegment("e\u0301", 1600, 2100), WordByWordSegment("🎵", 2100, 2600),
                                WordByWordSegment("A longer held note", 2600, 6000),
                            ),
                        ),
                    ), emptyText = "",
                )
            }
            instrumentation.waitForIdleSync()
            val initial = screenshot(view, "spicy-start.png")
            lateinit var layout: android.text.Layout
            lateinit var text: CharSequence
            scenario.onActivity {
                layout = view.layout
                text = view.text
                playbackClock.update(900, isPlaying = false)
                renderer.updateSpicyPlayback()
            }
            instrumentation.waitForIdleSync()
            val middle = screenshot(view, "spicy-middle.png")
            assertFalse("Paused Spicy position must change the committed frame", initial.sameAs(middle))
            scenario.onActivity {
                renderer.tick()
                assertSame(text, view.text)
                assertSame(layout, view.layout)
                assertFalse(view.isLayoutRequested)
            }
            instrumentation.waitForIdleSync()
            val paused = screenshot(view, "spicy-paused.png")
            assertTrue("Paused polling must preserve the committed frame", middle.sameAs(paused))
            scenario.onActivity {
                renderer.tick()
                assertFalse("Paused media polling must not invalidate text", view.isDirty)
            }
            scenario.onActivity {
                playbackClock.update(2900, isPlaying = true)
                renderer.updateSpicyPlayback()
            }
            instrumentation.waitForIdleSync()
            val playing = screenshot(view, "spicy-playing.png")
            val latch = CountDownLatch(1)
            scenario.onActivity { view.postDelayed({ latch.countDown() }, 350) }
            assertTrue(latch.await(2, TimeUnit.SECONDS))
            val next = screenshot(view, "spicy-next.png")
            assertFalse("Playing Spicy position must advance in committed frames", playing.sameAs(next))

            scenario.onActivity {
                mode = WordByWordAnimationMode.CLASSIC
                playbackClock.update(positionMs = 250, isPlaying = false)
                renderer.refresh()
            }
            val classicStart = screenshot(view, "classic-start.png")
            scenario.onActivity {
                val classicText = view.text
                val classicLayout = view.layout
                renderer.tick()
                assertFalse("A paused classic highlight should not invalidate text", view.isDirty)

                playbackClock.update(positionMs = 2_900, isPlaying = false)
                renderer.tick()
                assertSame(classicText, view.text)
                assertSame(classicLayout, view.layout)
                assertFalse(view.isLayoutRequested)
            }
            val classicSeek = screenshot(view, "classic-seek.png")
            assertFalse("Seeking within a classic line must repaint the committed frame", classicStart.sameAs(classicSeek))
            scenario.onActivity { view.visibility = View.GONE; renderer.clear() }
            listOf(initial, middle, paused, playing, next, classicStart, classicSeek).forEach(Bitmap::recycle)
        }
    }

    @Test fun interludeDotsGraduallyRiseAndBrightenWithinTheSameLayout() {
        val playbackClock = PlaybackClock { 0L }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var view: FloatingLyricsTextView
            lateinit var renderer: FloatingLyricsRenderer
            scenario.onActivity { activity ->
                view = FloatingLyricsTextView(activity).apply {
                    textSize = 28f
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.rgb(25, 30, 40))
                }
                activity.setContentView(view)
                renderer = FloatingLyricsRenderer(
                    textViewProvider = { view },
                    playbackClock = playbackClock,
                ) { LyricsInterludeSettings(enabled = true) }
                playbackClock.update(7_000L, isPlaying = false)
                renderer.parseAndShow("[00:01.00]First lyric\n[00:10.00]Next lyric", emptyText = "")
            }

            val frames = mutableListOf<Bitmap>()
            fun frameAt(positionMs: Long, name: String): Bitmap {
                scenario.onActivity {
                    playbackClock.update(positionMs, isPlaying = false)
                    renderer.tick()
                }
                return screenshot(view, name).also(frames::add)
            }

            try {
                val early = frameAt(7_450L, "interlude-early.png")
                lateinit var layout: android.text.Layout
                scenario.onActivity { layout = view.layout }

                val late = frameAt(7_750L, "interlude-late.png")
                assertFalse("The first dot must keep changing throughout its turn", early.sameAs(late))
                val firstLit = frameAt(8_000L, "interlude-first-lit.png")
                assertFalse("The first dot must finish its rise and settle", late.sameAs(firstLit))

                val rightRise = frameAt(9_750L, "interlude-last-rise.png")
                val beforeLyric = frameAt(9_999L, "interlude-last-lit.png")
                assertFalse("The last dot must finish its rise and settle", rightRise.sameAs(beforeLyric))
                scenario.onActivity { assertSame(layout, view.layout) }

                val nextLyric = frameAt(10_000L, "interlude-next-lyric.png")
                scenario.onActivity { assertEquals("Next lyric", view.text.toString()) }
                assertFalse("The next lyric must replace the dots", beforeLyric.sameAs(nextLyric))
            } finally {
                frames.forEach(Bitmap::recycle)
            }
        }
    }

    @Test fun sixSevenRestoresTheSamePairAfterSeekingBack() {
        val clock = PlaybackClock { 0L }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var view: FloatingLyricsTextView
            lateinit var renderer: FloatingLyricsRenderer
            scenario.onActivity { activity ->
                view = FloatingLyricsTextView(activity).apply {
                    textSize = 36f
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.rgb(25, 30, 40))
                }
                activity.setContentView(view)
                renderer = FloatingLyricsRenderer(
                    textViewProvider = { view },
                    playbackClock = clock,
                    wordByWordLyricsEnabledProvider = { true },
                    wordByWordAnimationModeProvider = { WordByWordAnimationMode.SIX_SEVEN },
                    wordByWordHighlightColorProvider = { Color.WHITE },
                    glowStyleProvider = { LyricsGlowStyle(enabled = false) },
                    hideUnsungWordsProvider = { true },
                )
                val lyric = "星光落下"
                val words = lyric.mapIndexed { index, c ->
                    WordByWordSegment(c.toString(), index * 500L, (index + 1) * 500L)
                }
                renderer.parseAndShow("", wordByWordLines = listOf(WordByWordLine(0, 3000, lyric, words)), emptyText = "")
            }

            val frames = mutableListOf<Bitmap>()
            fun frameAt(position: Long): Bitmap {
                scenario.onActivity {
                    clock.update(position, isPlaying = false)
                    renderer.tick()
                }
                return screenshot(view, "six-seven-$position.png").also(frames::add)
            }

            fun topInkX(frame: Bitmap): Int {
                val pixels = IntArray(frame.width * frame.height)
                frame.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                val first = pixels.indexOfFirst { Color.red(it) > 128 }
                assertTrue("The pair must be visible", first >= 0)
                return first % frame.width
            }

            try {
                val start = frameAt(500)
                val pair = frameAt(620)
                val rebound = frameAt(740)
                val secondRise = frameAt(860)
                val lastDip = frameAt(940)
                if (ValueAnimator.areAnimatorsEnabled()) {
                    var boundary = 0f
                    scenario.onActivity { boundary = view.compoundPaddingLeft + view.layout.getPrimaryHorizontal(1) }
                    assertTrue("The previous word rebounds above the current one", topInkX(rebound) < boundary)
                    assertTrue("The current word rises one last time", topInkX(secondRise) > boundary)
                    assertTrue("The previous word rises again before handoff", topInkX(lastDip) < boundary)
                } else {
                    assertTrue(start.sameAs(rebound))
                    assertTrue(start.sameAs(secondRise))
                    assertTrue(start.sameAs(lastDip))
                }
                val later = frameAt(1120)
                val end = frameAt(2200)
                assertFalse("Later words must stay hidden until sung", later.sameAs(end))
                assertEquals("Only enabled motion moves the pair", ValueAnimator.areAnimatorsEnabled(), !start.sameAs(pair))
                assertTrue("Seeking must also hide later words and shadows", pair.sameAs(frameAt(620)))
            } finally {
                frames.forEach(Bitmap::recycle)
            }
        }
    }

    @Test fun hardwareFramesHideUnsungTextAndShadowInBothStyles() {
        val background = Color.rgb(25, 30, 40)
        val playbackClock = PlaybackClock { 0L }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var view: FloatingLyricsTextView
            lateinit var renderer: FloatingLyricsRenderer
            var mode = WordByWordAnimationMode.CLASSIC
            scenario.onActivity { activity ->
                view = FloatingLyricsTextView(activity).apply {
                    gravity = Gravity.CENTER
                    textSize = 28f
                    setTextColor(Color.WHITE)
                    setShadowLayer(4f, 3f, 3f, Color.RED)
                    setBackgroundColor(background)
                }
                activity.setContentView(view)
                renderer = FloatingLyricsRenderer(
                    textViewProvider = { view },
                    playbackClock = playbackClock,
                    wordByWordLyricsEnabledProvider = { true },
                    wordByWordAnimationModeProvider = { mode },
                    hideUnsungWordsProvider = { true },
                )
                val lyric = "星光 🎵"
                renderer.parseAndShow(
                    "[00:00.00]$lyric",
                    wordByWordLines = listOf(
                        WordByWordLine(
                            0, 2400, lyric, listOf(
                                WordByWordSegment(lyric, 1000, 2400),
                            ),
                        ),
                    ),
                    emptyText = "",
                )
            }

            fun inkVisible(filename: String): Boolean {
                val bitmap = screenshot(view, filename)
                return try {
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    pixels.any { it != background }
                } finally {
                    bitmap.recycle()
                }
            }
            for (style in WordByWordAnimationMode.entries) {
                scenario.onActivity {
                    mode = style
                    playbackClock.update(999, isPlaying = false)
                    renderer.refresh()
                }
                assertFalse(
                    "No glyphs or shadows should precede the segment in $style",
                    inkVisible("unsung-${style.key}.png"),
                )
                scenario.onActivity {
                    playbackClock.update(1000, isPlaying = false)
                    renderer.tick()
                }
                assertTrue(
                    "The segment must be visible at its start in $style",
                    inkVisible("revealed-${style.key}.png"),
                )
            }
        }
    }

    private fun screenshot(view: FloatingLyricsTextView, name: String): Bitmap {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var ready = false
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (!ready && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                ready = view.isAttachedToWindow && view.isShown && view.hasWindowFocus() &&
                    view.width > 0 && view.height > 0 && !view.isLayoutRequested
            }
            if (!ready) SystemClock.sleep(50)
        }
        assertTrue("$name: lyric window did not gain focus and finish layout", ready)
        val committed = CountDownLatch(1)
        lateinit var source: Rect
        instrumentation.runOnMainSync {
            check(view.isAttachedToWindow && view.isShown && view.hasWindowFocus()) {
                "$name: lyric window lost focus before capture"
            }
            val location = IntArray(2).also(view::getLocationInWindow)
            val height = (view.layout.height + view.compoundPaddingTop + view.compoundPaddingBottom + 100)
                .coerceAtMost(view.height)
            val top = (view.height - height) / 2
            source = Rect(
                location[0], location[1] + top, location[0] + view.width,
                location[1] + top + height,
            )
            view.viewTreeObserver.registerFrameCommitCallback { committed.countDown() }
            view.invalidate()
        }
        assertTrue("$name: lyric window did not commit a hardware frame", committed.await(5, TimeUnit.SECONDS))
        val bitmap = Bitmap.createBitmap(source.width(), source.height(), Bitmap.Config.ARGB_8888)
        val copied = CountDownLatch(1)
        var result = -1
        PixelCopy.request(
            (view.context as Activity).window, source, bitmap,
            {
                result = it
                copied.countDown()
            },
            Handler(Looper.getMainLooper()),
        )
        try {
            assertTrue("$name: PixelCopy did not finish", copied.await(5, TimeUnit.SECONDS))
            assertEquals("$name: PixelCopy failed", PixelCopy.SUCCESS, result)
            PlatformTestStorageRegistry.getInstance().openOutputFile(name).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            return bitmap
        } catch (failure: Throwable) {
            bitmap.recycle()
            throw failure
        }
    }
}
