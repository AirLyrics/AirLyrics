package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.andsi.airlyrics.lyrics.storage.LyricsStorage.DirectoryChangeResult
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

internal object LyricsDirectoryMigration {
    private const val TAG = "LyricsDirectoryMigration"
    private val emptyIndex = "[]".toByteArray(Charsets.UTF_8)

    private data class Entry(val name: String, val uri: Uri, val isDirectory: Boolean)

    private data class Library(
        val rootLyrics: List<Entry>,
        val managedLyrics: List<Entry>,
        val index: Entry?,
        val hasIndexedLyrics: Boolean
    ) {
        val isEmpty: Boolean
            get() = rootLyrics.isEmpty() && managedLyrics.isEmpty() && !hasIndexedLyrics
    }

    fun change(context: Context, uri: Uri, checkActive: () -> Unit): DirectoryChangeResult {
        checkActive()
        if (LyricsStoragePaths.getLyricsDirUri(context) == uri) return DirectoryChangeResult.UNCHANGED

        val createdFiles = mutableListOf<DocumentFile>()
        var createdDirectory: DocumentFile? = null
        return try {
            val library = readLibrary(context)
            if (library.isEmpty) {
                checkActive()
                check(LyricsStoragePaths.validateLyricsDir(context, uri))
                checkActive()
                check(LyricsStoragePaths.saveLyricsDirUri(context, uri))
                return DirectoryChangeResult.CHANGED
            }

            val target = checkNotNull(DocumentFile.fromTreeUri(context, uri))
            check(target.isDirectory && target.canRead() && target.canWrite())
            if (listChildren(context, target.uri).isNotEmpty()) return DirectoryChangeResult.TARGET_NOT_EMPTY

            checkActive()
            val managed = checkNotNull(target.createDirectory(MANAGED_LYRICS_DIR))
            createdDirectory = managed
            check(managed.name == MANAGED_LYRICS_DIR && managed.canRead() && managed.canWrite())
            val managedUris = library.managedLyrics.map { copy(context, it, managed, createdFiles, checkActive) }
            val rootUris = library.rootLyrics.map { copy(context, it, target, createdFiles, checkActive) }
            val indexUri = if (library.index != null) {
                copy(context, library.index, target, createdFiles, checkActive)
            } else {
                val index = createFile(target, INDEX_FILE_NAME, createdFiles)
                checkNotNull(context.contentResolver.openOutputStream(index.uri, "wt")).use { it.write(emptyIndex) }
                val expected = MessageDigest.getInstance("SHA-256").digest(emptyIndex)
                check(digest(context, index.uri, checkActive).contentEquals(expected))
                index.uri
            }

            check(listChildren(context, managed.uri).map { it.uri }.toSet() == managedUris.toSet())
            check(listChildren(context, target.uri).map { it.uri }.toSet() == (rootUris + managed.uri + indexUri).toSet())
            checkActive()
            check(LyricsStoragePaths.saveLyricsDirUri(context, uri, preserveSelectionScope = true))
            DirectoryChangeResult.CHANGED
        } catch (error: Exception) {
            cleanDestination(context, createdFiles, createdDirectory)
            if (error is CancellationException) throw error
            Log.w(TAG, "Unable to change lyrics directory", error)
            DirectoryChangeResult.FAILED
        }
    }

    private fun readLibrary(context: Context): Library {
        val documentRoot = LyricsStoragePaths.getLyricsDirUri(context)?.let {
            checkNotNull(DocumentFile.fromTreeUri(context, it))
        }
        val rootEntries = if (documentRoot == null) localChildren(LyricsStoragePaths.fallbackLyricsDir(context))
        else listChildren(context, documentRoot.uri)
        val index = rootEntries.firstOrNull { it.name == INDEX_FILE_NAME }
        val managed = rootEntries.firstOrNull { it.name == MANAGED_LYRICS_DIR }
        check(index == null || !index.isDirectory)
        check(managed == null || managed.isDirectory)

        val indexedNames = if (index == null) emptySet() else LyricsIndexStore.read(context)
            .flatMap { listOf(it.lyricsTextFile, it.wordByWordFile) }
            .filter { it.isNotBlank() }
            .mapTo(mutableSetOf(), LyricsFileNaming::baseName)
        val managedEntries = when {
            managed == null -> emptyList()
            documentRoot == null -> localChildren(File(LyricsStoragePaths.fallbackLyricsDir(context), MANAGED_LYRICS_DIR))
            else -> listChildren(context, managed.uri)
        }
        return Library(
            rootLyrics = rootEntries.filter { !it.isDirectory && LyricsFileNaming.isReadableLyricsFile(it.name) },
            managedLyrics = managedEntries.filter {
                !it.isDirectory && (it.name in indexedNames || LyricsFileNaming.isReadableLyricsFile(it.name) ||
                    LyricsFileNaming.isWordByWordLyricsFile(it.name))
            },
            index = index,
            hasIndexedLyrics = indexedNames.isNotEmpty()
        )
    }

    private fun localChildren(directory: File): List<Entry> =
        checkNotNull(directory.listFiles()).map { Entry(it.name, it.toUri(), it.isDirectory) }

    private fun listChildren(context: Context, directory: Uri): List<Entry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            directory, DocumentsContract.getDocumentId(directory)
        )
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        // DocumentFile.listFiles() can report an empty list after a provider error.
        return checkNotNull(context.contentResolver.query(childrenUri, columns, null, null, null)).use { cursor ->
            check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            check(cursor.extras.getString(DocumentsContract.EXTRA_ERROR) == null)
            val id = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val name = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            val type = cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
            buildList {
                while (cursor.moveToNext()) {
                    add(Entry(
                        cursor.getString(name),
                        DocumentsContract.buildDocumentUriUsingTree(directory, cursor.getString(id)),
                        cursor.getString(type) == Document.MIME_TYPE_DIR
                    ))
                }
            }
        }
    }

    private fun createFile(parent: DocumentFile, name: String, created: MutableList<DocumentFile>): DocumentFile {
        val type = if (name == INDEX_FILE_NAME) "application/json" else "application/octet-stream"
        val file = checkNotNull(parent.createFile(type, name))
        created += file
        check(file.name == name)
        return file
    }

    private fun copy(
        context: Context,
        entry: Entry,
        parent: DocumentFile,
        created: MutableList<DocumentFile>,
        checkActive: () -> Unit
    ): Uri {
        checkActive()
        val file = createFile(parent, entry.name, created)
        val expected = checkNotNull(context.contentResolver.openOutputStream(file.uri, "wt")).use { output ->
            digest(context, entry.uri, checkActive, output)
        }
        check(digest(context, file.uri, checkActive).contentEquals(expected))
        return file.uri
    }

    private fun digest(context: Context, uri: Uri, checkActive: () -> Unit, output: OutputStream? = null): ByteArray {
        val hash = MessageDigest.getInstance("SHA-256")
        checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                checkActive()
                val count = input.read(buffer)
                if (count == -1) break
                hash.update(buffer, 0, count)
                output?.write(buffer, 0, count)
            }
        }
        return hash.digest()
    }

    private fun cleanDestination(context: Context, files: List<DocumentFile>, directory: DocumentFile?) {
        for (file in files.asReversed()) {
            runCatching { check(file.delete()) }.onFailure { Log.w(TAG, "Unable to remove a copied lyric", it) }
        }
        if (directory != null) {
            runCatching {
                if (listChildren(context, directory.uri).isEmpty()) check(directory.delete())
            }.onFailure { Log.w(TAG, "Unable to clean the destination lyrics folder", it) }
        }
    }
}
