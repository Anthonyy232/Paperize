package com.anthonyla.paperize.service.image

import android.graphics.Bitmap

// ITU-R BT.709
const val LUMINANCE_RED = 0.2126
const val LUMINANCE_GREEN = 0.7152
const val LUMINANCE_BLUE = 0.0722

object BrightnessCalculator {
    private const val BRIGHTNESS_SAMPLE_SIZE = 10

    // Same thresholds as WallYou
    private const val LIGHT_BRIGHTNESS_MIN = 0.8f
    private const val DARK_BRIGHTNESS_MAX = 0.3f
    private const val TARGET_BRIGHTNESS_DARK = 0.7f
    private const val TARGET_BRIGHTNESS_LIGHT = 0.4f

    private fun calculateLuminance(pixel: Int): Double {
        val r = ((pixel shr 16) and 0xFF) / 255.0
        val g = ((pixel shr 8) and 0xFF) / 255.0
        val b = (pixel and 0xFF) / 255.0

        return LUMINANCE_RED * r + LUMINANCE_GREEN * g + LUMINANCE_BLUE * b
    }

    /** Whole rows: each read is a JNI call. */
    fun calculateBitmapBrightness(bitmap: Bitmap): Float {
        val w = bitmap.width
        val h = bitmap.height

        val rowBuffer = IntArray(w)
        var totalLuminance = 0.0
        var pixelCount = 0

        for (y in 0 until h step BRIGHTNESS_SAMPLE_SIZE) {
            bitmap.getPixels(rowBuffer, 0, w, 0, y, w, 1)
            for (x in 0 until w step BRIGHTNESS_SAMPLE_SIZE) {
                totalLuminance += calculateLuminance(rowBuffer[x])
                pixelCount++
            }
        }

        return (totalLuminance / pixelCount).toFloat()
    }

    fun getAdaptiveMultiplier(isDarkMode: Boolean, brightness: Float): Float {
        if (brightness < 0.01f) return 1.0f

        return when {
            isDarkMode && brightness > LIGHT_BRIGHTNESS_MIN -> TARGET_BRIGHTNESS_DARK / brightness
            !isDarkMode && brightness < DARK_BRIGHTNESS_MAX -> TARGET_BRIGHTNESS_LIGHT / brightness
            else -> 1.0f
        }
    }
}
