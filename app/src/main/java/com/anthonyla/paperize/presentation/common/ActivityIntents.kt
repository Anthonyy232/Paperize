package com.anthonyla.paperize.presentation.common

import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.anthonyla.paperize.service.livewallpaper.PaperizeLiveWallpaperService

internal fun Context.startFirstAvailable(vararg intents: Intent) {
    for (intent in intents) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            continue
        }
    }
}

internal fun Context.openLiveWallpaperPicker() {
    startFirstAvailable(
        Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(this, PaperizeLiveWallpaperService::class.java)
        ),
        Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER),
        Intent(Settings.ACTION_SETTINGS)
    )
}
