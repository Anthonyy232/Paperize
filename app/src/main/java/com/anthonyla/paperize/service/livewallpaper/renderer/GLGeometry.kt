package com.anthonyla.paperize.service.livewallpaper.renderer

import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.domain.model.WallpaperFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min

object GLGeometry {

    data class WallpaperTransform(
        val scaledWidth: Float,
        val scaledHeight: Float,
        val horizontalOffset: Float,
        val verticalOffset: Float,
    )

    fun calculateWallpaperTransform(
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        scalingType: ScalingType,
        parallaxIntensity: Int,
        normalizedOffsetX: Float,
        frame: WallpaperFrame = WallpaperFrame(),
    ): WallpaperTransform {
        val framing = if (scalingType == ScalingType.FILL) frame else WallpaperFrame()
        val scaleX = viewWidth / imageWidth
        val scaleY = viewHeight / imageHeight
        val (baseScaleX, baseScaleY) =
            when (scalingType) {
                ScalingType.FILL -> (max(scaleX, scaleY) * framing.zoom).let { it to it }
                ScalingType.FIT -> min(scaleX, scaleY).let { it to it }
                ScalingType.STRETCH -> scaleX to scaleY
                ScalingType.NONE -> 1f to 1f
            }

        var effectiveScaleX = baseScaleX
        var effectiveScaleY = baseScaleY
        val intensity = parallaxIntensity / 100f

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
        val position = (framing.x + intensity * (normalizedOffsetX - 0.5f)).coerceIn(0f, 1f)
        return WallpaperTransform(
            scaledWidth = scaledWidth,
            scaledHeight = scaledHeight,
            horizontalOffset = extraWidth * (0.5f - position),
            verticalOffset = (scaledHeight - viewHeight) * (framing.y - 0.5f),
        )
    }

    val VERTICES =
        floatArrayOf(
            -1.0f,
            -1.0f,
            1.0f,
            -1.0f,
            -1.0f,
            1.0f,
            1.0f,
            1.0f,
        )

    val TEX_COORDS =
        floatArrayOf(
            0.0f,
            1.0f,
            1.0f,
            1.0f,
            0.0f,
            0.0f,
            1.0f,
            0.0f,
        )

    fun createFloatBuffer(data: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(data)
            position(0)
        }
    }
}
