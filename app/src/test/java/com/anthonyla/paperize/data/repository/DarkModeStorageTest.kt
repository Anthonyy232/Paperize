package com.anthonyla.paperize.data.repository

import com.anthonyla.paperize.domain.model.DarkMode
import org.junit.Assert.assertEquals
import org.junit.Test

class DarkModeStorageTest {
    @Test
    fun `a stored dark mode reads back as the three choices`() {
        assertEquals(DarkMode.FOLLOW_SYSTEM, darkModeFromStored(null))
        assertEquals(DarkMode.DARK, darkModeFromStored(true))
        assertEquals(DarkMode.LIGHT, darkModeFromStored(false))
    }
}
