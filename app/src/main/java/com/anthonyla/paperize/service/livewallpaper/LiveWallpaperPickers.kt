package com.anthonyla.paperize.service.livewallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings

fun liveWallpaperPickers(context: Context): List<Intent> = listOf(
    Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
        WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
        ComponentName(context, PaperizeLiveWallpaperService::class.java)
    ),
    Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER),
    Intent(Settings.ACTION_SETTINGS)
)
