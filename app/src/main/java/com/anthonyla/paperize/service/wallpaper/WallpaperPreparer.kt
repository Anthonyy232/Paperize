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
        dequeueReadable(albumId, screen.screenType, settings.playbackOrder) { candidate ->
            render(candidate, screen, settings)?.let { bitmap ->
                PreparedWallpaper(bitmap, candidate, screen, settings.playbackOrder)
            }
        } ?: error("No readable wallpaper in album $albumId")

    suspend fun render(wallpaper: Wallpaper, screen: StaticScreen, settings: ScheduleSettings): Bitmap? =
        runCatchingCancellable { renderer.render(wallpaper, screen, settings) }
            .onFailure { Log.e(TAG, "Failed to render ${wallpaper.uri}", it) }
            .getOrNull()

    suspend fun current(albumId: String, screen: ScreenType): Wallpaper? =
        wallpaperRepository.getCurrentWallpaperFlow(albumId, screen).first()

    suspend fun sampleWallpaper(albumId: String, offset: Int): Wallpaper? = wallpaperRepository.sampleWallpaper(albumId, offset)

    suspend fun <T : Any> dequeueReadable(
        albumId: String,
        screenType: ScreenType,
        order: PlaybackOrder,
        open: suspend (Wallpaper) -> T?
    ): T? {
        val dequeued = mutableListOf<Wallpaper>()
        suspend fun restoreAll() = withContext(NonCancellable) {
            dequeued.asReversed().forEach { restoreToQueueFront(albumId, screenType, it.id, order) }
        }
        try {
            repeat(MAX_WALLPAPER_LOAD_RETRIES) {
                currentCoroutineContext().ensureActive()
                val candidate = wallpaperRepository.getAndDequeueWallpaper(albumId, screenType, order)
                    ?: throw EmptyAlbumException()
                dequeued += candidate
                open(candidate)?.let { return it }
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
        if (screen == prepared.screen && prepared.order != PlaybackOrder.Shuffle) {
            recordCurrent(wallpaper.albumId, screen.screenType, wallpaper.id)
        } else {
            completeSpecific(wallpaper.albumId, screen, wallpaper.id, prepared.order, startSequenceHere = true)
        }
    }

    suspend fun recordCurrent(albumId: String, screen: ScreenType, wallpaperId: String): Boolean =
        runCatchingCancellable { wallpaperRepository.setCurrentWallpaper(albumId, screen, wallpaperId) }
            .onFailure { Log.e(TAG, "Applied wallpaper could not be recorded as current", it) }
            .isSuccess

    suspend fun completeSpecific(
        albumId: String,
        screen: StaticScreen,
        wallpaperId: String,
        order: PlaybackOrder,
        startSequenceHere: Boolean = false
    ) {
        val screenType = screen.screenType
        if (startSequenceHere && order != PlaybackOrder.Shuffle) {
            runCatchingCancellable { wallpaperRepository.startSequenceAfter(albumId, screenType, wallpaperId, order) }
                .onFailure { Log.w(TAG, "Could not continue the sequence from the picked wallpaper", it) }
            return
        }

        if (!recordCurrent(albumId, screenType, wallpaperId)) return
        runCatchingCancellable {
            wallpaperRepository.removeWallpaperFromQueue(albumId, screenType, wallpaperId, order)
        }.onFailure { Log.w(TAG, "Queue sync failed; it will rebuild on the next change", it) }
    }

    suspend fun restore(prepared: PreparedWallpaper) =
        restoreToQueueFront(prepared.wallpaper.albumId, prepared.screen.screenType, prepared.wallpaper.id, prepared.order)

    suspend fun restoreToQueueFront(albumId: String, screenType: ScreenType, wallpaperId: String, order: PlaybackOrder) {
        runCatchingCancellable { wallpaperRepository.restoreWallpaperToQueueFront(albumId, screenType, wallpaperId, order) }
            .onFailure { Log.e(TAG, "Failed to restore wallpaper to its queue", it) }
    }

    private companion object {
        const val TAG = "WallpaperPreparer"
    }
}
