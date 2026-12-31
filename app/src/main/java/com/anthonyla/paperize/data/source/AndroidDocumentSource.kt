package com.anthonyla.paperize.data.source

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.collection.mutableScatterSetOf
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.anthonyla.paperize.domain.source.ChildDirectory
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceFolder
import com.anthonyla.paperize.domain.source.SourceImage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class AndroidDocumentSource @Inject constructor(@param:ApplicationContext private val context: Context) :
    DocumentSource {
    override fun retainReadPermission(uri: String) {
        context.contentResolver.takePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override suspend fun readImage(uri: String): SourceImage =
        withContext(Dispatchers.IO) {
            val source = uri.toUri()
            val fallback = source.lastPathSegment.orEmpty().substringAfterLast('/').substringAfterLast(':')
            val projection = arrayOf(OpenableColumns.DISPLAY_NAME, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            try {
                context.contentResolver.query(source, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                        val modified = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                        return@withContext SourceImage(
                            uri,
                            name ?: fallback,
                            if (modified < 0 || cursor.isNull(modified)) 0L else cursor.getLong(modified),
                        )
                    }
                }
                SourceImage(uri, fallback, 0L)
            } catch (_: RuntimeException) {
                val document = DocumentFile.fromSingleUri(context, source)
                SourceImage(uri, document?.name ?: fallback, document?.lastModified() ?: 0L)
            }
        }

    override suspend fun childDirectories(uri: String): List<ChildDirectory> =
        withContext(Dispatchers.IO) {
            val children = mutableListOf<ChildDirectory>()
            val tree = uri.toUri()
            tree.scanFolderImages(
                context,
                onProgress = {},
                onDirectory = { id, name ->
                    children.add(ChildDirectory(DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(), name))
                },
            )
            children
        }

    override fun directoryKey(uri: String): String {
        val source = uri.toUri()
        if (!DocumentsContract.isTreeUri(source)) return uri
        return DocumentsContract.buildDocumentUri(source.authority, source.directoryId()).toString()
    }

    override suspend fun readFolder(uri: String, onProgress: (Int) -> Unit): SourceFolder =
        withContext(Dispatchers.IO) {
            val tree = uri.toUri()
            SourceFolder(
                DocumentFile.fromTreeUri(context, tree)?.name ?: uri.substringAfterLast('/'),
                tree.scanFolderImages(context, onProgress),
            )
        }

    override suspend fun scanFolder(uri: String, onProgress: (Int) -> Unit): List<SourceImage> =
        withContext(Dispatchers.IO) {
            uri.toUri().scanFolderImages(context, onProgress)
        }

    override suspend fun isMissing(uri: String, isTree: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val source = uri.toUri()
            val document =
                if (isTree) {
                    DocumentsContract.buildDocumentUriUsingTree(source, source.directoryId())
                } else source
            document.isDocumentMissing(context.contentResolver)
        }
}

private fun Uri.directoryId(): String =
    if (pathSegments.size == 2) DocumentsContract.getTreeDocumentId(this) else DocumentsContract.getDocumentId(this)

private fun Uri.isDocumentMissing(contentResolver: ContentResolver): Boolean {
    if (scheme != ContentResolver.SCHEME_CONTENT) return false
    return try {
        contentResolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            it.isComplete && !it.moveToFirst()
        } ?: false
    } catch (_: RuntimeException) {
        false
    }
}

private val Cursor.isComplete: Boolean
    get() =
        !extras.getBoolean(DocumentsContract.EXTRA_LOADING) && extras.getString(DocumentsContract.EXTRA_ERROR) == null

private fun Cursor.requiredString(column: Int): String =
    getString(column) ?: throw IOException("Document provider omitted ${getColumnName(column)}")

private fun StringBuilder.documentUri(suffix: String): String {
    val prefixLength = length
    val uri = append(Uri.encode(suffix)).toString()
    setLength(prefixLength)
    return uri
}

internal suspend fun Uri.scanFolderImages(context: Context, onProgress: (found: Int) -> Unit): List<SourceImage> =
    scanFolderImages(context, onProgress, onDirectory = null)

private suspend fun Uri.scanFolderImages(
    context: Context,
    onProgress: (Int) -> Unit,
    onDirectory: ((String, String) -> Unit)?,
): List<SourceImage> {
    val rootDocumentId = directoryId()
    val documentPrefix = StringBuilder(DocumentsContract.buildDocumentUriUsingTree(this, "").toString())

    val projection =
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

    val results = ArrayList<SourceImage>()
    var lastReported = 0
    val pendingDirs = ArrayDeque<String>()
    val visitedDocuments = mutableScatterSetOf(rootDocumentId)
    pendingDirs.addLast(rootDocumentId)

    while (pendingDirs.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val parentDocumentId = pendingDirs.removeLast()
        val childPrefix = "$parentDocumentId/"
        val childUriPrefix = StringBuilder(documentPrefix).append(Uri.encode(childPrefix))
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(this, parentDocumentId)
        val cursor =
            suspendCancellableCoroutine<Cursor> { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                try {
                    val result =
                        context.contentResolver.query(childrenUri, projection, null, null, null, signal)
                            ?: throw IOException("Document provider could not read the folder")
                    continuation.resume(result) { _, value, _ -> value.close() }
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                }
            }
        cursor.use {
            if (!cursor.isComplete) throw IOException("Document provider has not returned a complete result")
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

            while (cursor.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val isDirectory = cursor.requiredString(mimeColumn) == DocumentsContract.Document.MIME_TYPE_DIR
                if (onDirectory != null && !isDirectory) continue
                val documentId = cursor.requiredString(idColumn)
                if (!visitedDocuments.add(documentId)) continue
                val name = cursor.requiredString(nameColumn)
                // HyperOS can keep the old display name after a gallery adds a trash prefix to the document ID.
                val fileStart = maxOf(documentId.lastIndexOf('/'), documentId.lastIndexOf(':')) + 1
                if (
                    name.startsWith(".trash", ignoreCase = true) ||
                        documentId.startsWith(".trash", fileStart, ignoreCase = true)
                )
                    continue
                if (isDirectory) {
                    if (onDirectory == null) pendingDirs.addLast(documentId) else onDirectory(documentId, name)
                } else if (SUPPORTED_IMAGE_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }) {
                    val uri =
                        if (
                            documentId.length == childPrefix.length + name.length &&
                                documentId.startsWith(childPrefix) &&
                                documentId.endsWith(name)
                        )
                            childUriPrefix.documentUri(name)
                        else documentPrefix.documentUri(documentId)
                    results.add(
                        SourceImage(
                            uri = uri,
                            name = name,
                            modifiedAt =
                                if (modifiedColumn < 0 || cursor.isNull(modifiedColumn)) 0L
                                else cursor.getLong(modifiedColumn),
                        )
                    )
                    if (results.size - lastReported >= PROGRESS_REPORT_INTERVAL) {
                        lastReported = results.size
                        onProgress(results.size)
                    }
                }
            }
        }
    }
    onProgress(results.size)
    results.sortBy { it.uri }
    return results
}

private const val PROGRESS_REPORT_INTERVAL = 512
private val SUPPORTED_IMAGE_EXTENSIONS =
    arrayOf(
        ".jpg",
        ".jpeg",
        ".png",
        ".webp",
        ".avif",
        ".heic",
        ".heif",
        ".bmp",
        ".gif",
        ".tiff",
        ".tif",
    )
