package com.anthonyla.paperize.presentation.screens.wallpaper_view

import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.repository.WallpaperRepository
import com.anthonyla.paperize.presentation.ViewModelTestRule
import com.anthonyla.paperize.presentation.common.navigation.WallpaperViewRoute
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WallpaperViewViewModelTest {
    @get:Rule val viewModelRule = ViewModelTestRule()

    @Test fun `schedule settings and framing are unknown until they load`() = runTest {
        val stored = MutableSharedFlow<ScheduleSettings>()
        val bias = MutableSharedFlow<Float?>()
        val settings = mockk<SettingsRepository> {
            every { getScheduleSettingsFlow() } returns stored
            every { getWallpaperModeFlow() } returns emptyFlow()
        }
        val wallpapers = mockk<WallpaperRepository> {
            every { getHorizontalBiasFlow("id") } returns bias
        }
        val savedState = SavedStateHandle()
        mockkStatic("androidx.navigation.SavedStateHandleKt")
        every { savedState.toRoute<WallpaperViewRoute>() } returns WallpaperViewRoute("id", "", "")
        val viewModel = WallpaperViewViewModel(savedState, settings, wallpapers, mockk())
        viewModelRule.store.put("viewer", viewModel)

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.scheduleSettings.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.horizontalBias.collect() }
        runCurrent()
        assertNull(viewModel.scheduleSettings.value)
        assertNull(viewModel.horizontalBias.value)

        stored.emit(ScheduleSettings(shuffleEnabled = true))
        bias.emit(0.25f)
        runCurrent()
        assertEquals(true, viewModel.scheduleSettings.value?.shuffleEnabled)
        assertEquals(0.25f, viewModel.horizontalBias.value)
    }
}
