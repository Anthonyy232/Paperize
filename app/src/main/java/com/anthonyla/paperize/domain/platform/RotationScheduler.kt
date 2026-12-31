package com.anthonyla.paperize.domain.platform

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings

sealed interface ScheduleUpdate {
    data object ChangerToggled : ScheduleUpdate

    data object Resume : ScheduleUpdate

    data class Edit(val resetCountdowns: Set<ScreenType> = emptySet()) : ScheduleUpdate
}

interface RotationScheduler {
    fun updateSchedules(
        settings: ScheduleSettings,
        mode: WallpaperMode,
        update: ScheduleUpdate = ScheduleUpdate.Edit(),
    )

    fun resetAfterManualChange(screenType: ScreenType, settings: ScheduleSettings, wallpaperMode: WallpaperMode)

    fun cancelAll()
}
