package com.anthonyla.paperize.service.worker

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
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

@RunWith(AndroidJUnit4::class)
class WallpaperSchedulerInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val workManager = WorkManager.getInstance(context)
    private val scheduler = WallpaperScheduler(context)
    private val targets =
        mapOf(
            ScreenType.HOME to WORK_NAME_HOME,
            ScreenType.LOCK to WORK_NAME_LOCK,
            ScreenType.BOTH to WORK_NAME_BOTH,
            ScreenType.LIVE to WORK_NAME_LIVE,
        )
    private val twoAlbums =
        ScheduleSettings(
            enableChanger = true,
            homeEnabled = true,
            lockEnabled = true,
            homeAlbumId = "a",
            lockAlbumId = "b",
            homeIntervalMinutes = 60,
        )

    private fun resetCountdown(screen: ScreenType, minutes: Int) {
        scheduler.scheduleWallpaperChange(screen, minutes, ScheduleUpdate.Edit(setOf(screen)))
    }

    @Before
    @After
    fun clearTestSchedules() {
        (targets.values + WORK_NAME_REFRESH).forEach { name ->
            workManager.cancelUniqueWork(name).result.get(10, TimeUnit.SECONDS)
        }
    }

    @Test
    fun lockOnlyAlbumKeepsItsSeparateInterval() = runBlocking {
        val before = System.currentTimeMillis()
        scheduler.updateSchedules(
            twoAlbums.copy(homeAlbumId = null, separateSchedules = true, lockIntervalMinutes = 90),
            WallpaperMode.STATIC,
        )
        assertWaitsAFullInterval(awaitEnqueued(WORK_NAME_LOCK), 90, before)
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
            resetCountdown(screen, 15)
            assertWaitsAFullInterval(awaitEnqueued(name), 15, before)
        }
    }

    @Test
    fun settingsUpdatePreservesThePendingManualResetDelay() = runBlocking {
        resetCountdown(ScreenType.HOME, 60)
        val reset = awaitEnqueued(WORK_NAME_HOME)

        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60)

        val updated = awaitEnqueued(WORK_NAME_HOME, minimumGeneration = reset.generation + 1)
        assertEquals(reset.id, updated.id)
        assertEquals(reset.nextScheduleTimeMillis, updated.nextScheduleTimeMillis)
    }

    @Test
    fun anIntervalEditReplacesOnlyItsOwnPendingManualResetDeadline() = runBlocking {
        val settings = twoAlbums.copy(separateSchedules = true, lockIntervalMinutes = 90)
        resetCountdown(ScreenType.HOME, 60)
        resetCountdown(ScreenType.LOCK, 90)
        var home = awaitEnqueued(WORK_NAME_HOME)
        var lock = awaitEnqueued(WORK_NAME_LOCK)

        for (minutes in listOf(15, 60)) {
            val before = System.currentTimeMillis()
            scheduler.updateSchedules(
                settings.copy(homeIntervalMinutes = minutes),
                WallpaperMode.STATIC,
                ScheduleUpdate.Edit(setOf(ScreenType.HOME)),
            )
            val edited = awaitEnqueued(WORK_NAME_HOME, minimumGeneration = home.generation + 1)
            assertEquals(home.id, edited.id)
            assertWaitsAFullInterval(edited, minutes.toLong(), before)
            val kept = awaitEnqueued(WORK_NAME_LOCK, minimumGeneration = lock.generation + 1)
            assertEquals(lock.id, kept.id)
            assertEquals(lock.nextScheduleTimeMillis, kept.nextScheduleTimeMillis)
            home = edited
            lock = kept
        }
    }

    @Test
    fun repeatedHomeResetLeavesTheIndependentLockCountdownUntouched() = runBlocking {
        resetCountdown(ScreenType.HOME, 60)
        resetCountdown(ScreenType.LOCK, 90)
        val home = awaitEnqueued(WORK_NAME_HOME)
        val lock = awaitEnqueued(WORK_NAME_LOCK)
        val before = System.currentTimeMillis()

        scheduler.resetAfterManualChange(
            ScreenType.HOME,
            twoAlbums.copy(separateSchedules = true, lockIntervalMinutes = 90),
            WallpaperMode.STATIC,
        )

        val newHome = awaitEnqueued(WORK_NAME_HOME, minimumGeneration = home.generation + 1)
        val sameLock = awaitEnqueued(WORK_NAME_LOCK)
        assertEquals(home.id, newHome.id)
        assertTrue(newHome.nextScheduleTimeMillis >= before + TimeUnit.MINUTES.toMillis(60))
        assertEquals(lock.id, sameLock.id)
        assertEquals(lock.nextScheduleTimeMillis, sameLock.nextScheduleTimeMillis)
    }

    @Test
    fun resumeKeepsExistingCountdownsAndSwitchesBetweenCombinedAndSeparateJobs() = runBlocking {
        resetCountdown(ScreenType.HOME, 60)
        resetCountdown(ScreenType.LOCK, 90)
        val home = awaitEnqueued(WORK_NAME_HOME)
        val lock = awaitEnqueued(WORK_NAME_LOCK)

        val settings =
            ScheduleSettings(
                enableChanger = true,
                homeEnabled = true,
                lockEnabled = true,
                homeAlbumId = "home",
                lockAlbumId = "lock",
                separateSchedules = true,
                homeIntervalMinutes = 15,
                lockIntervalMinutes = 15,
            )
        scheduler.updateSchedules(settings, WallpaperMode.STATIC, ScheduleUpdate.Resume)
        awaitEnqueued(WORK_NAME_REFRESH)
        for ((name, previous) in listOf(WORK_NAME_HOME to home, WORK_NAME_LOCK to lock)) {
            val kept = awaitEnqueued(name)
            assertEquals(previous.id, kept.id)
            assertEquals(previous.generation, kept.generation)
            assertEquals(previous.nextScheduleTimeMillis, kept.nextScheduleTimeMillis)
        }

        scheduler.updateSchedules(
            settings.copy(homeIntervalMinutes = 60, lockAlbumId = "home", separateSchedules = false),
            WallpaperMode.STATIC,
            ScheduleUpdate.Resume,
        )
        awaitEnqueued(WORK_NAME_BOTH)
        awaitCancelled(WORK_NAME_HOME)
        awaitCancelled(WORK_NAME_LOCK)

        scheduler.updateSchedules(
            settings.copy(homeIntervalMinutes = 30, lockIntervalMinutes = 45),
            WallpaperMode.STATIC,
            ScheduleUpdate.Resume,
        )
        val newHome = awaitEnqueued(WORK_NAME_HOME)
        val newLock = awaitEnqueued(WORK_NAME_LOCK)
        awaitCancelled(WORK_NAME_BOTH)
        assertTrue(home.id != newHome.id)
        assertTrue(lock.id != newLock.id)
    }

    @Test
    fun anUnrelatedUpdateKeepsTheFirstCountdownOfANewJob() = runBlocking {
        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60)
        val first = awaitEnqueued(WORK_NAME_HOME)

        scheduler.scheduleWallpaperChange(ScreenType.HOME, 60)

        val updated = awaitEnqueued(WORK_NAME_HOME, minimumGeneration = first.generation + 1)
        assertEquals(first.nextScheduleTimeMillis, updated.nextScheduleTimeMillis)
    }

    private fun assertWaitsAFullInterval(info: WorkInfo, minutes: Long, enqueuedAfter: Long) {
        val interval = TimeUnit.MINUTES.toMillis(minutes)
        assertEquals(interval, requireNotNull(info.periodicityInfo).repeatIntervalMillis)
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertTrue(info.nextScheduleTimeMillis in enqueuedAfter + interval..System.currentTimeMillis() + interval)
    }

    private suspend fun awaitCancelled(name: String) =
        withTimeout(10_000) {
            workManager.getWorkInfosForUniqueWorkFlow(name).first { infos ->
                infos.isNotEmpty() && infos.all { it.state == WorkInfo.State.CANCELLED }
            }
        }

    private suspend fun awaitEnqueued(
        name: String,
        minimumGeneration: Int = 0,
    ): WorkInfo =
        withTimeout(10_000) {
            workManager
                .getWorkInfosForUniqueWorkFlow(name)
                .first { infos ->
                    infos.any {
                        it.state == WorkInfo.State.ENQUEUED && it.generation >= minimumGeneration
                    }
                }
                .single {
                    it.state == WorkInfo.State.ENQUEUED && it.generation >= minimumGeneration
                }
        }
}
