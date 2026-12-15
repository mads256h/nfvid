package io.github.mads256h.nfvid.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Progress of the background updates of the library from the server (shown
 * in a corner of the screen). Work added while an update runs joins it;
 * work added after it finished starts a new count.
 */
class SyncStatus {
    data class State(
        val done: Int,
        val total: Int,
        /** What could not be updated, with the error. */
        val errors: List<String> = emptyList(),
    ) {
        val running: Boolean get() = done < total
    }

    private val mutableState = MutableStateFlow<State?>(null)

    /** Null until anything was updated. */
    val state: StateFlow<State?> = mutableState

    /** [count] more things to update. */
    fun add(count: Int) {
        if (count <= 0) return
        mutableState.update { state ->
            if (state == null || !state.running) State(0, count) else state.copy(total = state.total + count)
        }
    }

    /** One thing is updated, or failed with [error]. */
    fun done(error: String? = null) {
        mutableState.update { state ->
            state?.copy(done = minOf(state.done + 1, state.total), errors = state.errors + listOfNotNull(error))
        }
    }
}
