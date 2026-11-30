package com.anthonyla.paperize.data.repository

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.WallpaperEffects
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test

class SettingsRepositoryInstrumentedTest {
    @Test fun concurrentScheduleEditsReadTheLatestValueWithoutLosingSelections() = runBlocking {
        val preferences = SettingsRepositoryImpl(ApplicationProvider.getApplicationContext<Context>())
        val previousSettings = preferences.getScheduleSettings()
        try {
            val initial = ScheduleSettings(homeAlbumId = "home", homeIntervalMinutes = 30)
            preferences.updateScheduleSettings { initial }
            coroutineScope {
                repeat(20) {
                    launch {
                        preferences.updateScheduleSettings { current ->
                            current.copy(homeIntervalMinutes = current.homeIntervalMinutes + 1)
                        }
                    }
                }
                launch { preferences.updateScheduleSettings { it.withAlbumId(ScreenType.HOME, "new-home") } }
            }
            assertEquals(initial.copy(homeAlbumId = "new-home", homeIntervalMinutes = 50), preferences.getScheduleSettings())
        } finally {
            preferences.updateScheduleSettings { previousSettings }
        }
    }

    @Test fun resettingSchedulesPreservesAppearanceAndWallpaperMode() = runBlocking {
        val preferences = SettingsRepositoryImpl(ApplicationProvider.getApplicationContext<Context>())
        val previousSettings = preferences.getScheduleSettings()
        val previousMode = preferences.getWallpaperMode()
        val appearance = preferences.getAppSettingsFlow().first()
        try {
            preferences.updateWallpaperMode(WallpaperMode.LIVE)
            val effects = WallpaperEffects(
                enableBlur = true, blurPercentage = 30, enableDarken = true, darkenPercentage = 20,
                enableVignette = true, vignettePercentage = 40, enableGrayscale = true, grayscalePercentage = 50
            )
            // Each screen gets distinct effects so a cross-screen key swap cannot round-trip.
            val lockEffects = effects.copy(
                blurPercentage = 31, darkenPercentage = 21, vignettePercentage = 41, grayscalePercentage = 51,
                enableVignette = false
            )
            val liveEffects = effects.copy(
                blurPercentage = 32, darkenPercentage = 22, vignettePercentage = 42, grayscalePercentage = 52,
                enableGrayscale = false
            )
            val full = ScheduleSettings(
                enableChanger = true, separateSchedules = true, shuffleEnabled = true,
                homeEnabled = true, lockEnabled = true, homeAlbumId = "home", lockAlbumId = "lock", liveAlbumId = "live",
                homeIntervalMinutes = 25, lockIntervalMinutes = 35, liveIntervalMinutes = 45,
                scalingType = ScalingType.FIT, liveScalingType = ScalingType.NONE,
                homeScrollingEnabled = true, blurFitBackground = true, homeEffects = effects, lockEffects = lockEffects, liveEffects = liveEffects,
                liveDoubleTap = true, liveParallax = true, liveParallaxIntensity = 60, adaptiveBrightness = true
            )
            preferences.updateScheduleSettings { full }
            assertEquals(full, preferences.getScheduleSettings())
            // Every pair of live switches differs here or in full, so a swapped key fails.
            val otherSwitches = full.copy(liveDoubleTap = false, liveChangeOnScreenOff = true)
            preferences.updateScheduleSettings { otherSwitches }
            assertEquals(otherSwitches, preferences.getScheduleSettings())
            preferences.updateScheduleSettings { ScheduleSettings() }
            assertEquals(ScheduleSettings(), preferences.getScheduleSettings())
            assertEquals(appearance, preferences.getAppSettingsFlow().first())
            assertEquals(WallpaperMode.LIVE, preferences.getWallpaperMode())
        } finally {
            preferences.updateScheduleSettings { previousSettings }
            preferences.updateWallpaperMode(previousMode)
        }
    }

    @Test fun clearingAnEmptyAlbumPreservesNewSelectionsAndOtherSettings() = runBlocking {
        val preferences = SettingsRepositoryImpl(ApplicationProvider.getApplicationContext<Context>())
        val previousSettings = preferences.getScheduleSettings()
        val previousMode = preferences.getWallpaperMode()
        try {
            preferences.updateWallpaperMode(WallpaperMode.STATIC)
            val settings = ScheduleSettings(enableChanger = true, homeEnabled = true, lockEnabled = true,
                homeAlbumId = "new-home", lockAlbumId = "lock", homeIntervalMinutes = 75)
            preferences.updateScheduleSettings { settings }
            preferences.clearEmptyAlbumSelection("old-home", ScreenType.HOME)
            assertEquals(settings, preferences.getScheduleSettings())
            preferences.clearEmptyAlbumSelection("new-home", ScreenType.HOME)
            assertEquals(settings.copy(homeAlbumId = null), preferences.getScheduleSettings())
            preferences.clearEmptyAlbumSelection("lock", ScreenType.LOCK)
            assertEquals(settings.copy(homeAlbumId = null, lockAlbumId = null, enableChanger = false), preferences.getScheduleSettings())
        } finally {
            preferences.updateScheduleSettings { previousSettings }
            preferences.updateWallpaperMode(previousMode)
        }
    }

