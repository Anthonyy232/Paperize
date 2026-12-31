package com.anthonyla.paperize.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.anthonyla.paperize.BuildConfig
import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.core.WallpaperMode
import com.anthonyla.paperize.domain.model.AppSettings
import com.anthonyla.paperize.domain.model.DarkMode
import com.anthonyla.paperize.domain.model.ScheduleSettings
import com.anthonyla.paperize.domain.model.SortOption
import com.anthonyla.paperize.domain.model.WallpaperEffects
import com.anthonyla.paperize.domain.repository.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val DARK_MODE = booleanPreferencesKey("dark_mode")

internal fun darkModeFromStored(stored: Boolean?): DarkMode =
    when (stored) {
        null -> DarkMode.FOLLOW_SYSTEM
        true -> DarkMode.DARK
        false -> DarkMode.LIGHT
    }

private val DYNAMIC_THEMING = booleanPreferencesKey("dynamic_theming")
private val ANIMATE = booleanPreferencesKey("animate")
private val FIRST_LAUNCH = booleanPreferencesKey("first_launch")
private val LAST_SEEN_VERSION = intPreferencesKey("last_seen_version")
private val WALLPAPER_MODE = stringPreferencesKey("wallpaper_mode")
private val ENABLE_CHANGER = booleanPreferencesKey("enable_changer")
private val SEPARATE_SCHEDULES = booleanPreferencesKey("separate_schedules")
private val ROTATION_ORDER = stringPreferencesKey("rotation_order")
private val SHUFFLE_ENABLED = booleanPreferencesKey("shuffle_enabled")
private val HOME_ENABLED = booleanPreferencesKey("home_enabled")
private val LOCK_ENABLED = booleanPreferencesKey("lock_enabled")
private val HOME_ALBUM_ID = stringPreferencesKey("home_album_id")
private val LOCK_ALBUM_ID = stringPreferencesKey("lock_album_id")
private val LIVE_ALBUM_ID = stringPreferencesKey("live_album_id")
private val HOME_INTERVAL_MINUTES = intPreferencesKey("home_interval_minutes")
private val LOCK_INTERVAL_MINUTES = intPreferencesKey("lock_interval_minutes")
private val LIVE_INTERVAL_MINUTES = intPreferencesKey("live_interval_minutes")
private val STATIC_SCALING_TYPE = stringPreferencesKey("static_scaling_type")
private val LIVE_SCALING_TYPE = stringPreferencesKey("live_scaling_type")
private val HOME_SCROLLING_ENABLED = booleanPreferencesKey("home_scrolling_enabled")
private val BLUR_FIT_BACKGROUND = booleanPreferencesKey("blur_fit_background")
private val ADAPTIVE_BRIGHTNESS = booleanPreferencesKey("adaptive_brightness")
private val LIVE_DOUBLE_TAP = booleanPreferencesKey("live_enable_double_tap")
private val LIVE_CHANGE_ON_SCREEN_OFF = booleanPreferencesKey("live_enable_change_on_screen_off")
private val LIVE_PARALLAX = booleanPreferencesKey("live_enable_parallax")
private val LIVE_PARALLAX_INTENSITY = intPreferencesKey("live_parallax_intensity")

private class EffectKeys(screen: String) {
    val enableBlur = booleanPreferencesKey("${screen}_enable_blur")
    val blur = intPreferencesKey("${screen}_blur")
    val enableDarken = booleanPreferencesKey("${screen}_enable_darken")
    val darken = intPreferencesKey("${screen}_darken")
    val enableVignette = booleanPreferencesKey("${screen}_enable_vignette")
    val vignette = intPreferencesKey("${screen}_vignette")
    val enableGrayscale = booleanPreferencesKey("${screen}_enable_grayscale")
    val grayscale = intPreferencesKey("${screen}_grayscale")
}

private val HOME_EFFECTS = EffectKeys("home")
private val LOCK_EFFECTS = EffectKeys("lock")
private val LIVE_EFFECTS = EffectKeys("live")

