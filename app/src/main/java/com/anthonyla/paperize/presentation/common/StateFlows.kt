package com.anthonyla.paperize.presentation.common

import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.runCatchingCancellable
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

fun <T> Flow<T>.stateWhileSubscribed(scope: CoroutineScope, initialValue: T): StateFlow<T> =
    stateIn(scope, SharingStarted.WhileSubscribed(5_000), initialValue)

fun ViewModel.launchBusy(busy: MutableStateFlow<Boolean>, block: suspend () -> Unit) {
    busy.value = true
    viewModelScope.launch {
        try {
            block()
        } finally {
            busy.value = false
        }
    }
}

fun ViewModel.launchWrite(write: suspend () -> Unit) {
    viewModelScope.launch {
        try {
            write()
        } catch (e: IOException) {
            Log.e(TAG, "Could not save settings", e)
        }
    }
}

/** [block] returns whether anything was added; a cancelled import ends silently. */
fun ViewModel.launchImport(
    progress: MutableStateFlow<ImportProgress>,
    message: MutableStateFlow<Int?>,
    @StringRes nothingAdded: Int,
    block: suspend () -> Boolean
): Job = viewModelScope.launch {
    runCatchingCancellable { block() }
        .onSuccess { added -> if (!added) message.value = nothingAdded }
        .onFailure { e ->
            Log.e(TAG, "Import failed", e)
            message.value = if (e is SecurityException) {
                R.string.import_permission_error
            } else {
                R.string.import_failed
            }
        }
}.also { job ->
    job.invokeOnCompletion { progress.value = ImportProgress.Idle }
}

private const val TAG = "ViewModel"
