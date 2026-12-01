package com.anthonyla.paperize.domain.usecase

import android.graphics.Bitmap
import android.util.Log
import com.anthonyla.paperize.core.EmptyAlbumException
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.PreparedWallpaper
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.Wallpaper
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.source.WallpaperRenderer
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Dequeues and decodes without making it current: [complete] once applied, else [restore]. */
class ChangeWallpaperUseCase @Inject constructor(
    private val wallpaperRepository: WallpaperRepository,
    private val renderer: WallpaperRenderer
) {
    suspend operator fun invoke(albumId: String, screenType: ScreenType, settings: ScheduleSettings): PreparedWallpaper =
        dequeueReadable(albumId, screenType, settings.shuffleEnabled) { candidate ->
            render(candidate, screenType, settings)?.let { bitmap ->
                PreparedWallpaper(bitmap, candidate, screenType, settings.shuffleEnabled)
            }
        } ?: error("No readable wallpaper in album $albumId")

    /** Null if [wallpaper] cannot be read or processed. */
    suspend fun render(wallpaper: Wallpaper, screenType: ScreenType, settings: ScheduleSettings): Bitmap? =
        runCatchingCancellable { renderer.render(wallpaper, screenType, settings) }
            .onFailure { Log.e(TAG, "Failed to render ${wallpaper.uri}", it) }
            .getOrNull()

    /** Null if there is no current wallpaper or it cannot be read or processed. */
    suspend fun renderCurrent(albumId: String, screenType: ScreenType, settings: ScheduleSettings): Bitmap? =
        wallpaperRepository.getCurrentWallpaperFlow(albumId, screenType).first()
            ?.let { render(it, screenType, settings) }

    /**
     * Skips unreadable items for this cycle.
     * Null with the queue as it was if none opens: likely unavailable storage.
     */
    suspend fun <T : Any> dequeueReadable(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        open: suspend (Wallpaper) -> T?
    ): T? {
        val dequeued = mutableListOf<Wallpaper>()
        suspend fun restoreAll() = withContext(NonCancellable) {
            dequeued.asReversed().forEach { restoreToQueueFront(albumId, screenType, it.id) }
        }
        try {
            repeat(Constants.MAX_WALLPAPER_LOAD_RETRIES) {
                currentCoroutineContext().ensureActive()
                val candidate = wallpaperRepository.getAndDequeueWallpaper(albumId, screenType, shuffle)
                    ?: throw EmptyAlbumException()
                dequeued += candidate
                open(candidate)?.let { return it }
            }
        } catch (e: CancellationException) {
            // Cancelling consumes nothing
            restoreAll()
            throw e
        }
        restoreAll()
        return null
    }

    /** [screenType] differs from the prepared queue when one image goes on both screens. */
    suspend fun complete(
        prepared: PreparedWallpaper,
        screenType: ScreenType
    ) = completeSpecific(
        albumId = prepared.wallpaper.albumId,
        screenType = screenType,
        wallpaperId = prepared.wallpaper.id,
        shuffle = prepared.shuffle
    )

    /** Off the queue or, with [startSequenceHere] and shuffle off, the queue restarts after it. */
    suspend fun completeSpecific(
        albumId: String,
        screenType: ScreenType,
        wallpaperId: String,
        shuffle: Boolean,
        startSequenceHere: Boolean = false
    ) {
        runCatchingCancellable { wallpaperRepository.setCurrentWallpaper(albumId, screenType, wallpaperId) }
            .onFailure {
                Log.e(TAG, "Applied wallpaper could not be recorded as current", it)
                return
            }

        if (startSequenceHere && !shuffle) {
            runCatchingCancellable { wallpaperRepository.startSequenceAfter(albumId, screenType, wallpaperId) }
                .onFailure { Log.w(TAG, "Could not continue the sequence from the picked wallpaper", it) }
            return
        }

        runCatchingCancellable {
            wallpaperRepository.removeWallpaperFromQueue(albumId, screenType, wallpaperId, shuffle)
        }.onFailure { Log.w(TAG, "Queue sync failed; it will rebuild on the next change", it) }
    }

    suspend fun restore(prepared: PreparedWallpaper) =
        restoreToQueueFront(prepared.wallpaper.albumId, prepared.screenType, prepared.wallpaper.id)

    private suspend fun restoreToQueueFront(albumId: String, screenType: ScreenType, wallpaperId: String) {
        runCatchingCancellable { wallpaperRepository.restoreWallpaperToQueueFront(albumId, screenType, wallpaperId) }
            .onFailure { Log.e(TAG, "Failed to restore wallpaper to its queue", it) }
    }

    private companion object {
        const val TAG = "ChangeWallpaperUseCase"
    }
}
