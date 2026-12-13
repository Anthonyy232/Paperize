package com.anthonyla.paperize.domain.platform

import com.anthonyla.paperize.core.ScreenType

interface WallpaperActions {
    fun change(screen: ScreenType? = null)

    fun apply(wallpaperId: String, screen: ScreenType, startSequenceHere: Boolean)

    fun reapplyEffects(screen: ScreenType)

    fun isLiveWallpaperActive(): Boolean
}
