package com.anthonyla.paperize.core.util

import android.content.Context
import android.content.ContextWrapper
import androidx.core.content.edit
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.anthonyla.paperize.core.constants.Constants
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataResetManagerInstrumentedTest {
    // Storage the app itself never uses; DataStore resolves its file through applicationContext.
    private val context = object : ContextWrapper(
        ApplicationProvider.getApplicationContext<Context>().createDeviceProtectedStorageContext()
    ) {
        override fun getApplicationContext() = this
    }
    private val database = context.getDatabasePath(Constants.DATABASE_NAME)
    private val preferences = context.preferencesDataStoreFile(Constants.PREFERENCES_NAME)

    @After fun cleanUp() {
        context.deleteDatabase(Constants.DATABASE_NAME)
        preferences.delete()
        context.deleteSharedPreferences("version_prefs")
    }

    @Test fun preV4DataIsWipedOnceAndNeverAgain() {
        setLastResetVersion(3)
        writeData()
        DataResetManager.performResetIfNeeded(context)
        assertEquals(listOf(false, false), dataExists())

        writeData()
        DataResetManager.performResetIfNeeded(context)
        assertEquals(listOf(true, true), dataExists())
    }

    @Test fun currentDataIsLeftAlone() {
        setLastResetVersion(4)
        writeData()
        DataResetManager.performResetIfNeeded(context)
        assertEquals(listOf(true, true), dataExists())
    }

    private fun setLastResetVersion(version: Int) =
        context.getSharedPreferences("version_prefs", Context.MODE_PRIVATE).edit { putInt("last_reset_version", version) }

    private fun writeData() = listOf(database, preferences).forEach {
        it.parentFile!!.mkdirs()
        it.writeText("data")
    }

    private fun dataExists() = listOf(database.exists(), preferences.exists())
}
