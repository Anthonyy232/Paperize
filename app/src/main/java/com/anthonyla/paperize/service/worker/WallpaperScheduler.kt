package com.anthonyla.paperize.service.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.core.constants.Constants
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.usesVisibleLiveTimer
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WallpaperScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    // Lazy: the Application injects this before WorkManager can read its Hilt worker factory.
    private val workManager by lazy { WorkManager.getInstance(context) }

    fun scheduleWallpaperChange(
        screenType: ScreenType,
        intervalMinutes: Int,
        resetInterval: Boolean = false,
        onlyIfNotScheduled: Boolean = false,
        runNewJobNow: Boolean = false
    ) {
        val interval = intervalMinutes.toLong()
        val workRequest = PeriodicWorkRequestBuilder<WallpaperChangeWorker>(interval, TimeUnit.MINUTES)
            .setInputData(workDataOf(WallpaperChangeWorker.KEY_SCREEN_TYPE to screenType.name))
            .apply {
                // New periodic work otherwise runs immediately. UPDATE counts this from the original
                // enqueue and ignores it after the first run, so an unchanged interval keeps its countdown.
                if (!runNewJobNow) setInitialDelay(interval, TimeUnit.MINUTES)
                // Unlike the delay, this one-run deadline restarts the countdown of existing work.
                // UPDATE keeps a pending one, over any new interval, until it runs or another replaces it.
                if (resetInterval) {
                    setNextScheduleTimeOverride(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(interval))
                }
            }
            .build()

        // UPDATE, not REPLACE: replaced periodic work starts a new first period.
        workManager.enqueueUniquePeriodicWork(workName(screenType), policy(onlyIfNotScheduled), workRequest)
    }

    /** Reset only the automatic schedules affected by a successful manual change. */
    fun resetAfterManualChange(screenType: ScreenType, settings: ScheduleSettings, wallpaperMode: WallpaperMode) {
        scheduledScreensToReset(screenType, settings, wallpaperMode).forEach { scheduledScreen ->
            scheduleWallpaperChange(scheduledScreen, settings.intervalMinutes(scheduledScreen), resetInterval = true)
        }
    }

    /** Reconcile all jobs with [settings]. New jobs wait a full interval unless [runNewJobsNow]; those in [resetCountdowns] restart theirs. */
    fun updateSchedules(
        settings: ScheduleSettings,
        mode: WallpaperMode,
        onlyIfNotScheduled: Boolean = false,
        runNewJobsNow: Boolean = false,
        resetCountdowns: Set<ScreenType> = emptySet()
    ) {
        if (!settings.isRotating(mode)) return cancelAll()
        val targets = settings.activeScreens(mode)
        for (screen in ScreenType.entries) {
            val interval = settings.intervalMinutes(screen)
            val handledByEngine = screen == ScreenType.LIVE && usesVisibleLiveTimer(interval)
            if (screen in targets && !handledByEngine) {
                scheduleWallpaperChange(
                    screen, interval, resetInterval = screen in resetCountdowns,
                    onlyIfNotScheduled = onlyIfNotScheduled, runNewJobNow = runNewJobsNow
                )
            } else {
                workManager.cancelUniqueWork(workName(screen))
            }
        }
        scheduleDailyAlbumRefresh(onlyIfNotScheduled)
    }

    fun cancelAll() {
        ScreenType.entries.forEach { workManager.cancelUniqueWork(workName(it)) }
        workManager.cancelUniqueWork(Constants.WORK_NAME_REFRESH)
    }

    /** Rescan folders now; KEEP coalesces rapid foreground transitions into one scan. */
    fun refreshAlbumsNow() {
        workManager.enqueueUniqueWork(
            FOREGROUND_REFRESH_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AlbumRefreshWorker>().build()
        )
    }

    /** Refresh daily, with the first run at the next 3 AM. */
    private fun scheduleDailyAlbumRefresh(onlyIfNotScheduled: Boolean) {
        val now = ZonedDateTime.now()
        val today3am = now.toLocalDate().atTime(3, 0).atZone(now.zone)
        val next3am = if (today3am.isAfter(now)) today3am else today3am.plusDays(1)
        val workRequest = PeriodicWorkRequestBuilder<AlbumRefreshWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next3am))
            .build()
        workManager.enqueueUniquePeriodicWork(Constants.WORK_NAME_REFRESH, policy(onlyIfNotScheduled), workRequest)
    }

    private fun policy(onlyIfNotScheduled: Boolean) =
        if (onlyIfNotScheduled) ExistingPeriodicWorkPolicy.KEEP else ExistingPeriodicWorkPolicy.UPDATE

    private fun workName(screenType: ScreenType): String = when (screenType) {
        ScreenType.HOME -> Constants.WORK_NAME_HOME
        ScreenType.LOCK -> Constants.WORK_NAME_LOCK
        ScreenType.BOTH -> Constants.WORK_NAME_BOTH
        ScreenType.LIVE -> Constants.WORK_NAME_LIVE
    }

    private companion object {
        const val FOREGROUND_REFRESH_WORK_NAME = "album_refresh_on_foreground"
    }
}

internal fun scheduledScreensToReset(
    manualScreen: ScreenType,
    settings: ScheduleSettings,
    wallpaperMode: WallpaperMode
): Set<ScreenType> {
    if (!settings.isRotating(wallpaperMode)) return emptySet()
    return settings.activeScreens(wallpaperMode).filterTo(mutableSetOf()) { screen ->
        when (screen) {
            ScreenType.LIVE -> manualScreen == ScreenType.LIVE && !usesVisibleLiveTimer(settings.liveIntervalMinutes)
            ScreenType.BOTH -> manualScreen != ScreenType.LIVE
            else -> manualScreen == screen || manualScreen == ScreenType.BOTH
        }
    }
}
