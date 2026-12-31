package com.anthonyla.paperize.service.worker

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload.Reason.AUTOMATIC
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class WallpaperChangeWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val settingsRepository: SettingsRepository,
    private val coordinator: SettingsCoordinator,
    private val wallpaperChangeLock: WallpaperChangeLock,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val screenType = ScreenType.fromString(inputData.getString(KEY_SCREEN_TYPE)) ?: return Result.failure()
        val retry = runCatchingCancellable {
            wallpaperChangeLock.withController { wallpaperController ->
                val settings = settingsRepository.getScheduleSettings()
                val mode = settingsRepository.getWallpaperMode()
                if (screenType !in settings.periodicScreens(mode)) return@withController false

                val outcome = wallpaperController.change(screenType, settings, AUTOMATIC)
                // Rescheduling can cancel this worker.
                if (outcome.emptyAlbums.isNotEmpty()) coordinator.clearEmptyAlbums(outcome.emptyAlbums)
                outcome.failed && !outcome.changed
            }
        }
            .getOrElse { e ->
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
        internal fun inputFor(screen: ScreenType) = workDataOf(KEY_SCREEN_TYPE to screen.name)

        private const val KEY_SCREEN_TYPE = "screen_type"
        private const val TAG = "WallpaperChangeWorker"
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
