package com.anthonyla.paperize.service.livewallpaper.renderer

import com.anthonyla.paperize.core.ScalingType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        val result = transform(
            scalingType = ScalingType.FILL,
            offset = 0f,
            enabled = false
        )

        assertEquals(0f, result.horizontalOffset, 0.001f)
    }

    private fun transform(
        scalingType: ScalingType,
        offset: Float,
        enabled: Boolean = true,
        intensity: Int = 100
    ): GLGeometry.WallpaperTransform =
        GLGeometry.calculateWallpaperTransform(
            viewWidth = 100f,
            viewHeight = 200f,
            imageWidth = 400f,
            imageHeight = 200f,
            scalingType = scalingType,
            parallaxEnabled = enabled,
            parallaxIntensity = intensity,
            normalizedOffsetX = offset
        )

    @Test
    fun `fit landscape leaves margins on a portrait viewport`() {
        assertFalse(covers(ScalingType.FIT, offset = 0.5f, enabled = false))
        assertFalse(covers(ScalingType.FIT, offset = 0.5f))
    }

    @Test
    fun `fill covers the viewport at both parallax extremes`() {
        assertTrue(covers(ScalingType.FILL, offset = 0f))
        assertTrue(covers(ScalingType.FILL, offset = 0.5f))
        assertTrue(covers(ScalingType.FILL, offset = 1f))
    }

    @Test
    fun `fit covers the viewport only when its scaled height reaches it`() {
        assertTrue(
            GLGeometry.coversViewport(
                viewWidth = 200f,
                viewHeight = 200f,
                imageWidth = 400f,
                imageHeight = 400f,
                scalingType = ScalingType.FIT,
                parallaxEnabled = false,
                parallaxIntensity = 0,
                normalizedOffsetX = 0.5f
            )
        )
        assertTrue(
            GLGeometry.coversViewport(
                viewWidth = 100f,
                viewHeight = 200f,
                imageWidth = 400f,
                imageHeight = 800f,
                scalingType = ScalingType.FIT,
                parallaxEnabled = true,
                parallaxIntensity = 100,
                normalizedOffsetX = 0f
            )
        )
    }

    @Test
    fun `none leaves margins when the picture is smaller than the viewport`() {
        assertFalse(
            GLGeometry.coversViewport(
                viewWidth = 100f,
                viewHeight = 200f,
                imageWidth = 40f,
                imageHeight = 80f,
                scalingType = ScalingType.NONE,
                parallaxEnabled = false,
                parallaxIntensity = 0,
                normalizedOffsetX = 0f
            )
        )
    }

    private fun covers(
        scalingType: ScalingType,
        offset: Float,
        enabled: Boolean = true
    ): Boolean = GLGeometry.coversViewport(
        viewWidth = 100f,
        viewHeight = 200f,
        imageWidth = 400f,
        imageHeight = 200f,
        scalingType = scalingType,
        parallaxEnabled = enabled,
        parallaxIntensity = 100,
        normalizedOffsetX = offset
    )
}
