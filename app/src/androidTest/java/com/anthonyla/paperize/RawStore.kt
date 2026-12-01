package com.anthonyla.paperize

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import com.anthonyla.paperize.data.repository.dataStore
import kotlinx.coroutines.flow.first

/** Replaces the whole settings store with [write] for [check], then restores it. */
suspend fun withRawStore(context: Context, write: MutablePreferences.() -> Unit = {}, check: suspend () -> Unit) {
    val previous = context.dataStore.data.first()
    try {
        context.dataStore.edit { it.clear(); it.write() }
        check()
    } finally {
        context.dataStore.edit { it.clear(); it += previous }
    }
}
