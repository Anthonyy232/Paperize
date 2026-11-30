package com.anthonyla.paperize.service.worker

import android.annotation.SuppressLint
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.domain.model.ScheduleSettings
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@SuppressLint("RestrictedApi")
@RunWith(AndroidJUnit4::class)
class WallpaperSchedulerInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val workManager = WorkManager.getInstance(context) as WorkManagerImpl
    private val scheduler = WallpaperScheduler(context)
    private val targets = mapOf(
        ScreenType.HOME to Constants.WORK_NAME_HOME,
        ScreenType.LOCK to Constants.WORK_NAME_LOCK,
        ScreenType.BOTH to Constants.WORK_NAME_BOTH,
        ScreenType.LIVE to Constants.WORK_NAME_LIVE
    )
    private val twoAlbums = ScheduleSettings(
        enableChanger = true, homeEnabled = true, lockEnabled = true,
        homeAlbumId = "a", lockAlbumId = "b", homeIntervalMinutes = 60
    )

    @Before
    @After
    fun clearTestSchedules() {
        (targets.values + Constants.WORK_NAME_REFRESH).forEach { name ->
            workManager.cancelUniqueWork(name).result.get(10, TimeUnit.SECONDS)
        }
    }

    @Test
    fun newJobsRemainInTheirFirstPeriodUntilTheFullDelay() = runBlocking {
        targets.forEach { (screen, name) ->
            val before = System.currentTimeMillis()
            scheduler.scheduleWallpaperChange(screen, 15)
            assertWaitsAFullInterval(awaitEnqueued(name), 15, before)
        }
    }

    @Test
    fun manuallyResetNewJobsRemainInTheirFirstPeriodUntilTheFullDelay() = runBlocking {
        targets.forEach { (screen, name) ->
            val before = System.currentTimeMillis()
            scheduler.scheduleWallpaperChange(screen, 15, resetInterval = true)
            assertWaitsAFullInterval(awaitEnqueued(name), 15, before)
        }
    }

    @Test
    fun settingsUpdatePreservesThePendingManualResetDelay() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60, resetInterval = true)
        val reset = awaitEnqueued(Constants.WORK_NAME_HOME)

        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60)

        val updated = awaitEnqueued(Constants.WORK_NAME_HOME, minimumGeneration = reset.generation + 1)
        assertEquals(reset.id, updated.id)
        assertEquals(reset.nextScheduleTimeMillis, updated.nextScheduleTimeMillis)
        val spec = requireNotNull(workManager.workDatabase.workSpecDao().getWorkSpec(updated.id.toString()))
        assertEquals(0, spec.periodCount)
    }

    @Test
    fun anIntervalEditReplacesOnlyItsOwnPendingManualResetDeadline() = runBlocking {
        val settings = twoAlbums.copy(separateSchedules = true, lockIntervalMinutes = 90)
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60, resetInterval = true)
        scheduler.scheduleWallpaperChange(ScreenType.LOCK, 90, resetInterval = true)
        var home = awaitEnqueued(Constants.WORK_NAME_HOME)
        var lock = awaitEnqueued(Constants.WORK_NAME_LOCK)

        for (minutes in listOf(15, 60)) {
            val before = System.currentTimeMillis()
            scheduler.updateSchedules(
                settings.copy(homeIntervalMinutes = minutes), WallpaperMode.STATIC, resetCountdowns = setOf(ScreenType.HOME)
            )
            val edited = awaitEnqueued(Constants.WORK_NAME_HOME, minimumGeneration = home.generation + 1)
            assertEquals(home.id, edited.id)
            assertWaitsAFullInterval(edited, minutes.toLong(), before)
            val kept = awaitEnqueued(Constants.WORK_NAME_LOCK, minimumGeneration = lock.generation + 1)
            assertEquals(lock.id, kept.id)
            assertEquals(lock.nextScheduleTimeMillis, kept.nextScheduleTimeMillis)
            home = edited
            lock = kept
        }
    }

    @Test
    fun repeatedHomeResetLeavesTheIndependentLockCountdownUntouched() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60, resetInterval = true)
        scheduler.scheduleWallpaperChange(ScreenType.LOCK, 90, resetInterval = true)
        val home = awaitEnqueued(Constants.WORK_NAME_HOME)
        val lock = awaitEnqueued(Constants.WORK_NAME_LOCK)
        val before = System.currentTimeMillis()

        scheduler.resetAfterManualChange(
            ScreenType.HOME,
            ScheduleSettings(
                enableChanger = true,
                separateSchedules = true,
                homeEnabled = true,
                lockEnabled = true,
                homeAlbumId = "home",
                lockAlbumId = "lock",
                homeIntervalMinutes = 60,
                lockIntervalMinutes = 90
            ),
            WallpaperMode.STATIC
        )

        val newHome = awaitEnqueued(Constants.WORK_NAME_HOME, minimumGeneration = home.generation + 1)
        val sameLock = awaitEnqueued(Constants.WORK_NAME_LOCK)
        assertEquals(home.id, newHome.id)
        assertTrue(newHome.nextScheduleTimeMillis >= before + TimeUnit.MINUTES.toMillis(60))
        assertEquals(lock.id, sameLock.id)
        assertEquals(lock.nextScheduleTimeMillis, sameLock.nextScheduleTimeMillis)
    }

    @Test
    fun resumeKeepsExistingCountdownsAndSwitchesBetweenCombinedAndSeparateJobs() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60, resetInterval = true)
        scheduler.scheduleWallpaperChange(ScreenType.LOCK, 90, resetInterval = true)
        val home = awaitEnqueued(Constants.WORK_NAME_HOME)
        val lock = awaitEnqueued(Constants.WORK_NAME_LOCK)

        val settings = ScheduleSettings(
            enableChanger = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "home", lockAlbumId = "lock", separateSchedules = true,
            homeIntervalMinutes = 15, lockIntervalMinutes = 15
        )
        scheduler.updateSchedules(settings, WallpaperMode.STATIC, onlyIfNotScheduled = true)
        awaitEnqueued(Constants.WORK_NAME_REFRESH)
        for ((name, previous) in listOf(Constants.WORK_NAME_HOME to home, Constants.WORK_NAME_LOCK to lock)) {
            val kept = awaitEnqueued(name)
            assertEquals(previous.id, kept.id)
            assertEquals(previous.generation, kept.generation)
            assertEquals(previous.nextScheduleTimeMillis, kept.nextScheduleTimeMillis)
        }

        scheduler.updateSchedules(settings.copy(homeIntervalMinutes = 60, lockAlbumId = "home", separateSchedules = false), WallpaperMode.STATIC, onlyIfNotScheduled = true)
        awaitEnqueued(Constants.WORK_NAME_BOTH)
        awaitCancelled(Constants.WORK_NAME_HOME)
        awaitCancelled(Constants.WORK_NAME_LOCK)

        scheduler.updateSchedules(settings.copy(homeIntervalMinutes = 30, lockIntervalMinutes = 45), WallpaperMode.STATIC, onlyIfNotScheduled = true)
        val newHome = awaitEnqueued(Constants.WORK_NAME_HOME)
        val newLock = awaitEnqueued(Constants.WORK_NAME_LOCK)
        awaitCancelled(Constants.WORK_NAME_BOTH)
        assertTrue(home.id != newHome.id)
        assertTrue(lock.id != newLock.id)
    }

    @Test
    fun losingOneAlbumLeavesTheOtherCountdownUntouched() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60, resetInterval = true)
        scheduler.scheduleWallpaperChange(ScreenType.LOCK, 90, resetInterval = true)
        awaitEnqueued(Constants.WORK_NAME_HOME)
        val lock = awaitEnqueued(Constants.WORK_NAME_LOCK)

        val settings = ScheduleSettings(
            enableChanger = true, homeEnabled = true, lockEnabled = true, lockAlbumId = "lock",
            homeIntervalMinutes = 90
        )
        scheduler.updateSchedules(settings, WallpaperMode.STATIC)
        awaitCancelled(Constants.WORK_NAME_HOME)
        awaitEnqueued(Constants.WORK_NAME_REFRESH)
        val kept = awaitEnqueued(Constants.WORK_NAME_LOCK, minimumGeneration = lock.generation + 1)
        assertEquals(lock.id, kept.id)
        assertEquals(lock.nextScheduleTimeMillis, kept.nextScheduleTimeMillis)
    }

    @Test
    fun jobsReplacingTheCombinedJobWaitAFullInterval() = runBlocking {
        val both = ScheduleSettings(
            enableChanger = true, homeEnabled = true, lockEnabled = true,
            homeAlbumId = "a", lockAlbumId = "a", homeIntervalMinutes = 60
        )
        scheduler.updateSchedules(both, WallpaperMode.STATIC)
        awaitEnqueued(Constants.WORK_NAME_BOTH)

        val before = System.currentTimeMillis()
        scheduler.updateSchedules(both.copy(lockAlbumId = null), WallpaperMode.STATIC)
        awaitCancelled(Constants.WORK_NAME_BOTH)
        assertWaitsAFullInterval(awaitEnqueued(Constants.WORK_NAME_HOME), 60, before)
    }

    @Test
    fun addingASecondAlbumSchedulesItsScreenWithoutRunningItAtOnce() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60, resetInterval = true)
        val home = awaitEnqueued(Constants.WORK_NAME_HOME)

        val before = System.currentTimeMillis()
        scheduler.updateSchedules(twoAlbums, WallpaperMode.STATIC)
        assertWaitsAFullInterval(awaitEnqueued(Constants.WORK_NAME_LOCK), 60, before)
        val kept = awaitEnqueued(Constants.WORK_NAME_HOME, minimumGeneration = home.generation + 1)
        assertEquals(home.nextScheduleTimeMillis, kept.nextScheduleTimeMillis)
    }

    @Test
    fun anUnrelatedUpdateKeepsTheFirstCountdownOfANewJob() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60)
        val first = awaitEnqueued(Constants.WORK_NAME_HOME)

        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60)

        val updated = awaitEnqueued(Constants.WORK_NAME_HOME, minimumGeneration = first.generation + 1)
        assertEquals(first.nextScheduleTimeMillis, updated.nextScheduleTimeMillis)
    }

    @Test
    fun restoringMissingJobsKeepsExistingCountdownsAndRunsNothingAtOnce() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60, resetInterval = true)
        val home = awaitEnqueued(Constants.WORK_NAME_HOME)

        val before = System.currentTimeMillis()
        scheduler.updateSchedules(twoAlbums, WallpaperMode.STATIC, onlyIfNotScheduled = true)
        assertWaitsAFullInterval(awaitEnqueued(Constants.WORK_NAME_LOCK), 60, before)
        val kept = awaitEnqueued(Constants.WORK_NAME_HOME)
        assertEquals(home.id, kept.id)
        assertEquals(home.generation, kept.generation)
        assertEquals(home.nextScheduleTimeMillis, kept.nextScheduleTimeMillis)
    }

    private fun assertWaitsAFullInterval(info: WorkInfo, minutes: Long, enqueuedAfter: Long) {
        val interval = TimeUnit.MINUTES.toMillis(minutes)
        val spec = requireNotNull(workManager.workDatabase.workSpecDao().getWorkSpec(info.id.toString()))
        assertEquals(interval, spec.intervalDuration)
        // An immediate run also ends with a full countdown, but in the second period.
        assertEquals(0, spec.periodCount)
        assertEquals(WorkInfo.State.ENQUEUED, spec.state)
        assertTrue(spec.calculateNextRunTime() in enqueuedAfter + interval..System.currentTimeMillis() + interval)
    }

    private suspend fun awaitCancelled(name: String) = withTimeout(10_000) {
        workManager.getWorkInfosForUniqueWorkFlow(name).first { infos ->
            infos.isNotEmpty() && infos.all { it.state == WorkInfo.State.CANCELLED }
        }
    }

    private suspend fun awaitEnqueued(
        name: String,
        minimumGeneration: Int = 0
    ): WorkInfo =
        withTimeout(10_000) {
            workManager.getWorkInfosForUniqueWorkFlow(name).first { infos ->
                infos.any {
                    it.state == WorkInfo.State.ENQUEUED &&
                        it.generation >= minimumGeneration
                }
            }.single {
                it.state == WorkInfo.State.ENQUEUED &&
                    it.generation >= minimumGeneration
            }
        }
}
