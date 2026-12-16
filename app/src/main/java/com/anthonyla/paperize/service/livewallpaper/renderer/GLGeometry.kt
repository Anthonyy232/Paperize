package com.anthonyla.paperize.service.livewallpaper.renderer

import com.anthonyla.paperize.core.ScalingType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

object GLGeometry {

    data class WallpaperTransform(
        val scaledWidth: Float,
        val scaledHeight: Float,
        val horizontalOffset: Float
    )

    fun calculateWallpaperTransform(
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        scalingType: ScalingType,
        parallaxEnabled: Boolean,
        parallaxIntensity: Int,
        normalizedOffsetX: Float
    ): WallpaperTransform {
        val scaleX = viewWidth / imageWidth
        val scaleY = viewHeight / imageHeight
        val (baseScaleX, baseScaleY) = when (scalingType) {
            ScalingType.FILL -> max(scaleX, scaleY).let { it to it }
            ScalingType.FIT -> min(scaleX, scaleY).let { it to it }
            ScalingType.STRETCH -> scaleX to scaleY
            ScalingType.NONE -> 1f to 1f
        }

        var effectiveScaleX = baseScaleX
        var effectiveScaleY = baseScaleY
        val intensity = if (parallaxEnabled) parallaxIntensity / 100f else 0f

        if (intensity > 0f) {
            val currentWidth = imageWidth * effectiveScaleX
            val minimumExtraWidth = viewWidth * intensity * 0.2f
            if (currentWidth - viewWidth < minimumExtraWidth) {
                val zoom = (viewWidth + minimumExtraWidth) / currentWidth
                effectiveScaleX *= zoom
                effectiveScaleY *= zoom
            }
        }

        val scaledWidth = imageWidth * effectiveScaleX
        val scaledHeight = imageHeight * effectiveScaleY
        val extraWidth = max(0f, scaledWidth - viewWidth)
        return WallpaperTransform(
            scaledWidth = scaledWidth,
            scaledHeight = scaledHeight,
            horizontalOffset = extraWidth * intensity * (0.5f - normalizedOffsetX)
        )
    }

    fun coversViewport(
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        scalingType: ScalingType,
        parallaxEnabled: Boolean,
        parallaxIntensity: Int,
        normalizedOffsetX: Float
    ): Boolean {
        val transform = calculateWallpaperTransform(
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            scalingType = scalingType,
            parallaxEnabled = parallaxEnabled,
            parallaxIntensity = parallaxIntensity,
            normalizedOffsetX = normalizedOffsetX
        )
        val left = (viewWidth - transform.scaledWidth) / 2f + transform.horizontalOffset
        val top = (viewHeight - transform.scaledHeight) / 2f
        return left <= 0f &&
            left + transform.scaledWidth >= viewWidth &&
            top <= 0f &&
            top + transform.scaledHeight >= viewHeight
    }

    val VERTICES = floatArrayOf(
        -1.0f, -1.0f,
         1.0f, -1.0f,
        -1.0f,  1.0f,
         1.0f,  1.0f
    )

    val TEX_COORDS = floatArrayOf(
        0.0f, 1.0f,
        1.0f, 1.0f,
        0.0f, 0.0f,
        1.0f, 0.0f
    )

    fun createFloatBuffer(data: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
    }
}
