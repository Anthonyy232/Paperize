package com.anthonyla.paperize.domain.repository

import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.model.ScheduleSettings
import kotlinx.coroutines.flow.Flow

interface SettingsRepository {
    fun getAppSettingsFlow(): Flow<AppSettings>

    suspend fun getWallpaperMode(): WallpaperMode

    fun getWallpaperModeFlow(): Flow<WallpaperMode>

    suspend fun resetScheduleForMode(mode: WallpaperMode)

    suspend fun getScheduleSettings(): ScheduleSettings

    fun getScheduleSettingsFlow(): Flow<ScheduleSettings>

    suspend fun updateScheduleSettings(transform: (ScheduleSettings) -> ScheduleSettings): ScheduleSettings

    suspend fun clearAllSettings()

    suspend fun updateDarkMode(enabled: Boolean)

    suspend fun updateDynamicTheming(enabled: Boolean)

    suspend fun updateAnimate(enabled: Boolean)

    suspend fun completeFirstLaunch()

    suspend fun markReleaseSeen()
}
