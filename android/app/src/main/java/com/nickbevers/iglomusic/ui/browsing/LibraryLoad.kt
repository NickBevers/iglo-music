package com.nickbevers.iglomusic.ui.browsing

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal sealed interface LibraryState<out T> {
    data object NeedsConnection : LibraryState<Nothing>
    data object Loading : LibraryState<Nothing>
    data class Loaded<T>(val data: T, val client: LibraryClient) : LibraryState<T>
    data class Error(@get:StringRes val message: Int) : LibraryState<Nothing>
}

internal class LibraryLoad<T>(
    private val scope: CoroutineScope,
    private val read: suspend LibraryClient.(String) -> T,
) {
    private val mutableState = MutableStateFlow<LibraryState<T>>(LibraryState.Loading)
    val state = mutableState.asStateFlow()
    private var source: LibrarySource? = null
    private var argument: String? = null
    private var job: Job? = null

    fun show(source: LibrarySource?, argument: String = "", debounceMs: Long = 0) {
        if (this.source === source && this.argument == argument) return
        this.source = source
        this.argument = argument
        load(debounceMs, reconnect = false)
    }

    fun retry() {
        if (state.value is LibraryState.Error) load(debounceMs = 0, reconnect = true)
    }

    fun reset() {
        job?.cancel()
        source = null
        argument = null
        mutableState.value = LibraryState.Loading
    }

    private fun load(debounceMs: Long, reconnect: Boolean) {
        job?.cancel()
        val current = source
        if (current == null) {
            mutableState.value = LibraryState.NeedsConnection
            return
        }
        val value = checkNotNull(argument)
        mutableState.value = LibraryState.Loading
        job = scope.launch {
            delay(debounceMs)
            mutableState.value = try {
                val client = current.client(reconnect)
                LibraryState.Loaded(client.read(value), client)
            } catch (error: LibraryError) {
                LibraryState.Error(error.stringRes())
            }
        }
    }
}
