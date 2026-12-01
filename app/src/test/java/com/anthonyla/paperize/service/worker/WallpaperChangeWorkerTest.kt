package com.anthonyla.paperize.service.worker

import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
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
    private val settings = ScheduleSettings(homeAlbumId = "a")
    private val coordinator = mockk<SettingsCoordinator>(relaxed = true)

    @Test fun `an album found empty by a scheduled change is deselected`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(emptyAlbums = setOf("a"))))
        coVerify(exactly = 1) { coordinator.clearEmptyAlbums(setOf("a")) }
    }

    @Test fun `a failed change is retried`() = runTest {
        assertEquals(Result.retry(), resultOf(WallpaperChangeOutcome(failed = true)))
    }

    @Test fun `a failure on one screen does not change the other again`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(changed = true, failed = true)))
    }

    @Test fun `a change that keeps failing stops retrying`() = runTest {
        assertEquals(Result.failure(), resultOf(WallpaperChangeOutcome(failed = true), attempt = 3))
    }

    private suspend fun resultOf(outcome: WallpaperChangeOutcome, attempt: Int = 0): Result {
        val settingsRepository = mockk<SettingsRepository> { coEvery { getScheduleSettings() } returns settings }
        val controller = mockk<WallpaperController> { coEvery { change(ScreenType.HOME, settings) } returns outcome }
        val parameters = mockk<WorkerParameters>(relaxed = true) {
            every { inputData } returns workDataOf(WallpaperChangeWorker.KEY_SCREEN_TYPE to ScreenType.HOME.name)
            every { runAttemptCount } returns attempt
        }
        val result = WallpaperChangeWorker(
            mockk(), parameters, controller, settingsRepository, coordinator, WallpaperChangeLock()
        ).doWork()
        coVerify(exactly = 1) { controller.change(ScreenType.HOME, settings) }
        return result
    }
}
