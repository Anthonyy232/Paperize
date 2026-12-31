package com.anthonyla.paperize.domain.usecase

import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.model.frame
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.repository.recordSelection
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class SettingsCoordinator
@Inject
constructor(
    private val settingsRepository: SettingsRepository,
    private val albumRepository: AlbumRepository,
    private val scheduler: RotationScheduler,
    private val actions: WallpaperActions,
    private val wallpapers: WallpaperRepository,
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

    suspend fun selectLiveWallpaper(
        wallpaperId: String,
        startSequenceHere: Boolean,
        frame: WallpaperFrame? = null,
    ): Boolean = runEditUncancellable {
        check(settingsRepository.getWallpaperMode() == WallpaperMode.LIVE)
        val wallpaper = checkNotNull(wallpapers.getWallpaperById(wallpaperId))
        val settings = settingsRepository.getScheduleSettings()
        val newFrame = frame?.takeIf { settings.liveScalingType == ScalingType.FILL && it != wallpaper.frame }
        wallpapers.recordSelection(
            wallpaper.albumId,
            ScreenType.LIVE,
            wallpaperId,
            settings.playbackOrder,
            startSequenceHere,
            newFrame,
        )
        if (settings.liveAlbumId == wallpaper.albumId) {
            actions.reloadLiveWallpaper()
            scheduler.resetAfterManualChange(ScreenType.LIVE, settings, WallpaperMode.LIVE)
        } else {
            editAlbums(WallpaperMode.LIVE, ScheduleUpdate.Edit(setOf(ScreenType.LIVE))) {
                it.withAlbumId(ScreenType.LIVE, wallpaper.albumId)
            }
        }
        !actions.isLiveWallpaperActive()
    }

    suspend fun deleteAlbum(albumId: String) = runEditUncancellable {
        editAlbums(settingsRepository.getWallpaperMode()) { it.withoutAlbum(albumId) }
        albumRepository.deleteAlbum(albumId)
    }

    suspend fun clearEmptyAlbums(albumIds: Set<String>) = runEditUncancellable {
        editAlbums(settingsRepository.getWallpaperMode()) { albumIds.fold(it, ScheduleSettings::withoutAlbum) }
    }

    suspend fun setChangerEnabled(enabled: Boolean): Boolean = editChanger { enabled }

    suspend fun toggleChanger() = editChanger { !it }

    private suspend fun editChanger(enabled: (Boolean) -> Boolean): Boolean = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val settings = settingsRepository.updateScheduleSettings {
            it.copy(enableChanger = enabled(it.enableChanger)).stoppedIfIdle(mode)
        }
        scheduler.updateSchedules(settings, mode, ScheduleUpdate.ChangerToggled)
        settings.isRotating(mode) && mode == WallpaperMode.LIVE && !actions.isLiveWallpaperActive()
    }

    suspend fun updateScheduleSettings(edit: (ScheduleSettings) -> ScheduleSettings) = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        lateinit var previous: ScheduleSettings
        val updated = settingsRepository.updateScheduleSettings { current ->
            previous = current
            edit(current).stoppedIfIdle(mode)
        }
        if (updated.hasSchedulingChanges(previous)) {
            val changedIntervals =
                ScreenType.entries.filterTo(mutableSetOf()) {
                    updated.intervalMinutes(it) != previous.intervalMinutes(it)
                }
            scheduler.updateSchedules(updated, mode, ScheduleUpdate.Edit(changedIntervals))
        }
        if (mode == WallpaperMode.STATIC && updated.enableChanger) {
            updated.changedStaticTarget(previous)?.let(actions::reapplyEffects)
        }
    }

    suspend fun resetAfterManualChange(screen: ScreenType) = mutex.withLock {
        scheduler.resetAfterManualChange(
            screen,
            settingsRepository.getScheduleSettings(),
            settingsRepository.getWallpaperMode(),
        )
    }

    suspend fun reconcileOnOpen() = runEditUncancellable {
        val mode = settingsRepository.getWallpaperMode()
        val replaced = mode == WallpaperMode.LIVE && !actions.isLiveWallpaperActive()
        val settings = settingsRepository.updateScheduleSettings {
            val current = if (replaced && it.isRotating(mode)) it.withAlbumId(ScreenType.LIVE, null) else it
            current.stoppedIfIdle(mode)
        }
        scheduler.updateSchedules(settings, mode, ScheduleUpdate.Resume)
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

    private suspend fun <T> runEditUncancellable(block: suspend () -> T): T = mutex.withLock {
        withContext(NonCancellable) { block() }
    }

    private suspend fun editAlbums(
        mode: WallpaperMode,
        update: ScheduleUpdate = ScheduleUpdate.Edit(),
        edit: (ScheduleSettings) -> ScheduleSettings,
    ): ScheduleSettings {
        lateinit var previous: ScheduleSettings
        val settings = settingsRepository.updateScheduleSettings { current ->
            previous = current
            edit(current).stoppedIfIdle(mode)
        }
        if (settings != previous) scheduler.updateSchedules(settings, mode, update)
        return settings
    }
}
