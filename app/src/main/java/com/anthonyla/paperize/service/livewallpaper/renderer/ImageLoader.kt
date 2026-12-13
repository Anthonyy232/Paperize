package com.anthonyla.paperize.service.livewallpaper.renderer

import android.content.ContentResolver
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.net.Uri
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.service.image.centeredCrop
import com.anthonyla.paperize.service.image.decodeBitmap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface ImageLoader {
    fun load(targetWidth: Int, targetHeight: Int, scalingType: ScalingType, cropToViewport: Boolean = false): Bitmap?
    fun releasePendingFile() {}
}

object EmptyImageLoader : ImageLoader {
    override fun load(targetWidth: Int, targetHeight: Int, scalingType: ScalingType, cropToViewport: Boolean): Bitmap? = null
}

class ContentUriImageLoader(
    private val contentResolver: ContentResolver,
    private val uri: Uri
) : ImageLoader {
    private val openedFile = AtomicReference<AssetFileDescriptor?>()

    override fun load(targetWidth: Int, targetHeight: Int, scalingType: ScalingType, cropToViewport: Boolean): Bitmap? =
        openedFile.getAndSet(null).use { file ->
            decodeBitmap(contentResolver, uri, targetWidth, targetHeight, scalingType, allowUpscaling = false, openedFile = file) { w, h ->
                if (cropToViewport) crop = centeredCrop(w, h, targetWidth, targetHeight)
            }
        }

    override fun releasePendingFile() {
        runCatchingCancellable { openedFile.getAndSet(null)?.close() }
    }

    companion object {
        suspend fun open(contentResolver: ContentResolver, uri: Uri): ContentUriImageLoader? {
            if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
            val loader = ContentUriImageLoader(contentResolver, uri)
            return try {
                withContext(Dispatchers.IO) {
                    val file = contentResolver.openAssetFileDescriptor(uri, "r") ?: return@withContext null
                    loader.openedFile.set(file)
                    loader
                }
            } catch (e: CancellationException) {
                loader.releasePendingFile()
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
}
