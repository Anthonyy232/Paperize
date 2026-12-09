@file:Suppress("RestrictedApi")

package com.anthonyla.paperize.service.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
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
    private val oneTime = mutableListOf<Pair<String, ExistingWorkPolicy>>()
    private lateinit var scheduler: WallpaperScheduler

    @Before
    fun setUp() {
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(context) } returns workManager
        every { workManager.enqueueUniquePeriodicWork(any(), any(), any()) } answers {
            enqueued += Triple(firstArg(), secondArg(), thirdArg())
            operation
        }
        every { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) } answers {
            oneTime += firstArg<String>() to secondArg<ExistingWorkPolicy>()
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

    @Test
    fun `a screen without an album leaves the other screen on its own schedule`() {
        scheduler.updateSchedules(
            ScheduleSettings(
                enableChanger = true, separateSchedules = true, homeEnabled = true, lockEnabled = true, lockAlbumId = "lock",
                homeIntervalMinutes = 30, lockIntervalMinutes = 90
            ),
            WallpaperMode.STATIC
        )
        assertEquals(listOf(WORK_NAME_LOCK, WORK_NAME_REFRESH), enqueued.map { it.first })
        assertEquals(TimeUnit.MINUTES.toMillis(90), enqueued.first().third.workSpec.intervalDuration)
        assertEquals(setOf(WORK_NAME_HOME, WORK_NAME_BOTH, WORK_NAME_LIVE), cancelled.toSet())
    }

    @Test
    fun `no selected album cancels every schedule including refresh`() {
        scheduler.updateSchedules(
            ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true),
            WallpaperMode.STATIC
        )
        assertTrue(enqueued.isEmpty())
        assertEquals(setOf(WORK_NAME_HOME, WORK_NAME_LOCK, WORK_NAME_BOTH,
            WORK_NAME_LIVE, WORK_NAME_REFRESH), cancelled.toSet())
    }

    @Test
    fun `short live intervals cancel static jobs and keep only library refresh`() {
        scheduler.updateSchedules(
            ScheduleSettings(enableChanger = true, liveAlbumId = "live", liveIntervalMinutes = 1),
            WallpaperMode.LIVE, onlyIfNotScheduled = true
        )
        assertEquals(WORK_NAME_REFRESH, enqueued.single().first)
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, enqueued.single().second)
        assertEquals(setOf(WORK_NAME_HOME, WORK_NAME_LOCK, WORK_NAME_BOTH,
            WORK_NAME_LIVE), cancelled.toSet())
    }

    @Test
    fun `a new job waits a full interval unless asked to run now`() {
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
        assertEquals(listOf(WORK_NAME_HOME, WORK_NAME_LOCK, WORK_NAME_BOTH, WORK_NAME_LIVE), names)
    }

    @Test
    fun `names and input stored in already scheduled work keep their values`() {
        ScreenType.entries.forEach { scheduler.scheduleWallpaperChange(it, 60) }
        scheduler.refreshAlbumsNow()
        assertEquals(
            listOf("wallpaper_change_home", "wallpaper_change_lock", "wallpaper_change_both", "wallpaper_change_live"),
            enqueued.map { it.first }
        )
        assertEquals("album_refresh", WORK_NAME_REFRESH)
        assertEquals("album_refresh_on_foreground", oneTime.single().first)
        assertEquals("screen_type", WallpaperChangeWorker.KEY_SCREEN_TYPE)
        assertEquals(listOf("HOME", "LOCK", "BOTH", "LIVE"), enqueued.map { it.third.workSpec.input.getString("screen_type") })
    }

    @Test
    fun `an edit updates scheduled work in place and opening the app keeps it`() {
        val settings = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        scheduler.updateSchedules(settings, WallpaperMode.STATIC)
        assertEquals(setOf(ExistingPeriodicWorkPolicy.UPDATE), enqueued.map { it.second }.toSet())
        enqueued.clear()
        scheduler.updateSchedules(settings, WallpaperMode.STATIC, onlyIfNotScheduled = true)
        assertEquals(setOf(ExistingPeriodicWorkPolicy.KEEP), enqueued.map { it.second }.toSet())
    }

    @Test
    fun `returning to the app again joins the album scan already queued`() {
        scheduler.refreshAlbumsNow()
        assertEquals(ExistingWorkPolicy.KEEP, oneTime.single().second)
    }
}
