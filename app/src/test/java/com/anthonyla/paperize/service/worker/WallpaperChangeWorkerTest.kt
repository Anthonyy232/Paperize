package com.anthonyla.paperize.service.worker

import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.service.SettingsCoordinator
import com.anthonyla.paperize.service.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeOutcome
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperChangeWorkerTest {
    @Test fun `an album found empty by a scheduled change is deselected`() = runTest {
        val settings = ScheduleSettings(homeAlbumId = "a")
        val settingsRepository = mockk<SettingsRepository> { coEvery { getScheduleSettings() } returns settings }
        val controller = mockk<WallpaperController> {
            coEvery { change(ScreenType.HOME, settings) } returns WallpaperChangeOutcome(emptyAlbums = setOf("a"))
        }
        val coordinator = mockk<SettingsCoordinator>(relaxed = true)
        val parameters = mockk<WorkerParameters>(relaxed = true) {
            every { inputData } returns workDataOf(Constants.EXTRA_SCREEN_TYPE to ScreenType.HOME.name)
        }

        val worker = WallpaperChangeWorker(mockk(), parameters, controller, settingsRepository, coordinator, WallpaperChangeLock())

        assertEquals(Result.success(), worker.doWork())
        coVerify(exactly = 1) { coordinator.clearEmptyAlbums(setOf("a")) }
    }
}
