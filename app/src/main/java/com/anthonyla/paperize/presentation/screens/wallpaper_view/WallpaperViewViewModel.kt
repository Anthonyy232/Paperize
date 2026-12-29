package com.anthonyla.paperize.presentation.screens.wallpaper_view

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.navigation.WallpaperViewRoute
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

@HiltViewModel
class WallpaperViewViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    settingsRepository: SettingsRepository,
    private val actions: WallpaperActions,
    private val wallpapers: WallpaperRepository,
    private val coordinator: SettingsCoordinator,
    private val albums: AlbumRepository
) : ViewModel() {
    private val route = savedStateHandle.toRoute<WallpaperViewRoute>()
    val albumId = route.albumId
    val liveAlbums by lazy { albums.getAlbumSummariesFlow() }

    val showApply = route.showApply
    val wallpaperUri = route.wallpaperUri
    val wallpaperName = route.wallpaperName

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    val schedule: StateFlow<ScheduleSettings?> = settingsRepository.getScheduleSettingsFlow()
        .stateWhileSubscribed(viewModelScope, null)

    suspend fun savedBias() = wallpapers.getWallpaperById(route.wallpaperId)?.horizontalBias

    suspend fun applyLive(startSequenceHere: Boolean) =
        coordinator.selectLiveWallpaper(route.wallpaperId, startSequenceHere)

    fun applyTo(screenType: ScreenType, startSequenceHere: Boolean, horizontalBias: Float?) {
        actions.apply(route.wallpaperId, screenType, startSequenceHere, horizontalBias)
    }
}
