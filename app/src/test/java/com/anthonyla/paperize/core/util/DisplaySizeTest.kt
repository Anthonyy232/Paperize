package com.anthonyla.paperize.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplaySizeTest {

    @Test
    fun `selection uses pixel area instead of only one dimension`() {
        val result = selectLargestDisplayDimensions(
            listOf(
                2400 to 800,
                1800 to 1400
            )
        )

        assertEquals(1800 to 1400, result)
    }

    @Test
    fun `natural display mode wins while current window is landscape`() {
        val result = selectWallpaperDisplayDimensions(
            currentWindow = 2400 to 1080,
            supportedModes = listOf(1080 to 2400)
        )

        assertEquals(1080 to 2400, result)
    }
}
