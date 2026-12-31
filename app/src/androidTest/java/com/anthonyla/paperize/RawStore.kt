package com.anthonyla.paperize

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import com.anthonyla.paperize.data.settingsStore
import kotlinx.coroutines.flow.first

suspend fun withRawStore(context: Context, write: MutablePreferences.() -> Unit = {}, check: suspend () -> Unit) {
    val dataStore = context.settingsStore
    val previous = dataStore.data.first()
    try {
        dataStore.edit {
            it.clear()
            it.write()
        }
        check()
    } finally {
        dataStore.edit {
            it.clear()
            it += previous
        }
    }
}
