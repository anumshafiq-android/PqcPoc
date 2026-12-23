package io.github.anumshafiqandroid.pqc

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Latest status per host. The most recent observation wins. */
internal class StatusStore {
    private val state = MutableStateFlow<Map<PqcHost, PqcStatus>>(emptyMap())
    val statuses: StateFlow<Map<PqcHost, PqcStatus>> = state.asStateFlow()

    fun record(host: PqcHost, status: PqcStatus) = state.update { it + (host to status) }

    fun clear() {
        state.value = emptyMap()
    }
}
