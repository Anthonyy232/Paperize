package com.anthonyla.paperize.domain.model

data class Folder(
    val id: String,
    val albumId: String,
    val name: String,
    val uri: String,
    val coverUri: String?,
    val wallpapers: List<Wallpaper> = emptyList(),
    val removedWallpapers: List<Wallpaper> = emptyList(),
    val addedAt: Long = System.currentTimeMillis()
)
