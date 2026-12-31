package com.anthonyla.paperize.service.wallpaper

import android.graphics.Bitmap
import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.repository.recordSelection
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal const val MAX_WALLPAPER_LOAD_RETRIES = 10

class WallpaperPreparer
@Inject
constructor(
    private val wallpaperRepository: WallpaperRepository,
    private val renderer: WallpaperRenderer,
) {
    suspend operator fun invoke(albumId: String, screen: StaticScreen, settings: ScheduleSettings): PreparedWallpaper {
        val order = settings.staticPlaybackOrder(albumId)
        return dequeueReadable(albumId, screen.screenType, order) { candidate ->
            render(candidate, screen, settings)?.let { bitmap ->
                PreparedWallpaper(bitmap, candidate, screen, order)
            }
        } ?: error("No readable wallpaper in album $albumId")
    }

    suspend fun render(wallpaper: Wallpaper, screen: StaticScreen, settings: ScheduleSettings): Bitmap? =
        runCatchingCancellable {
            renderer.render(wallpaper, screen, settings)
        }
        .onFailure { Log.e(TAG, "Failed to render ${wallpaper.uri}", it) }
        .getOrNull()

    suspend fun current(albumId: String, screen: ScreenType): Wallpaper? =
        wallpaperRepository.getCurrentWallpaperFlow(albumId, screen).first()

    suspend fun sampleWallpaper(albumId: String, offset: Int): Wallpaper? =
        wallpaperRepository.sampleWallpaper(albumId, offset)

    suspend fun <T : Any> dequeueReadable(
        albumId: String,
        screenType: ScreenType,
        order: PlaybackOrder,
        open: suspend (Wallpaper) -> T?,
    ): T? {
        val dequeued = mutableListOf<Wallpaper>()
        try {
            repeat(MAX_WALLPAPER_LOAD_RETRIES) {
                currentCoroutineContext().ensureActive()
                val candidate =
                    wallpaperRepository.getAndDequeueWallpaper(albumId, screenType, order)
                        ?: throw EmptyAlbumException()
                dequeued += candidate
                open(candidate)?.let {
                    return it
                }
            }
            currentCoroutineContext().ensureActive()
            return null
        } catch (e: Exception) {
            withContext(NonCancellable) {
                dequeued.asReversed().forEach { restoreToQueueFront(albumId, screenType, it.id, order) }
            }
            throw e
        }
    }

    suspend fun complete(prepared: PreparedWallpaper, screen: StaticScreen) {
        val wallpaper = prepared.wallpaper
        if (screen == prepared.screen && prepared.order !is PlaybackOrder.Shuffled) {
            recordCurrent(wallpaper.albumId, screen.screenType, wallpaper.id)
        } else {
            completeSpecific(wallpaper.albumId, screen, wallpaper.id, prepared.order, startSequenceHere = true)
        }
    }

    suspend fun recordCurrent(albumId: String, screen: ScreenType, wallpaperId: String) {
        runCatchingCancellable { wallpaperRepository.setCurrentWallpaper(albumId, screen, wallpaperId) }
            .onFailure { Log.e(TAG, "Applied wallpaper could not be recorded as current", it) }
    }

    suspend fun completeSpecific(
        albumId: String,
        screen: StaticScreen,
        wallpaperId: String,
        order: PlaybackOrder,
        startSequenceHere: Boolean = false,
        advanceHome: Boolean = false,
    ) {
        runCatchingCancellable {
            wallpaperRepository.recordSelection(
                albumId,
                screen.screenType,
                wallpaperId,
                order,
                startSequenceHere,
                advanceHome = advanceHome,
            )
        }
            .onFailure { Log.w(TAG, "Could not record the applied wallpaper and update its queue", it) }
    }

    suspend fun restore(prepared: PreparedWallpaper) =
        restoreToQueueFront(
            prepared.wallpaper.albumId,
            prepared.screen.screenType,
            prepared.wallpaper.id,
            prepared.order,
        )

    suspend fun restoreToQueueFront(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        order: PlaybackOrder,
    ) {
        runCatchingCancellable {
            wallpaperRepository.restoreWallpaperToQueueFront(albumId, screenType, wallpaperId, order)
        }
            .onFailure { Log.e(TAG, "Failed to restore wallpaper to its queue", it) }
    }

    private companion object {
        const val TAG = "WallpaperPreparer"
    }
}
