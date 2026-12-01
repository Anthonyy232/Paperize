package com.anthonyla.paperize.service.image

import android.content.Context
import android.hardware.display.DisplayManager
import android.util.Size
import android.view.Display
import android.view.WindowManager

private const val BUILT_IN_DISPLAY_CATEGORY = "android.hardware.display.category.BUILT_IN_DISPLAYS"

fun getDeviceScreenSize(context: Context): Size {
    val window = context.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
    val displayManager = context.getSystemService(DisplayManager::class.java)
    val displays = displayManager.getDisplays(BUILT_IN_DISPLAY_CATEGORY).asList().ifEmpty {
        // Before Android 17
        displayManager.displays.filter { it.flags and (Display.FLAG_PRESENTATION or Display.FLAG_PRIVATE) == 0 }
    }
    val modes = displays.flatMap { display -> display.supportedModes.map { it.physicalWidth to it.physicalHeight } }
    val (width, height) = wallpaperSize(window.width() to window.height(), modes)
    return Size(width, height)
}

/** Modes keep the panel's natural orientation; the window rotates with a landscape game. */
internal fun wallpaperSize(window: Pair<Int, Int>, modes: List<Pair<Int, Int>>): Pair<Int, Int> =
    modes.maxByOrNull { (width, height) -> width * height } ?: window