@Singleton
class SettingsRepositoryImpl @Inject constructor(private val dataStore: DataStore<Preferences>) : SettingsRepository {
    override fun getAppSettingsFlow(): Flow<AppSettings> =
        dataStore.data
            .map { prefs ->
                val defaults = AppSettings()
                AppSettings(
                    darkMode = darkModeFromStored(prefs[DARK_MODE]),
                    dynamicTheming = prefs[DYNAMIC_THEMING] ?: defaults.dynamicTheming,
                    animate = prefs[ANIMATE] ?: defaults.animate,
                    firstLaunch = prefs[FIRST_LAUNCH] ?: defaults.firstLaunch,
                    lastSeenVersionCode = prefs[LAST_SEEN_VERSION] ?: defaults.lastSeenVersionCode,
                )
            }
            .distinctUntilChanged()

    override suspend fun getWallpaperMode(): WallpaperMode = getWallpaperModeFlow().first()

    override fun getWallpaperModeFlow(): Flow<WallpaperMode> =
        dataStore.data.map { WallpaperMode.fromString(it[WALLPAPER_MODE]) }.distinctUntilChanged()

    override suspend fun resetScheduleForMode(mode: WallpaperMode) {
        dataStore.edit { prefs ->
            prefs.writeScheduleSettings(ScheduleSettings())
            prefs[WALLPAPER_MODE] = mode.name
        }
    }

    override suspend fun getScheduleSettings(): ScheduleSettings = getScheduleSettingsFlow().first()

    override fun getScheduleSettingsFlow(): Flow<ScheduleSettings> =
        dataStore.data.map(::scheduleSettings).distinctUntilChanged()

    override suspend fun updateScheduleSettings(transform: (ScheduleSettings) -> ScheduleSettings): ScheduleSettings {
        val updated = dataStore.edit { prefs ->
            prefs.writeScheduleSettings(transform(scheduleSettings(prefs)))
        }
        return scheduleSettings(updated)
    }

    override suspend fun clearAllSettings() {
        dataStore.edit { it.clear() }
    }

    override suspend fun updateDarkMode(enabled: Boolean) {
        dataStore.edit { it[DARK_MODE] = enabled }
    }

