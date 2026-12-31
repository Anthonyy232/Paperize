package com.anthonyla.paperize.presentation.common

import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.ScaleFactor
import com.anthonyla.paperize.domain.model.WallpaperFrame

internal val WallpaperFrame.alignment
    get() = BiasAbsoluteAlignment(x * 2 - 1, y * 2 - 1)

internal val WallpaperFrame.contentScale
    get() = if (zoom == 1f) ContentScale.Crop else ZoomedCrop(zoom)

private data class ZoomedCrop(val zoom: Float) : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size): ScaleFactor {
        val scale = ContentScale.Crop.computeScaleFactor(srcSize, dstSize).scaleX * zoom
        return ScaleFactor(scale, scale)
    }
}

internal fun WallpaperFrame.transform(
    view: Size,
    source: Size,
    center: Offset,
    pan: Offset,
    scale: Float,
): WallpaperFrame {
    val fill = ContentScale.Crop.computeScaleFactor(source, view).scaleX
    val next = (zoom * scale).coerceIn(1f, WallpaperFrame.MAX_ZOOM)
    val factor = next / zoom
    fun position(bias: Float, size: Float, filled: Float, focus: Float, delta: Float): Float {
        val overflow = filled * next - size
        if (overflow <= 0f) return 0.5f
        val start = (filled * zoom - size) * bias
        return (((start + focus) * factor - focus - delta) / overflow).coerceIn(0f, 1f)
    }
    return WallpaperFrame(
        position(x, view.width, source.width * fill, center.x, pan.x),
        position(y, view.height, source.height * fill, center.y, pan.y),
        next,
    )
}
