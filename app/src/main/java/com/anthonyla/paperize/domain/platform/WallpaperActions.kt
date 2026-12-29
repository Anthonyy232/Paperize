package com.anthonyla.paperize.domain.platform

import com.anthonyla.paperize.core.ScreenType

interface WallpaperActions {
    fun change(screen: ScreenType? = null)

    fun apply(wallpaperId: String, screen: ScreenType, startSequenceHere: Boolean, horizontalBias: Float?)

    fun reapplyEffects(screen: ScreenType)

    fun reloadLiveWallpaper()

    fun isLiveWallpaperActive(): Boolean
}
