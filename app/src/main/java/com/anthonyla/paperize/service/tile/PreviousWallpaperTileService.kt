package com.anthonyla.paperize.service.tile

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeService
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@AndroidEntryPoint
class PreviousWallpaperTileService : TileService() {

    @Inject lateinit var settingsRepository: SettingsRepository

    private val scope = MainScope()
    private var listening: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        listening = scope.launch {
            combine(settingsRepository.getScheduleSettingsFlow(), settingsRepository.getWallpaperModeFlow()) { settings, mode ->
                if (mode == WallpaperMode.STATIC && settings.activeScreens(mode).isNotEmpty()) {
                    Tile.STATE_INACTIVE
                } else {
                    Tile.STATE_UNAVAILABLE
                }
            }.collect { state ->
                qsTile?.let {
                    it.state = state
                    it.updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        WallpaperChangeService.previousWallpaper(this)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
