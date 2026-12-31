package com.anthonyla.paperize.domain.model

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ScheduleSettingsTest {
    @Test
    fun visibleTimerRequiresActiveLiveRotationBelowThePeriodicMinimum() {
        val settings = ScheduleSettings(enableChanger = true, liveAlbumId = "a", liveIntervalMinutes = 14)
        assertEquals(14, settings.visibleLiveInterval(WallpaperMode.LIVE))
        assertEquals(null, settings.copy(liveIntervalMinutes = 15).visibleLiveInterval(WallpaperMode.LIVE))
        assertEquals(null, settings.copy(enableChanger = false).visibleLiveInterval(WallpaperMode.LIVE))
        assertEquals(null, settings.copy(liveAlbumId = null).visibleLiveInterval(WallpaperMode.LIVE))
        assertEquals(null, settings.visibleLiveInterval(WallpaperMode.STATIC))
    }

    @Test
    fun `validation applies distinct static and live minimums and validates all screens`() {
        val effects =
            WallpaperEffects(
                darkenPercentage = 150,
                blurPercentage = -10,
                vignettePercentage = 101,
                grayscalePercentage = 101,
            )
        val settings =
            ScheduleSettings(
                homeIntervalMinutes = 5,
                lockIntervalMinutes = 5,
                liveIntervalMinutes = 0,
                homeEffects = effects,
                lockEffects = effects,
                liveEffects = effects,
                liveParallaxIntensity = 101,
            )
        val validEffects =
            effects.copy(
                darkenPercentage = 100,
                blurPercentage = 0,
                vignettePercentage = 100,
                grayscalePercentage = 100,
            )
        assertEquals(
            settings.copy(
                homeIntervalMinutes = 15,
                lockIntervalMinutes = 15,
                liveIntervalMinutes = 1,
                homeEffects = validEffects,
                lockEffects = validEffects,
                liveEffects = validEffects,
                liveParallaxIntensity = 100,
            ),
            settings.validate(),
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
                bothScreens.copy(homeEnabled = false, homeAlbumId = "a") to emptySet(),
            )
            .forEach { (settings, screens) ->
                assertEquals(screens, settings.activeScreens(WallpaperMode.STATIC))
                assertEquals("$settings", screens.isNotEmpty(), settings.isRotating(WallpaperMode.STATIC))
                assertFalse(settings.copy(enableChanger = false).isRotating(WallpaperMode.STATIC))
            }
    }

    @Test
    fun `lock uses its own interval only beside home on separate schedules`() {
        val separate =
            ScheduleSettings(
                homeEnabled = true,
                lockEnabled = true,
                separateSchedules = true,
                homeIntervalMinutes = 30,
                lockIntervalMinutes = 90,
            )
        assertEquals(90, separate.intervalMinutes(ScreenType.LOCK))
        assertEquals(30, separate.copy(separateSchedules = false).intervalMinutes(ScreenType.LOCK))
        assertEquals(30, separate.copy(homeEnabled = false).intervalMinutes(ScreenType.LOCK))
        assertEquals(30, separate.copy(lockEnabled = false).intervalMinutes(ScreenType.LOCK))
    }
}
