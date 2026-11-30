package com.anthonyla.paperize.presentation.screens.settings

import android.util.Log
import androidx.lifecycle.ViewModelStore
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.AlbumRepository
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.presentation.ViewModelTestRule
import com.anthonyla.paperize.service.SettingsCoordinator
import com.anthonyla.paperize.service.worker.WallpaperScheduler
import io.mockk.*
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val albums = mockk<AlbumRepository>()
    private val scheduler = mockk<WallpaperScheduler>(relaxed = true)
    private var stored = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "home")
    private val store = ViewModelStore()
    private lateinit var viewModel: SettingsViewModel

    @get:Rule val viewModelRule = ViewModelTestRule()

    @Before fun setUp() {
        every { settings.getAppSettingsFlow() } returns flowOf(AppSettings())
        every { settings.getWallpaperModeFlow() } returns flowOf(WallpaperMode.STATIC)
        coEvery { settings.updateScheduleSettings(any<(ScheduleSettings) -> ScheduleSettings>()) } answers {
            stored = firstArg<(ScheduleSettings) -> ScheduleSettings>()(stored)
            stored
        }
        viewModel = SettingsViewModel(settings, SettingsCoordinator(mockk(), settings, mockk(), albums, scheduler))
        store.put("settings", viewModel)
    }

    @After fun tearDown() {
        store.clear()
    }

    @Test fun `mode switch waits for deletion and persistence before navigating`() = runTest {
        val deletion = CompletableDeferred<Unit>()
        coEvery { albums.deleteAllAlbums() } coAnswers { deletion.await() }
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        runCurrent()
        assertTrue(viewModel.isResetting.value)
        assertFalse(completed)
        assertEquals(ScheduleSettings(homeEnabled = true, homeAlbumId = "home"), stored)
        viewModel.switchWallpaperMode(WallpaperMode.STATIC)
        deletion.complete(Unit)
        advanceUntilIdle()
        coVerifyOrder {
            scheduler.cancelAll()
            albums.deleteAllAlbums()
            settings.updateWallpaperMode(WallpaperMode.LIVE)
        }
        assertEquals(ScheduleSettings(), stored)
        coVerify(exactly = 1) { albums.deleteAllAlbums() }
        assertTrue(completed)
        assertFalse(viewModel.isResetting.value)
    }

    @Test fun `failed deletion keeps schedule settings and mode and allows retry`() = runTest {
        coEvery { albums.deleteAllAlbums() } throws IllegalStateException("Database unavailable")
        var completed = false
        viewModel.switchWallpaperMode(WallpaperMode.LIVE) { completed = true }
        advanceUntilIdle()
        assertTrue(viewModel.resetFailed.value)
        assertFalse(completed)
        assertEquals(ScheduleSettings(homeEnabled = true, homeAlbumId = "home"), stored)
        coVerify(exactly = 0) { settings.updateWallpaperMode(any()) }

        coEvery { albums.deleteAllAlbums() } just Runs
        viewModel.resetAllData()
        advanceUntilIdle()
        assertFalse(viewModel.resetFailed.value)
        coVerify(exactly = 1) { settings.clearAllSettings() }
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
