package com.anthonyla.paperize.domain.usecase

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class SettingsCoordinator @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val albumRepository: AlbumRepository,
    private val scheduler: RotationScheduler,
    private val actions: WallpaperActions
) {
    private val mutex = Mutex()

    suspend fun selectAlbum(screen: ScreenType, albumId: String?) = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val settings = editAlbums(mode) { it.withAlbumId(screen, albumId) }
        if (albumId != null && settings.isRotating(mode) && mode == WallpaperMode.STATIC) {
            val active = settings.activeScreens(mode)
            actions.change(if (ScreenType.BOTH in active) ScreenType.BOTH else screen)
        }
    }

    suspend fun deleteAlbum(albumId: String) = runEditUncancellable {
        editAlbums(settingsRepository.getWallpaperMode()) { it.withoutAlbum(albumId) }
        albumRepository.deleteAlbum(albumId)
    }

    suspend fun clearEmptyAlbums(albumIds: Set<String>) = runEditUncancellable {
        editAlbums(settingsRepository.getWallpaperMode()) { albumIds.fold(it, ScheduleSettings::withoutAlbum) }
    }

    suspend fun setChangerEnabled(enabled: Boolean): Boolean = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val settings = settingsRepository.updateScheduleSettings { it.copy(enableChanger = enabled).stoppedIfIdle(mode) }
        scheduler.updateSchedules(settings, mode, onlyIfNotScheduled = true, runNewJobsNow = true)
        settings.isRotating(mode) && mode == WallpaperMode.LIVE && !actions.isLiveWallpaperActive()
    }

    suspend fun updateScheduleSettings(edit: (ScheduleSettings) -> ScheduleSettings) = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        lateinit var previous: ScheduleSettings
        val updated = settingsRepository.updateScheduleSettings { current ->
            previous = current
            val edited = edit(current)
            edited.copy(
                homeAlbumId = edited.homeAlbumId.takeIf { edited.homeEnabled },
                lockAlbumId = edited.lockAlbumId.takeIf { edited.lockEnabled }
            ).stoppedIfIdle(mode)
        }
        if (previous.shuffleEnabled != updated.shuffleEnabled) {
            runCatchingCancellable { wallpaperRepository.clearAllQueues() }
                .onFailure { Log.w(TAG, "Could not clear queues after shuffle change", it) }
        } else if (previous.rotationOrder != updated.rotationOrder && !updated.shuffleEnabled) {
            runCatchingCancellable { wallpaperRepository.reorderQueues(updated.rotationOrder) }
                .onFailure { Log.w(TAG, "Could not reorder queues", it) }
        }
        if (updated.hasSchedulingChanges(previous)) {
            val changedIntervals = ScreenType.entries.filter { updated.intervalMinutes(it) != previous.intervalMinutes(it) }
            scheduler.updateSchedules(updated, mode, resetCountdowns = changedIntervals.toSet())
        }
        if (updated.hasDisplayChanges(previous) && updated.isRotating(mode) && mode == WallpaperMode.STATIC) {
            actions.reapplyEffects()
        }
    }

    suspend fun resetAfterManualChange(screen: ScreenType) = mutex.withLock {
        scheduler.resetAfterManualChange(screen, settingsRepository.getScheduleSettings(), settingsRepository.getWallpaperMode())
    }

    suspend fun reconcileOnOpen() = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val replaced = mode == WallpaperMode.LIVE && !actions.isLiveWallpaperActive()
        val settings = settingsRepository.updateScheduleSettings {
            val current = if (replaced && it.isRotating(mode)) it.withAlbumId(ScreenType.LIVE, null) else it
            current.stoppedIfIdle(mode)
        }
        scheduler.updateSchedules(settings, mode, onlyIfNotScheduled = true)
    }

    suspend fun resetData(mode: WallpaperMode?) = runEditUncancellable {
        settingsRepository.updateScheduleSettings { it.copy(enableChanger = false) }
        scheduler.cancelAll()
        albumRepository.deleteAllAlbums()
        if (mode == null) {
            settingsRepository.clearAllSettings()
        } else {
            settingsRepository.resetScheduleForMode(mode)
        }
    }

    private suspend fun <T> runEditUncancellable(block: suspend () -> T): T =
        mutex.withLock { withContext(NonCancellable) { block() } }

    private suspend fun editAlbums(mode: WallpaperMode, edit: (ScheduleSettings) -> ScheduleSettings): ScheduleSettings {
        lateinit var previous: ScheduleSettings
        val settings = settingsRepository.updateScheduleSettings { current ->
            previous = current
            edit(current).stoppedIfIdle(mode)
        }
        if (settings != previous) scheduler.updateSchedules(settings, mode)
        return settings
    }

    private companion object {
        const val TAG = "SettingsCoordinator"
    }
}
