package com.anthonyla.paperize.core.constants

object Constants {
    const val DATABASE_NAME = "paperize_database"

    const val PREFERENCES_NAME = "paperize_preferences"

    const val NOTIFICATION_CHANNEL_ID = "paperize_channel"
    const val NOTIFICATION_ID = 1

    const val WORK_NAME_HOME = "wallpaper_change_home"
    const val WORK_NAME_LOCK = "wallpaper_change_lock"
    const val WORK_NAME_BOTH = "wallpaper_change_both"
    const val WORK_NAME_LIVE = "wallpaper_change_live"
    const val WORK_NAME_REFRESH = "album_refresh"

    const val EXTRA_SCREEN_TYPE = "screen_type"

    const val DEFAULT_PARALLAX_INTENSITY = 50
    const val MIN_EFFECT_PERCENTAGE = 0
    const val MAX_EFFECT_PERCENTAGE = 100
    const val SLIDER_EFFECT_STEPS = MAX_EFFECT_PERCENTAGE - MIN_EFFECT_PERCENTAGE - 1

    const val MIN_LIVE_INTERVAL_MINUTES = 1
    const val MIN_INTERVAL_MINUTES = 15
    const val DEFAULT_INTERVAL_MINUTES = 60

    const val DEBOUNCE_DELAY_MS = 500L
    const val GRID_THUMBNAIL_WIDTH = 300
    const val GRID_THUMBNAIL_HEIGHT = 500
    const val LIST_THUMBNAIL_SIZE = 150

    const val MAX_BLUR_RADIUS = 25.0f

    // ITU-R BT.709
    const val LUMINANCE_RED = 0.2126
    const val LUMINANCE_GREEN = 0.7152
    const val LUMINANCE_BLUE = 0.0722

    const val CROSSFADE_DURATION_MS = 750f

    const val MAX_WALLPAPER_LOAD_RETRIES = 10
}
