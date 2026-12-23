package com.andsi.airlyrics.app.controller

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Rect
import android.media.session.MediaController
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.os.BundleCompat
import androidx.documentfile.provider.DocumentFile
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.app.contracts.MediaControllerProvider
import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.LyricsChange
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.providers.spicyFixture
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.storage.INDEX_FILE_NAME
import com.andsi.airlyrics.lyrics.storage.LyricsFileNaming
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.LyricsStorageTestBase
import com.andsi.airlyrics.lyrics.storage.ManualLyricsSelectionStore
import com.andsi.airlyrics.lyrics.storage.SpicyLyricsCache
import com.andsi.airlyrics.media.model.CurrentMediaInfo
import com.andsi.airlyrics.testutil.awaitUiCondition
import com.andsi.airlyrics.testutil.descendants
import com.andsi.airlyrics.testutil.seedPlainLyrics
import com.andsi.airlyrics.ui.navigation.Page
import com.andsi.airlyrics.ui.navigation.SettingsSubPage
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class LyricsControllerDirectoryTest : LyricsStorageTestBase() {
    private lateinit var documentContext: Context
    private lateinit var provider: DirectoryProvider
    private lateinit var controller: LyricsController
    private val publishedChanges = mutableListOf<LyricsChange>()
    private val song = SongIdentity("Selected song", "Artist", durationMs = 10_000)
    private val lyric = "[00:01.00]Saved words"

    @Before
    fun setUpDirectoryProvider() {
        documentContext = object : ContextWrapper(context) {
            override fun checkCallingOrSelfUriPermission(uri: Uri, modeFlags: Int): Int =
                if (uri.authority == AUTHORITY) PackageManager.PERMISSION_GRANTED
                else super.checkCallingOrSelfUriPermission(uri, modeFlags)
        }
        provider = DirectoryProvider(File(context.cacheDir, "lyrics-directory-provider").apply { mkdirs() })
        provider.attachInfo(documentContext, ProviderInfo().apply { authority = AUTHORITY })
        ShadowContentResolver.registerProviderInternal(AUTHORITY, provider)
        val media = object : MediaControllerProvider {
            override fun getActiveControllers(): List<MediaController> = emptyList()
        }
        controller = LyricsController(documentContext, media, lyricsChangedPublisher = { publishedChanges += it })
    }

    @Test
    fun movesSavedLyricsAndTheirManualSelectionAcrossDirectoryChanges() {
        val words = listOf(
            WordByWordLine(
                startMs = 1_000,
                endMs = 2_000,
                text = "Saved words",
                segments = listOf(
                    WordByWordSegment("Saved ", 1_000, 1_500),
                    WordByWordSegment("words", 1_500, 2_000),
                ),
            ),
        )
        val result = LyricsProviderResult("apple", "Apple Music", lyric, "[00:01.00]译文", words)
        assertTrue(
            ManualLyricsSelectionStore.commit(
                context, song, LyricsSearchMode.Original, result, manual = true, saveLyricsText = true,
            ).saved,
        )
        assertTrue(
            seedPlainLyrics(
                context, "Text song", "Artist", 9_000, "Untimed words",
                isUntimed = true, untimedTranslation = "Untimed translation",
            ),
        )
        val legacy = File(
            controller.lyricsDirectoryPath(),
            LyricsFileNaming.legacyPlainFileName("Legacy song", "Artist", 8_000),
        ).apply { writeText("[00:01.00]Legacy words") }
        val savedNames = LyricsStorage.listAllLyrics(context).mapTo(mutableSetOf()) { it.name }
        val selection = requireNotNull(ManualLyricsSelectionStore.read(context, song))
        val originalFiles = libraryFiles(File(controller.lyricsDirectoryPath()))

        for (target in listOf("first", "second")) {
            provider.folder(target)
            controller.setLyricsDirectory(tree(target))

            assertEquals(tree(target).toString(), controller.lyricsDirectoryPath())
            assertEquals(savedNames, LyricsStorage.listAllLyrics(context).mapTo(mutableSetOf()) { it.name })
            assertEquals(selection, ManualLyricsSelectionStore.read(context, song))
            assertEquals(words, LyricsStorage.readWordByWordLyrics(context, song.title, song.artist, song.durationMs))
            assertEquals(
                "Untimed translation",
                LyricsStorage.listAllLyrics(context).single { it.title == "Text song" }
                    .let { LyricsStorage.untimedTranslation(context, it) },
            )
            assertEquals("[00:01.00]Legacy words", LyricsStorage.readLyricsText(context, "Legacy song", "Artist", 8_000))
        }
        assertEquals(originalFiles, libraryFiles(requireNotNull(legacy.parentFile)))
    }

    @Test
    fun leavesANonemptyTargetAndOriginalLibraryUntouched() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val original = controller.lyricsDirectoryPath()
        val file = File(provider.folder("with-file"), ".nomedia").apply { writeText("existing file") }
        val folder = File(provider.folder("with-subfolder"), "subfolder").apply { check(mkdir()) }
        for (entry in listOf(file, folder)) {
            val target = requireNotNull(entry.parentFile)

            controller.setLyricsDirectory(tree(target.name))

            assertEquals(original, controller.lyricsDirectoryPath())
            assertEquals(lyric, LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
            assertEquals(listOf(entry.name), target.list().orEmpty().toList())
        }
        assertEquals("existing file", file.readText())
        assertTrue(folder.isDirectory)
    }

    @Test
    fun emptyLibraryCanConnectToAnExistingDirectory() {
        val target = provider.folder("existing")
        val existing = File(target, LyricsFileNaming.legacyPlainFileName(song.title, song.artist, song.durationMs))
        existing.writeText(lyric)

        controller.setLyricsDirectory(tree("existing"))

        assertEquals(tree("existing").toString(), controller.lyricsDirectoryPath())
        assertEquals(lyric, LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
        assertEquals(lyric, existing.readText())
    }

    @Test
    fun emptyLibraryRejectsUnreadableIndexAndAllowsRetry() {
        val original = controller.lyricsDirectoryPath()
        val revision = LyricsStorage.currentRevision()
        val target = provider.folder("first-save")
        val uri = tree(target.name)
        provider.denyIndexRead = true

        assertEquals(LyricsStorage.DirectoryChangeResult.FAILED, controller.setLyricsDirectory(uri))
        assertEquals(original, controller.lyricsDirectoryPath())
        assertEquals(revision, LyricsStorage.currentRevision())
        assertTrue(target.list().orEmpty().isEmpty())

        provider.denyIndexRead = false
        assertEquals(LyricsStorage.DirectoryChangeResult.CHANGED, controller.setLyricsDirectory(uri))
        assertEquals(uri.toString(), controller.lyricsDirectoryPath())
        assertEquals(1L, LyricsStorage.currentRevision() - revision)
        assertEquals("[]", File(target, INDEX_FILE_NAME).readText())
    }

    @Test
    fun emptyLibraryDoesNotWriteToAnUnlistableTarget() {
        val original = controller.lyricsDirectoryPath()
        val revision = LyricsStorage.currentRevision()
        val target = provider.folder("hidden-contents")
        val existing = File(target, "existing.txt").apply { writeText("keep") }
        provider.denyListing = true

        assertEquals(LyricsStorage.DirectoryChangeResult.FAILED, controller.setLyricsDirectory(tree(target.name)))
        assertEquals(original, controller.lyricsDirectoryPath())
        assertEquals(revision, LyricsStorage.currentRevision())
        assertEquals(mapOf(existing.name to "keep"), libraryFiles(target))
        assertEquals(listOf(existing.name), target.list().orEmpty().toList())
    }

    @Test
    fun cancellingFirstConnectionRemovesOnlyNewEntries() {
        val original = controller.lyricsDirectoryPath()
        val revision = LyricsStorage.currentRevision()
        val target = provider.folder("existing-library")
        val managed = File(target, "lyrics").apply { check(mkdir()) }
        File(managed, "existing.lrc").writeText(lyric)
        val before = libraryFiles(target)

        assertThrows(CancellationException::class.java) {
            controller.setLyricsDirectory(tree(target.name)) {
                if (File(target, INDEX_FILE_NAME).exists()) throw CancellationException()
            }
        }

        assertEquals(original, controller.lyricsDirectoryPath())
        assertEquals(revision, LyricsStorage.currentRevision())
        assertEquals(before, libraryFiles(target))
    }

    @Test
    fun migratingIndexedTextLeavesUnrelatedManagedNotesAtTheSource() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, "Untimed", isUntimed = true))
        val note = File(controller.lyricsDirectoryPath(), "lyrics/notes.txt").apply { writeText("private") }
        val target = provider.folder("indexed-only")

        assertEquals(LyricsStorage.DirectoryChangeResult.CHANGED, controller.setLyricsDirectory(tree(target.name)))
        assertEquals("Untimed", LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
        assertEquals("private", note.readText())
        assertFalse("Unindexed notes should stay in the source", File(target, "lyrics/notes.txt").exists())
    }

    @Test
    fun failedReadBackKeepsOriginalAndCleansTargetForRetry() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val original = controller.lyricsDirectoryPath()
        val target = provider.folder("read-back")
        provider.denyIndexRead = true

        controller.setLyricsDirectory(tree("read-back"))

        assertEquals(original, controller.lyricsDirectoryPath())
        assertEquals(lyric, LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
        assertTrue(target.list().orEmpty().isEmpty())

        provider.denyIndexRead = false
        controller.setLyricsDirectory(tree("read-back"))
        assertEquals(tree("read-back").toString(), controller.lyricsDirectoryPath())
        assertEquals(lyric, LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
    }

    @Test
    fun cancellationDuringCopyLeavesTheOriginalFolderActive() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val original = controller.lyricsDirectoryPath()
        val target = provider.folder("cancelled")
        val targetUri = tree(target.name)

        assertThrows(CancellationException::class.java) {
            controller.setLyricsDirectory(targetUri) {
                if (target.walkTopDown().any(File::isFile)) throw CancellationException()
            }
        }

        assertEquals(original, controller.lyricsDirectoryPath())
        assertEquals(lyric, LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
        assertTrue(target.list().orEmpty().isEmpty())
    }

    @Test
    fun unreadableTargetListingDoesNotAllowMigration() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val original = controller.lyricsDirectoryPath()
        val target = provider.folder("unlistable")
        val existing = File(target, "existing.txt").apply { writeText("existing file") }
        provider.denyListing = true

        controller.setLyricsDirectory(tree(target.name))

        assertEquals(original, controller.lyricsDirectoryPath())
        assertEquals(listOf(existing.name), target.list().orEmpty().toList())
        assertEquals("existing file", existing.readText())
    }

    @Test
    fun failingToDeleteALegacyCopyRestoresTheManagedLyricsAndIndex() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val legacyName = LyricsFileNaming.legacyPlainFileName(song.title, song.artist, song.durationMs)
        File(controller.lyricsDirectoryPath(), legacyName).writeText("[00:02.00]Older words")
        val folder = provider.folder("legacy-delete")
        controller.setLyricsDirectory(tree(folder.name))
        val before = libraryFiles(folder)
        provider.denyDeleteOf = legacyName

        val outcome = controller.deleteLyricsForCurrentMedia(currentSong(), LyricsStorage.DeleteMode.PLAIN)

        assertEquals(LyricsStorage.DeleteLocalLyricsItemResult.Failed, outcome)
        assertEquals(before, libraryFiles(folder))
        assertEquals(lyric, LyricsStorage.readLyricsText(documentContext, song.title, song.artist, song.durationMs))
    }

    @Test
    fun failingToDeleteIndexedLyricsKeepsTheMatchingOnlineCache() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val folder = provider.folder("cache-delete")
        controller.setLyricsDirectory(tree(folder.name))
        val before = libraryFiles(folder)
        provider.denyDeleteOf = LyricsFileNaming.managedLyricsTextFileName(song)
        val cache = SpicyLyricsCache.forContext(context)
        val key = SpicyLyricsCache.key(song.title, song.artist, song.durationMs)
        val cached = requireNotNull(cache.save(key, song.title, song.artist, song.album, song.durationMs, spicyFixture("Line")))

        val outcome = controller.deleteLyricsForCurrentMedia(currentSong(), LyricsStorage.DeleteMode.PLAIN)

        assertEquals(LyricsStorage.DeleteLocalLyricsItemResult.Failed, outcome)
        assertEquals(before, libraryFiles(folder))
        assertEquals(cached.lineLrc, cache.read(key)?.lineLrc)
        assertEquals(lyric, LyricsStorage.readLyricsText(documentContext, song.title, song.artist, song.durationMs))
    }

    @Test
    fun failedCurrentLyricsRemovalShowsRetryAndCanFinishAfterAccessIsRestored() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val folder = provider.folder("retry-delete")
        val uri = tree(folder.name)
        controller.setLyricsDirectory(uri)
        val fileName = LyricsFileNaming.managedLyricsTextFileName(song)
        val before = libraryFiles(folder)
        provider.denyDeleteOf = fileName
        context.grantUriPermission(
            context.packageName, uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )

        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { activityController ->
            val activity = activityController.get()
            val resumeDelete = activity.getString(R.string.search_retry)
            fun dialogText(text: String) = ShadowDialog.getLatestDialog()
                ?.takeIf { it.isShowing }?.window?.decorView?.let(::descendants)
                ?.asSequence()?.filterIsInstance<TextView>()?.firstOrNull { it.text == text }

            activity.graph.viewModel.deleteLyricsForTarget(currentSong(), LyricsStorage.DeleteMode.PLAIN)
            awaitUiCondition("A failed deletion should offer retry") { dialogText(resumeDelete) != null }
            assertTrue(dialogText(activity.getString(R.string.ui_delete_saved_lyrics_failed)) != null)
            assertEquals(before, libraryFiles(folder))
            assertEquals(lyric, LyricsStorage.readLyricsText(documentContext, song.title, song.artist, song.durationMs))

            provider.denyDeleteOf = null
            assertTrue(requireNotNull(dialogText(resumeDelete)).performClick())
            awaitUiCondition("Retry should remove the original lyrics") { libraryFiles(folder).keys.none { it.endsWith(fileName) } }
            assertTrue(LyricsStorage.readLyricsText(documentContext, song.title, song.artist, song.durationMs) == null)
        }
    }

    @Test
    fun aProviderThatLeavesTheFileInPlaceDoesNotReportSuccess() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val folder = provider.folder("ignored-delete")
        controller.setLyricsDirectory(tree(folder.name))
        provider.ignoreDeleteOf = LyricsFileNaming.managedLyricsTextFileName(song)
        val before = libraryFiles(folder)

        val result = controller.deleteLyricsForCurrentMedia(currentSong(), LyricsStorage.DeleteMode.PLAIN)

        assertEquals(LyricsStorage.DeleteLocalLyricsItemResult.Failed, result)
        assertEquals(before, libraryFiles(folder))
        assertTrue(publishedChanges.isEmpty())
    }

    @Test
    fun aPartialIndexWriteIsRolledBackBeforeFilesAreRemoved() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val folder = provider.folder("partial-index-delete")
        controller.setLyricsDirectory(tree(folder.name))
        val before = libraryFiles(folder)
        provider.failNextIndexWrite = true

        val result = controller.deleteLyricsForCurrentMedia(currentSong(), LyricsStorage.DeleteMode.PLAIN)

        assertEquals(LyricsStorage.DeleteLocalLyricsItemResult.Failed, result)
        assertEquals(before, libraryFiles(folder))
        assertEquals(lyric, LyricsStorage.readLyricsText(documentContext, song.title, song.artist, song.durationMs))
        assertTrue(publishedChanges.isEmpty())
    }

    @Test
    fun deleteAllRestoresEveryEntryWhenAnyFileCannotBeRemoved() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val legacyName = LyricsFileNaming.legacyPlainFileName("Legacy song", song.artist, 12_000L)
        File(controller.lyricsDirectoryPath(), legacyName).writeText("[00:02.00]Legacy words")
        val folder = provider.folder("delete-all-rollback")
        controller.setLyricsDirectory(tree(folder.name))
        val before = libraryFiles(folder)
        provider.denyDeleteOf = legacyName

        assertEquals(LyricsStorage.DeleteAllSavedLyricsResult.FAILED, controller.deleteAllSavedLyrics())
        assertEquals(before, libraryFiles(folder))
        assertTrue(publishedChanges.isEmpty())

        provider.denyDeleteOf = null
        assertEquals(LyricsStorage.DeleteAllSavedLyricsResult.DELETED, controller.deleteAllSavedLyrics())
        assertTrue(LyricsStorage.listAllLyrics(documentContext).isEmpty())
        assertEquals(listOf(LyricsChange.deleted()), publishedChanges)
    }

    private fun currentSong() = CurrentMediaInfo(
        "test.player", song.title, song.artist, song.album, song.durationMs, isPlaying = false, positionMs = 0L,
    )

    @Test
    @Config(qualifiers = "en-rUS-w400dp-h840dp-mdpi")
    fun choosingASaveFolderUpdatesTheExistingSettingsPage() {
        assertTrue(seedPlainLyrics(context, song.title, song.artist, song.durationMs, lyric))
        val originalPath = controller.lyricsDirectoryPath()
        val target = tree(provider.folder("new-library").name)

        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { activityController ->
            val activity = activityController.get()
            val graph = activity.graph
            graph.viewModel.selectPage(Page.SETTINGS)
            graph.viewModel.openSettingsSubPage(SettingsSubPage.LYRICS)
            graph.uiInvalidator.rebuildCurrentPage(animateContent = false, animateTabs = false)
            val decor = activity.window.decorView
            fun label(text: String) = descendants(decor).asSequence().filterIsInstance<TextView>()
                .singleOrNull { it.text == text }
            val prefix = activity.getString(R.string.ui_save_folder)
            val pathView = requireNotNull(label(prefix + originalPath))
            val choose = requireNotNull(label(activity.getString(R.string.ui_choose_lyrics_save_folder)))
            val scroll = generateSequence<View>(choose) { it.parent as? View }.filterIsInstance<ScrollView>().first()
            awaitUiCondition {
                descendants(scroll).none { it.getTag(R.id.interaction_loading) == true }
            }
            val exact = View.MeasureSpec.EXACTLY
            decor.measure(View.MeasureSpec.makeMeasureSpec(400, exact), View.MeasureSpec.makeMeasureSpec(840, exact))
            decor.layout(0, 0, 400, 840)
            decor.viewTreeObserver.dispatchOnGlobalLayout()
            val bounds = Rect(0, 0, choose.width, choose.height)
            scroll.offsetDescendantRectToMyCoords(choose, bounds)
            scroll.scrollTo(0, bounds.top - (scroll.height / 2))
            val initialScroll = scroll.scrollY
            assertTrue("The folder action should be reached by scrolling", initialScroll > 0)
            assertTrue(choose.getGlobalVisibleRect(Rect()))

            assertTrue(choose.performClick())
            val shadow = shadowOf(activity)
            val request = shadow.nextStartedActivityForResult.intent
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, request.action)
            val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            activity.grantUriPermission(activity.packageName, target, access or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            shadow.receiveResult(request, Activity.RESULT_OK, Intent().setData(target).addFlags(access))

            val updatedLabel = prefix + target
            awaitUiCondition("The settings page should show the chosen folder") { label(updatedLabel) != null }
            assertTrue("Changing the folder should keep the scroll container attached", scroll.isAttachedToWindow)
            assertSame(pathView, label(updatedLabel))
            assertEquals(initialScroll, scroll.scrollY)
            assertEquals(lyric, LyricsStorage.readLyricsText(context, song.title, song.artist, song.durationMs))
        }
    }

    private fun libraryFiles(directory: File): Map<String, String> =
        directory.walkTopDown()
            .filter(File::isFile)
            .associateBy(keySelector = { it.relativeTo(directory).invariantSeparatorsPath }) { it.readText() }

    private fun tree(name: String): Uri =
        DocumentsContract.buildTreeDocumentUri(AUTHORITY, name).also { uri ->
            val root = requireNotNull(DocumentFile.fromTreeUri(documentContext, uri))
            assertTrue("Fixture must report a directory", root.isDirectory)
            assertTrue("Fixture root must allow listing", root.canRead())
            assertTrue("Fixture root must allow creating files", root.canWrite())
        }

    private class DirectoryProvider(private val root: File) : ContentProvider() {
        var denyIndexRead = false
        var denyListing = false
        var denyDeleteOf: String? = null
        var ignoreDeleteOf: String? = null
        var failNextIndexWrite = false

        fun folder(name: String): File = File(root, name).apply { check(mkdir()) }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val file = document(uri)
            val files = if (uri.lastPathSegment == "children") {
                if (denyListing) throw SecurityException("Controlled listing failure")
                file.listFiles().orEmpty().toList()
            } else listOf(file)
            return documentRows(projection, files)
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            val request = requireNotNull(extras)
            val uri = requireNotNull(BundleCompat.getParcelable(request, "uri", Uri::class.java))
            val document = document(uri)
            return when (method) {
                "android:createDocument" -> {
                    val name = requireNotNull(request.getString(Document.COLUMN_DISPLAY_NAME))
                    val file = File(document, name)
                    val created = if (request.getString(Document.COLUMN_MIME_TYPE) == Document.MIME_TYPE_DIR) {
                        file.mkdir()
                    } else file.createNewFile()
                    check(created)
                    Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, documentId(file))) }
                }
                "android:deleteDocument" -> {
                    if (document.name == denyDeleteOf) throw SecurityException("Controlled deletion failure")
                    if (document.name != ignoreDeleteOf) check(document.delete())
                    Bundle()
                }
                else -> error("Unsupported document operation: $method")
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = document(uri)
            if (failNextIndexWrite && mode.contains('w') && (file.name == INDEX_FILE_NAME)) {
                failNextIndexWrite = false
                file.writeText("[")
                throw FileNotFoundException("Controlled index write failure")
            }
            if (denyIndexRead && (mode == "r" && file.name == INDEX_FILE_NAME)) {
                throw FileNotFoundException(file.name)
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }

        override fun getType(uri: Uri) = mimeType(document(uri))

        override fun insert(uri: Uri, values: ContentValues?): Uri = error("Use createDocument")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("Use deleteDocument")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
            error("Unsupported update")

        private fun document(uri: Uri): File = File(root, DocumentsContract.getDocumentId(uri)).also {
            if (!it.exists()) throw FileNotFoundException(it.name)
        }

        private fun documentId(file: File) = file.relativeTo(root).invariantSeparatorsPath

        private fun mimeType(file: File) = if (file.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream"

        private fun documentRows(projection: Array<out String>?, files: List<File>): Cursor {
            val columns = projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID)
            return MatrixCursor(columns).apply {
                for (file in files) {
                    addRow(
                        columns.map { column ->
                            when (column) {
                                Document.COLUMN_DOCUMENT_ID -> documentId(file)
                                Document.COLUMN_DISPLAY_NAME -> file.name
                                Document.COLUMN_MIME_TYPE -> mimeType(file)
                                Document.COLUMN_FLAGS -> if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
                                Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                                Document.COLUMN_SIZE -> file.length()
                                else -> null
                            }
                        },
                    )
                }
            }
        }
    }

    private companion object {
        const val AUTHORITY = "airlyrics.test.lyrics.directory"
    }
}
