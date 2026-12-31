package com.anthonyla.paperize.service.wallpaper

import android.graphics.Bitmap
import com.anthonyla.paperize.core.StaticScreen
import com.anthonyla.paperize.domain.model.PlaybackOrder
import com.anthonyla.paperize.domain.model.Wallpaper

data class PreparedWallpaper(
    val bitmap: Bitmap,
    val wallpaper: Wallpaper,
    val screen: StaticScreen,
    val order: PlaybackOrder,
)
