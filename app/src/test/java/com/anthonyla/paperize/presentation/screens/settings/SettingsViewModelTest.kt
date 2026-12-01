package com.anthonyla.paperize.presentation.screens.settings

import android.util.Log
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.presentation.ViewModelTestRule
import com.anthonyla.paperize.service.SettingsCoordinator
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val coordinator = mockk<SettingsCoordinator>(relaxed = true)
    private lateinit var viewModel: SettingsViewModel

    @get:Rule val viewModelRule = ViewModelTestRule()

    @Before fun setUp() {
        every { settings.getAppSettingsFlow() } returns flowOf(AppSettings())
        every { settings.getWallpaperModeFlow() } returns flowOf(WallpaperMode.STATIC)
        viewModel = SettingsViewModel(settings, coordinator)
        viewModelRule.store.put("settings", viewModel)
    }

    @Test fun `mode switch navigates only after the reset and ignores a second request`() = runTest {
        val reset = CompletableDeferred<Unit>()
        coEvery { coordinator.resetData(WallpaperMode.LIVE) } coAnswers { reset.await() }
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        runCurrent()
        assertTrue(viewModel.isResetting.value)
        assertFalse(completed)
        viewModel.switchWallpaperMode(WallpaperMode.STATIC)
        reset.complete(Unit)
        advanceUntilIdle()
        assertTrue(completed)
        assertFalse(viewModel.isResetting.value)
        coVerify(exactly = 1) { coordinator.resetData(any()) }
    }

    @Test fun `a reset that outlives its screen does not navigate`() = runTest {
        val reset = CompletableDeferred<Unit>()
        coEvery { coordinator.resetData(WallpaperMode.LIVE) } coAnswers { withContext(NonCancellable) { reset.await() } }
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        runCurrent()
        viewModelRule.store.clear()
        reset.complete(Unit)
        advanceUntilIdle()
        assertFalse(completed)
    }

    @Test fun `failed reset is reported without navigating and can be retried`() = runTest {
        coEvery { coordinator.resetData(WallpaperMode.LIVE) } throws IllegalStateException("Database unavailable")
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        advanceUntilIdle()
        assertTrue(viewModel.resetFailed.value)
        assertFalse(completed)

        viewModel.resetAllData()
        advanceUntilIdle()
        assertFalse(viewModel.resetFailed.value)
        coVerify(exactly = 1) { coordinator.resetData(null) }
    }

    @Test fun `a failed write is logged and the next one still runs`() = runTest {
        val failure = IOException("Disk full")
        coEvery { settings.updateDarkMode(any()) } throws failure
        coEvery { settings.updateDynamicTheming(any()) } throws failure
        coEvery { settings.updateAnimate(any()) } throws failure
        coEvery { settings.completeFirstLaunch() } throws failure
        viewModel.updateDarkMode(true)
        viewModel.updateDynamicTheming(true)
        viewModel.updateAnimate(false)
        viewModel.completeFirstLaunch()
        mockkStatic(Log::class) {
            advanceUntilIdle()
            verify(exactly = 4) { Log.e(any(), any(), failure) }
        }

        coEvery { settings.updateDarkMode(any()) } just Runs
        viewModel.updateDarkMode(false)
        advanceUntilIdle()
        coVerify { settings.updateDarkMode(false) }
    }
}
