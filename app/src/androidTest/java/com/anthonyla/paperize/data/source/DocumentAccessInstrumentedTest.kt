package com.anthonyla.paperize.data.source

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Point
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import com.anthonyla.paperize.benchmarkJpeg
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.data.database.entities.AlbumEntity
import com.anthonyla.paperize.data.repository.AlbumRepositoryImpl
import com.anthonyla.paperize.logPeakMemory
import com.anthonyla.paperize.measureWork
import com.anthonyla.paperize.presentation.common.components.thumbnailRequest
import com.anthonyla.paperize.service.image.decodeBitmap
import com.anthonyla.paperize.service.livewallpaper.renderer.ContentUriImageLoader
import com.anthonyla.paperize.service.livewallpaper.renderer.PaperizeWallpaperRenderer
import java.io.File
import java.io.FileDescriptor
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentAccessInstrumentedTest {
    private val appContext = ApplicationProvider.getApplicationContext<Context>()
    private val provider = TestProvider()
    private val resolver = ContentResolver.wrap(provider)
    private val context =
        object : ContextWrapper(appContext) {
            override fun getContentResolver(): ContentResolver = resolver
        }
    private val documents = AndroidDocumentSource(context)
    private val documentUri = "content://test/document/image"
    private val treeUri = Uri.parse("content://test/tree/root")

    @Test
    fun sharedCopySurvivesSourceLossUntilLastAlbumIsRemoved() = withSharedImages { images, albums, db, directory ->
        provider.mimeType = "application/octet-stream"
        images.importInto("target", listOf(Uri.parse(documentUri))) {}
        check(checkNotNull(provider.original).delete())
        val stored = db.wallpaperDao().getUrisInCollection("target", null).single()
        val uri = Uri.parse(stored)
        val loader = ImageLoader(appContext)
        try {
            loader.checkImage(thumbnailRequest(appContext, stored, 80, 80))
        } finally {
            loader.shutdown()
        }
        val reader = appContext.contentResolver
        assertEquals("image/jpeg", reader.getType(uri))
        checkNotNull(decodeBitmap(reader, uri, 80, 80, ScalingType.FILL, false)).recycle()
        val live = checkNotNull(ContentUriImageLoader.open(reader, uri))
        checkNotNull(live.load(80, 80, ScalingType.FILL)).recycle()

        val copy = AndroidDocumentSource(appContext).readImage(stored).toWallpaper("second")
        albums.addWallpapersToAlbum("second", listOf(copy)) { _, _ -> }
        albums.deleteAlbum("target")
        images.removeUnusedCopies()
        assertTrue(directory.listFiles()!!.single().isFile)
        albums.deleteAlbum("second")
        images.removeUnusedCopies()
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test
    fun invalidSecondImageRollsBackTheWholeShare() = withSharedImages { images, _, db, directory ->
        val error = runCatching {
            images.importInto("target", listOf(Uri.parse(documentUri), Uri.parse("content://test/other"))) {
                checkNotNull(provider.original).writeText("invalid")
            }
        }
            .exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(db.wallpaperDao().getUrisInCollection("target", null).isEmpty())
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test
    fun cancelledShareDiscardsStagedFiles() = withSharedImages { images, _, db, directory ->
        val error = runCatching {
            images.importInto("target", listOf(Uri.parse(documentUri))) { throw CancellationException() }
        }
            .exceptionOrNull()
        assertTrue(error is CancellationException)
        assertTrue(db.wallpaperDao().getUrisInCollection("target", null).isEmpty())
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    private fun withSharedImages(test: suspend (SharedImages, AlbumRepositoryImpl, PaperizeDatabase, File) -> Unit) =
        runBlocking {
            val root = File(context.filesDir, "imports/test-${Random.nextLong()}")
            val isolated =
                object : ContextWrapper(context) {
                    override fun getFilesDir() = root
                }
            val db = Room.inMemoryDatabaseBuilder(appContext, PaperizeDatabase::class.java).build()
            val albums = AlbumRepositoryImpl(documents, db)
            val source = File.createTempFile("share", ".jpg", context.cacheDir)
            try {
                writeJpeg(source, Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888))
                provider.original = source
                for (id in listOf("target", "second")) {
                    db.albumDao().insertAlbum(AlbumEntity(id, id, null))
                }
                test(SharedImages(isolated, documents, albums, db), albums, db, File(root, "imports"))
            } finally {
                db.close()
                source.delete()
                root.deleteRecursively()
            }
        }

    @Test
    fun thumbnailRequestsPreferProviderPreviewsAndFallBackToTheOriginal() = runBlocking {
        val original = File.createTempFile("photo", ".jpg", context.cacheDir)
        val preview = File.createTempFile("preview", ".jpg", context.cacheDir)
        val loader = ImageLoader(context)
        try {
            writeJpeg(original, Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888))
            writeJpeg(preview, Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888))
            provider.original = original
            provider.preview = preview
            val request = thumbnailRequest(context, documentUri, 80, 80)
            loader.checkImage(request)
            assertEquals(Point(80, 80), provider.requestedSize)
            assertEquals(0, provider.originalOpens)
            loader.checkImage(ImageRequest.Builder(context).data(documentUri).size(80, 80).build())
            assertEquals(1, provider.originalOpens)
            provider.preview = null
            loader.checkImage(request.newBuilder().memoryCachePolicy(CachePolicy.DISABLED).build())
            assertEquals(2, provider.originalOpens)
        } finally {
            loader.shutdown()
            original.delete()
            preview.delete()
        }
    }

    @Test
    fun liveDecodeReusesTheReadableFileAndReopensOnlyOnResize() = runBlocking {
        val file = File.createTempFile("live", ".jpg", context.cacheDir)
        try {
            writeJpeg(file, Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888))
            provider.original = file
            val loader = checkNotNull(ContentUriImageLoader.open(resolver, Uri.parse(documentUri)))
            assertTrue(provider.descriptor.valid())
            checkNotNull(loader.load(80, 80, ScalingType.FILL)).recycle()
            assertEquals(1, provider.originalOpens)
            assertFalse(provider.descriptor.valid())
            checkNotNull(loader.load(100, 100, ScalingType.FILL)).recycle()
            assertEquals(2, provider.originalOpens)
            assertFalse(provider.descriptor.valid())
        } finally {
            file.delete()
        }
    }

    @Test
    fun supersededLiveFilesAreClosedEvenWithoutASurface() = runBlocking {
        val file = File.createTempFile("live", ".jpg", context.cacheDir)
        val renderer =
            PaperizeWallpaperRenderer(
                context,
                object : PaperizeWallpaperRenderer.Callbacks {
                    override fun queueEventOnGlThread(event: () -> Unit) = false

                    override fun requestRender() = Unit
                },
            )
        try {
            provider.original = file
            renderer.queueWallpaper(checkNotNull(ContentUriImageLoader.open(resolver, Uri.parse(documentUri))))
            val first = provider.descriptor
            assertTrue(first.valid())
            renderer.queueWallpaper(checkNotNull(ContentUriImageLoader.open(resolver, Uri.parse(documentUri))))
            assertFalse(first.valid())
            assertTrue(provider.descriptor.valid())
            renderer.cancelLoading()
            assertFalse(provider.descriptor.valid())
            renderer.queueWallpaper(checkNotNull(ContentUriImageLoader.open(resolver, Uri.parse(documentUri))))
            assertFalse(provider.descriptor.valid())
        } finally {
            renderer.cancelLoading()
            file.delete()
        }
    }

    @Test
    fun thumbnailBenchmark() =
        runBlocking<Unit> {
            val width = InstrumentationRegistry.getArguments().getString("thumbnailWidth")?.toInt() ?: 0
            assumeTrue(width > 0)
            val original = benchmarkJpeg(context)
            val preview = File.createTempFile("preview", ".jpg", context.cacheDir)
            val loader = ImageLoader(context)
            try {
                writeJpeg(
                    preview,
                    BitmapFactory.decodeFile(original.path, BitmapFactory.Options().apply { inSampleSize = 8 }),
                )
                provider.original = original
                provider.preview = preview
                val height = width * 5 / 3
                val full =
                    ImageRequest.Builder(context)
                        .data(documentUri)
                        .size(width, height)
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        .build()
                val thumb =
                    thumbnailRequest(context, documentUri, width, height)
                        .newBuilder()
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        .build()
                measureWork("grid-original") { loader.checkImage(full) }
                val fullOpens = provider.originalOpens
                assertTrue(fullOpens > 0)
                measureWork("grid-preview") { loader.checkImage(thumb) }
                assertEquals(fullOpens, provider.originalOpens)
                assertEquals(Point(width, height), provider.requestedSize)
                Log.i(
                    "PaperizeBench",
                    "provider payload bytes original=${original.length()} thumbnail=${preview.length()}",
                )
            } finally {
                loader.shutdown()
                original.delete()
                preview.delete()
            }
        }

    private suspend fun ImageLoader.checkImage(request: ImageRequest) {
        val result = execute(request)
        if (result is ErrorResult) throw result.throwable
    }

    private fun writeJpeg(file: File, bitmap: Bitmap) {
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
        bitmap.recycle()
    }

    @Test
    fun scanBenchmark() = runBlocking {
        val count = InstrumentationRegistry.getArguments().getString("scanSize")?.toInt() ?: 0
        assumeTrue(count > 0)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3APictures%2FPhotos"
        val rows =
            List(count) {
                    val name = "IMG_${it.toString().padStart(6, '0')}.jpg"
                    arrayOf<Any>("primary:Pictures/Photos/$name", name, "image/jpeg", it.toLong())
                }
                .shuffled(Random(1))
        provider.answer = { uri ->
            directoryCursor().apply {
                if (uri.lastPathSegment == "children") rows.forEach { addRow(it) }
                else
                    addRow(
                        arrayOf<Any>("primary:Pictures/Photos", "Photos", DocumentsContract.Document.MIME_TYPE_DIR, 0L)
                    )
            }
        }
        measureWork("scan") {
            val images = documents.readFolder(tree).images
            assertEquals(count, images.size)
            assertEquals("IMG_000000.jpg", images.first().name)
        }
        Log.i("PaperizeBench", "scan provider queries=${provider.queries}")
        logPeakMemory()
    }

    @Test
    fun imageMetadataUsesOneQueryAndClosesTheCursor() = runBlocking {
        val cursor =
            directoryCursor().apply {
                addRow(arrayOf<Any>("image", "photo.png", "image/png", 42L))
            }
        provider.answer = { cursor }
        val image = documents.readImage(documentUri)
        assertEquals("photo.png", image.name)
        assertEquals(42L, image.modifiedAt)
        assertEquals(1, provider.queries)
        assertTrue(cursor.isClosed)
    }

    @Test
    fun missingRequiresACompleteSuccessfulQuery() = runBlocking {
        provider.answer = { MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)) }
        assertTrue(documents.isMissing(documentUri))
        provider.answer = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf<Any>("photo")) }
        }
        assertFalse(documents.isMissing(documentUri))
        provider.answer = { null }
        assertFalse(documents.isMissing(documentUri))
        provider.answer = { throw SecurityException("Permission revoked") }
        assertFalse(documents.isMissing(documentUri))
        provider.answer = { throw IllegalStateException("Offline") }
        assertFalse(documents.isMissing(documentUri))
    }

    @Test
    fun loadingAndErrorResponsesDoNotProveDeletion() = runBlocking {
        for (metadata in
            listOf(
                Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) },
                Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, "Offline") },
            )) {
            provider.answer = {
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { extras = metadata }
            }
            assertFalse(documents.isMissing(documentUri))
        }
    }

    @Test
    fun scanRejectsPartialResultsAndClosesItsCursor() = runBlocking {
        val cursor =
            directoryCursor().apply {
                addRow(arrayOf<Any>("image", "photo.png", "image/png", 1L))
                extras = Bundle().apply { putBoolean(DocumentsContract.EXTRA_LOADING, true) }
            }
        provider.answer = { cursor }
        assertTrue(runCatching { treeUri.scanFolderImages(context) {} }.exceptionOrNull() is IOException)
        assertTrue(cursor.isClosed)
    }

    @Test
    fun scanKeepsImagesWithoutAModificationTime() = runBlocking {
        provider.answer = {
            directoryCursor().apply { addRow(arrayOf<Any?>("image", "photo.png", "image/png", null)) }
        }
        val image = documents.scanFolder(treeUri.toString()).single()
        assertEquals("photo.png", image.name)
        assertEquals(0L, image.modifiedAt)
    }

    @Test
    fun incompleteRowsCannotTurnAPartialScanIntoDeletions() = runBlocking {
        for (missing in listOf(0, 1, 2)) {
            val cursor =
                directoryCursor().apply {
                    addRow(arrayOf<Any>("valid", "valid.png", "image/png", 1L))
                    addRow(arrayOf<Any?>("other", "other.png", "image/png", 2L).apply { this[missing] = null })
                }
            provider.answer = { cursor }
            assertTrue(runCatching { documents.scanFolder(treeUri.toString()) }.exceptionOrNull() is IOException)
            assertTrue(cursor.isClosed)
        }
    }

    @Test
    fun scanDetectsCyclesAndKeepsMetadata() = runBlocking {
        provider.answer = { uri ->
            when (DocumentsContract.getDocumentId(uri)) {
                "root" ->
                    directoryCursor().apply {
                        addRow(arrayOf<Any>("child", "Child", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                        addRow(arrayOf<Any>("image", "photo.PNG", "image/png", 42L))
                    }
                else ->
                    directoryCursor().apply {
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

    @Test
    fun refreshUsesOneQueryPerDirectoryAndPreservesOpaqueDocumentIds() = runBlocking {
        val tree = Uri.parse("content://test/tree/primary%3APictures%2FVacances%20%23")
        val ids = listOf("中文/🎇 %+?#:a", "a/b%2F c", "image", "primary:Pictures/Vacances #/Été.jpg")
        provider.answer = {
            directoryCursor().apply {
                ids.forEach { id ->
                    val name = if (id.endsWith(".jpg")) id.substringAfterLast('/') else "Photo.JPG"
                    addRow(arrayOf<Any>(id, name, "image/jpeg", 0L))
                }
            }
        }
        val images = documents.scanFolder(tree.toString())
        assertEquals(1, provider.queries)
        assertEquals(
            ids.map { DocumentsContract.buildDocumentUriUsingTree(tree, it).toString() }.sorted(),
            images.map { it.uri },
        )
    }

    @Test
    fun scanSkipsTrashedFilesButKeepsImagesInHiddenFolders() = runBlocking {
        provider.answer = { uri ->
            when (DocumentsContract.getDocumentId(uri)) {
                "root" ->
                    directoryCursor().apply {
                        addRow(arrayOf<Any>("trashed", ".trashed54970.jpg", "image/jpeg", 1L))
                        addRow(arrayOf<Any>("trash", ".Trash-123.png", "image/png", 2L))
                        addRow(
                            arrayOf<Any>("primary:Pictures/.trashed-1797497267-old.jpg", "old.jpg", "image/jpeg", 5L)
                        )
                        addRow(arrayOf<Any>("primary:.trashed-1797497267-top.jpg", "top.jpg", "image/jpeg", 6L))
                        addRow(
                            arrayOf<Any>(
                                "primary:Pictures/.walls",
                                ".walls",
                                DocumentsContract.Document.MIME_TYPE_DIR,
                                0L,
                            )
                        )
                        addRow(arrayOf<Any>("plain", "photo.jpg", "image/jpeg", 3L))
                    }
                "primary:Pictures/.walls" ->
                    directoryCursor().apply {
                        addRow(arrayOf<Any>("primary:Pictures/.walls/wall.png", "wall.png", "image/png", 4L))
                    }
                else -> directoryCursor()
            }
        }
        val found = treeUri.scanFolderImages(context) {}
        assertEquals(setOf("photo.jpg", "wall.png"), found.map { it.name }.toSet())
    }

    @Test
    fun previewNeedsNoFileMetadataOrModificationTimes() = runBlocking {
        provider.answer = {
            MatrixCursor(
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    )
                )
                .apply {
                    addRow(arrayOf<Any?>("file", null, "image/png"))
                    addRow(arrayOf<Any>("child", "Trips", DocumentsContract.Document.MIME_TYPE_DIR))
                }
        }
        assertEquals("Trips", documents.childDirectories(treeUri.toString()).single().name)
    }

    @Test
    fun folderImagesAreReadInUriOrder() = runBlocking {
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
        val child = documents.childDirectories(treeUri.toString()).single()
        assertEquals("b", child.name)
        assertEquals(documents.directoryKey("content://test/tree/b"), documents.directoryKey(child.uri))
        assertEquals(listOf("image.png"), documents.scanFolder(child.uri).map { it.name })
        val images = documents.readFolder(treeUri.toString()).images
        assertEquals(listOf("a.png", "image.png", "c.png"), images.map { it.name })
    }

    @Test
    fun failureInChildFolderDoesNotReturnPartialImport() = runBlocking {
        provider.answer = { uri ->
            if (DocumentsContract.getDocumentId(uri) == "root")
                directoryCursor().apply {
                    addRow(arrayOf<Any>("image", "photo.png", "image/png", 42L))
                    addRow(arrayOf<Any>("child", "Child", DocumentsContract.Document.MIME_TYPE_DIR, 0L))
                }
            else null
        }
        assertTrue(runCatching { treeUri.scanFolderImages(context) {} }.exceptionOrNull() is IOException)
    }

    @Test
    fun cancellingAnActiveScanCancelsTheProviderQuery() = runBlocking {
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

    private fun directoryCursor() =
        MatrixCursor(
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
        )

    private class TestProvider : ContentProvider() {
        var queries = 0
        var original: File? = null
        var preview: File? = null
        var originalOpens = 0
        lateinit var descriptor: FileDescriptor
        var requestedSize: Point? = null
        var answer: (Uri) -> Cursor? = { null }
        var onQuery: ((CancellationSignal?) -> Unit)? = null

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            queries++
            return answer(uri)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
            cancellationSignal: CancellationSignal?,
        ): Cursor? {
            onQuery?.invoke(cancellationSignal)
            return query(uri, projection, selection, selectionArgs, sortOrder)
        }

        var mimeType = "image/jpeg"

        override fun getType(uri: Uri): String = mimeType

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            originalOpens++
            return ParcelFileDescriptor.open(checkNotNull(original), ParcelFileDescriptor.MODE_READ_ONLY).also {
                descriptor = it.fileDescriptor
            }
        }

        override fun openTypedAssetFile(
            uri: Uri,
            mimeTypeFilter: String,
            opts: Bundle?,
            signal: CancellationSignal?,
        ): AssetFileDescriptor? {
            if (opts?.containsKey(ContentResolver.EXTRA_SIZE) != true) {
                return super.openTypedAssetFile(uri, mimeTypeFilter, opts, signal)
            }
            requestedSize =
                androidx.core.os.BundleCompat.getParcelable(opts, ContentResolver.EXTRA_SIZE, Point::class.java)
            val file = preview ?: throw FileNotFoundException("No thumbnail")
            return AssetFileDescriptor(
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY),
                0,
                file.length(),
            )
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }
}
