package com.anthonyla.paperize.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.anthonyla.paperize.data.database.LIBRARY_MIGRATIONS
import com.anthonyla.paperize.data.database.PaperizeDatabase

class AppData private constructor(context: Context) {
    val database: PaperizeDatabase by lazy {
        Room.databaseBuilder(context, PaperizeDatabase::class.java, DATABASE_NAME)
            .addMigrations(*LIBRARY_MIGRATIONS)
            .build()
    }

    val settings: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile(PREFERENCES_NAME) }
    }

    companion object {
        @Volatile private var opened: AppData? = null

        fun open(context: Context): AppData = opened ?: synchronized(this) {
            opened ?: context.applicationContext.let { app ->
                DataResetManager.resetBeforeDataIsOpened(app)
                AppData(app).also { opened = it }
            }
        }
    }
}
