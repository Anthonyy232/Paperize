package com.anthonyla.paperize.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import androidx.datastore.preferences.preferencesDataStoreFile

object DataResetManager {
    private const val TAG = "DataResetManager"

    private const val VERSION_PREFS_NAME = "version_prefs"
    private const val KEY_LAST_RESET_VERSION = "last_reset_version"

    private const val V4_REWRITE_RESET_VERSION = 4

    fun resetBeforeDataIsOpened(context: Context) {
        val versionPrefs = context.getSharedPreferences(VERSION_PREFS_NAME, Context.MODE_PRIVATE)
        val lastResetVersion = versionPrefs.getInt(KEY_LAST_RESET_VERSION, 0)
        if (lastResetVersion >= V4_REWRITE_RESET_VERSION) return

        Log.w(TAG, "Performing data reset: upgrading from version $lastResetVersion to $V4_REWRITE_RESET_VERSION")
        context.deleteDatabase(DATABASE_NAME)
        context.preferencesDataStoreFile(PREFERENCES_NAME).delete()
        versionPrefs.edit { putInt(KEY_LAST_RESET_VERSION, V4_REWRITE_RESET_VERSION) }
    }
}
