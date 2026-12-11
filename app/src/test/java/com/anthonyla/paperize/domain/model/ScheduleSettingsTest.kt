package com.anthonyla.paperize.domain.model

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleSettingsTest {
    @Test
    fun `validation applies distinct static and live minimums and validates all screens`() {
        val effects = WallpaperEffects(
            darkenPercentage = 150, blurPercentage = -10, vignettePercentage = 101, grayscalePercentage = 101
        )
        val settings = ScheduleSettings(
            homeIntervalMinutes = 5,
            lockIntervalMinutes = 5,
            liveIntervalMinutes = 0,
            homeEffects = effects,
            lockEffects = effects,
            liveEffects = effects,
            liveParallaxIntensity = 101
        )
        val validEffects = effects.copy(
            darkenPercentage = 100, blurPercentage = 0, vignettePercentage = 100, grayscalePercentage = 100
        )
        assertEquals(
            settings.copy(
                homeIntervalMinutes = 15,
                lockIntervalMinutes = 15,
                liveIntervalMinutes = 1,
                homeEffects = validEffects,
                lockEffects = validEffects,
                liveEffects = validEffects,
                liveParallaxIntensity = 100
            ),
            settings.validate()
        )
    }

    @Test
    fun `every enabled screen with an album rotates`() {
        val bothScreens = ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true)
        listOf(
            bothScreens.copy(homeAlbumId = "a") to setOf(ScreenType.HOME),
            bothScreens.copy(lockAlbumId = "a") to setOf(ScreenType.LOCK),
            bothScreens.copy(homeAlbumId = "a", lockAlbumId = "b") to setOf(ScreenType.HOME, ScreenType.LOCK),
            bothScreens.copy(homeAlbumId = "a", lockAlbumId = "a") to setOf(ScreenType.BOTH),
            bothScreens to emptySet(),
            bothScreens.copy(homeEnabled = false, homeAlbumId = "a") to emptySet()
        ).forEach { (settings, screens) ->
            assertEquals(screens, settings.activeScreens(WallpaperMode.STATIC))
            assertEquals("$settings", screens.isNotEmpty(), settings.isRotating(WallpaperMode.STATIC))
            assertFalse(settings.copy(enableChanger = false).isRotating(WallpaperMode.STATIC))
        }
    }

    @Test
    fun `only rotation the live engine can't time while visible runs in the background`() {
        val static = ScheduleSettings(enableChanger = true, homeEnabled = true, homeAlbumId = "a")
        val live = ScheduleSettings(enableChanger = true, liveAlbumId = "a")
        assertTrue(static.runsInBackground(WallpaperMode.STATIC))
        assertFalse(static.copy(enableChanger = false).runsInBackground(WallpaperMode.STATIC))
        assertFalse(live.copy(liveIntervalMinutes = MIN_INTERVAL_MINUTES - 1).runsInBackground(WallpaperMode.LIVE))
        assertTrue(live.copy(liveIntervalMinutes = MIN_INTERVAL_MINUTES).runsInBackground(WallpaperMode.LIVE))
    }

    @Test
    fun `lock uses its own interval only beside home on separate schedules`() {
        val separate = ScheduleSettings(
            homeEnabled = true, lockEnabled = true, separateSchedules = true,
            homeIntervalMinutes = 30, lockIntervalMinutes = 90
        )
        assertEquals(90, separate.intervalMinutes(ScreenType.LOCK))
        assertEquals(30, separate.copy(separateSchedules = false).intervalMinutes(ScreenType.LOCK))
        assertEquals(30, separate.copy(homeEnabled = false).intervalMinutes(ScreenType.LOCK))
        assertEquals(30, separate.copy(lockEnabled = false).intervalMinutes(ScreenType.LOCK))
    }
}
