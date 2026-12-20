package com.anthonyla.paperize.service.wallpaper

import android.graphics.Bitmap
import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal const val MAX_WALLPAPER_LOAD_RETRIES = 10

class WallpaperPreparer @Inject constructor(
    private val wallpaperRepository: WallpaperRepository,
    private val renderer: WallpaperRenderer
) {
    suspend operator fun invoke(albumId: String, screen: StaticScreen, settings: ScheduleSettings): PreparedWallpaper =
        dequeueReadable(albumId, screen.screenType, settings.shuffleEnabled, settings.rotationOrder) { candidate ->
            render(candidate, screen, settings)?.let { bitmap ->
                PreparedWallpaper(bitmap, candidate, screen, settings.shuffleEnabled, settings.rotationOrder)
            }
        } ?: error("No readable wallpaper in album $albumId")

    suspend fun render(wallpaper: Wallpaper, screen: StaticScreen, settings: ScheduleSettings): Bitmap? =
        runCatchingCancellable { renderer.render(wallpaper, screen, settings) }
            .onFailure { Log.e(TAG, "Failed to render ${wallpaper.uri}", it) }
            .getOrNull()

    suspend fun current(albumId: String, screen: StaticScreen): Wallpaper? =
        wallpaperRepository.getCurrentWallpaperFlow(albumId, screen.screenType).first()

    suspend fun <T : Any> dequeueReadable(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        order: SortOption? = null,
        open: suspend (Wallpaper) -> T?
    ): T? {
        val dequeued = mutableListOf<Wallpaper>()
        suspend fun restoreAll() = withContext(NonCancellable) {
            dequeued.asReversed().forEach { restoreToQueueFront(albumId, screenType, it.id) }
        }
        try {
            repeat(MAX_WALLPAPER_LOAD_RETRIES) {
                currentCoroutineContext().ensureActive()
                val candidate = wallpaperRepository.getAndDequeueWallpaper(albumId, screenType, shuffle, order)
                    ?: throw EmptyAlbumException()
                dequeued += candidate
                open(candidate)?.let {
                    if (screenType == ScreenType.LIVE) withContext(NonCancellable) {
                        recordCurrent(albumId, screenType, candidate.id)
                    }
                    return it
                }
            }
        } catch (e: Exception) {
            restoreAll()
            throw e
        }
        restoreAll()
        return null
    }

    suspend fun complete(prepared: PreparedWallpaper, screen: StaticScreen) {
        val wallpaper = prepared.wallpaper
        if (screen == prepared.screen && !prepared.shuffle) {
            recordCurrent(wallpaper.albumId, screen.screenType, wallpaper.id)
        } else {
            completeSpecific(wallpaper.albumId, screen, wallpaper.id, prepared.shuffle, order = prepared.order)
        }
    }

    private suspend fun recordCurrent(albumId: String, screen: ScreenType, wallpaperId: String): Boolean =
        runCatchingCancellable { wallpaperRepository.setCurrentWallpaper(albumId, screen, wallpaperId) }
            .onFailure { Log.e(TAG, "Applied wallpaper could not be recorded as current", it) }
            .isSuccess

    suspend fun completeSpecific(
        albumId: String,
        screen: StaticScreen,
        wallpaperId: String,
        shuffle: Boolean,
        startSequenceHere: Boolean = false,
        order: SortOption? = null
    ) {
        val screenType = screen.screenType
        if (!recordCurrent(albumId, screenType, wallpaperId)) return

        if (startSequenceHere && !shuffle) {
            runCatchingCancellable { wallpaperRepository.startSequenceAfter(albumId, screenType, wallpaperId, order) }
                .onFailure { Log.w(TAG, "Could not continue the sequence from the picked wallpaper", it) }
            return
        }

        runCatchingCancellable {
            wallpaperRepository.removeWallpaperFromQueue(albumId, screenType, wallpaperId, shuffle, order)
        }.onFailure { Log.w(TAG, "Queue sync failed; it will rebuild on the next change", it) }
    }

    suspend fun restore(prepared: PreparedWallpaper) =
        restoreToQueueFront(prepared.wallpaper.albumId, prepared.screen.screenType, prepared.wallpaper.id)

    private suspend fun restoreToQueueFront(albumId: String, screenType: ScreenType, wallpaperId: String) {
        runCatchingCancellable { wallpaperRepository.restoreWallpaperToQueueFront(albumId, screenType, wallpaperId) }
            .onFailure { Log.e(TAG, "Failed to restore wallpaper to its queue", it) }
    }

    private companion object {
        const val TAG = "WallpaperPreparer"
    }
}
