package com.anthonyla.paperize.presentation.screens.wallpaper_view

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.presentation.common.navigation.WallpaperViewRoute
import com.anthonyla.paperize.presentation.common.stateWhileSubscribed
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

@HiltViewModel
class WallpaperViewViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    settingsRepository: SettingsRepository,
    private val actions: WallpaperActions
) : ViewModel() {
    private val route = savedStateHandle.toRoute<WallpaperViewRoute>()

    val wallpaperUri = route.wallpaperUri
    val wallpaperName = route.wallpaperName

    val wallpaperMode: StateFlow<WallpaperMode?> =
        settingsRepository.getWallpaperModeFlow().stateWhileSubscribed(viewModelScope, null)

    /** Null until loaded, or the ordered-only option flashes while shuffling. */
    val shuffleEnabled = settingsRepository.getScheduleSettingsFlow()
        .map<_, Boolean?> { it.shuffleEnabled }
        .stateWhileSubscribed(viewModelScope, null)

    fun applyTo(screenType: ScreenType, startSequenceHere: Boolean) {
        actions.apply(route.wallpaperId, screenType, startSequenceHere)
    }
}
