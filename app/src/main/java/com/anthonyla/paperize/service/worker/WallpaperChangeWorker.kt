package com.anthonyla.paperize.service.worker

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.sync.withLock

@HiltWorker
class WallpaperChangeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val wallpaperController: WallpaperController,
    private val settingsRepository: SettingsRepository,
    private val coordinator: SettingsCoordinator,
    private val wallpaperChangeLock: WallpaperChangeLock
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val screenType = ScreenType.fromString(inputData.getString(KEY_SCREEN_TYPE))
        val retry = runCatchingCancellable {
            wallpaperChangeLock.mutex.withLock {
                val outcome = wallpaperController.change(screenType, settingsRepository.getScheduleSettings())
                // Last: rescheduling can cancel this worker.
                if (outcome.emptyAlbums.isNotEmpty()) coordinator.clearEmptyAlbums(outcome.emptyAlbums)
                // No retry after a partial change: it would change the successful screen again.
                outcome.failed && !outcome.changed
            }
        }.getOrElse { e ->
            Log.e(TAG, "Error changing $screenType wallpaper", e)
            true
        }
        return when {
            !retry -> Result.success()
            runAttemptCount < MAX_RETRY_ATTEMPTS -> Result.retry()
            else -> Result.failure()
        }
    }

    companion object {
        // Stored in scheduled work.
        const val KEY_SCREEN_TYPE = "screen_type"
        private const val TAG = "WallpaperChangeWorker"
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
