package com.anthonyla.paperize.service.tile

import android.service.quicksettings.Tile
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.platform.WallpaperActions
import com.anthonyla.paperize.domain.repository.SettingsRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RotationTileServiceTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `tile follows in-app changes and requires an active live wallpaper`() = runTest {
        val schedule = MutableStateFlow(ScheduleSettings())
        val mode = MutableStateFlow(WallpaperMode.STATIC)
        val settings = mockk<SettingsRepository>()
        every { settings.getScheduleSettingsFlow() } returns schedule
        every { settings.getWallpaperModeFlow() } returns mode
        val actions = mockk<WallpaperActions>()
        every { actions.isLiveWallpaperActive() } returns false
        val states = mutableListOf<Int>()
        backgroundScope.launch { settings.rotationTileStates(actions).toList(states) }
        runCurrent()
        schedule.value = ScheduleSettings(homeEnabled = true, homeAlbumId = "a", liveAlbumId = "a")
        runCurrent()
        schedule.value = schedule.value.copy(enableChanger = true)
        runCurrent()
        mode.value = WallpaperMode.LIVE
        runCurrent()
        assertEquals(
            listOf(Tile.STATE_UNAVAILABLE, Tile.STATE_INACTIVE, Tile.STATE_ACTIVE, Tile.STATE_UNAVAILABLE),
            states,
        )
    }
}
