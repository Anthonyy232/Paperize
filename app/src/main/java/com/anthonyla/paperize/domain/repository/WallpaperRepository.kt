package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import kotlinx.coroutines.flow.Flow

interface WallpaperRepository {
    suspend fun getWallpaperById(wallpaperId: String): Wallpaper?

    suspend fun getAndDequeueWallpaper(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        order: SortOption?
    ): Wallpaper?

    suspend fun removeWallpaperFromQueue(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        shuffle: Boolean,
        order: SortOption?
    )

    suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    )

    suspend fun startSequenceAfter(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: SortOption?
    )

    suspend fun reorderQueues(order: SortOption?)

    suspend fun clearAllQueues()

    fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<Wallpaper?>

    suspend fun setCurrentWallpaper(albumId: String, screenType: ScreenType, wallpaperId: String)
}