    override suspend fun updateDynamicTheming(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_THEMING] = enabled }
    }

    override suspend fun updateAnimate(enabled: Boolean) {
        dataStore.edit { it[ANIMATE] = enabled }
    }

    override suspend fun completeFirstLaunch() {
        dataStore.edit {
            it[FIRST_LAUNCH] = false
            it[LAST_SEEN_VERSION] = BuildConfig.VERSION_CODE
        }
    }

    override suspend fun markReleaseSeen() {
        dataStore.edit { it[LAST_SEEN_VERSION] = BuildConfig.VERSION_CODE }
    }

    private fun MutablePreferences.writeScheduleSettings(settings: ScheduleSettings) {
        this[ENABLE_CHANGER] = settings.enableChanger
        this[SEPARATE_SCHEDULES] = settings.separateSchedules
        setOrRemove(ROTATION_ORDER, settings.rotationOrder?.name)
        this[SHUFFLE_ENABLED] = settings.shuffleEnabled
        this[HOME_ENABLED] = settings.homeEnabled
        this[LOCK_ENABLED] = settings.lockEnabled
        setOrRemove(HOME_ALBUM_ID, settings.homeAlbumId)
        setOrRemove(LOCK_ALBUM_ID, settings.lockAlbumId)
        setOrRemove(LIVE_ALBUM_ID, settings.liveAlbumId)
        this[HOME_INTERVAL_MINUTES] = settings.homeIntervalMinutes
        this[LOCK_INTERVAL_MINUTES] = settings.lockIntervalMinutes
        this[LIVE_INTERVAL_MINUTES] = settings.liveIntervalMinutes
        this[STATIC_SCALING_TYPE] = settings.scalingType.name
        this[LIVE_SCALING_TYPE] = settings.liveScalingType.name
        this[HOME_SCROLLING_ENABLED] = settings.homeScrollingEnabled
        this[BLUR_FIT_BACKGROUND] = settings.blurFitBackground
        writeEffects(HOME_EFFECTS, settings.homeEffects)
        writeEffects(LOCK_EFFECTS, settings.lockEffects)
        writeEffects(LIVE_EFFECTS, settings.liveEffects)
        this[LIVE_DOUBLE_TAP] = settings.liveDoubleTap
        this[LIVE_CHANGE_ON_SCREEN_OFF] = settings.liveChangeOnScreenOff
        this[LIVE_PARALLAX] = settings.liveParallax
        this[LIVE_PARALLAX_INTENSITY] = settings.liveParallaxIntensity
        this[ADAPTIVE_BRIGHTNESS] = settings.adaptiveBrightness
    }

    private fun scheduleSettings(prefs: Preferences): ScheduleSettings {
        val defaults = ScheduleSettings()
        return ScheduleSettings(
                enableChanger = prefs[ENABLE_CHANGER] ?: defaults.enableChanger,
                separateSchedules = prefs[SEPARATE_SCHEDULES] ?: defaults.separateSchedules,
                rotationOrder = prefs[ROTATION_ORDER]?.let { name -> SortOption.entries.find { it.name == name } },
                shuffleEnabled = prefs[SHUFFLE_ENABLED] ?: defaults.shuffleEnabled,
                homeEnabled = prefs[HOME_ENABLED] ?: defaults.homeEnabled,
                lockEnabled = prefs[LOCK_ENABLED] ?: defaults.lockEnabled,
                homeAlbumId = prefs[HOME_ALBUM_ID],
                lockAlbumId = prefs[LOCK_ALBUM_ID],
                liveAlbumId = prefs[LIVE_ALBUM_ID],
                homeIntervalMinutes = prefs[HOME_INTERVAL_MINUTES] ?: defaults.homeIntervalMinutes,
                lockIntervalMinutes = prefs[LOCK_INTERVAL_MINUTES] ?: defaults.lockIntervalMinutes,
                liveIntervalMinutes = prefs[LIVE_INTERVAL_MINUTES] ?: defaults.liveIntervalMinutes,
                scalingType = ScalingType.fromString(prefs[STATIC_SCALING_TYPE]),
                liveScalingType = ScalingType.fromString(prefs[LIVE_SCALING_TYPE]),
                homeScrollingEnabled = prefs[HOME_SCROLLING_ENABLED] ?: defaults.homeScrollingEnabled,
                blurFitBackground = prefs[BLUR_FIT_BACKGROUND] ?: defaults.blurFitBackground,
                homeEffects = prefs.readEffects(HOME_EFFECTS),
                lockEffects = prefs.readEffects(LOCK_EFFECTS),
                liveEffects = prefs.readEffects(LIVE_EFFECTS),
                liveDoubleTap = prefs[LIVE_DOUBLE_TAP] ?: defaults.liveDoubleTap,
                liveChangeOnScreenOff = prefs[LIVE_CHANGE_ON_SCREEN_OFF] ?: defaults.liveChangeOnScreenOff,
                liveParallax = prefs[LIVE_PARALLAX] ?: defaults.liveParallax,
                liveParallaxIntensity = prefs[LIVE_PARALLAX_INTENSITY] ?: defaults.liveParallaxIntensity,
                adaptiveBrightness = prefs[ADAPTIVE_BRIGHTNESS] ?: defaults.adaptiveBrightness,
            )
            .validate()
    }

    private fun Preferences.readEffects(keys: EffectKeys): WallpaperEffects {
        val defaults = WallpaperEffects()
        return WallpaperEffects(
            enableBlur = this[keys.enableBlur] ?: defaults.enableBlur,
            blurPercentage = this[keys.blur] ?: defaults.blurPercentage,
            enableDarken = this[keys.enableDarken] ?: defaults.enableDarken,
            darkenPercentage = this[keys.darken] ?: defaults.darkenPercentage,
            enableVignette = this[keys.enableVignette] ?: defaults.enableVignette,
            vignettePercentage = this[keys.vignette] ?: defaults.vignettePercentage,
            enableGrayscale = this[keys.enableGrayscale] ?: defaults.enableGrayscale,
            grayscalePercentage = this[keys.grayscale] ?: defaults.grayscalePercentage,
        )
    }

    private fun MutablePreferences.writeEffects(keys: EffectKeys, effects: WallpaperEffects) {
        this[keys.enableBlur] = effects.enableBlur
        this[keys.blur] = effects.blurPercentage
        this[keys.enableDarken] = effects.enableDarken
        this[keys.darken] = effects.darkenPercentage
        this[keys.enableVignette] = effects.enableVignette
        this[keys.vignette] = effects.vignettePercentage
        this[keys.enableGrayscale] = effects.enableGrayscale
        this[keys.grayscale] = effects.grayscalePercentage
    }

    private fun MutablePreferences.setOrRemove(key: Preferences.Key<String>, value: String?) {
        if (value != null) this[key] = value else remove(key)
    }
}
