package com.anthonyla.paperize.presentation.common

import android.util.Log
import com.anthonyla.paperize.R
import com.anthonyla.paperize.core.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class LibraryImport(private val scope: CoroutineScope, private val message: (Int?) -> Unit) {
    private val _importProgress = MutableStateFlow<ImportProgress>(ImportProgress.Idle)
    val progress = _importProgress.asStateFlow()
    private var importJob: Job? = null
    val active
        get() = importJob?.isCompleted == false

    fun scanning(found: Int) {
        _importProgress.value = ImportProgress.Scanning(found)
    }

    fun saving(saved: Int, total: Int) {
        _importProgress.value = ImportProgress.Saving(saved, total)
    }

    fun start(initialProgress: ImportProgress, emptyMessage: Int, block: suspend () -> Boolean) {
        if (active) return
        message(null)
        _importProgress.value = initialProgress
        importJob =
            scope
                .launch {
                    runCatchingCancellable { block() }
                        .onSuccess { added -> if (!added) message(emptyMessage) }
                        .onFailure { e ->
                            Log.e("LibraryImport", "Import failed", e)
                            message(
                                if (e is SecurityException) {
                                    R.string.import_permission_error
                                } else {
                                    R.string.import_failed
                                }
                            )
                        }
                }
                .also { job ->
                    job.invokeOnCompletion { _importProgress.value = ImportProgress.Idle }
                }
    }

    fun cancel() {
        importJob?.cancel()
    }
}
