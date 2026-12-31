package com.anthonyla.paperize.service.tile

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.runCatchingCancellable
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@AndroidEntryPoint
class RotationTileService : TileService() {
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var coordinator: SettingsCoordinator
    @Inject lateinit var actions: WallpaperActions

    private val scope = MainScope()
    private var listening: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        listening = scope.launch {
            settings
                .rotationTileStates(actions)
                .catch { error ->
                    Log.e("RotationTile", "Could not read rotation settings", error)
                    emit(Tile.STATE_UNAVAILABLE)
                }
                .collect { state ->
                    qsTile?.apply {
                        this.state = state
                        updateTile()
                    }
                }
        }
    }

    override fun onClick() {
        super.onClick()
        if (qsTile?.state == Tile.STATE_UNAVAILABLE) return
        scope.launch {
            runCatchingCancellable { coordinator.toggleChanger() }
                .onFailure { Log.e("RotationTile", "Could not toggle rotation", it) }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

internal fun SettingsRepository.rotationTileStates(actions: WallpaperActions): Flow<Int> =
    combine(getScheduleSettingsFlow(), getWallpaperModeFlow()) { schedule, mode ->
            when {
                schedule.activeScreens(mode).isEmpty() -> Tile.STATE_UNAVAILABLE
                mode == WallpaperMode.LIVE && !actions.isLiveWallpaperActive() -> Tile.STATE_UNAVAILABLE
                schedule.enableChanger -> Tile.STATE_ACTIVE
                else -> Tile.STATE_INACTIVE
            }
        }
        .distinctUntilChanged()
