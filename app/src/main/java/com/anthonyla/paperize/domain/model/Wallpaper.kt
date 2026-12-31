package com.anthonyla.paperize.domain.model

data class Wallpaper(
    val id: String,
    val albumId: String,
    val folderId: String? = null,
    val uri: String,
    val fileName: String,
    val dateModified: Long,
    val displayOrder: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    val horizontalBias: Float = 0.5f,
    val verticalBias: Float = 0.5f,
    val zoom: Float = 1f,
)

val Wallpaper.frame
    get() = WallpaperFrame(horizontalBias, verticalBias, zoom)

fun Wallpaper.withFrame(frame: WallpaperFrame) =
    copy(horizontalBias = frame.x, verticalBias = frame.y, zoom = frame.zoom)
