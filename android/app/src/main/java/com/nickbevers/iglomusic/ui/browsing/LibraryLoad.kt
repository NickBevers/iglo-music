package com.nickbevers.iglomusic.ui.browsing

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private val offlineWithoutSource: Boolean = false,
    private val keepPreviousResults: Boolean = false,
    private val cacheUnreachable: Boolean = false,
    private val readOffline: (suspend LibraryCatalog.(String) -> T)? = null,
    private val freshOffline: Flow<LibraryCatalog>? = offline,
    private val read: suspend LibraryCatalog.(String) -> T,
) {
    private val mutableState = MutableStateFlow<LibraryState<T>>(LibraryState.Loading)
    val state = mutableState.asStateFlow()
    private var source: LibrarySource? = null
    private var argument: String? = null
    private var job: Job? = null
    private var active = false
    private var offlineJob: Job? = null
    private var pending = false
    private var unreachableSource: LibrarySource? = null
    private var reconnectSource: LibrarySource? = null

    fun show(
        source: LibrarySource?,
        argument: String = "",
        debounceMs: Long = 0,
        revalidate: Boolean = false,
        reconnect: Boolean = false,
    ) {
        val returning = !active
        active = true
        if (this.source === source && this.argument == argument) {
            val current = state.value
            when {
                (revalidate || reconnect) && source != null -> {
                    if (keepPreviousResults) load(debounceMs, reconnect) else revalidate(reconnect)
                }
                keepPreviousResults && returning && pending -> load(debounceMs, reconnect = false)
                current is LibraryState.Loaded && current.offline && returning -> {
                    if (source == null) load(debounceMs, reconnect = false) else refreshOffline()
                }
                current is LibraryState.Loaded && offline != null && !current.offline &&
                    source?.isCurrent(current.client) == false -> load(debounceMs, reconnect = false, keepData = true)
                current == LibraryState.Loading && job == null -> load(debounceMs, reconnect = false)
            }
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
        if (active && source != null) {
            load(debounceMs = 0, reconnect = reconnect, keepData = !keepPreviousResults)
        }
    }

    fun refresh(
        source: LibrarySource?,
        keepOnError: Boolean = false,
        reconnect: Boolean = false,
        reloadDownloads: Boolean = (state.value as? LibraryState.Loaded)?.offline == true,
        refreshOnline: suspend () -> Unit = {},
    ): Job? {
        if (!active || (source == null && !offlineWithoutSource)) return null
        stopOffline()
        return load(
            debounceMs = 0,
            reconnect = reconnect || (state.value as? LibraryState.Loaded)?.offline != false,
            keepData = true,
            current = source,
            refreshOnline = refreshOnline,
            keepOnError = keepOnError,
            reloadDownloads = reloadDownloads || source == null,
        )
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
        pending = false
        mutableState.value = LibraryState.Loading
    }

    private fun load(
        debounceMs: Long,
        reconnect: Boolean,
        keepData: Boolean = false,
        current: LibrarySource? = source,
        refreshOnline: (suspend () -> Unit)? = null,
        keepOnError: Boolean = false,
        reloadDownloads: Boolean = false,
    ): Job? {
        job?.cancel()
        if (current == null && !offlineWithoutSource) {
            mutableState.value = LibraryState.NeedsConnection
            return null
        }
        val value = checkNotNull(argument)
        if (cacheUnreachable && reconnect && current != null) {
            unreachableSource = null
            reconnectSource = current
        }
        pending = true
        if (!keepData) {
            stopOffline()
            if (!keepPreviousResults || state.value !is LibraryState.Loaded) {
                mutableState.value = LibraryState.Loading
            }
        } else if (refreshOnline == null && (state.value as? LibraryState.Loaded)?.offline == true) {
            observeOffline(value)
        }
        return scope.launch {
            delay(debounceMs)
            val offlineRead = if (reloadDownloads) refreshOfflineCatalog(value) else null
            if (current == null || current === unreachableSource) {
                if (offlineRead != null) offlineRead.await() else observeOffline(value)
                return@launch
            }
            var client: LibraryClient? = null
            try {
                client = current.client(reconnect || current === reconnectSource)
                if (current === reconnectSource) reconnectSource = null
                val data = client.read(value)
                refreshOnline?.invoke()
                offlineRead?.await()
                ensureActive()
                stopOffline()
                pending = false
                mutableState.value = LibraryState.Loaded(data, client)
            } catch (error: LibraryError) {
                ensureActive()
                if (error is LibraryError.Unreachable && offline != null) {
                    if (cacheUnreachable) unreachableSource = current
                    client?.let { current.forget(it) }
                    if (refreshOnline == null) {
                        observeOffline(value)
                    } else {
                        if (!(offlineRead ?: refreshOfflineCatalog(value)).await()) {
                            ensureActive()
                            pending = false
                            mutableState.value = LibraryState.Error(error.stringRes())
                        }
                    }
                } else {
                    val downloaded = offlineRead?.await() == true
                    if (!downloaded) stopOffline()
                    pending = false
                    if (!downloaded && (!keepOnError || state.value !is LibraryState.Loaded)) {
                        mutableState.value = LibraryState.Error(error.stringRes())
                    }
                }
            }
        }.also { job = it }
    }

    private fun refreshOfflineCatalog(value: String): CompletableDeferred<Boolean> {
        val loaded = CompletableDeferred<Boolean>()
        observeOffline(value, freshOffline) { loaded.complete(true) }
        offlineJob?.invokeOnCompletion { loaded.complete(false) } ?: loaded.complete(false)
        return loaded
    }

    private fun observeOffline(
        value: String,
        catalogs: Flow<LibraryCatalog>? = offline,
        onLoaded: (() -> Unit)? = null,
    ) {
        if (catalogs == null) return
        if (offlineJob?.isActive == true) return
        offlineJob = scope.launch {
            var firstLoad = onLoaded
            catalogs.collect { catalog ->
                val data = withContext(Dispatchers.Default) { (readOffline ?: read)(catalog, value) }
                pending = false
                mutableState.value = LibraryState.Loaded(data, client = null)
                firstLoad?.invoke()
                firstLoad = null
            }
        }
    }

    private fun stopOffline() {
        offlineJob?.cancel()
        offlineJob = null
    }
}
