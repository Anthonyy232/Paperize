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

/**
 * Persists wallpaper settings edits and applies their side effects: schedules, queues, and
 * immediate wallpaper changes. Edits run one at a time, in call order.
 */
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
        // Unselect first so no reader sees a selected album that no longer exists.
        albumRepository.deleteAlbum(albumId)
    }

    /** Deselect albums found empty while changing wallpapers. Cancels the calling job if its screen stops rotating. */
    suspend fun clearEmptyAlbums(albumIds: Set<String>) = runEdit {
        editAlbums(settingsRepository.getWallpaperMode()) { albumIds.fold(it, ScheduleSettings::withoutAlbum) }
    }

    /**
     * Pause or resume rotation. Resuming changes the wallpaper at once, or keeps any countdown that is still scheduled.
     * Returns true when live mode is on but Paperize is not the active live wallpaper.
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
            // Stale queues only delay the new order until they drain; keep the settings edit.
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

    /** Change [screen], or without one every screen the current settings rotate or the live wallpaper. */
    fun changeWallpaperNow(screen: ScreenType? = null) = WallpaperChangeService.changeWallpaper(context, screen)

    /** Reset schedules after a manual change, using edits made while it was rendering. */
    suspend fun resetAfterManualChange(screen: ScreenType) = mutex.withLock {
        scheduler.resetAfterManualChange(screen, settingsRepository.getScheduleSettings(), settingsRepository.getWallpaperMode())
    }

    /** Drop a live wallpaper the user replaced outside the app, and schedule jobs that should run but are missing. */
    suspend fun reconcileOnOpen() = runEdit {
        val mode = settingsRepository.getWallpaperMode()
        val replaced = mode == WallpaperMode.LIVE && !PaperizeLiveWallpaperService.isActive(context)
        val settings = settingsRepository.updateScheduleSettings {
            val current = if (replaced && it.isRotating(mode)) it.withAlbumId(ScreenType.LIVE, null) else it
            current.stoppedIfIdle(mode)
        }
        scheduler.updateSchedules(settings, mode, onlyIfNotScheduled = true)
    }

    /** Delete the library and settings; a non-null [mode] keeps appearance settings and switches mode. */
    suspend fun resetData(mode: WallpaperMode?) = runEdit {
        // Stop both the visible live timer and background jobs before deleting their source.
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

    /** Once started, leaving the screen must not stop an edit halfway: saved but not scheduled. */
    private suspend fun <T> runEdit(block: suspend () -> T): T =
        mutex.withLock { withContext(NonCancellable) { block() } }

    /** Stop rotation when the edit leaves nothing to rotate, and reconcile schedules when it changed anything. */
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
