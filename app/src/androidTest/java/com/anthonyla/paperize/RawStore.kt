package com.anthonyla.paperize

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import com.anthonyla.paperize.data.repository.dataStore
import kotlinx.coroutines.flow.first

/** Replaces the whole settings store with [write], runs [check], then restores what was there. */
suspend fun withRawStore(context: Context, write: MutablePreferences.() -> Unit = {}, check: suspend () -> Unit) {
    val previous = context.dataStore.data.first()
    try {
        context.dataStore.edit { it.clear(); it.write() }
        check()
    } finally {
        context.dataStore.edit { it.clear(); it += previous }
    }
}
