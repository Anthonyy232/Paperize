package com.anthonyla.paperize.service.worker

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.RotationScheduler
import com.anthonyla.paperize.domain.platform.ScheduleUpdate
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
        update: ScheduleUpdate = ScheduleUpdate.Edit()
    ) {
        val interval = intervalMinutes.toLong()
        val workRequest = PeriodicWorkRequestBuilder<WallpaperChangeWorker>(interval, TimeUnit.MINUTES)
            .setInputData(WallpaperChangeWorker.inputFor(screenType))
            .apply {
                // Otherwise new work runs at once; UPDATE counts this from the first enqueue, keeping a countdown
                setInitialDelay(update.initialDelayMinutes(interval), TimeUnit.MINUTES)
                // Restarts the countdown of existing work; UPDATE keeps a pending one until it runs or is replaced
                if (update is ScheduleUpdate.Edit && screenType in update.resetCountdowns) {
                    setNextScheduleTimeOverride(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(interval))
                }
            }
            .build()

        // UPDATE, not REPLACE: replaced periodic work starts a new first period.
        workManager.enqueueUniquePeriodicWork(workName(screenType), update.policy, workRequest)
    }

    override fun resetAfterManualChange(screenType: ScreenType, settings: ScheduleSettings, wallpaperMode: WallpaperMode) {
        val screens = scheduledScreensToReset(screenType, settings, wallpaperMode)
        val update = ScheduleUpdate.Edit(screens)
        screens.forEach { scheduleWallpaperChange(it, settings.intervalMinutes(it), update) }
    }

    override fun updateSchedules(
        settings: ScheduleSettings,
        mode: WallpaperMode,
        update: ScheduleUpdate
    ) {
        if (!settings.isRotating(mode)) return cancelAll()
        val targets = settings.periodicScreens(mode)
        for (screen in ScreenType.entries) {
            if (screen in targets) {
                scheduleWallpaperChange(screen, settings.intervalMinutes(screen), update)
            } else {
                workManager.cancelUniqueWork(workName(screen))
            }
        }
        scheduleDailyAlbumRefresh(update.policy)
    }

    override fun cancelAll() {
        ScreenType.entries.forEach { workManager.cancelUniqueWork(workName(it)) }
        workManager.cancelUniqueWork(WORK_NAME_REFRESH)
    }

    fun refreshAlbumsNow() {
        workManager.enqueueUniqueWork(
            WORK_NAME_FOREGROUND_REFRESH,
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AlbumRefreshWorker>().build()
        )
    }

    private fun scheduleDailyAlbumRefresh(policy: ExistingPeriodicWorkPolicy) {
        val now = ZonedDateTime.now()
        val today3am = now.toLocalDate().atTime(3, 0).atZone(now.zone)
        val next3am = if (today3am.isAfter(now)) today3am else today3am.plusDays(1)
        val workRequest = PeriodicWorkRequestBuilder<AlbumRefreshWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next3am))
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_NAME_REFRESH, policy, workRequest)
    }

    private val ScheduleUpdate.policy: ExistingPeriodicWorkPolicy
        get() = when (this) {
            ScheduleUpdate.ChangerToggled, ScheduleUpdate.Resume -> ExistingPeriodicWorkPolicy.KEEP
            is ScheduleUpdate.Edit -> ExistingPeriodicWorkPolicy.UPDATE
        }

    private fun workName(screenType: ScreenType): String = when (screenType) {
        ScreenType.HOME -> WORK_NAME_HOME
        ScreenType.LOCK -> WORK_NAME_LOCK
        ScreenType.BOTH -> WORK_NAME_BOTH
        ScreenType.LIVE -> WORK_NAME_LIVE
    }
}

internal fun ScheduleUpdate.initialDelayMinutes(interval: Long): Long = if (this == ScheduleUpdate.ChangerToggled) 0 else interval

internal fun ScheduleSettings.periodicScreens(mode: WallpaperMode): Set<ScreenType> =
    if (!enableChanger || visibleLiveInterval(mode) != null) emptySet() else activeScreens(mode)

internal fun scheduledScreensToReset(
    manualScreen: ScreenType,
    settings: ScheduleSettings,
    wallpaperMode: WallpaperMode
): Set<ScreenType> {
    return settings.periodicScreens(wallpaperMode).filterTo(mutableSetOf()) { screen ->
        when (screen) {
            ScreenType.LIVE -> manualScreen == ScreenType.LIVE
            ScreenType.BOTH -> manualScreen != ScreenType.LIVE
            else -> manualScreen == screen || manualScreen == ScreenType.BOTH
        }
    }
}
