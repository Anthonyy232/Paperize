package com.anthonyla.paperize.domain.usecase

import android.util.Log
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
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
        val orderChanged = !updated.shuffleEnabled && previous.rotationOrder != updated.rotationOrder
        if (previous.shuffleEnabled != updated.shuffleEnabled || orderChanged) {
            runCatchingCancellable {
                wallpaperRepository.clearAllQueues()
                if (!updated.shuffleEnabled && (orderChanged || updated.rotationOrder != null)) {
                    resumeOrder(updated, mode)
                }
            }.onFailure { Log.w(TAG, "Could not reset wallpaper order", it) }
        }
        if (updated.hasSchedulingChanges(previous)) {
            val changedIntervals = ScreenType.entries.filterTo(mutableSetOf()) { updated.intervalMinutes(it) != previous.intervalMinutes(it) }
            scheduler.updateSchedules(updated, mode, ScheduleUpdate.Edit(changedIntervals))
        }
        if (mode == WallpaperMode.STATIC && updated.enableChanger) {
            updated.changedStaticTarget(previous)?.let(actions::reapplyEffects)
        }
    }

    private suspend fun resumeOrder(settings: ScheduleSettings, mode: WallpaperMode) {
        val screens = if (mode == WallpaperMode.LIVE) listOf(ScreenType.LIVE) else listOf(ScreenType.HOME, ScreenType.LOCK)
        for (screen in screens) {
            val albumId = settings.albumId(screen) ?: continue
            val current = wallpaperRepository.getCurrentWallpaperFlow(albumId, screen).first() ?: continue
            wallpaperRepository.startSequenceAfter(albumId, screen, current.id, settings.rotationOrder)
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
