package com.nickbevers.iglomusic.ui.browsing

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface LibraryState<out T> {
    data object NeedsConnection : LibraryState<Nothing>
    data object Loading : LibraryState<Nothing>
    data class Loaded<T>(val data: T, val client: LibraryClient?) : LibraryState<T> {
        val offline: Boolean get() = client == null
        @get:StringRes val notice: Int? get() = R.string.offline_library_notice.takeIf { offline }
    }
    data class Error(@get:StringRes val message: Int) : LibraryState<Nothing>
}

internal class LibraryLoad<T>(
    private val scope: CoroutineScope,
    private val offline: Flow<LibraryCatalog>? = null,
    private val readOffline: (suspend LibraryCatalog.(String) -> T)? = null,
    private val read: suspend LibraryCatalog.(String) -> T,
) {
    private val mutableState = MutableStateFlow<LibraryState<T>>(LibraryState.Loading)
    val state = mutableState.asStateFlow()
    private var source: LibrarySource? = null
    private var argument: String? = null
    private var job: Job? = null
    private var active = false
    private var offlineJob: Job? = null
    private val offlineArgument = MutableStateFlow("")

    fun show(
        source: LibrarySource?,
        argument: String = "",
        debounceMs: Long = 0,
        filterOffline: Boolean = false,
        revalidate: Boolean = false,
        reconnect: Boolean = false,
    ) {
        val returning = !active
        active = true
        if (this.source === source && this.argument == argument) {
            val current = state.value
            when {
                (revalidate || reconnect) && source != null -> revalidate(reconnect)
                current is LibraryState.Loaded && current.offline && returning -> refreshOffline()
                current is LibraryState.Loaded && offline != null && !current.offline &&
                    source?.isCurrent(current.client) == false -> load(debounceMs, reconnect = false, keepData = true)
                current == LibraryState.Loading && job == null -> load(debounceMs, reconnect = false)
            }
            return
        }
        if (this.source === source && filterOffline && offlineJob?.isActive == true && !reconnect) {
            this.argument = argument
            offlineArgument.value = argument
            if (job?.isActive == true) load(debounceMs, reconnect = false, keepData = true)
            return
        }
        this.source = source
        this.argument = argument
        load(debounceMs, reconnect = reconnect)
    }

    fun retry() {
        when (val current = state.value) {
            is LibraryState.Error -> if (active) load(debounceMs = 0, reconnect = true)
            is LibraryState.Loaded -> if (current.offline) refreshOffline()
            else -> Unit
        }
    }

    fun refreshOffline() {
        if ((state.value as? LibraryState.Loaded)?.offline == true) revalidate()
    }

    fun revalidate(reconnect: Boolean = false) {
        if (active && source != null) load(debounceMs = 0, reconnect = reconnect, keepData = true)
    }

    fun hide() {
        active = false
        job?.cancel()
        job = null
        stopOffline()
    }

    fun reset() {
        hide()
        source = null
        argument = null
        mutableState.value = LibraryState.Loading
    }

    private fun load(debounceMs: Long, reconnect: Boolean, keepData: Boolean = false) {
        job?.cancel()
        val current = source
        if (current == null) {
            mutableState.value = LibraryState.NeedsConnection
            return
        }
        val value = checkNotNull(argument)
        if (!keepData) {
            stopOffline()
            mutableState.value = LibraryState.Loading
        } else if ((state.value as? LibraryState.Loaded)?.offline == true) {
            observeOffline(value)
        }
        job = scope.launch {
            delay(debounceMs)
            var client: LibraryClient? = null
            try {
                client = current.client(reconnect)
                val data = client.read(value)
                ensureActive()
                stopOffline()
                mutableState.value = LibraryState.Loaded(data, client)
            } catch (error: LibraryError) {
                ensureActive()
                if (error is LibraryError.Unreachable && offline != null) {
                    client?.let { current.forget(it) }
                    observeOffline(value)
                } else {
                    stopOffline()
                    mutableState.value = LibraryState.Error(error.stringRes())
                }
            }
        }
    }

    private fun observeOffline(value: String) {
        val catalogs = offline ?: return
        offlineArgument.value = value
        if (offlineJob?.isActive == true) return
        offlineJob = scope.launch {
            catalogs.combine(offlineArgument) { catalog, text ->
                withContext(Dispatchers.Default) { (readOffline ?: read)(catalog, text) }
            }.collect { data -> mutableState.value = LibraryState.Loaded(data, client = null) }
        }
    }

    private fun stopOffline() {
        offlineJob?.cancel()
        offlineJob = null
    }
}
