package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.Wallpaper
import kotlinx.coroutines.flow.Flow

interface WallpaperRepository {
    suspend fun getWallpaperById(wallpaperId: String): Wallpaper?

    fun getHorizontalBiasFlow(wallpaperId: String): Flow<Float?>

    suspend fun setHorizontalBias(wallpaperId: String, horizontalBias: Float)

    suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, shuffle: Boolean): Wallpaper?

    suspend fun removeWallpaperFromQueue(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        shuffle: Boolean
    )

    suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    )

    suspend fun startSequenceAfter(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    )

    suspend fun clearAllQueues()

    fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<Wallpaper?>

    suspend fun setCurrentWallpaper(albumId: String, screenType: ScreenType, wallpaperId: String)
}
