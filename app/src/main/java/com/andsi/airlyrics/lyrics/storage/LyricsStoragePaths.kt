package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import java.io.File

internal object LyricsStoragePaths {
    private const val KEY_SELECTION_SCOPE = "selection_scope"

    private fun store(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveLyricsDirUri(context: Context, uri: Uri, preserveSelectionScope: Boolean = false): Boolean {
        val preferences = store(context)
        val previousUri = preferences.getString(KEY_TREE_URI, null)
        val previousScope = preferences.getString(KEY_SELECTION_SCOPE, null)
        // Private selection records keep their original library key when its files move.
        val scope = if (preserveSelectionScope) selectionScope(context) else null

        fun persist(treeUri: String?, selectionScope: String?): Boolean =
            preferences.edit()
                .putString(KEY_TREE_URI, treeUri)
                .putString(KEY_SELECTION_SCOPE, selectionScope)
                .commit()

        if (persist(uri.toString(), scope)) return true
        if (!persist(previousUri, previousScope)) Log.w("LyricsStoragePaths", "Unable to persist the original directory")
        return false
    }

    fun getLyricsDirUri(context: Context): Uri? = store(context).getString(KEY_TREE_URI, null)?.toUri()

    fun selectionScope(context: Context): String =
        store(context).getString(KEY_SELECTION_SCOPE, null) ?: getLyricsDirRawPath(context)

    fun getLyricsDirRawPath(context: Context): String {
        return getLyricsDirUri(context)?.toString() ?: fallbackLyricsDir(context).absolutePath
    }

    fun fallbackLyricsDir(context: Context): File {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(baseDir, FALLBACK_LYRICS_DIR).apply { if (!exists()) mkdirs() }
    }

    fun fallbackManagedLyricsDir(context: Context): File {
        return File(fallbackLyricsDir(context), MANAGED_LYRICS_DIR).apply { if (!exists()) mkdirs() }
    }

    fun documentRoot(context: Context): DocumentFile? {
        val uri = getLyricsDirUri(context) ?: return null
        return DocumentFile.fromTreeUri(context, uri)
    }

    fun listDocumentChildren(context: Context, directory: Uri): List<ChildDocument> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            directory, DocumentsContract.getDocumentId(directory),
        )
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        // DocumentFile can report an empty list when the provider cannot list the folder.
        return checkNotNull(context.contentResolver.query(childrenUri, columns, null, null, null)).use { cursor ->
            check(!cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
            check(cursor.extras.getString(DocumentsContract.EXTRA_ERROR) == null)
            val id = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val name = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            val type = cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        ChildDocument(
                            cursor.getString(name),
                            DocumentsContract.buildDocumentUriUsingTree(directory, cursor.getString(id)),
                            cursor.getString(type),
                        ),
                    )
                }
            }
        }
    }

    data class ChildDocument(val name: String, val uri: Uri, val mimeType: String) {
        val isDirectory: Boolean get() = mimeType == Document.MIME_TYPE_DIR
    }

    fun managedDocumentDir(context: Context): DocumentFile? {
        val root = documentRoot(context) ?: return null
        val existing = root.findFile(MANAGED_LYRICS_DIR)
        return when {
            existing == null -> root.createDirectory(MANAGED_LYRICS_DIR)
            existing.isDirectory -> existing
            else -> null
        }
    }

    fun indexDocumentFile(context: Context, create: Boolean): DocumentFile? {
        val root = documentRoot(context) ?: return null
        val existing = root.findFile(INDEX_FILE_NAME)
        return when {
            existing == null && create -> root.createFile("application/json", INDEX_FILE_NAME)
            existing == null -> null
            existing.isFile -> existing
            else -> null
        }
    }
}