    @Test fun storeWrittenByEarlierReleasesLoadsTheSameSettings() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        withRawStore(context, {
            this[booleanPreferencesKey("enable_changer")] = true
            this[booleanPreferencesKey("separate_schedules")] = true
            this[booleanPreferencesKey("shuffle_enabled")] = true
            this[booleanPreferencesKey("home_enabled")] = true
            this[booleanPreferencesKey("lock_enabled")] = true
            this[stringPreferencesKey("home_album_id")] = "home"
            this[stringPreferencesKey("lock_album_id")] = "lock"
            this[stringPreferencesKey("live_album_id")] = "live"
            this[intPreferencesKey("home_interval_minutes")] = 25
            this[intPreferencesKey("lock_interval_minutes")] = 35
            this[intPreferencesKey("live_interval_minutes")] = 5
            this[stringPreferencesKey("home_scaling_type")] = "FIT"
            this[stringPreferencesKey("lock_scaling_type")] = "FIT"
            this[stringPreferencesKey("live_scaling_type")] = "NONE"
            this[booleanPreferencesKey("home_scrolling_enabled")] = true
            this[booleanPreferencesKey("blur_fit_background")] = true
            this[booleanPreferencesKey("adaptive_brightness")] = true
            listOf("home" to 10, "lock" to 20, "live" to 30).forEach { (screen, base) ->
                this[booleanPreferencesKey("${screen}_enable_blur")] = true
                this[intPreferencesKey("${screen}_blur")] = base + 1
                this[booleanPreferencesKey("${screen}_enable_darken")] = true
                this[intPreferencesKey("${screen}_darken")] = base + 2
                this[booleanPreferencesKey("${screen}_enable_vignette")] = screen != "lock"
                this[intPreferencesKey("${screen}_vignette")] = base + 3
                this[booleanPreferencesKey("${screen}_enable_grayscale")] = screen != "home"
                this[intPreferencesKey("${screen}_grayscale")] = base + 4
                // Releases also wrote these for home and lock; only the live ones mean anything.
                val live = screen == "live"
                this[booleanPreferencesKey("${screen}_enable_double_tap")] = live
                this[booleanPreferencesKey("${screen}_enable_change_on_screen_off")] = !live
                this[booleanPreferencesKey("${screen}_enable_parallax")] = live
                this[intPreferencesKey("${screen}_parallax_intensity")] = base + 5
            }
        }) {
            fun effects(base: Int, vignette: Boolean = true, grayscale: Boolean = true) = WallpaperEffects(
                enableBlur = true, blurPercentage = base + 1, enableDarken = true, darkenPercentage = base + 2,
                enableVignette = vignette, vignettePercentage = base + 3,
                enableGrayscale = grayscale, grayscalePercentage = base + 4
            )
            assertEquals(
                ScheduleSettings(
                    enableChanger = true, separateSchedules = true, shuffleEnabled = true,
                    homeEnabled = true, lockEnabled = true, homeAlbumId = "home", lockAlbumId = "lock", liveAlbumId = "live",
                    homeIntervalMinutes = 25, lockIntervalMinutes = 35, liveIntervalMinutes = 5,
                    scalingType = ScalingType.FIT, liveScalingType = ScalingType.NONE,
                    homeScrollingEnabled = true, blurFitBackground = true, adaptiveBrightness = true,
                    homeEffects = effects(10, grayscale = false), lockEffects = effects(20, vignette = false),
                    liveEffects = effects(30),
                    liveDoubleTap = true, liveChangeOnScreenOff = false, liveParallax = true, liveParallaxIntensity = 35
                ),
                SettingsRepositoryImpl(context).getScheduleSettings()
            )
        }
    }

    @Test fun outOfRangeStoredValuesLoadClamped() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        withRawStore(context, {
            this[intPreferencesKey("home_interval_minutes")] = 5
            this[intPreferencesKey("lock_interval_minutes")] = 0
            this[intPreferencesKey("live_interval_minutes")] = 0
            this[intPreferencesKey("home_blur")] = 150
            this[intPreferencesKey("lock_darken")] = -5
            this[intPreferencesKey("live_vignette")] = 101
            this[intPreferencesKey("live_parallax_intensity")] = 200
        }) {
            assertEquals(
                ScheduleSettings(
                    homeIntervalMinutes = 15, lockIntervalMinutes = 15, liveIntervalMinutes = 1,
                    homeEffects = WallpaperEffects(blurPercentage = 100),
                    lockEffects = WallpaperEffects(darkenPercentage = 0),
                    liveEffects = WallpaperEffects(vignettePercentage = 100),
                    liveParallaxIntensity = 100
                ),
                SettingsRepositoryImpl(context).getScheduleSettings()
            )
        }
    }

    /** Replaces the whole store with [write], runs [check], then restores what was there. */
    private suspend fun withRawStore(context: Context, write: MutablePreferences.() -> Unit, check: suspend () -> Unit) {
        val previous = context.dataStore.data.first()
        try {
            context.dataStore.edit { it.clear(); it.write() }
            check()
        } finally {
            context.dataStore.edit { it.clear(); it += previous }
        }
    }
}
