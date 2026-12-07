package com.andsi.airlyrics.app.controller

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.media.session.MediaController
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.os.BundleCompat
import androidx.documentfile.provider.DocumentFile
import com.andsi.airlyrics.app.contracts.MediaControllerProvider
import com.andsi.airlyrics.core.model.LyricsSearchMode
import com.andsi.airlyrics.core.model.SongIdentity
import com.andsi.airlyrics.lyrics.BroadcastLyricsChangedPublisher
import com.andsi.airlyrics.lyrics.LyricsProviderResult
import com.andsi.airlyrics.lyrics.WordByWordLine
import com.andsi.airlyrics.lyrics.WordByWordSegment
import com.andsi.airlyrics.lyrics.storage.INDEX_FILE_NAME
import com.andsi.airlyrics.lyrics.storage.LyricsFileNaming
import com.andsi.airlyrics.lyrics.storage.LyricsStorage
import com.andsi.airlyrics.lyrics.storage.LyricsStorageTestBase
import com.andsi.airlyrics.lyrics.storage.ManualLyricsSelectionStore
import com.andsi.airlyrics.testutil.seedPlainLyrics
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
class LyricsControllerDirectoryTest : LyricsStorageTestBase() {
    private lateinit var documentContext: Context
    private lateinit var provider: DirectoryProvider
    private lateinit var controller: LyricsController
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
        controller = LyricsController(documentContext, media, BroadcastLyricsChangedPublisher(documentContext))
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
        assertTrue(ManualLyricsSelectionStore.commit(
            context, song, LyricsSearchMode.Original, result, manual = true, saveLyricsText = true
        ).saved)
        assertTrue(seedPlainLyrics(
            context, "Text song", "Artist", 9_000, "Untimed words",
            isUntimed = true, untimedTranslation = "Untimed translation"
        ))
        val legacy = File(
            controller.lyricsDirectoryPath(),
            LyricsFileNaming.legacyPlainFileName("Legacy song", "Artist", 8_000)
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
            assertEquals("Untimed translation",
                LyricsStorage.listAllLyrics(context).single { it.title == "Text song" }
                    .let { LyricsStorage.untimedTranslation(context, it) })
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

    private fun libraryFiles(directory: File): Map<String, String> =
        directory.walkTopDown().filter(File::isFile).associate {
            it.relativeTo(directory).invariantSeparatorsPath to it.readText()
        }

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

        fun folder(name: String): File = File(root, name).apply { check(mkdir()) }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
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
                    check(document.delete())
                    Bundle()
                }
                else -> error("Unsupported document operation: $method")
            }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = document(uri)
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
                    addRow(columns.map { column ->
                        when (column) {
                            Document.COLUMN_DOCUMENT_ID -> documentId(file)
                            Document.COLUMN_DISPLAY_NAME -> file.name
                            Document.COLUMN_MIME_TYPE -> mimeType(file)
                            Document.COLUMN_FLAGS -> if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
                            Document.COLUMN_LAST_MODIFIED -> file.lastModified()
                            Document.COLUMN_SIZE -> file.length()
                            else -> null
                        }
                    })
                }
            }
        }
    }

    private companion object {
        const val AUTHORITY = "airlyrics.test.lyrics.directory"
    }
}
