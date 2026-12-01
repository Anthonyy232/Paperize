package com.anthonyla.paperize.service.wallpaper

import android.graphics.Bitmap
import com.anthonyla.paperize.core.ScreenType
import com.anthonyla.paperize.domain.model.Wallpaper

data class PreparedWallpaper(
    val bitmap: Bitmap,
    val wallpaper: Wallpaper,
    val screenType: ScreenType,
    val shuffle: Boolean
)
