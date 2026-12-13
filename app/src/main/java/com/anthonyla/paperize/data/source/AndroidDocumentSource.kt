package com.anthonyla.paperize.data.source

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import com.anthonyla.paperize.domain.source.DocumentSource
import com.anthonyla.paperize.domain.source.SourceFolder
import com.anthonyla.paperize.domain.source.SourceImage
import com.anthonyla.paperize.domain.source.SourceSubfolder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.resumeWithException

class AndroidDocumentSource @Inject constructor(
    @param:ApplicationContext private val context: Context
) : DocumentSource {
    override suspend fun retainReadPermission(uri: String): Unit = withContext(Dispatchers.IO) {
        context.contentResolver.takePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override suspend fun readImage(uri: String): SourceImage = withContext(Dispatchers.IO) {
        val document = DocumentFile.fromSingleUri(context, uri.toUri())
        SourceImage(uri, document?.name ?: uri.substringAfterLast('/'), document?.lastModified() ?: 0L)
    }

    override suspend fun readFolder(uri: String, onProgress: (Int) -> Unit): SourceFolder = withContext(Dispatchers.IO) {
        val tree = uri.toUri()
        SourceFolder(
            DocumentFile.fromTreeUri(context, tree)?.name ?: uri.substringAfterLast('/'),
            tree.scanFolderImages(context, onProgress).sortedBy { it.uri }
        )
    }

    override suspend fun readSubfolders(uri: String): List<SourceSubfolder> = withContext(Dispatchers.IO) {
        val tree = uri.toUri()
        val subfolders = mutableListOf<SourceSubfolder>()
        tree.forEachChild(context, tree.folderDocumentId(context)) { documentId, name, isFolder, _ ->
            if (isFolder) {
                subfolders.add(
                    SourceSubfolder(DocumentsContract.buildDocumentUriUsingTree(tree, documentId).toString(), name)
                )
            }
        }
        subfolders
    }

    override suspend fun isMissing(uri: String, isTree: Boolean): Boolean = withContext(Dispatchers.IO) {
        val source = uri.toUri()
        val document = if (isTree) {
            DocumentsContract.buildDocumentUriUsingTree(source, source.folderDocumentId(context))
        } else source
        document.isDocumentMissing(context.contentResolver)
    }
}

private fun Uri.isDocumentMissing(contentResolver: ContentResolver): Boolean {
    if (scheme != ContentResolver.SCHEME_CONTENT) return false
    return try {
        contentResolver.query(this, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { it.isComplete && !it.moveToFirst() } ?: false
    } catch (_: RuntimeException) {
        false
    }
}

private val Cursor.isComplete: Boolean
    get() = !extras.getBoolean(DocumentsContract.EXTRA_LOADING) &&
        extras.getString(DocumentsContract.EXTRA_ERROR) == null

// A subfolder import keeps the picked tree and names its own folder as a document in it
private fun Uri.folderDocumentId(context: Context): String =
    if (DocumentsContract.isDocumentUri(context, this)) {
        DocumentsContract.getDocumentId(this)
    } else {
        DocumentsContract.getTreeDocumentId(this)
    }

private suspend inline fun Uri.forEachChild(
    context: Context,
    parentDocumentId: String,
    onChild: (documentId: String, name: String, isFolder: Boolean, modifiedAt: Long) -> Unit
) {
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(this, parentDocumentId)
    val cursor = suspendCancellableCoroutine<Cursor> { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        try {
            val result = context.contentResolver.query(childrenUri, CHILD_PROJECTION, null, null, null, signal)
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
        val modifiedColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

        while (cursor.moveToNext()) {
            currentCoroutineContext().ensureActive()
            val documentId = cursor.getString(idColumn) ?: continue
            val name = cursor.getString(nameColumn) ?: continue
            // Galleries rename deleted files in place (.trashed-…, .Trash-…); id too, as HyperOS keeps the old display name
            val fileName = documentId.substringAfterLast('/').substringAfterLast(':')
            if (listOf(name, fileName).any { it.startsWith(".trash", ignoreCase = true) }) continue
            onChild(
                documentId,
                name,
                cursor.getString(mimeColumn) == DocumentsContract.Document.MIME_TYPE_DIR,
                if (cursor.isNull(modifiedColumn)) 0L else cursor.getLong(modifiedColumn)
            )
        }
    }
}

internal suspend fun Uri.scanFolderImages(context: Context, onProgress: (found: Int) -> Unit): List<SourceImage> {
    val rootDocumentId = folderDocumentId(context)
    val results = mutableListOf<SourceImage>()
    var lastReported = 0
    val pendingDirs = ArrayDeque<String>()
    val visitedDocuments = mutableSetOf(rootDocumentId)
    pendingDirs.addLast(rootDocumentId)

    while (pendingDirs.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        forEachChild(context, pendingDirs.removeLast()) { documentId, name, isFolder, modifiedAt ->
            if (!visitedDocuments.add(documentId)) return@forEachChild
            if (isFolder) {
                pendingDirs.addLast(documentId)
            } else if (name.substringAfterLast('.', "").lowercase() in SUPPORTED_IMAGE_EXTENSIONS) {
                results.add(
                    SourceImage(
                        uri = DocumentsContract.buildDocumentUriUsingTree(this, documentId).toString(),
                        name = name,
                        modifiedAt = modifiedAt
                    )
                )
                if (results.size - lastReported >= PROGRESS_REPORT_INTERVAL) {
                    lastReported = results.size
                    onProgress(results.size)
                }
            }
        }
    }
    onProgress(results.size)
    return results
}

private val CHILD_PROJECTION = arrayOf(
    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE,
    DocumentsContract.Document.COLUMN_LAST_MODIFIED
)
private const val PROGRESS_REPORT_INTERVAL = 512
private val SUPPORTED_IMAGE_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "webp", "avif", "heic", "heif", "bmp", "gif", "tiff", "tif"
)
