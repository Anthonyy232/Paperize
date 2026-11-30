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

/**
 * Prepares the next wallpaper without marking it as current.
 *
 * The queue item is dequeued while it is decoded, but callers must invoke [complete] only after
 * WallpaperManager confirms the bitmap was applied. If the platform rejects it, [restore] puts
 * the item back at the front of the queue.
 */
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
     * Dequeue until [open] reads an item. Unreadable items are skipped for this cycle; refresh
     * owns permanent pruning. When none is readable the source itself is likely unavailable
     * (storage still mounting, a revoked permission), so the queue is left as it was.
     */
    suspend fun <T : Any> dequeueReadable(
        albumId: String,
        screenType: ScreenType,
        shuffle: Boolean,
        open: suspend (Wallpaper) -> T?
    ): T? {
        val unreadable = mutableListOf<Wallpaper>()
        repeat(Constants.MAX_WALLPAPER_LOAD_RETRIES) {
            currentCoroutineContext().ensureActive()
            val candidate = dequeueNext(albumId, screenType, shuffle)
            val opened = try {
                open(candidate)
            } catch (e: CancellationException) {
                // Cancelling must not consume the item.
                withContext(NonCancellable) {
                    try {
                        wallpaperRepository.restoreWallpaperToQueueFront(albumId, screenType, candidate.id)
                    } catch (restoreError: Exception) {
                        Log.e(TAG, "Failed to restore cancelled wallpaper", restoreError)
                    }
                }
                throw e
            }
            if (opened != null) return opened
            unreadable += candidate
        }
        unreadable.asReversed().forEach {
            wallpaperRepository.restoreWallpaperToQueueFront(albumId, screenType, it.id)
        }
        return null
    }

    /** Dequeue the next item, rebuilding an empty queue once. Throws [EmptyAlbumException] if none remain. */
    suspend fun dequeueNext(albumId: String, screenType: ScreenType, shuffle: Boolean): Wallpaper =
        wallpaperRepository.getAndDequeueWallpaper(albumId, screenType) ?: run {
            wallpaperRepository.ensureWallpaperQueue(albumId, screenType, shuffle)
            wallpaperRepository.getAndDequeueWallpaper(albumId, screenType)
                ?: throw EmptyAlbumException()
        }

    /**
     * Record a successfully applied wallpaper and keep the target screen queue in sync.
     *
     * [screenType] can differ from the prepared queue when one HOME item was atomically applied to
     * both screens. The exact item is removed from LOCK rather than blindly dequeuing its head.
     */
    suspend fun complete(
        prepared: PreparedWallpaper,
        screenType: ScreenType
    ) = completeSpecific(
        albumId = prepared.wallpaper.albumId,
        screenType = screenType,
        wallpaperId = prepared.wallpaper.id,
        shuffle = prepared.shuffle
    )

    /**
     * Record a user-selected wallpaper and remove that exact item from the next-change queue,
     * or with [startSequenceHere] and shuffle off, restart the queue after it.
     */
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
            wallpaperRepository.ensureWallpaperQueue(albumId, screenType, shuffle)
            // Build first when this is the first synchronized use of a screen queue, then remove
            // the exact applied item. This prevents the just-applied wallpaper from being
            // reintroduced at the head of a freshly built queue.
            wallpaperRepository.removeWallpaperFromQueue(albumId, screenType, wallpaperId)
        }.onFailure { Log.w(TAG, "Queue sync failed; it will rebuild on the next change", it) }
    }

    /** Restore a prepared item after WallpaperManager rejected it. */
    suspend fun restore(prepared: PreparedWallpaper) {
        runCatchingCancellable {
            wallpaperRepository.restoreWallpaperToQueueFront(prepared.wallpaper.albumId, prepared.screenType, prepared.wallpaper.id)
        }.onFailure { Log.e(TAG, "Failed to restore rejected wallpaper to its queue", it) }
    }

    private companion object {
        const val TAG = "ChangeWallpaperUseCase"
    }
}
