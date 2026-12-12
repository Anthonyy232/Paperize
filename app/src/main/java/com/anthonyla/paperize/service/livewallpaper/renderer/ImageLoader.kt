package com.anthonyla.paperize.service.livewallpaper.renderer

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.service.image.decodeBitmap

sealed interface ImageLoader {
    fun load(targetWidth: Int, targetHeight: Int, scalingType: ScalingType): Bitmap?
}

object EmptyImageLoader : ImageLoader {
    override fun load(targetWidth: Int, targetHeight: Int, scalingType: ScalingType): Bitmap? = null
}

class ContentUriImageLoader(
    private val contentResolver: ContentResolver,
    private val uri: Uri
) : ImageLoader {
    override fun load(targetWidth: Int, targetHeight: Int, scalingType: ScalingType): Bitmap? =
        decodeBitmap(contentResolver, uri, targetWidth, targetHeight, scalingType)
}
