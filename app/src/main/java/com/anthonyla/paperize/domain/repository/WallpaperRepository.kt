package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.Wallpaper
import kotlinx.coroutines.flow.Flow

data class WallpaperAlbums(val selectedId: String, val selectedName: String, val currentName: String?)

interface WallpaperRepository {
    fun getWallpaperAlbums(wallpaperId: String, currentAlbumId: String?): Flow<WallpaperAlbums?>

    suspend fun setHorizontalBias(wallpaperId: String, bias: Float)

    suspend fun getWallpaperById(wallpaperId: String): Wallpaper?

    suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, order: PlaybackOrder): Wallpaper?

    suspend fun recordAppliedAndSkip(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder
    )

    suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder = PlaybackOrder.Album
    )

    suspend fun startSequenceAfter(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder = PlaybackOrder.Album
    )

    suspend fun sampleWallpaper(albumId: String, offset: Int): Wallpaper?

    fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<Wallpaper?>

    suspend fun setCurrentWallpaper(albumId: String, screenType: ScreenType, wallpaperId: String)
}

suspend fun WallpaperRepository.recordSelection(
    albumId: String,
    screen: ScreenType,
    wallpaperId: String,
    order: PlaybackOrder,
    startSequenceHere: Boolean
) {
    if (startSequenceHere && order != PlaybackOrder.Shuffle) {
        startSequenceAfter(albumId, screen, wallpaperId, order)
    } else {
        recordAppliedAndSkip(albumId, screen, wallpaperId, order)
    }
}
