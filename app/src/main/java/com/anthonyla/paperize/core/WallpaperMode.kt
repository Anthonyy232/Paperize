package com.anthonyla.paperize.core

/** [STATIC] through WallpaperManager.setBitmap, [LIVE] through the app's WallpaperService. */
enum class WallpaperMode {
    STATIC,
    LIVE;

    companion object {
        fun fromString(value: String?): WallpaperMode {
            return entries.find { it.name.equals(value, ignoreCase = true) } ?: STATIC
        }
    }
}
