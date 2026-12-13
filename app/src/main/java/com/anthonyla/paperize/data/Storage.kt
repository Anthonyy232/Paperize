package com.anthonyla.paperize.data

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore

internal const val DATABASE_NAME = "paperize_database"
internal val Context.settingsStore by preferencesDataStore(name = "paperize_preferences")
