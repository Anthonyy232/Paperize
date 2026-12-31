package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.model.WallpaperFrame
import kotlinx.coroutines.flow.Flow

data class WallpaperAlbums(val selectedId: String, val selectedName: String, val currentName: String?)

interface WallpaperRepository {
    fun getWallpaperAlbums(wallpaperId: String, currentAlbumId: String?): Flow<WallpaperAlbums?>

    suspend fun setFrame(wallpaperId: String, frame: WallpaperFrame)

    suspend fun getWallpaperById(wallpaperId: String): Wallpaper?

    suspend fun getAndDequeueWallpaper(albumId: String, screenType: ScreenType, order: PlaybackOrder): Wallpaper?

    suspend fun recordAppliedAndSkip(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder,
        frame: WallpaperFrame? = null,
    )

    suspend fun restoreWallpaperToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder = PlaybackOrder.Album,
    )

    suspend fun startSequenceAfter(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder = PlaybackOrder.Album,
        frame: WallpaperFrame? = null,
        advanceHome: Boolean = false,
    )

    suspend fun sampleWallpaper(albumId: String, offset: Int): Wallpaper?

    fun displayedWallpaper(screen: StaticScreen): Flow<Wallpaper?>

    fun getCurrentWallpaperFlow(albumId: String, screenType: ScreenType): Flow<Wallpaper?>

    suspend fun setCurrentWallpaper(albumId: String, screenType: ScreenType, wallpaperId: String)
}

suspend fun WallpaperRepository.recordSelection(
    albumId: String,
    screen: ScreenType,
    wallpaperId: String,
    order: PlaybackOrder,
    startSequenceHere: Boolean,
    frame: WallpaperFrame? = null,
    advanceHome: Boolean = false,
) {
    if (startSequenceHere && order !is PlaybackOrder.Shuffled) {
        startSequenceAfter(albumId, screen, wallpaperId, order, frame, advanceHome)
    } else {
        recordAppliedAndSkip(albumId, screen, wallpaperId, order, frame)
    }
}
