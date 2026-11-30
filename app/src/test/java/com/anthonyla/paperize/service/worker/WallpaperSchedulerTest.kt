@file:Suppress("RestrictedApi")

package com.anthonyla.paperize.service.worker

import android.content.Context
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.domain.model.ScheduleSettings
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WallpaperSchedulerTest {
    private val context = mockk<Context>()
    private val workManager = mockk<WorkManager>()
    private val operation = mockk<Operation>()
    private val enqueued = mutableListOf<Triple<String, ExistingPeriodicWorkPolicy, PeriodicWorkRequest>>()
    private val cancelled = mutableListOf<String>()
    private lateinit var scheduler: WallpaperScheduler

    @Before
    fun setUp() {
        mockkObject(WorkManager.Companion)
        mockkStatic(Log::class)
        every { WorkManager.getInstance(context) } returns workManager
        every { Log.d(any(), any()) } returns 0
        every { workManager.enqueueUniquePeriodicWork(any(), any(), any()) } answers {
            enqueued += Triple(firstArg(), secondArg(), thirdArg())
            operation
        }
        every { workManager.cancelUniqueWork(any()) } answers {
            cancelled += firstArg<String>()
            operation
        }
        scheduler = WallpaperScheduler(context)
    }

    @After
    fun tearDown() = unmockkAll()

    @Test fun `a screen without an album leaves the other screen on its own schedule`() {
        scheduler.updateSchedules(
            ScheduleSettings(
                enableChanger = true, separateSchedules = true, homeEnabled = true, lockEnabled = true, lockAlbumId = "lock",
                homeIntervalMinutes = 30, lockIntervalMinutes = 90
            ),
            WallpaperMode.STATIC
        )
        assertEquals(listOf(Constants.WORK_NAME_LOCK, Constants.WORK_NAME_REFRESH), enqueued.map { it.first })
        assertEquals(TimeUnit.MINUTES.toMillis(90), enqueued.first().third.workSpec.intervalDuration)
        assertEquals(setOf(Constants.WORK_NAME_HOME, Constants.WORK_NAME_BOTH, Constants.WORK_NAME_LIVE), cancelled.toSet())
    }

    @Test fun `no selected album cancels every schedule including refresh`() {
        scheduler.updateSchedules(
            ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true),
            WallpaperMode.STATIC
        )
        assertTrue(enqueued.isEmpty())
        assertEquals(setOf(Constants.WORK_NAME_HOME, Constants.WORK_NAME_LOCK, Constants.WORK_NAME_BOTH,
            Constants.WORK_NAME_LIVE, Constants.WORK_NAME_REFRESH), cancelled.toSet())
    }

    @Test fun `short live intervals cancel static jobs and keep only library refresh`() {
        scheduler.updateSchedules(
            ScheduleSettings(enableChanger = true, liveAlbumId = "live", liveIntervalMinutes = 1),
            WallpaperMode.LIVE, onlyIfNotScheduled = true
        )
        assertEquals(Constants.WORK_NAME_REFRESH, enqueued.single().first)
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, enqueued.single().second)
        assertEquals(setOf(Constants.WORK_NAME_HOME, Constants.WORK_NAME_LOCK, Constants.WORK_NAME_BOTH,
            Constants.WORK_NAME_LIVE), cancelled.toSet())
    }

    @Test fun `a new job waits a full interval unless asked to run now`() {
        val settings = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a", homeIntervalMinutes = 60)
        listOf(true to 0L, false to TimeUnit.MINUTES.toMillis(60)).forEach { (runNow, delay) ->
            enqueued.clear()
            scheduler.updateSchedules(settings, WallpaperMode.STATIC, onlyIfNotScheduled = true, runNewJobsNow = runNow)
            assertEquals(delay, enqueued.first().third.workSpec.initialDelay)
        }
    }

    @Test
    fun `each screen schedules its own job and tells the worker which screen to change`() {
        val names = ScreenType.entries.map { screen ->
            scheduler.scheduleWallpaperChange(screen, 60)
            val (name, _, request) = enqueued.last()
            assertEquals(screen.name, request.workSpec.input.getString(WallpaperChangeWorker.KEY_SCREEN_TYPE))
            name
        }
        assertEquals(listOf(Constants.WORK_NAME_HOME, Constants.WORK_NAME_LOCK, Constants.WORK_NAME_BOTH, Constants.WORK_NAME_LIVE), names)
    }

    @Test
    fun `manual lock reset honors the shared interval even with a stale independent value`() {
        scheduler.resetAfterManualChange(
            ScreenType.LOCK,
            ScheduleSettings(
                enableChanger = true, separateSchedules = false,
                homeEnabled = true, lockEnabled = true, homeAlbumId = "home", lockAlbumId = "lock",
                homeIntervalMinutes = 30, lockIntervalMinutes = 90
            ),
            WallpaperMode.STATIC
        )
        val (name, _, request) = enqueued.single()
        assertEquals(Constants.WORK_NAME_LOCK, name)
        assertEquals(TimeUnit.MINUTES.toMillis(30), request.workSpec.intervalDuration)
    }

    @Test
    fun `lock-only reset uses the interval shown by the single picker`() {
        scheduler.resetAfterManualChange(
            ScreenType.LOCK,
            ScheduleSettings(
                enableChanger = true, separateSchedules = true,
                homeEnabled = false, lockEnabled = true, lockAlbumId = "lock",
                homeIntervalMinutes = 30, lockIntervalMinutes = 90
            ),
            WallpaperMode.STATIC
        )
        assertEquals(TimeUnit.MINUTES.toMillis(30), enqueued.single().third.workSpec.intervalDuration)
    }
}
