package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.Wallpaper
import kotlinx.coroutines.flow.Flow

interface WallpaperRepository {
    suspend fun setHorizontalBias(wallpaperId: String, bias: Float)

    suspend fun getWallpaperById(wallpaperId: String): Wallpaper?

    suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, order: PlaybackOrder): Wallpaper?

    suspend fun removeWallpaperFromQueue(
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
