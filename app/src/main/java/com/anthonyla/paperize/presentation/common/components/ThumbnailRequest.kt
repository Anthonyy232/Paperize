package com.anthonyla.paperize.presentation.common.components

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.os.CancellationSignal
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.toAndroidUri
import com.anthonyla.paperize.core.runCatchingCancellable
import kotlinx.coroutines.suspendCancellableCoroutine

@Composable
fun rememberThumbnailRequest(uri: String?, width: Int, height: Int = width, animate: Boolean = false): ImageRequest {
    val context = LocalContext.current
    return remember(context, uri, width, height, animate) { thumbnailRequest(context, uri, width, height, animate) }
}

internal fun thumbnailRequest(
    context: Context,
    uri: String?,
    width: Int,
    height: Int,
    animate: Boolean = false,
): ImageRequest =
    ImageRequest.Builder(context)
        .data(uri)
        .size(width, height)
        .crossfade(animate)
        .memoryCacheKeyExtra("thumbnail", "true")
        .fetcherFactory<Uri> { data, options, _ ->
            if (data.scheme != ContentResolver.SCHEME_CONTENT) return@fetcherFactory null
            Fetcher {
                val bitmap =
                    suspendCancellableCoroutine<Bitmap?> { continuation ->
                        val signal = CancellationSignal()
                        continuation.invokeOnCancellation { signal.cancel() }
                        val result = runCatchingCancellable {
                            options.context.contentResolver.loadThumbnail(
                                data.toAndroidUri(),
                                Size(width, height),
                                signal,
                            )
                        }
                            .getOrNull()
                        continuation.resume(result) { _, value, _ -> value?.recycle() }
                    }
                bitmap?.let { ImageFetchResult(it.asImage(), isSampled = true, dataSource = DataSource.DISK) }
            }
        }
        .build()
