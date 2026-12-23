package com.nickbevers.iglomusic.ui.browsing

import com.nickbevers.iglomusic.offline.phone.withPhone
import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface LibraryState<out T> {
    data object NeedsConnection : LibraryState<Nothing>
    data object Loading : LibraryState<Nothing>
    data object ReadingDownloads : LibraryState<Nothing>
    data class Loaded<T>(val data: T, val client: LibraryClient?, val checking: Boolean = false) : LibraryState<T> {
        val offline: Boolean get() = client == null
        @get:StringRes val notice: Int? get() = R.string.offline_library_notice.takeIf { offline && !checking }
    }
    data class Error(@get:StringRes val message: Int) : LibraryState<Nothing>
}

internal class LibraryLoad<T>(
    private val scope: CoroutineScope,
    private val offline: Flow<LibraryCatalog>? = null,
    private val offlineWithoutSource: Boolean = false,
    private val keepPreviousResults: Boolean = false,
    private val networks: Flow<Any?> = emptyFlow(),
    private val offlineDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val readOffline: (suspend LibraryCatalog.(String) -> T)? = null,
    private val freshOffline: Flow<LibraryCatalog>? = offline,
    private val offlineValue: (() -> T)? = null,
    private val phone: StateFlow<LibraryCatalog>? = null,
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
    private var phoneJob: Job? = null
    private var visibilityJob: Job? = null
    private var manual = false
    private var awaitingRetry = false
    private var queuedProbe: Result<LibraryClient>? = null
    private var seenChanges = 0

    fun show(
        source: LibrarySource?,
        argument: String = "",
        debounceMs: Long = 0,
        revalidate: Boolean = false,
    ) {
        val returning = !active
        val sourceChanged = this.source !== source
        val sameRequest = !sourceChanged && this.argument == argument
        active = true
        this.source = source
        this.argument = argument
        if (returning || sourceChanged) {
            phoneJob?.cancel()
            if (source != null && phone != null) {
                val previous = phone.value
                phoneJob = scope.launch {
                    var last = previous
                    phone.collect {
                        if (last !== it && offlineJob == null) load(0, reconnect = false, keepData = true)
                        last = it
                    }
                }
            }
            visibilityJob?.cancel()
            val stopWatching = source?.watch(networks) { result ->
                if (!active || this.source !== source) return@watch
                if (manual && job?.isActive == true) {
                    if (!awaitingRetry) queuedProbe = result
                } else {
                    reload(result)
                }
            }
            visibilityJob = scope.coroutineContext[Job]?.let { parent ->
                Job(parent).apply { invokeOnCompletion { stopWatching?.invoke() } }
            }
        }
        if (sameRequest) {
            val current = state.value
            when {
                source != null && source.changes != seenChanges && current is LibraryState.Loaded ->
                    load(debounceMs, reconnect = false, keepData = true)
                (revalidate || (returning && phone != null)) && source != null -> revalidate()
                keepPreviousResults && returning && pending -> load(debounceMs, reconnect = false)
                current is LibraryState.Loaded && current.offline && returning -> {
                    if (source == null) load(debounceMs, reconnect = false) else refreshOffline()
                }
                current is LibraryState.Loaded && !current.offline &&
                    source?.isCurrent(current.client) == false -> load(debounceMs, reconnect = false, keepData = true)
                pending && job == null -> load(debounceMs, reconnect = false)
            }
            return
        }
        load(debounceMs, reconnect = false)
    }

    fun retry() {
        when (val current = state.value) {
            is LibraryState.Error -> if (active) load(debounceMs = 0, reconnect = true)
            is LibraryState.Loaded -> if (current.offline && active && source != null) {
                load(debounceMs = 0, reconnect = true, keepData = true)
            }
            else -> Unit
        }
    }

    fun refreshOffline() {
        if ((state.value as? LibraryState.Loaded)?.offline == true) revalidate()
    }

    private fun revalidate() {
        if (active && source != null && job?.isActive != true) {
            load(debounceMs = 0, reconnect = false, keepData = true)
        }
    }

    fun refresh(
        source: LibrarySource?,
        keepOnError: Boolean = false,
        reconnect: Boolean = false,
        reloadDownloads: Boolean = (state.value as? LibraryState.Loaded)?.offline == true,
        refreshOnline: suspend () -> Unit = {},
    ): Job? {
        if (!active || (source == null && phone == null && !offlineWithoutSource)) return null
        stopOffline()
        return load(
            debounceMs = 0,
            reconnect = reconnect || source?.unreachable == true || (state.value as? LibraryState.Loaded)?.offline != false,
            keepData = true,
            current = source,
            refreshOnline = refreshOnline,
            keepOnError = keepOnError,
            reloadDownloads = reloadDownloads || source == null,
        )
    }

    fun hide() {
        phoneJob?.cancel()
        active = false
        queuedProbe = null
        visibilityJob?.cancel()
        visibilityJob = null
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
        probeResult: Result<LibraryClient>? = null,
    ): Job? {
        queuedProbe = null
        job?.cancel()
        if (current == null && phone == null && !offlineWithoutSource) {
            mutableState.value = LibraryState.NeedsConnection
            return null
        }
        val value = checkNotNull(argument)
        seenChanges = current?.changes ?: 0
        val offlineOnly = current == null || (current.unreachable && !reconnect && probeResult == null)
        manual = reconnect || refreshOnline != null
        awaitingRetry = reconnect
        pending = true
        if (!keepData) {
            stopOffline()
            if (!keepPreviousResults || state.value !is LibraryState.Loaded) {
                mutableState.value = if (offlineOnly) LibraryState.ReadingDownloads else LibraryState.Loading
            }
        }
        return scope.launch(start = CoroutineStart.LAZY) {
            delay(debounceMs)
            val offlineRead = if (reloadDownloads) refreshOfflineCatalog(value) else null
            if (offlineOnly || (current?.unreachable == true && !reconnect && probeResult == null)) {
                if (state.value == LibraryState.Loading) mutableState.value = LibraryState.ReadingDownloads
                showOffline(value, offlineRead)
                return@launch
            }
            val connectedSource = checkNotNull(current)
            val preview = if (offline != null && (!keepData || state.value !is LibraryState.Loaded)) launch {
                delay(EARLY_OFFLINE_MS)
                val catalog = mixed(offline).firstOrNull { it.tracks().isNotEmpty() } ?: return@launch
                val data = withContext(offlineDispatcher) { (readOffline ?: read)(catalog, value) }
                if (data != null) mutableState.value = LibraryState.Loaded(data, client = null, checking = true)
            } else null
            var client: LibraryClient? = null
            try {
                client = probeResult?.getOrThrow() ?: connectedSource.client(reconnect)
                awaitingRetry = false
                val data = if (phone == null) client.read(value) else withContext(offlineDispatcher) {
                    client.withPhone(phone.value).read(value)
                }
                refreshOnline?.invoke()
                offlineRead?.await()
                ensureActive()
                preview?.cancel()
                stopOffline()
                pending = false
                mutableState.value = LibraryState.Loaded(data, client)
            } catch (error: LibraryError) {
                ensureActive()
                preview?.cancel()
                if (error is LibraryError.Unreachable) {
                    client?.let(connectedSource::forget)
                    showOffline(value, offlineRead, fresh = refreshOnline != null)
                } else {
                    val downloaded = offlineRead?.await() == true
                    if (!downloaded) stopOffline()
                    pending = false
                    if (!downloaded && (!keepOnError || state.value !is LibraryState.Loaded)) {
                        mutableState.value = LibraryState.Error(error.stringRes())
                    }
                }
            }
        }.also { loading ->
            job = loading
            loading.invokeOnCompletion { cause ->
                if (cause == null && job === loading) queuedProbe?.let(::reload)
            }
            loading.start()
        }
    }

    private fun reload(probe: Result<LibraryClient>) {
        load(debounceMs = 0, reconnect = false, keepData = true, probeResult = probe)
    }

    private suspend fun showOffline(value: String, offlineRead: CompletableDeferred<Boolean>?, fresh: Boolean = false) {
        val loaded = offlineRead ?: if (fresh) refreshOfflineCatalog(value) else readOfflineCatalog(value, offline)
        if (!loaded.await()) {
            pending = false
            mutableState.value = LibraryState.Error(LibraryError.Unreachable().stringRes())
        }
    }

    private fun refreshOfflineCatalog(value: String) = readOfflineCatalog(value, freshOffline)

    private fun mixed(catalogs: Flow<LibraryCatalog>): Flow<LibraryCatalog> =
        if (phone == null) catalogs else if (source == null) phone
        else catalogs.combine(phone) { library, local -> library.withPhone(local) }

    private fun readOfflineCatalog(value: String, catalogs: Flow<LibraryCatalog>?): CompletableDeferred<Boolean> {
        stopOffline()
        val loaded = CompletableDeferred<Boolean>()
        if (offlineValue != null) {
            pending = false
            mutableState.value = LibraryState.Loaded(offlineValue(), client = null)
            loaded.complete(true)
            return loaded
        }
        if (catalogs == null) {
            loaded.complete(false)
            return loaded
        }
        offlineJob = scope.launch {
            mixed(catalogs).collect { catalog ->
                val data = withContext(offlineDispatcher) { (readOffline ?: read)(catalog, value) }
                pending = false
                mutableState.value = LibraryState.Loaded(data, client = null, checking = source == null && phone != null)
                loaded.complete(true)
            }
        }.also { it.invokeOnCompletion { loaded.complete(false) } }
        return loaded
    }

    private companion object {
        const val EARLY_OFFLINE_MS = 1_500L
    }

    private fun stopOffline() {
        offlineJob?.cancel()
        offlineJob = null
    }
}
