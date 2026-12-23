package com.andsi.airlyrics.app

import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import android.widget.RadioButton
import androidx.test.core.app.ApplicationProvider
import com.andsi.airlyrics.R
import com.andsi.airlyrics.design.tokens.AirUiTokens
import com.andsi.airlyrics.media.MediaSourceStore
import com.andsi.airlyrics.media.mediaArtworkRefreshKey
import com.andsi.airlyrics.app.viewmodel.MainForegroundStateReader
import com.andsi.airlyrics.testutil.descendants
import com.andsi.airlyrics.ui.model.MainUiHost
import com.andsi.airlyrics.ui.pages.media.createMediaPage
import com.andsi.airlyrics.ui.pages.media.MediaRollingTextSlot
import com.andsi.airlyrics.ui.pages.media.MediaArtworkSwap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.util.ReflectionHelpers
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// ShadowMediaController's metadata field is protected; use its public setter.
@Suppress("UsePropertyAccessSyntax")
@RunWith(RobolectricTestRunner::class)
class MainActivityMediaPageTest {
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-mdpi")
    fun narrowChineseMediaRuleOptionsWrapInDarkTheme() {
        separateSongAndArtistNeedNoRuleAndSplitOptionsHaveRoomToWrap()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp")
    fun separateSongAndArtistNeedNoRuleAndSplitOptionsHaveRoomToWrap() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val session = MediaSession(context, "standard")
        val controller = MediaController(context, session.sessionToken)
        val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java)!!)
        val source = "standard.player"
        val title = "ハローニュージェネレーション"
        val artist = "CY8ER, Yunomi & 苺りなはむ"
        shadowOf(controller).setPackageName(source)
        shadowOf(controller).setMetadata(metadata(title, artist, null, null))
        manager.addController(controller)
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                val root = it.get().graph.uiHost.contentContainer!!
                val action = descendants(root).single { view -> view.tag == "media_rule:$source" }
                action.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
                val texts = descendants(dialog).filterIsInstance<TextView>()
                val (modes, options) = texts.filterIsInstance<RadioButton>().partition { button -> button.isShown }
                assertEquals("Choose player info or custom recognition", 2, modes.size)
                val (player, split) = modes
                assertEquals(context.getString(R.string.media_rule_player), player.text)
                assertTrue(player.isChecked)
                val original = context.getString(R.string.media_rule_preview, title, artist)
                assertTrue("Missing original song information", texts.any { view -> view.isShown && view.text.toString() == original })
                val help = context.getString(R.string.media_rule_help)
                assertTrue(texts.any { view -> view.isShown && view.text == help })
                assertTrue(options.none { button -> button.isShown })
                assertTrue(texts.none { view -> view.isShown && view.text == context.getString(R.string.ui_save) })
                assertTrue(!split.isChecked)
                val main = shadowOf(android.os.Looper.getMainLooper())
                main.idleFor(1, TimeUnit.SECONDS)
                split.performClick()
                main.idleFor(1, TimeUnit.SECONDS)
                val density = context.resources.displayMetrics.density
                val width = (210 * density).roundToInt()
                (modes + options).forEach { button ->
                    assertTrue(button.isShown)
                    button.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0)
                    assertTrue(button.measuredHeight >= (48 * density).roundToInt())
                    assertEquals(button.text.length, button.layout.getLineEnd(button.lineCount - 1))
                }
                player.performClick()
                assertTrue(options.none { button -> button.isShown })
                assertTrue(!action.isSelected)
                split.performClick()
                options.single { button -> button.text.contains(artist) }.performClick()
                player.performClick()
                assertTrue(texts.any { view -> view.isShown && view.text == context.getString(R.string.media_rule_unsaved) })
                split.performClick()
                val fallback = context.getString(R.string.media_rule_fallback)
                assertTrue(texts.any { view -> view.isShown && view.text == fallback })
                texts.single { view -> view.text == context.getString(R.string.ui_save) }.performClick()
                main.idleFor(1, TimeUnit.SECONDS)
                action.performClick()
                main.idleFor(1, TimeUnit.SECONDS)
                val reopened = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
                val summary = descendants(reopened).filterIsInstance<TextView>().filter { view -> view.isShown }
                assertTrue(summary.any { view -> view.text.toString() == original })
                assertTrue("Explain why the original song is still shown", summary.any { view -> view.text == fallback })
                assertTrue(summary.none { view -> view.text == context.getString(R.string.media_rule_help) })
                val reopenedModes = summary.filterIsInstance<RadioButton>()
                assertTrue(reopenedModes[1].isChecked)
                summary.single { view -> view.text == context.getString(R.string.media_rule_regex) }.performClick()
                descendants(reopened).filterIsInstance<android.widget.EditText>().single().setText("(")
                val save = summary.single { view -> view.text == context.getString(R.string.ui_save) }
                assertTrue(!save.isEnabled)
                reopenedModes.first().performClick()
                assertTrue(save.isShown && save.isEnabled)
                assertTrue(
                    descendants(reopened).filterIsInstance<TextView>().none { view ->
                        view.isShown && view.text == help
                    },
                )
                assertTrue(action.isSelected)
                val other = "unrelated.player"
                val previous = com.andsi.airlyrics.media.MediaRules[other]
                val rule = requireNotNull(com.andsi.airlyrics.media.MediaRules[source])
                try {
                    com.andsi.airlyrics.media.MediaRules.save(context, other, rule)
                    save.performClick()
                    assertTrue(com.andsi.airlyrics.media.MediaRules[source] == null)
                    assertEquals(rule.expression, com.andsi.airlyrics.media.MediaRules[other]?.expression)
                } finally {
                    com.andsi.airlyrics.media.MediaRules.save(context, other, previous)
                }
                assertTrue(!action.isSelected)
            }
        } finally {
            com.andsi.airlyrics.media.MediaRules.save(context, source, null)
            manager.clearControllers()
            session.release()
        }
    }

    @Test
    fun radioRulePreviewsAndUpdatesCurrentSongFromPlayerCard() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val session = MediaSession(context, "radio")
        val controller = MediaController(context, session.sessionToken)
        val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java)!!)
        val source = "radio.player"
        shadowOf(controller).setPackageName(source)
        shadowOf(controller).setMetadata(metadata("Moby - In This World - Boris Brejcha Remix", "Radio Paradise", null, null))
        manager.addController(controller)
        MediaSourceStore.saveSelectedPackage(context, source)
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                val root = it.get().graph.uiHost.contentContainer!!
                val action = descendants(root).firstOrNull { view -> view.tag == "media_rule:$source" }
                assertTrue("Missing player metadata rule action", action != null)
                assertTrue("Expected a compact, labeled player control", action is ImageView && !action.contentDescription.isNullOrBlank())
                action!!.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
                val input = descendants(dialog).asSequence().filterIsInstance<android.widget.EditText>().single()
                val save = descendants(dialog).asSequence().filterIsInstance<TextView>()
                    .first { view -> view.text.toString() == context.getString(R.string.ui_save) }
                assertTrue(!input.isShown)
                descendants(dialog).filterIsInstance<RadioButton>().single { button -> button.text == context.getString(R.string.media_rule_split) }.performClick()
                val options = descendants(dialog).filterIsInstance<RadioButton>()
                options.single { option -> option.text == context.getString(R.string.media_rule_regex) }.performClick()
                assertTrue(input.isShown)
                input.setText("(")
                assertTrue(!save.isEnabled)
                input.setText("(?<artist>.+?) - (?<title>.+)")
                val texts = descendants(dialog).filterIsInstance<TextView>()
                assertTrue(texts.any { view -> view.text.contains("In This World - Boris Brejcha Remix") && !view.text.contains("Moby -") })
                assertTrue(save.isEnabled)
                save.performClick()
                val media = com.andsi.airlyrics.media.CurrentMediaReader.currentMediaFromController(controller)
                assertEquals("Moby", media?.artist)
                assertEquals("In This World - Boris Brejcha Remix", media?.title)
            }
        } finally {
            com.andsi.airlyrics.media.MediaRules.save(context, source, null)
            manager.clearControllers()
            session.release()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "en-rUS-w390dp-h844dp-mdpi")
    fun chooseActualSongFromRadioAlternativesWithoutOpeningManualSettings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val wasPaused = ShadowChoreographer.isPaused()
        val frameDelay = ShadowChoreographer.getFrameDelay()
        val originalScale = ReflectionHelpers.callStaticMethod<Float>(ValueAnimator::class.java, "getDurationScale")
        fun setScale(scale: Float) {
            ReflectionHelpers.callStaticMethod<Any?>(
                ValueAnimator::class.java, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType!!, scale),
            )
        }
        val session = MediaSession(context, "alternatives")
        val controller = MediaController(context, session.sessionToken)
        val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java)!!)
        val source = "alternatives.player"
        shadowOf(controller).setPackageName(source)
        shadowOf(controller).setMetadata(metadata("Station", "Vaporum - Kick Bong", null, null))
        manager.addController(controller)
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                val root = it.get().graph.uiHost.contentContainer!!
                val action = descendants(root).single { view -> view.tag == "media_rule:$source" }
                action.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
                fun visibleTexts() = descendants(dialog).filterIsInstance<TextView>().filter { view -> view.isShown }
                val expected = context.getString(R.string.media_rule_preview, "Vaporum", "Kick Bong")
                val choice = visibleTexts().singleOrNull { view -> view.text.toString() == expected }
                assertTrue("Missing selectable song and artist", choice?.isClickable == true)
                val main = shadowOf(android.os.Looper.getMainLooper())
                main.idleFor(1, TimeUnit.SECONDS)
                ShadowChoreographer.setPaused(true)
                ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
                setScale(1f)
                choice!!.requestFocusFromTouch()
                choice.performClick()
                fun drawFrame() {
                    dialog.measure(
                        View.MeasureSpec.makeMeasureSpec(dialog.width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(dialog.height, View.MeasureSpec.EXACTLY),
                    )
                    dialog.layout(0, 0, dialog.measuredWidth, dialog.measuredHeight)
                    dialog.viewTreeObserver.dispatchOnPreDraw()
                }
                drawFrame()
                repeat(4) { main.idleFor(16, TimeUnit.MILLISECONDS) }
                val selected = visibleTexts().single { view -> view.text.toString() == expected }
                val back = visibleTexts().single { view -> view.text.toString() == context.getString(R.string.ui_back) }
                assertTrue("Keyboard focus should enter confirmation", back.hasFocus())
                assertTrue("Selection should be in transit", selected.translationY != 0f)
                assertTrue("Actions should wait for the moving row", (back.parent as View).alpha < 1f)

                assertTrue(!action.isSelected)
                assertTrue(visibleTexts().none { view -> view is RadioButton })
                back.performClick()
                assertTrue(!action.isSelected)
                assertTrue(visibleTexts().none { view -> view.text.toString() == context.getString(R.string.ui_save) })
                assertTrue("Focus should return to the chosen result", choice.hasFocus())
                visibleTexts().single { view -> view.text.toString() == expected }.performClick()
                drawFrame()
                repeat(20) { main.idleFor(16, TimeUnit.MILLISECONDS) }
                assertEquals(0f, selected.translationY, 0f)
                assertEquals(1f, selected.alpha, 0f)
                assertEquals(1f, (back.parent as View).alpha, 0f)
                setScale(0f)
                back.performClick()
                drawFrame()
                assertTrue(choice.isShown)
                assertEquals(0f, choice.translationY, 0f)
                choice.performClick()
                drawFrame()
                assertTrue(selected.isShown)
                assertEquals(0f, selected.translationY, 0f)
                visibleTexts().single { view -> view.text.toString() == context.getString(R.string.ui_save) }.performClick()
                assertTrue(action.isSelected)
                shadowOf(controller).setMetadata(metadata("Station", "In This World - Moby", null, null))
                val song = com.andsi.airlyrics.media.CurrentMediaReader.currentMediaFromController(controller)
                assertEquals("In This World", song?.title)
                assertEquals("Moby", song?.artist)

                main.idle()
                setScale(1f)
                action.performClick()
                val reopened = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                val decor = reopened.window!!.decorView
                repeat(18) { main.idleFor(16, TimeUnit.MILLISECONDS) }
                val close = descendants(decor).single { view ->
                    view.contentDescription == context.getString(R.string.ui_close)
                }
                val surface = descendants(decor).asSequence().filterIsInstance<androidx.core.widget.NestedScrollView>().single()
                assertEquals(1f, surface.alpha, 0f)
                close.performClick()
                repeat(5) { main.idleFor(16, TimeUnit.MILLISECONDS) }
                assertTrue("Close must keep song details visible during the first part of the return", (close.parent as View).alpha > 0.3f)
                repeat(6) { main.idleFor(16, TimeUnit.MILLISECONDS) }
                assertTrue("The surface should fade before reaching the tune icon", surface.alpha in 0.001f..0.999f)
                repeat(8) { main.idleFor(16, TimeUnit.MILLISECONDS) }
                assertTrue(!reopened.isShowing)
                assertEquals(1f, action.alpha, 0f)
                assertTrue(action.isShown && action.isSelected)
            }
        } finally {
            setScale(originalScale)
            ShadowChoreographer.setFrameDelay(frameDelay)
            ShadowChoreographer.setPaused(wasPaused)
            com.andsi.airlyrics.media.MediaRules.save(context, source, null)
            manager.clearControllers()
            session.release()
        }
    }

    @Test
    fun playerPresetSplitsArtistFieldWithoutEditingRegexOrSelectingPlayer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val session = MediaSession(context, "preset")
        val controller = MediaController(context, session.sessionToken)
        val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java)!!)
        val source = "preset.player"
        shadowOf(controller).setPackageName(source)
        shadowOf(controller).setMetadata(metadata("Station", "Vaporum - Kick Bong", null, null))
        manager.addController(controller)
        MediaSourceStore.saveSelectedPackage(context, "other.player")
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup().use {
                val root = it.get().graph.uiHost.contentContainer!!
                val action = descendants(root).single { view -> view.tag == "media_rule:$source" }
                action.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
                val texts = descendants(dialog).filterIsInstance<TextView>()
                texts.filterIsInstance<RadioButton>().single { button -> button.text == context.getString(R.string.media_rule_split) }.performClick()
                texts.single { view -> view is RadioButton && view.text.contains("Vaporum - Kick Bong") }.performClick()
                val title = context.getString(R.string.media_rule_title)
                val artist = context.getString(R.string.media_rule_artist)
                texts.single { view -> view.text.toString() == "$title - $artist" }.performClick()
                assertTrue(
                    texts.any { view ->
                        view.text.toString() == context.getString(R.string.media_rule_preview, "Vaporum", "Kick Bong")
                    },
                )
                texts.single { view -> view.text.toString() == context.getString(R.string.ui_save) }.performClick()
                assertEquals("other.player", MediaSourceStore.getSelectedPackage(context))
                assertEquals("Vaporum", com.andsi.airlyrics.media.CurrentMediaReader.currentMediaFromController(controller)?.title)
                assertTrue(action.isSelected)
            }
        } finally {
            com.andsi.airlyrics.media.MediaRules.save(context, source, null)
            manager.clearControllers()
            session.release()
        }
    }

    @Test
    fun playerCardsKeepTheirPositionsAcrossSessionReorderingAndMembershipChanges() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val managerShadow = shadowOf(manager)
        val sessions = mutableListOf<MediaSession>()

        fun controller(key: String, packageName: String, playing: Boolean = false): MediaController {
            val session = MediaSession(context, key)
            sessions += session
            return MediaController(context, session.sessionToken).also { controller ->
                shadowOf(controller).setPackageName(packageName)
                shadowOf(controller).setMetadata(metadata(key, "Artist", null, null))
                shadowOf(controller).setPlaybackState(
                    PlaybackState.Builder()
                    .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0L, 1f)
                    .build(),
                )
            }
        }

        val controllers = mapOf(
            "a1" to controller("a1", "player.alpha"),
            "a2" to controller("a2", "player.alpha", playing = true),
            "b" to controller("b", "player.beta"),
            "c" to controller("c", "player.gamma"),
            "d" to controller("d", "player.delta"),
            "e" to controller("e", "player.epsilon"),
        )
        fun show(vararg keys: String) {
            managerShadow.clearControllers()
            keys.forEach { managerShadow.addController(controllers.getValue(it)) }
        }
        fun packages(root: View): List<String> = descendants(root).mapNotNull { view ->
            (view.getTag(R.id.interaction_anchor) as? String)
                ?.takeIf { it.startsWith("media.player.") && '/' !in it }
                ?.removePrefix("media.player.")
        }.toList()

        try {
            show("a1", "b", "c", "a2")
            MediaSourceStore.saveSelectedPackage(context, "player.alpha")
            Robolectric.buildActivity(MainActivity::class.java).setup().use { activityController ->
                val activity = activityController.get()
                val host = activity.graph.uiHost
                val container = host.contentContainer!!
                val firstPage = container.getChildAt(0)
                val firstSnapshot = activity.graph.state.foreground.media
                val initialOrder = listOf("player.alpha", "player.beta", "player.gamma")
                assertEquals(initialOrder, firstSnapshot.players.map { it.packageName })
                assertEquals(initialOrder, packages(firstPage))
                assertSame(controllers.getValue("a2"), host.mediaPageState().selectedController)

                show("c", "a2", "b", "a1")
                activity.graph.viewModel.refreshForegroundState()
                host.refreshMediaContent()
                assertEquals(firstSnapshot, activity.graph.state.foreground.media)
                assertSame(firstPage, container.getChildAt(0))
                assertEquals(initialOrder, packages(firstPage))
                assertSame(controllers.getValue("a2"), host.mediaPageState().selectedController)

                shadowOf(controllers.getValue("a2")).setMetadata(metadata("New song", "Artist", null, null))
                activity.graph.viewModel.refreshForegroundState()
                host.refreshMediaContent()
                assertSame(firstPage, container.getChildAt(0))
                assertEquals(initialOrder, packages(firstPage))
                assertEquals("New song", activity.graph.state.foreground.media.players.first().title)

                show("e", "c", "a2", "d", "b", "a1")
                activity.graph.viewModel.refreshForegroundState()
                host.refreshMediaContent()
                assertEquals(
                    initialOrder + listOf("player.epsilon", "player.delta"),
                    packages(container.getChildAt(0)),
                )

                show("d", "a1", "c", "e", "a2")
                activity.graph.viewModel.refreshForegroundState()
                host.refreshMediaContent()
                assertEquals(
                    listOf("player.alpha", "player.gamma", "player.epsilon", "player.delta"),
                    packages(container.getChildAt(0)),
                )

                show("b", "d", "a2", "e", "c", "a1")
                activity.graph.viewModel.refreshForegroundState()
                host.refreshMediaContent()
                assertEquals(
                    listOf("player.alpha", "player.gamma", "player.epsilon", "player.delta", "player.beta"),
                    packages(container.getChildAt(0)),
                )
            }
        } finally {
            managerShadow.clearControllers()
            sessions.forEach(MediaSession::release)
        }
    }

    @Test
    fun neteasePageKeepsSongAndArtistWhenBluetoothLyricsChange() {
        withPlayer("com.netease.cloudmusic") { host, controller ->
            for (lyric in listOf("first lyric", "next lyric", "")) {
                shadowOf(controller).setMetadata(metadata(lyric, "Song - Artist", "Song", "Artist"))
                assertSongDisplayed(host, "Song", "Artist")
            }
        }
    }

    @Test
    fun neteasePageFallsBackToStandardPairWhenEitherDisplayFieldIsMissing() {
        withPlayer("com.netease.cloudmusic") { host, controller ->
            for ((title, artist) in listOf(null to "Display artist", "Display song" to null)) {
                shadowOf(controller).setMetadata(metadata("Standard song", "Standard artist", title, artist))
                assertSongDisplayed(host, "Standard song", "Standard artist")
            }
        }
    }

    @Test
    fun otherPlayerPageUsesStandardMetadata() {
        withPlayer("other.player") { host, controller ->
            shadowOf(controller).setMetadata(metadata("Standard song", "Standard artist", "Display song", "Display artist"))
            assertSongDisplayed(host, "Standard song", "Standard artist")
        }
    }

    @Test
    fun selectedArtworkKeepsBitmapPriorityAndUriFallback() {
        withPlayer("other.player") { host, controller ->
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            val uri = Uri.parse("content://artwork/current")
            shadowOf(controller).setMetadata(
                MediaMetadata.Builder()
                .putBitmap(MediaMetadata.METADATA_KEY_ART, bitmap)
                .putString(MediaMetadata.METADATA_KEY_ART_URI, uri.toString())
                .build(),
            )

            val bitmapState = host.mediaPageState()
            assertSame(bitmap, bitmapState.selectedArtworkBitmap)
            assertNull(bitmapState.selectedArtworkUri)
            val artworkView = descendants(createMediaPage(host, animateContent = false))
                .filterIsInstance<ImageView>()
                .single { it.scaleType == ImageView.ScaleType.CENTER_CROP }
            assertEquals(View.VISIBLE, artworkView.visibility)
            assertSame(bitmap, (artworkView.drawable as BitmapDrawable).bitmap)

            shadowOf(controller).setMetadata(
                MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_ART_URI, uri.toString())
                .build(),
            )
            val uriState = host.mediaPageState()
            assertNull(uriState.selectedArtworkBitmap)
            assertEquals(uri, uriState.selectedArtworkUri)
        }
    }

    @Test
    fun sameArtworkPixelsDoNotCrossfadeAfterRefresh() {
        withPlayer("other.player") { host, controller ->
            fun metadataWithArtwork(image: Bitmap) = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Song")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Artist")
                .putBitmap(MediaMetadata.METADATA_KEY_ART, image)
                .build()
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.MAGENTA)
            }
            shadowOf(controller).setMetadata(metadataWithArtwork(bitmap))
            val page = createMediaPage(host, animateContent = false)
            host.contentContainer!!.addView(page)
            val artwork = descendants(page).filterIsInstance<MediaArtworkSwap>().single()
            val samePixels = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            val foreground = MainForegroundStateReader(host)
            val beforeRefresh = foreground.read().media

            assertTrue(bitmap !== samePixels)
            assertEquals(bitmap.mediaArtworkRefreshKey(), samePixels.mediaArtworkRefreshKey())
            shadowOf(controller).setMetadata(metadataWithArtwork(samePixels))
            assertEquals(beforeRefresh, foreground.read().media)
            artwork.show(samePixels, null, "other.player\u0000Song\u0000Artist")
            assertEquals(1, artwork.childCount)

            val changedPixels = bitmap.copy(Bitmap.Config.ARGB_8888, true).apply {
                setPixel(0, 0, Color.CYAN)
            }
            shadowOf(controller).setMetadata(metadataWithArtwork(changedPixels))
            assertTrue(beforeRefresh != foreground.read().media)
            artwork.show(changedPixels, null, "other.player\u0000Song\u0000Artist")
            assertEquals(2, artwork.childCount)
        }
    }

    @Test
    fun hardwareArtworkUsesSampledPixelsForItsRefreshKey() {
        withPlayer("other.player") { host, _ ->
            val pixels = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.MAGENTA)
            }
            val hardware = pixels.copy(Bitmap.Config.HARDWARE, false)

            assertEquals(Bitmap.Config.HARDWARE, hardware.config)
            assertEquals(
                pixels.mediaArtworkRefreshKey(),
                host.mediaArtworkRefreshKey(hardware, "other.player\u0000Song\u0000Artist"),
            )
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun currentMediaStaysAboveThePlayerListInEnglish() = verifyMediaStack(
        locale = "en",
        title = "The Last Train Across the City — Live from the Riverside Sessions",
        artist = "Night Studio",
        playerName = "Music player",
    )

    @Test
    @Config(qualifiers = "zh-rCN-night-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun currentMediaStaysAboveThePlayerListInChinese() = verifyMediaStack(
        locale = "zh-CN",
        title = "深夜列车：从市中心到河畔的现场演出",
        artist = "夜间工作室",
        playerName = "音乐播放器",
    )

    private fun verifyMediaStack(locale: String, title: String, artist: String, playerName: String) {
        val packageName = "preview.player"
        withPlayer(packageName, visible = true) { host, player ->
            shadowOf(host.packageManager).installPackage(
                PackageInfo().apply {
                    this.packageName = packageName
                    applicationInfo = ApplicationInfo().apply {
                        this.packageName = packageName
                        nonLocalizedLabel = playerName
                    }
                },
            )
            val cover = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this)
                canvas.drawColor(Color.rgb(84, 70, 116))
                requireNotNull(AppCompatResources.getDrawable(host, R.drawable.ic_air_music_note)).apply {
                    setTint(Color.rgb(242, 220, 255))
                    setBounds(64, 64, 192, 192)
                    draw(canvas)
                }
            }
            shadowOf(player).setMetadata(
                MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, cover)
                .build(),
            )
            shadowOf(player).setPlaybackState(
                PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                .build(),
            )
            host.refreshMediaContent()
            val content = requireNotNull(host.contentContainer)
            val root = content.parent as ViewGroup
            val page = content.getChildAt(0)
            fun anchor(key: String) = descendants(page).single { it.getTag(R.id.interaction_anchor) == key }
            fun bounds(view: View) = Rect().apply {
                view.getDrawingRect(this)
                root.offsetDescendantRectToMyCoords(view, this)
            }

            val heading = anchor("media.heading")
            val current = anchor("media.current")
            val playerHeading = anchor("media.players.heading")
            val playerCard = anchor("media.player.$packageName")
            val refresh = anchor("media.refresh")
            val artwork = descendants(current).filterIsInstance<MediaArtworkSwap>().single()
            val titleView = descendants(current).filterIsInstance<TextView>().single { it.text.toString() == title }
            val windows = listOf(
                Triple(1240, 775, 112..112),
                Triple(550, 720, 73..111),
                Triple(412, 820, 72..72),
            )

            for ((width, height, coverSizes) in windows) {
                val size = "${width}x$height"
                fun layout() {
                    root.setPadding(0, host.dp(24), 0, host.dp(16))
                    root.measure(
                        View.MeasureSpec.makeMeasureSpec(host.dp(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(host.dp(height), View.MeasureSpec.EXACTLY),
                    )
                    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                }
                layout()
                assertEquals(size, heading.width, current.width)
                assertEquals(size, bounds(current).left, bounds(playerHeading).left)
                assertTrue("$size player section should follow the current media card", bounds(playerHeading).top >= bounds(current).bottom)
                assertTrue("$size refresh should follow the player cards", bounds(refresh).top >= bounds(playerCard).bottom)
                assertTrue("$size artwork measured ${artwork.width} dp", artwork.width in coverSizes)
                assertEquals(size, artwork.width, artwork.height)
                assertTrue("$size title overlaps the artwork", bounds(titleView).right <= bounds(artwork).left)
                if (width == 1240) {
                    assertTrue((0 until titleView.lineCount).all { titleView.layout.getEllipsisCount(it) == 0 })
                }
                val directory = System.getenv("AIRLYRICS_LAYOUT_PREVIEW_DIR") ?: continue
                ShadowLooper.idleMainLooper(AirUiTokens.Motion.MediaArtworkSwapMs, TimeUnit.MILLISECONDS)
                layout()
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                File(directory, "airlyrics-media-$locale-$size.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                bitmap.recycle()
            }
        }
    }

    @Test
    fun playerCardRemainsClickableInsideEntranceHolder() {
        withPlayer("other.player") { host, controller ->
            shadowOf(controller).setMetadata(metadata("Song", "Artist", null, null))
            val page = createMediaPage(host, animateContent = false)
            val card = descendants(page).single {
                it.getTag(R.id.interaction_anchor) ==
                    "media.player.${controller.packageName}"
            }

            MediaSourceStore.saveSelectedPackage(host, null)
            assertTrue(card.performClick())
            assertEquals(controller.packageName, MediaSourceStore.getSelectedPackage(host))
        }
    }

    @Test
    fun contentRefreshKeepsMountedPlayerCardAndShowsLatestSong() {
        withPlayer("other.player") { host, controller ->
            shadowOf(controller).setMetadata(metadata("First song", "First artist", null, null))
            host.refreshMediaContent()
            val container = host.contentContainer!!
            val page = container.getChildAt(0)
            val card = descendants(page).single {
                it.getTag(R.id.interaction_anchor) ==
                    "media.player.${controller.packageName}"
            }
            val icon = descendants(card).filterIsInstance<ImageView>().single {
                it.layoutParams.width == host.dp(40)
            }
            measurePage(page)
            val tune = descendants(card).single { it.tag == "media_rule:${controller.packageName}" }
            fun boundsInCard(view: View) = Rect(0, 0, view.width, view.height).also {
                (card as ViewGroup).offsetDescendantRectToMyCoords(view, it)
            }
            val tuneBounds = boundsInCard(tune)
            val iconBounds = boundsInCard(icon)
            assertTrue("Tune belongs above the player icon", tuneBounds.bottom <= iconBounds.top)
            assertTrue(tuneBounds.right >= iconBounds.right)
            assertTrue(tune.width >= host.dp(48) && tune.height >= host.dp(48))
            assertTrue(tune.width - tune.paddingLeft - tune.paddingRight <= host.dp(16))
            assertEquals(host.dp(40), icon.width)
            assertEquals(host.dp(40), icon.height)

            shadowOf(controller).setMetadata(metadata("Second song", "Second artist", null, null))
            host.refreshMediaContent()
            host.refreshMediaContent()
            measurePage(page)
            val playerSong = descendants(card).filterIsInstance<MediaRollingTextSlot>().single()
            assertEquals("Player song roll was cancelled by layout", 0f, playerSong.textView.alpha)

            assertSame(page, container.getChildAt(0))
            assertSame(
                card, descendants(page).single {
                    it.getTag(R.id.interaction_anchor) ==
                        "media.player.${controller.packageName}"
                },
            )
            assertSame(
                icon, descendants(card).filterIsInstance<ImageView>().single {
                    it.layoutParams.width == host.dp(40)
                },
            )
            val texts = descendants(page).filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue("Latest song missing from page: $texts", "Second song" in texts)
            assertTrue("Latest player song missing from page: $texts", "Second song - Second artist" in texts)
            assertTrue(card.performClick())
        }
    }

    @Test
    fun rollingTitleKeepsOneViewAndSettlesAcrossLongShortAndRapidChanges() {
        withPlayer("other.player") { host, controller ->
            shadowOf(controller).setMetadata(metadata("Blue Zenith", "xi", null, null))
            host.refreshMediaContent()
            val page = host.contentContainer!!.getChildAt(0)
            measurePage(page)
            val slot = descendants(page).filterIsInstance<MediaRollingTextSlot>()
                .single { it.textView.text.toString() == "Blue Zenith" }
            val shortHeight = slot.measuredHeight
            val longTitle = "物凄い狂っとるフランちゃんが\n物凄いうたを歌う"

            shadowOf(controller).setMetadata(metadata(longTitle, "ななひら", null, null))
            host.refreshMediaContent()
            measurePage(page)
            assertEquals("Rolling text was cancelled by the next layout pass", 0f, slot.textView.alpha)
            assertSame(
                slot, descendants(page).filterIsInstance<MediaRollingTextSlot>()
                .single { it.textView.text.toString() == longTitle },
            )
            assertEquals(1, slot.childCount)
            slot.finish()
            measurePage(page)
            assertTrue("Two-line title did not increase its natural height", slot.measuredHeight > shortHeight)

            shadowOf(controller).setMetadata(metadata("Go", "new artist", null, null))
            host.refreshMediaContent()
            shadowOf(controller).setMetadata(metadata("夜に駆ける 👩‍🎤", "artist", null, null))
            host.refreshMediaContent()
            shadowOf(controller).setMetadata(metadata("UP", "artist", null, null))
            host.refreshMediaContent()
            assertEquals("UP", slot.textView.text.toString())
            shadowOf(controller).setMetadata(metadata("Go", "artist", null, null))
            host.refreshMediaContent()
            host.refreshMediaContent()
            assertEquals("Go", slot.textView.text.toString())
            assertEquals(1, slot.childCount)
            slot.finish()
            measurePage(page)
            assertEquals(shortHeight, slot.measuredHeight)
        }
    }

    @Test
    fun artistAndPlaybackOnlyUpdatesLeaveTitleUntouched() {
        withPlayer("other.player") { host, controller ->
            shadowOf(controller).setMetadata(metadata("Same song", "First artist", null, null))
            host.refreshMediaContent()
            val page = host.contentContainer!!.getChildAt(0)
            measurePage(page)
            val title = descendants(page).filterIsInstance<MediaRollingTextSlot>()
                .single { it.textView.text.toString() == "Same song" }
            val playerSong = descendants(page).filterIsInstance<MediaRollingTextSlot>()
                .single { it.textView.text.toString() == "Same song - First artist" }

            shadowOf(controller).setMetadata(metadata("Same song", "Second artist", null, null))
            host.refreshMediaContent()
            assertEquals("Same song", title.textView.text.toString())
            assertEquals(1f, title.textView.alpha)
            assertEquals("Same song - Second artist", playerSong.textView.text.toString())

            shadowOf(controller).setPlaybackState(
                PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0L, 1f).build(),
            )
            host.refreshMediaContent()
            assertEquals("Same song", title.textView.text.toString())
            assertEquals(1f, title.textView.alpha)
            assertEquals("Same song - Second artist", playerSong.textView.text.toString())
        }
    }

    private fun measurePage(page: View) {
        val density = page.resources.displayMetrics.density
        val width = (360 * density).roundToInt()
        val height = (720 * density).roundToInt()
        page.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        page.layout(0, 0, width, height)
    }

    private fun assertSongDisplayed(host: MainUiHost, title: String, artist: String) {
        val texts = descendants(createMediaPage(host, animateContent = false))
            .filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue("Song missing from page: $texts", title in texts)
        assertTrue("Artist missing from page: $texts", texts.any { it.startsWith("$artist · ") })
    }

    private fun withPlayer(
        packageName: String,
        visible: Boolean = false,
        block: (MainUiHost, MediaController) -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val session = MediaSession(context, "media-page-test")
        val controller = MediaController(context, session.sessionToken)
        shadowOf(controller).setPackageName(packageName)
        shadowOf(manager).addController(controller)
        MediaSourceStore.saveSelectedPackage(context, packageName)
        try {
            Robolectric.buildActivity(MainActivity::class.java).setup().use { activity ->
                if (visible) activity.visible()
                block(activity.get().graph.uiHost, controller)
            }
        } finally {
            shadowOf(manager).clearControllers()
            session.release()
        }
    }

    private fun metadata(title: String, artist: String, displayTitle: String?, displayArtist: String?) =
        MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, displayTitle)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, displayArtist)
            .build()
}
