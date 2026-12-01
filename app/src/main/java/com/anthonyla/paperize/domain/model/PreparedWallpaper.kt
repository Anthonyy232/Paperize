package com.anthonyla.paperize.domain.model

import android.graphics.Bitmap
import com.anthonyla.paperize.core.ScreenType

/** Decoded and processed, not yet current. */
data class PreparedWallpaper(
    val bitmap: Bitmap,
    val wallpaper: Wallpaper,
    val screenType: ScreenType,
    val shuffle: Boolean
)
