package com.anthonyla.paperize.domain.platform

import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.WallpaperFrame

interface WallpaperActions {
    fun change(screen: ScreenType? = null)

    fun apply(wallpaperId: String, screen: ScreenType, startSequenceHere: Boolean, frame: WallpaperFrame?)

    fun reapplyEffects(screen: ScreenType)

    fun reloadLiveWallpaper()

    fun isLiveWallpaperActive(): Boolean
}
