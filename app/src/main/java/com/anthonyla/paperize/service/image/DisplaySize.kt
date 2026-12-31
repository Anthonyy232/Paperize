package com.anthonyla.paperize.service.image

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Size
import android.view.Display
import android.view.WindowManager

fun getDeviceScreenSize(context: Context): Size {
    val window = context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
    val displayManager = context.getSystemService(DisplayManager::class.java)
    val builtIn =
        if (Build.VERSION.SDK_INT >= 37) {
            displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_BUILT_IN_DISPLAYS).asList()
        } else emptyList()
    val displays = builtIn.ifEmpty {
        displayManager.displays.filter { it.flags and (Display.FLAG_PRESENTATION or Display.FLAG_PRIVATE) == 0 }
    }
    val modes = displays.flatMap { display -> display.supportedModes.map { it.physicalWidth to it.physicalHeight } }
    val (width, height) = wallpaperSize(window.width() to window.height(), modes)
    return Size(width, height)
}

/** Modes keep the panel's natural orientation; the window rotates with a landscape game. */
internal fun wallpaperSize(window: Pair<Int, Int>, modes: List<Pair<Int, Int>>): Pair<Int, Int> =
    modes.maxByOrNull { (width, height) -> width * height } ?: window
