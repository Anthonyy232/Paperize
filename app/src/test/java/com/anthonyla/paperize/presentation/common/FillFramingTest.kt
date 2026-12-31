package com.anthonyla.paperize.presentation.common

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.anthonyla.paperize.domain.model.WallpaperFrame
import org.junit.Assert.assertEquals
import org.junit.Test

class FillFramingTest {
    @Test
    fun pinchKeepsTheTouchedPointUnderTheFingers() {
        val result = WallpaperFrame().transform(Size(100f, 200f), Size(50f, 100f), Offset(25f, 150f), Offset.Zero, 2f)
        assertEquals(WallpaperFrame(0.25f, 0.75f, 2f), result)
    }

    @Test
    fun draggingToTheEdgesCannotUncoverTheBackground() {
        val result =
            WallpaperFrame().transform(Size(100f, 200f), Size(400f, 200f), Offset(50f, 100f), Offset(300f, -300f), 0.8f)
        assertEquals(WallpaperFrame(0f, 0.5f, 1f), result)
    }
}
