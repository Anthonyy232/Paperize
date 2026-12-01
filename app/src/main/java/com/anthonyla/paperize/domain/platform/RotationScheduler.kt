package com.anthonyla.paperize.domain.platform

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings

interface RotationScheduler {
    fun updateSchedules(
        settings: ScheduleSettings,
        mode: WallpaperMode,
        onlyIfNotScheduled: Boolean = false,
        runNewJobsNow: Boolean = false,
        resetCountdowns: Set<ScreenType> = emptySet()
    )

    fun resetAfterManualChange(screenType: ScreenType, settings: ScheduleSettings, wallpaperMode: WallpaperMode)

    fun cancelAll()
}
