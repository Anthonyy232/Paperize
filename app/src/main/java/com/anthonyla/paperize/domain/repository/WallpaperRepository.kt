package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.Wallpaper
import kotlinx.coroutines.flow.Flow

interface WallpaperRepository {
    suspend fun getWallpaperById(wallpaperId: String): Wallpaper?

    /**
     * Fills an empty queue first; null if the album has no wallpapers. Atomic, so concurrent wallpaper
     * changes never receive the same item and a cleared queue is never mistaken for an empty album.
     */
    suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, shuffle: Boolean): Wallpaper?

    suspend fun removeWallpaperFromQueue(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    )

    /** Restore a prepared wallpaper to the front when applying it did not succeed. */
    suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    )

    /** Fill an empty wallpaper queue; preserve a queue already filled by another caller. */
    suspend fun ensureWallpaperQueue(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean
    )

    /** Requeue only the album-ordered wallpapers after [wallpaperId]. */
    suspend fun startSequenceAfter(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String
    )

    /** Used when the shuffle setting changes, so every queue rebuilds in the new order. */
    suspend fun clearAllQueues()

    fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<Wallpaper?>

    suspend fun setCurrentWallpaper(albumId: String, screenType: ScreenType, wallpaperId: String)

}
