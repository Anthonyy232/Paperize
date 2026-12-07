package com.anthonyla.paperize.presentation.screens.wallpaper_view

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.presentation.common.navigation.WallpaperViewRoute
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

@HiltViewModel
class WallpaperViewViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    settingsRepository: SettingsRepository,
    wallpaperRepository: WallpaperRepository,
    private val actions: WallpaperActions
) : ViewModel() {
    private val route = savedStateHandle.toRoute<WallpaperViewRoute>()

    val wallpaperUri = route.wallpaperUri
    val wallpaperName = route.wallpaperName

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    val scheduleSettings: StateFlow<ScheduleSettings?> =
        settingsRepository.getScheduleSettingsFlow().stateWhileSubscribed(viewModelScope, null)

    val horizontalBias: StateFlow<Float?> =
        wallpaperRepository.getHorizontalBiasFlow(route.wallpaperId).stateWhileSubscribed(viewModelScope, null)

    fun applyTo(screenType: ScreenType, startSequenceHere: Boolean, horizontalBias: Float) {
        actions.apply(route.wallpaperId, screenType, startSequenceHere, horizontalBias)
    }
}
