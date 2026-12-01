package com.anthonyla.paperize.service.image

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplaySizeTest {
    @Test
    fun `the mode with the most pixels wins over a larger landscape window`() {
        val modes = listOf(800 to 2400, 1400 to 1800)

        assertEquals(1400 to 1800, wallpaperSize(window = 2400 to 1400, modes))
    }
}
