package com.anthonyla.paperize.service.worker

import androidx.work.Data
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.repository.SettingsRepository
import com.anthonyla.paperize.domain.usecase.SettingsCoordinator
import com.anthonyla.paperize.service.wallpaper.LiveWallpaperReload.Reason.AUTOMATIC
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeLock
import com.anthonyla.paperize.service.wallpaper.WallpaperChangeOutcome
import com.anthonyla.paperize.service.wallpaper.WallpaperController
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WallpaperChangeWorkerTest {
    private val settings = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
    private val coordinator = mockk<SettingsCoordinator>(relaxed = true)
    private val controller = mockk<WallpaperController>()
    private val changeLock = WallpaperChangeLock(controller)

    @Test
    fun `scheduled work waits for a manual change and resumes if it is cancelled`() = runTest {
        val manual = launch { changeLock.withController { awaitCancellation() } }
        val scheduled = async { resultOf(WallpaperChangeOutcome(changed = true)) }
        testScheduler.runCurrent()
        assertFalse(scheduled.isCompleted)

        manual.cancelAndJoin()
        assertEquals(Result.success(), scheduled.await())
    }

    @Test
    fun `pending work cannot change wallpaper before setup or after a pause`() = runTest {
        for (screen in ScreenType.entries) {
            assertEquals(Result.success(), worker(screen, ScheduleSettings()).doWork())
        }
        assertEquals(Result.success(), worker(ScreenType.HOME, settings.copy(enableChanger = false)).doWork())
        coVerify(exactly = 0) { controller.change(any(), any(), any()) }
    }

    @Test
    fun `a replaced schedule cannot advance another screen or the visible live timer`() = runTest {
        assertEquals(Result.success(), worker(ScreenType.BOTH, settings).doWork())
        val live = ScheduleSettings(enableChanger = true, liveAlbumId = "a", liveIntervalMinutes = 5)
        assertEquals(Result.success(), worker(ScreenType.LIVE, live, WallpaperMode.LIVE).doWork())
        coVerify(exactly = 0) { controller.change(any(), any(), any()) }
    }

    @Test
    fun `missing or unknown targets cannot advance a synchronized pair`() = runTest {
        val paired = settings.copy(lockEnabled = true, lockAlbumId = settings.homeAlbumId)
        for (input in listOf(Data.EMPTY, workDataOf("screen_type" to "unknown"))) {
            assertEquals(Result.failure(), worker(input, paired).doWork())
        }
        coVerify(exactly = 0) { controller.change(any(), any(), any()) }
    }

    @Test
    fun `only the shared job can advance a synchronized pair`() = runTest {
        val paired = settings.copy(lockEnabled = true, lockAlbumId = settings.homeAlbumId)
        coEvery { controller.change(ScreenType.BOTH, paired, AUTOMATIC) } returns WallpaperChangeOutcome(changed = true)
        for (screen in ScreenType.entries) {
            assertEquals(Result.success(), worker(screen, paired).doWork())
        }
        coVerify(exactly = 1) { controller.change(ScreenType.BOTH, paired, AUTOMATIC) }
    }

    @Test
    fun `an active live schedule runs at the periodic work minimum`() = runTest {
        val live = ScheduleSettings(enableChanger = true, liveAlbumId = "a", liveIntervalMinutes = 15)
        coEvery { controller.change(ScreenType.LIVE, live, AUTOMATIC) } returns WallpaperChangeOutcome(changed = true)
        assertEquals(Result.success(), worker(ScreenType.LIVE, live, WallpaperMode.LIVE).doWork())
        coVerify(exactly = 1) { controller.change(ScreenType.LIVE, live, AUTOMATIC) }
    }

    @Test
    fun `an album found empty by a scheduled change is deselected`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(emptyAlbums = setOf("a"))))
        coVerify(exactly = 1) { coordinator.clearEmptyAlbums(setOf("a")) }
    }

    @Test
    fun `a failed change is retried`() = runTest {
        assertEquals(Result.retry(), resultOf(WallpaperChangeOutcome(failed = true)))
    }

    @Test
    fun `a failure on one screen does not change the other again`() = runTest {
        assertEquals(Result.success(), resultOf(WallpaperChangeOutcome(changed = true, failed = true)))
    }

    @Test
    fun `a change that keeps failing stops retrying`() = runTest {
        assertEquals(Result.failure(), resultOf(WallpaperChangeOutcome(failed = true), attempt = 3))
    }

    private suspend fun resultOf(outcome: WallpaperChangeOutcome, attempt: Int = 0): Result {
        coEvery { controller.change(ScreenType.HOME, settings, AUTOMATIC) } returns outcome
        val result = worker(ScreenType.HOME, settings, attempt = attempt).doWork()
        coVerify(exactly = 1) { controller.change(ScreenType.HOME, settings, AUTOMATIC) }
        return result
    }

    private fun worker(
        screen: ScreenType,
        schedule: ScheduleSettings,
        mode: WallpaperMode = WallpaperMode.STATIC,
        attempt: Int = 0,
    ) = worker(WallpaperChangeWorker.inputFor(screen), schedule, mode, attempt)

    private fun worker(
        input: Data,
        schedule: ScheduleSettings,
        mode: WallpaperMode = WallpaperMode.STATIC,
        attempt: Int = 0,
    ): WallpaperChangeWorker {
        val settingsRepository =
            mockk<SettingsRepository> {
                coEvery { getScheduleSettings() } returns schedule
                coEvery { getWallpaperMode() } returns mode
            }
        val parameters =
            mockk<WorkerParameters>(relaxed = true) {
                every { inputData } returns input
                every { runAttemptCount } returns attempt
            }
        return WallpaperChangeWorker(mockk(), parameters, settingsRepository, coordinator, changeLock)
    }
}
