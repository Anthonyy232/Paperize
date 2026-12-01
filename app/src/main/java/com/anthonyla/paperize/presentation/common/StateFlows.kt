package com.anthonyla.paperize.presentation.common

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Keeps the upstream alive across configuration changes. */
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

private const val TAG = "ViewModel"
