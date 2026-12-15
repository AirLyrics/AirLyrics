package com.andsi.airlyrics.lyrics.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.andsi.airlyrics.lyrics.storage.LyricsStoragePaths.ChildDocument
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal class LyricsDeletionFiles(private val context: Context) {
    private val root = LyricsStoragePaths.getLyricsDirUri(context)?.let {
        checkNotNull(DocumentFile.fromTreeUri(context, it)).uri
    }
    private val documents = root?.let { LyricsStoragePaths.listDocumentChildren(context, it) }
    private val localEntries by lazy { children(LyricsStoragePaths.fallbackLyricsDir(context)) }

    val rootFiles: List<LyricsDeletionFile> by lazy {
        if (root != null) {
            val entries = documents.orEmpty()
            check(entries.singleFileNamed(INDEX_FILE_NAME, ChildDocument::name)?.isDirectory != true)
            entries.mapNotNull { if (it.isDirectory) null else documentFile(root, it) }
        } else {
            check(localEntries.singleFileNamed(INDEX_FILE_NAME) { it.name }?.isDirectory != true)
            localEntries.filter(File::isFile).map(::localFile)
        }
    }
    val managedFiles: List<LyricsDeletionFile> by lazy {
        if (root != null) {
            val directory = documents.orEmpty().singleFileNamed(MANAGED_LYRICS_DIR, ChildDocument::name)
            if (directory == null) emptyList()
            else {
                check(directory.isDirectory)
                LyricsStoragePaths.listDocumentChildren(context, directory.uri)
                    .filterNot { it.isDirectory }.map { documentFile(directory.uri, it) }
            }
        } else {
            val directory = localEntries.singleFileNamed(MANAGED_LYRICS_DIR, File::getName)
            if (directory == null) emptyList() else children(directory).filter(File::isFile).map(::localFile)
        }
    }

    private fun children(directory: File): List<File> = checkNotNull(directory.listFiles()).toList()

    private fun localFile(file: File): LyricsDeletionFile {
        val directory = checkNotNull(file.parentFile)
        return LyricsDeletionFile(
            name = file.name,
            directory = Uri.fromFile(directory),
            listNames = { children(directory).mapTo(hashSetOf()) { it.name } },
            openOriginal = file::inputStream,
            openCurrent = { file.takeIf(File::isFile)?.inputStream() },
            erase = { file.delete() },
            openForRestore = file::outputStream,
        )
    }

    private fun documentFile(parent: Uri, file: ChildDocument): LyricsDeletionFile {
        val resolver = context.contentResolver
        fun current() = LyricsStoragePaths.listDocumentChildren(context, parent)
            .singleFileNamed(file.name) { it.name }
        return LyricsDeletionFile(
            name = file.name,
            directory = parent,
            listNames = { LyricsStoragePaths.listDocumentChildren(context, parent).mapTo(hashSetOf()) { it.name } },
            openOriginal = { checkNotNull(resolver.openInputStream(file.uri)) },
            openCurrent = { current()?.let { checkNotNull(resolver.openInputStream(it.uri)) } },
            erase = { DocumentsContract.deleteDocument(resolver, file.uri) },
            openForRestore = {
                val target = current()?.uri
                    ?: checkNotNull(DocumentsContract.createDocument(resolver, parent, file.mimeType, file.name))
                check(current()?.uri == target)
                checkNotNull(resolver.openOutputStream(target, "wt"))
            },
        )
    }
}

internal fun <T> List<T>.singleFileNamed(name: String, fileName: (T) -> String): T? {
    val matches = filter { fileName(it) == name }
    check(matches.size <= 1)
    return matches.singleOrNull()
}

internal class LyricsDeletionFile(
    val name: String,
    val directory: Uri,
    val listNames: () -> Set<String>,
    val openOriginal: () -> InputStream,
    private val openCurrent: () -> InputStream?,
    private val erase: () -> Boolean,
    private val openForRestore: () -> OutputStream,
) {
    fun capture(backup: File) {
        openOriginal().use { input -> backup.outputStream().use { output -> input.copyTo(output) } }
    }

    fun delete() = check(erase())

    fun restore(backup: File) {
        if (!matches(backup)) {
            backup.inputStream().use { input -> openForRestore().use { output -> input.copyTo(output) } }
            check(matches(backup))
        }
    }

    private fun matches(backup: File): Boolean {
        val stream = openCurrent() ?: return false
        stream.buffered().use { actual ->
            backup.inputStream().buffered().use { expected ->
                while (true) {
                    val byte = expected.read()
                    if (actual.read() != byte) return false
                    if (byte == -1) return true
                }
            }
        }
    }
}
