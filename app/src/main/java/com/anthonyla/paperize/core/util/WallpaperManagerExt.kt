package com.anthonyla.paperize.core.util

import android.app.WallpaperManager
import android.graphics.Bitmap
import java.io.IOException

/** Apply a bitmap and treat WallpaperManager's documented zero return value as a failure. */
fun WallpaperManager.setBitmapChecked(bitmap: Bitmap, which: Int) {
    if (setBitmap(bitmap, null, true, which) == 0) throw IOException("WallpaperManager rejected the wallpaper")
}
