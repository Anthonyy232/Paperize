package com.anthonyla.paperize.data.source

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.anthonyla.paperize.data.database.PaperizeDatabase
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.source.DocumentSource
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val Context.importAuthority
    get() = "$packageName.imports"

@Singleton
class SharedImages
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val documents: DocumentSource,
    private val albums: AlbumRepository,
    private val database: PaperizeDatabase,
) {
    private val directory
        get() = File(context.filesDir, "imports")

    private val lock = Mutex()

    private fun uri(file: File) =
        FileProvider.getUriForFile(context.applicationContext, context.importAuthority, file).toString()

    suspend fun importInto(albumId: String, sources: List<Uri>, onCopied: (Int) -> Unit) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val copies = mutableListOf<File>()
                try {
                    if (!directory.isDirectory && !directory.mkdirs())
                        throw IOException("Cannot create import directory")
                    val buffer = ByteArray(64 * 1024)
                    val wallpapers = sources.map { source ->
                        currentCoroutineContext().ensureActive()
                        val metadata = documents.readImage(source.toString())
                        val pending = File.createTempFile("image", ".tmp", directory)
                        copies.add(pending)
                        val extension = copyImage(source, pending, buffer)
                        val file = File(directory, "${pending.nameWithoutExtension}.$extension")
                        Files.move(pending.toPath(), file.toPath())
                        copies[copies.lastIndex] = file
                        onCopied(copies.size)
                        metadata.copy(uri = uri(file)).toWallpaper(albumId)
                    }
                    currentCoroutineContext().ensureActive()
                    albums.addWallpapersToAlbum(albumId, wallpapers) { _, _ -> }
                    copies.clear()
                } finally {
                    // Room may have committed just before cancellation reached the caller.
                    if (copies.isNotEmpty()) withContext(NonCancellable) { removeUnreferenced(copies) }
                }
            }
        }

    private suspend fun copyImage(source: Uri, file: File, buffer: ByteArray): String {
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("Image unavailable")
        input.use {
            file.outputStream().use { output ->
                var size = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    size += count
                    if (size > 128L * 1024 * 1024) throw IOException("Shared image too large")
                    output.write(buffer, 0, count)
                }
            }
        }
        var mimeType: String? = null
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                mimeType = info.mimeType
                decoder.setTargetSize(1, 1)
            }
            .recycle()
        return MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?: throw IOException("Unsupported image type")
    }

    suspend fun removeUnusedCopies() =
        withContext(Dispatchers.IO) {
            lock.withLock {
                directory.listFiles()?.let { removeUnreferenced(it.asList()) }
            }
        }

    private suspend fun removeUnreferenced(files: List<File>) {
        for (batch in files.asSequence().chunked(500)) {
            val candidates = batch.associateBy(::uri)
            val used = database.wallpaperDao().referencedUris(candidates.keys.map(String::hashCode)).toSet()
            for ((uri, file) in candidates) {
                if (uri !in used && !file.delete()) Log.w("Paperize", "Could not delete an unused import")
            }
        }
    }
}
