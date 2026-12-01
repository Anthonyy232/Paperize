package com.anthonyla.paperize.domain.model

import com.anthonyla.paperize.core.ScalingType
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
    fun `visible live timer is used only below WorkManager minimum`() {
        assertFalse(usesVisibleLiveTimer(0))
        assertTrue(usesVisibleLiveTimer(1))
        assertTrue(usesVisibleLiveTimer(14))
        assertFalse(usesVisibleLiveTimer(15))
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

    @Test
    fun `schedule edits require rescheduling without reapplying display effects`() {
        val current = ScheduleSettings()
        listOf(
            current.copy(enableChanger = true),
            current.copy(homeAlbumId = "home"),
            current.copy(lockAlbumId = "lock"),
            current.copy(liveAlbumId = "live"),
            current.copy(homeEnabled = true),
            current.copy(lockEnabled = true),
            current.copy(homeIntervalMinutes = 120),
            current.copy(lockIntervalMinutes = 120),
            current.copy(liveIntervalMinutes = 120),
            current.copy(separateSchedules = true)
        ).forEach { edited ->
            assertTrue("Scheduling: $edited", current.hasSchedulingChanges(edited))
            assertFalse("Display: $edited", current.hasDisplayChanges(edited))
        }
    }

    @Test
    fun `display edits require reapplication without resetting schedules`() {
        val current = ScheduleSettings()
        val effects = WallpaperEffects(enableBlur = true)
        listOf(
            current.copy(scalingType = ScalingType.FIT),
            current.copy(homeScrollingEnabled = true),
            current.copy(blurFitBackground = true),
            current.copy(homeEffects = effects),
            current.copy(lockEffects = effects),
            current.copy(adaptiveBrightness = true)
        ).forEach { edited ->
            assertTrue("Display: $edited", current.hasDisplayChanges(edited))
            assertFalse("Scheduling: $edited", current.hasSchedulingChanges(edited))
        }
        assertFalse(current.hasSchedulingChanges(current))
        assertFalse(current.hasDisplayChanges(current))
    }
}
