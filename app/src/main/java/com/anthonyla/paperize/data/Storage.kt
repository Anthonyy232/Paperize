package com.anthonyla.paperize.data

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore

private const val STORAGE_NAME = "paperize_v5"
internal const val DATABASE_NAME = "$STORAGE_NAME.db"
internal val Context.settingsStore by preferencesDataStore(name = STORAGE_NAME)
