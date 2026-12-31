package com.anthonyla.paperize.service.livewallpaper.renderer

import com.anthonyla.paperize.core.ScalingType
import com.anthonyla.paperize.domain.model.WallpaperFrame
import org.junit.Assert.assertEquals
import org.junit.Test

class GLGeometryTest {

    @Test
    fun `fill parallax reaches both real image edges`() {
        val left = transform(ScalingType.FILL, offset = 0f)
        val center = transform(ScalingType.FILL, offset = 0.5f)
        val right = transform(ScalingType.FILL, offset = 1f)

        assertEquals(400f, left.scaledWidth, 0.001f)
        assertEquals(150f, left.horizontalOffset, 0.001f)
        assertEquals(0f, center.horizontalOffset, 0.001f)
        assertEquals(-150f, right.horizontalOffset, 0.001f)
    }

    @Test
    fun `fit adds bounded overscan when parallax is enabled`() {
        val left = transform(ScalingType.FIT, offset = 0f)
        val right = transform(ScalingType.FIT, offset = 1f)

        assertEquals(120f, left.scaledWidth, 0.001f)
        assertEquals(10f, left.horizontalOffset, 0.001f)
        assertEquals(-10f, right.horizontalOffset, 0.001f)
    }

    @Test
    fun `disabled parallax keeps a wide image centered`() {
        val result =
            transform(
                scalingType = ScalingType.FILL,
                offset = 0f,
                intensity = 0,
            )

        assertEquals(0f, result.horizontalOffset, 0.001f)
    }

    @Test
    fun `fill keeps the bottom right corner visible at the parallax limit`() {
        val frame = WallpaperFrame(1f, 1f, 2f)
        val result = GLGeometry.calculateWallpaperTransform(100f, 200f, 100f, 200f, ScalingType.FILL, 100, 1f, frame)
        assertEquals(200f, result.scaledWidth, 0.001f)
        assertEquals(400f, result.scaledHeight, 0.001f)
        assertEquals(-50f, result.horizontalOffset, 0.001f)
        assertEquals(100f, result.verticalOffset, 0.001f)
    }

    @Test
    fun `fit ignores a saved fill frame`() {
        val result =
            GLGeometry.calculateWallpaperTransform(
                100f,
                200f,
                100f,
                100f,
                ScalingType.FIT,
                0,
                0f,
                WallpaperFrame(1f, 0f, 4f),
            )
        assertEquals(100f, result.scaledWidth, 0.001f)
        assertEquals(0f, result.verticalOffset, 0.001f)
    }

    private fun transform(
        scalingType: ScalingType,
        offset: Float,
        intensity: Int = 100,
    ): GLGeometry.WallpaperTransform =
        GLGeometry.calculateWallpaperTransform(
            viewWidth = 100f,
            viewHeight = 200f,
            imageWidth = 400f,
            imageHeight = 200f,
            scalingType = scalingType,
            parallaxIntensity = intensity,
            normalizedOffsetX = offset,
        )
}
