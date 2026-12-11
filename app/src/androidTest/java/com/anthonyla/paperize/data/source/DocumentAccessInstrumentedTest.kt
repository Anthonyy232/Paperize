package com.anthonyla.paperize.data.source

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentAccessInstrumentedTest {
    private val appContext = ApplicationProvider.getApplicationContext<Context>()
    private val provider = TestProvider()
    private val resolver = ContentResolver.wrap(provider)
    private val context = object : ContextWrapper(appContext) {
        override fun getContentResolver(): ContentResolver = resolver
    }
    private val documents = AndroidDocumentSource(context)
    private val documentUri = "content://test/document/image"
    // isDocumentUri needs an installed provider; the wrapped resolver still answers
    private val treeUri = Uri.parse("content://com.android.externalstorage.documents/tree/root")

    @Test fun missingRequiresACompleteSuccessfulQuery() = runBlocking {
        provider.answer = { MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)) }
        assertTrue(documents.isMissing(documentUri))
        provider.answer = { MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf<Any>("photo")) } }
        assertFalse(documents.isMissing(documentUri))
        provider.answer = { null }
        assertFalse(documents.isMissing(documentUri))
        provider.answer = { throw SecurityException("Permission revoked") }
        assertFalse(documents.isMissing(documentUri))
        provider.answer = { throw IllegalStateException("Offline") }
        assertFalse(documents.isMissing(documentUri))
    }

    @Test fun loadingAndErrorResponsesDoNotProveDeletion() = runBlocking {
        for (metadata in listOf(
            Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) },
            Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, "Offline") }
        )) {
            provider.answer = {
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { extras = metadata }
            }
            assertFalse(documents.isMissing(documentUri))
        }
    }

    @Test fun scanRejectsPartialResultsAndClosesItsCursor() = runBlocking {
        val cursor = directoryCursor().apply {
            addRow(arrayOf<Any>("image", "photo.png", "image/png", 1L))
            extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
        }
        provider.answer = { cursor }
        assertTrue(runCatching { treeUri.scanFolderImages(context) {} }.exceptionOrNull() is IOException)
        assertTrue(cursor.isClosed)
    }

    @Test fun scanDetectsCyclesAndKeepsMetadata() = runBlocking {
        provider.answer = { uri ->
            when (DocumentsContract.getDocumentId(uri)) {
                "root" -> directoryCursor().apply {
                    addRow(arrayOf<Any>("child", "Child", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                    addRow(arrayOf<Any>("image", "photo.PNG", "image/png", 42L))
                }
                else -> directoryCursor().apply {
                    addRow(arrayOf<Any>("root", "Root", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                    addRow(arrayOf<Any>("image", "photo.PNG", "image/png", 42L))
                }
            }
        }
        val found = treeUri.scanFolderImages(context) {}
        assertEquals(1, found.size)
        assertEquals("photo.PNG", found.single().name)
        assertEquals(42L, found.single().modifiedAt)
        assertEquals(2, provider.queries)
    }

    @Test fun scanSkipsTrashedFilesButKeepsImagesInHiddenFolders() = runBlocking {
        provider.answer = { uri ->
            when (DocumentsContract.getDocumentId(uri)) {
                "root" -> directoryCursor().apply {
                    addRow(arrayOf<Any>("trashed", ".trashed54970.jpg", "image/jpeg", 1L))
                    addRow(arrayOf<Any>("trash", ".Trash-123.png", "image/png", 2L))
                    addRow(arrayOf<Any>("primary:Pictures/.trashed-1797497267-old.jpg", "old.jpg", "image/jpeg", 5L))
                    addRow(arrayOf<Any>("primary:.trashed-1797497267-top.jpg", "top.jpg", "image/jpeg", 6L))
                    addRow(arrayOf<Any>("primary:Pictures/.walls", ".walls", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                    addRow(arrayOf<Any>("plain", "photo.jpg", "image/jpeg", 3L))
                }
                "primary:Pictures/.walls" -> directoryCursor().apply {
                    addRow(arrayOf<Any>("primary:Pictures/.walls/wall.png", "wall.png", "image/png", 4L))
                }
                else -> directoryCursor()
            }
        }
        val found = treeUri.scanFolderImages(context) {}
        assertEquals(setOf("photo.jpg", "wall.png"), found.map { it.name }.toSet())
    }

    @Test fun folderImagesAreReadInUriOrder() = runBlocking {
        provider.answer = { uri ->
            directoryCursor().apply {
                if (DocumentsContract.getDocumentId(uri) == "root") {
                    addRow(arrayOf<Any>("c", "c.png", "image/png", 1L))
                    addRow(arrayOf<Any>("b", "b", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                    addRow(arrayOf<Any>("a", "a.png", "image/png", 1L))
                } else {
                    addRow(arrayOf<Any>("b/image", "image.png", "image/png", 1L))
                }
            }
        }
        val images = documents.readFolder(treeUri.toString()).images
        assertEquals(listOf("a.png", "image.png", "c.png"), images.map { it.name })
    }

    @Test fun subfoldersAreDirectChildrenReadThroughTheirParentTree() = runBlocking {
        provider.answer = { uri ->
            when (DocumentsContract.getDocumentId(uri)) {
                "root" -> directoryCursor().apply {
                    addRow(arrayOf<Any>("root/a", "A", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                    addRow(arrayOf<Any>("root/.trashed-a", "Gone", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                    addRow(arrayOf<Any>("root/loose", "loose.png", "image/png", 1L))
                }
                "root/a" -> directoryCursor().apply {
                    addRow(arrayOf<Any>("root/a/deep", "Deep", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                    addRow(arrayOf<Any>("root/a/1", "1.png", "image/png", 1L))
                }
                else -> directoryCursor().apply {
                    addRow(arrayOf<Any>("root/a/deep/2", "2.png", "image/png", 1L))
                }
            }
        }
        val subfolder = documents.readSubfolders(treeUri.toString()).single()
        assertEquals("A", subfolder.name)
        assertEquals(DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/a").toString(), subfolder.uri)

        val images = documents.readFolder(subfolder.uri).images
        assertEquals(listOf("1.png", "2.png"), images.map { it.name })
        assertEquals(DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/a/1").toString(), images.first().uri)
    }

    @Test fun aMissingSubfolderIsNotMistakenForItsParentTree() = runBlocking {
        provider.answer = { uri ->
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
                if (DocumentsContract.getDocumentId(uri) == "root") addRow(arrayOf<Any>("Root"))
            }
        }
        val subfolder = DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/a").toString()
        assertTrue(documents.isMissing(subfolder, isTree = true))
        assertFalse(documents.isMissing(treeUri.toString(), isTree = true))
    }

    @Test fun failureInChildFolderDoesNotReturnPartialImport() = runBlocking {
        provider.answer = { uri ->
            if (DocumentsContract.getDocumentId(uri) == "root") directoryCursor().apply {
                addRow(arrayOf<Any>("image", "photo.png", "image/png", 42L))
                addRow(arrayOf<Any>("child", "Child", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
            } else null
        }
        assertTrue(runCatching { treeUri.scanFolderImages(context) {} }.exceptionOrNull() is IOException)
    }

    @Test fun cancellingAnActiveScanCancelsTheProviderQuery() = runBlocking {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        provider.onQuery = { signal ->
            signal?.setOnCancelListener { cancelled.countDown() }
            started.countDown()
            check(cancelled.await(5, TimeUnit.SECONDS)) { "Provider query was not cancelled" }
            signal?.throwIfCanceled()
        }
        val scan = launch(Dispatchers.IO) { treeUri.scanFolderImages(context) {} }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        scan.cancel()
        scan.join()
        assertEquals(0L, cancelled.count)
    }

    private fun directoryCursor() = MatrixCursor(arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED
    ))

    private class TestProvider : ContentProvider() {
        var queries = 0
        var answer: (Uri) -> Cursor? = { null }
        var onQuery: ((CancellationSignal?) -> Unit)? = null
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
            queries++
            return answer(uri)
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?, cancellationSignal: CancellationSignal?): Cursor? {
            onQuery?.invoke(cancellationSignal)
            return query(uri, projection, selection, selectionArgs, sortOrder)
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
