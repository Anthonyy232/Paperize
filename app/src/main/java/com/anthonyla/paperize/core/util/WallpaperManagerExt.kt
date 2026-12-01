package com.anthonyla.paperize.core.util

import android.app.WallpaperManager
import android.graphics.Bitmap
import java.io.IOException

/** Zero is setBitmap's documented failure result. */
fun WallpaperManager.setBitmapChecked(bitmap: Bitmap, which: Int) {
    if (setBitmap(bitmap, null, true, which) == 0) throw IOException("WallpaperManager rejected the wallpaper")
}
