package com.anthonyla.paperize.data.repository

import android.content.Context
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.data.settingsStore
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.withRawStore
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val preferences = SettingsRepositoryImpl(context.settingsStore)

    @Test
    fun concurrentScheduleEditsReadTheLatestValueWithoutLosingSelections() = runBlocking {
        withRawStore(context) {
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
            assertEquals(
                initial.copy(homeAlbumId = "new-home", homeIntervalMinutes = 50),
                preferences.getScheduleSettings(),
            )
        }
    }

    @Test
    fun resettingTheScheduleForAModeRestoresDefaultsAndPreservesAppearance() = runBlocking {
        withRawStore(context) {
            preferences.updateDarkMode(true)
            val appearance = preferences.getAppSettingsFlow().first()
            val effects =
                WallpaperEffects(
                    enableBlur = true,
                    blurPercentage = 30,
                    enableDarken = true,
                    darkenPercentage = 20,
                    enableVignette = true,
                    vignettePercentage = 40,
                    enableGrayscale = true,
                    grayscalePercentage = 50,
                )
            val lockEffects =
                effects.copy(
                    blurPercentage = 31,
                    darkenPercentage = 21,
                    vignettePercentage = 41,
                    grayscalePercentage = 51,
                    enableVignette = false,
                )
            val liveEffects =
                effects.copy(
                    blurPercentage = 32,
                    darkenPercentage = 22,
                    vignettePercentage = 42,
                    grayscalePercentage = 52,
                    enableGrayscale = false,
                )
            val full =
                ScheduleSettings(
                    enableChanger = true,
                    separateSchedules = true,
                    shuffleEnabled = true,
                    rotationOrder = SortOption.NAME_DESC,
                    homeEnabled = true,
                    lockEnabled = true,
                    homeAlbumId = "home",
                    lockAlbumId = "lock",
                    liveAlbumId = "live",
                    homeIntervalMinutes = 25,
                    lockIntervalMinutes = 35,
                    liveIntervalMinutes = 45,
                    scalingType = ScalingType.FIT,
                    liveScalingType = ScalingType.NONE,
                    homeScrollingEnabled = true,
                    blurFitBackground = true,
                    homeEffects = effects,
                    lockEffects = lockEffects,
                    liveEffects = liveEffects,
                    liveDoubleTap = true,
                    liveParallax = true,
                    liveParallaxIntensity = 60,
                    adaptiveBrightness = true,
                )
            preferences.updateScheduleSettings { full }
            assertEquals(full, preferences.getScheduleSettings())
            val otherSwitches = full.copy(liveDoubleTap = false, liveChangeOnScreenOff = true)
            preferences.updateScheduleSettings { otherSwitches }
            assertEquals(otherSwitches, preferences.getScheduleSettings())
            preferences.resetScheduleForMode(WallpaperMode.LIVE)
            assertEquals(ScheduleSettings(), preferences.getScheduleSettings())
            assertEquals(appearance, preferences.getAppSettingsFlow().first())
            assertEquals(WallpaperMode.LIVE, preferences.getWallpaperMode())
        }
    }

    @Test
    fun freshSettingsStartOnboardingAndSaveCompletionInTheV5Store() = runBlocking {
        withRawStore(context) {
            assertTrue(preferences.getAppSettingsFlow().first().firstLaunch)
            assertEquals(WallpaperMode.STATIC, preferences.getWallpaperMode())
            val schedule = preferences.getScheduleSettings()
            assertFalse(schedule.enableChanger)
            for (mode in WallpaperMode.entries) assertTrue(schedule.activeScreens(mode).isEmpty())

            preferences.completeFirstLaunch()
            val settings = preferences.getAppSettingsFlow().first()
            assertFalse(settings.firstLaunch)
            assertEquals(BuildConfig.VERSION_CODE, settings.lastSeenVersionCode)
            assertTrue(context.preferencesDataStoreFile("paperize_v5").isFile)
        }
    }

    @Test
    fun storedValuesLoadValidated() = runBlocking {
        withRawStore(
            context,
            {
                this[intPreferencesKey("home_interval_minutes")] = 5
            },
        ) {
            assertEquals(15, preferences.getScheduleSettings().homeIntervalMinutes)
        }
    }
}
