package com.mindurset.app.ui.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Debounces form-draft writes on [scope] and tracks whether the user edited or committed the form,
 * so an initial async draft load cannot overwrite newer edits and a pending write cannot fire
 * after save.
 */
class DraftDebouncer(private val scope: CoroutineScope, private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS) {
    private var saveJob: Job? = null
    private var dirty = false
    private var committed = false

    fun canRestore(): Boolean = !dirty && !committed

    fun schedule(write: suspend () -> Unit) {
        dirty = true
        committed = false
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(debounceMillis)
            if (committed) return@launch
            write()
        }
    }

    suspend fun clear(clearStore: suspend () -> Unit) {
        committed = true
        saveJob?.cancel()
        saveJob = null
        clearStore()
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS = 300L
    }
}
