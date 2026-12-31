package com.anthonyla.paperize.data

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val STORAGE_NAME = "paperize_v5"
internal const val DATABASE_NAME = "$STORAGE_NAME.db"
internal val Context.settingsStore by preferencesDataStore(name = STORAGE_NAME)

internal suspend fun Context.hasPaperize4Settings(): Boolean =
    withContext(Dispatchers.IO) {
        preferencesDataStoreFile("paperize_preferences").isFile
    }
