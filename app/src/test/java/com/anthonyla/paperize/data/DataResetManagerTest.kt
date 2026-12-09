package com.anthonyla.paperize.data

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataResetManagerTest {
    @get:Rule val files = TemporaryFolder()

    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val versionPrefs = mockk<SharedPreferences> { every { edit() } returns editor }
    private val context = mockk<Context> {
        every { getSharedPreferences("version_prefs", Context.MODE_PRIVATE) } returns versionPrefs
        every { deleteDatabase(DATABASE_NAME) } returns false
        every { applicationContext } returns this
        every { filesDir } answers { files.root }
    }

    @Test fun `a reset whose deletes fail is still never run again`() {
        every { versionPrefs.getInt("last_reset_version", 0) } returns 3
        DataResetManager.resetBeforeDataIsOpened(context)
        verify { context.deleteDatabase(DATABASE_NAME) }
        verify { editor.putInt("last_reset_version", 4) }
    }

    @Test fun `data reset for the rewrite is left alone`() {
        every { versionPrefs.getInt("last_reset_version", 0) } returns 4
        DataResetManager.resetBeforeDataIsOpened(context)
        verify(exactly = 0) { context.deleteDatabase(any()) }
    }
}
