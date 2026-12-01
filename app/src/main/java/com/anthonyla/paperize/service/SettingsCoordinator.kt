package com.anthonyla.paperize.service

import android.content.Context
import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.service.livewallpaper.PaperizeLiveWallpaperService
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeService
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Settings edits with their side effects, one at a time in call order. */
@Singleton
class SettingsCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val wallpaperRepository: WallpaperRepository,
    private val albumRepository: AlbumRepository,
    private val scheduler: WallpaperScheduler
) {
    private val mutex = Mutex()

    suspend fun selectAlbum(screen: ScreenType, albumId: String?) = runEdit {
        val mode = settingsRepository.getWallpaperMode()
        val settings = editAlbums(mode) { it.withAlbumId(screen, albumId) }
        if (albumId != null && settings.isRotating(mode) && mode == WallpaperMode.STATIC) {
            val active = settings.activeScreens(mode)
            WallpaperChangeService.changeWallpaper(context, if (ScreenType.BOTH in active) ScreenType.BOTH else screen)
        }
    }

    suspend fun deleteAlbum(albumId: String) = runEdit {
        editAlbums(settingsRepository.getWallpaperMode()) { it.withoutAlbum(albumId) }
        // Unselected first: no reader may see a selected album that is gone
        albumRepository.deleteAlbum(albumId)
    }

    /** Can cancel the calling job, if its screen stops rotating. */
    suspend fun clearEmptyAlbums(albumIds: Set<String>) = runEdit {
        editAlbums(settingsRepository.getWallpaperMode()) { albumIds.fold(it, ScheduleSettings::withoutAlbum) }
    }

    /**
     * New jobs run at once, scheduled ones keep their countdown.
     * True if live mode is on but Paperize is not the active live wallpaper.
     */
    suspend fun setChangerEnabled(enabled: Boolean): Boolean = runEdit {
        val mode = settingsRepository.getWallpaperMode()
        val settings = settingsRepository.updateScheduleSettings { it.copy(enableChanger = enabled).stoppedIfIdle(mode) }
        scheduler.updateSchedules(settings, mode, onlyIfNotScheduled = true, runNewJobsNow = true)
        settings.isRotating(mode) && mode == WallpaperMode.LIVE && !PaperizeLiveWallpaperService.isActive(context)
    }

    suspend fun updateScheduleSettings(edit: (ScheduleSettings) -> ScheduleSettings) = runEdit {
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
            // Stale queues only delay the new order
            runCatchingCancellable { wallpaperRepository.clearAllQueues() }
                .onFailure { Log.w(TAG, "Could not clear queues after shuffle change", it) }
        }
        if (updated.hasSchedulingChanges(previous)) {
            val changedIntervals = ScreenType.entries.filter { updated.intervalMinutes(it) != previous.intervalMinutes(it) }
            scheduler.updateSchedules(updated, mode, resetCountdowns = changedIntervals.toSet())
        }
        if (updated.hasDisplayChanges(previous) && updated.isRotating(mode) && mode == WallpaperMode.STATIC) {
            WallpaperChangeService.reapplyEffects(context)
        }
    }

    /** Without [screen]: every rotating screen, or the live wallpaper. */
    fun changeWallpaperNow(screen: ScreenType? = null) = WallpaperChangeService.changeWallpaper(context, screen)

    /** With the latest settings: they may have changed during the render. */
    suspend fun resetAfterManualChange(screen: ScreenType) = mutex.withLock {
        scheduler.resetAfterManualChange(screen, settingsRepository.getScheduleSettings(), settingsRepository.getWallpaperMode())
    }

    /** The live wallpaper may have been replaced outside the app, and jobs may be missing. */
    suspend fun reconcileOnOpen() = runEdit {
        val mode = settingsRepository.getWallpaperMode()
        val replaced = mode == WallpaperMode.LIVE && !PaperizeLiveWallpaperService.isActive(context)
        val settings = settingsRepository.updateScheduleSettings {
            val current = if (replaced && it.isRotating(mode)) it.withAlbumId(ScreenType.LIVE, null) else it
            current.stoppedIfIdle(mode)
        }
        scheduler.updateSchedules(settings, mode, onlyIfNotScheduled = true)
    }

    /** A non-null [mode] keeps the appearance settings and switches to it. */
    suspend fun resetData(mode: WallpaperMode?) = runEdit {
        // Also stops the visible live timer
        settingsRepository.updateScheduleSettings { it.copy(enableChanger = false) }
        scheduler.cancelAll()
        albumRepository.deleteAllAlbums()
        if (mode == null) {
            settingsRepository.clearAllSettings()
        } else {
            settingsRepository.updateScheduleSettings { ScheduleSettings() }
            settingsRepository.updateWallpaperMode(mode)
        }
    }

    /** Not cancellable: leaving the screen must not leave an edit saved but not scheduled. */
    private suspend fun <T> runEdit(block: suspend () -> T): T =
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
