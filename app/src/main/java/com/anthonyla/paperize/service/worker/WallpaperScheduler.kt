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
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.usesVisibleLiveTimer
import com.anthonyla.paperize.domain.platform.RotationScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val WORK_NAME_HOME = "wallpaper_change_home"
internal const val WORK_NAME_LOCK = "wallpaper_change_lock"
internal const val WORK_NAME_BOTH = "wallpaper_change_both"
internal const val WORK_NAME_LIVE = "wallpaper_change_live"
internal const val WORK_NAME_REFRESH = "album_refresh"
private const val WORK_NAME_FOREGROUND_REFRESH = "album_refresh_on_foreground"

@Singleton
class WallpaperScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context
) : RotationScheduler {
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
                // Otherwise new work runs at once; UPDATE counts this from the first enqueue, keeping a countdown
                if (!runNewJobNow) setInitialDelay(interval, TimeUnit.MINUTES)
                // Restarts the countdown of existing work; UPDATE keeps a pending one until it runs or is replaced
                if (resetInterval) {
                    setNextScheduleTimeOverride(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(interval))
                }
            }
            .build()

        // UPDATE, not REPLACE: replaced periodic work starts a new first period.
        workManager.enqueueUniquePeriodicWork(workName(screenType), policy(onlyIfNotScheduled), workRequest)
    }

    override fun resetAfterManualChange(screenType: ScreenType, settings: ScheduleSettings, wallpaperMode: WallpaperMode) {
        scheduledScreensToReset(screenType, settings, wallpaperMode).forEach { scheduledScreen ->
            scheduleWallpaperChange(scheduledScreen, settings.intervalMinutes(scheduledScreen), resetInterval = true)
        }
    }

    override fun updateSchedules(
        settings: ScheduleSettings,
        mode: WallpaperMode,
        onlyIfNotScheduled: Boolean,
        runNewJobsNow: Boolean,
        resetCountdowns: Set<ScreenType>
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

    override fun cancelAll() {
        ScreenType.entries.forEach { workManager.cancelUniqueWork(workName(it)) }
        workManager.cancelUniqueWork(WORK_NAME_REFRESH)
    }

    /** KEEP: rapid returns to the app share one scan. */
    fun refreshAlbumsNow() {
        workManager.enqueueUniqueWork(
            WORK_NAME_FOREGROUND_REFRESH,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AlbumRefreshWorker>().build()
        )
    }

    private fun scheduleDailyAlbumRefresh(onlyIfNotScheduled: Boolean) {
        val now = ZonedDateTime.now()
        val today3am = now.toLocalDate().atTime(3, 0).atZone(now.zone)
        val next3am = if (today3am.isAfter(now)) today3am else today3am.plusDays(1)
        val workRequest = PeriodicWorkRequestBuilder<AlbumRefreshWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next3am))
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_NAME_REFRESH, policy(onlyIfNotScheduled), workRequest)
    }

    private fun policy(onlyIfNotScheduled: Boolean) =
        if (onlyIfNotScheduled) ExistingPeriodicWorkPolicy.KEEP else ExistingPeriodicWorkPolicy.UPDATE

    private fun workName(screenType: ScreenType): String = when (screenType) {
        ScreenType.HOME -> WORK_NAME_HOME
        ScreenType.LOCK -> WORK_NAME_LOCK
        ScreenType.BOTH -> WORK_NAME_BOTH
        ScreenType.LIVE -> WORK_NAME_LIVE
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
