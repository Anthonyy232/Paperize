package com.anthonyla.paperize.presentation.screens.wallpaper_view

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperFrame
import com.anthonyla.paperize.domain.model.frame
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.presentation.common.navigation.WallpaperViewRoute
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

@HiltViewModel
class WallpaperViewViewModel
@Inject
constructor(
    savedStateHandle: SavedStateHandle,
    settingsRepository: SettingsRepository,
    private val actions: WallpaperActions,
    private val wallpapers: WallpaperRepository,
    private val coordinator: SettingsCoordinator,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<WallpaperViewRoute>()

    val showApply = route.showApply
    val wallpaperUri = route.wallpaperUri
    val wallpaperName = route.wallpaperName

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    val schedule: StateFlow<ScheduleSettings?> =
        settingsRepository.getScheduleSettingsFlow().stateWhileSubscribed(viewModelScope, null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val liveAlbums =
        schedule
            .filterNotNull()
            .map { it.liveAlbumId }
            .distinctUntilChanged()
            .flatMapLatest { wallpapers.getWallpaperAlbums(route.wallpaperId, it) }

    suspend fun savedFrame() = wallpapers.getWallpaperById(route.wallpaperId)?.frame

    suspend fun applyLive(startSequenceHere: Boolean, frame: WallpaperFrame?) =
        coordinator.selectLiveWallpaper(route.wallpaperId, startSequenceHere, frame)

    fun applyTo(screenType: ScreenType, startSequenceHere: Boolean, frame: WallpaperFrame?) {
        actions.apply(route.wallpaperId, screenType, startSequenceHere, frame)
    }
}
