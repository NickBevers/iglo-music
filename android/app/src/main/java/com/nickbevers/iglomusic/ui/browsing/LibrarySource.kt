package com.nickbevers.iglomusic.ui.browsing

import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

// Browsing uses this source on the main dispatcher.
internal class LibrarySource(
    private val connect: suspend () -> LibraryClient,
    private val scope: CoroutineScope,
    private val waitBeforeRetry: suspend () -> Unit = { delay(RETRY_MS) },
) {
    constructor(
        connection: LibraryConnection,
        scope: CoroutineScope,
        waitBeforeRetry: suspend () -> Unit = { delay(RETRY_MS) },
    ) : this(connect = {
        when (val result = connection.resolve()) {
            is LibraryConnection.Result.Connected -> connection.client(result.address)
            is LibraryConnection.Result.NeedsTrust -> throw LibraryError.TrustRequired()
            is LibraryConnection.Result.Failed -> throw listOfNotNull(result.away, result.home)
                .minByOrNull { it.priority } ?: LibraryError.Unreachable()
        }
    }, scope = scope, waitBeforeRetry = waitBeforeRetry)

    private val unavailable = MutableStateFlow(false)
    val unreachable: Boolean get() = unavailable.value
    private var client: LibraryClient? = null
    private var flight: Probe? = null
    private val listeners = mutableSetOf<(Result<LibraryClient>) -> Unit>()
    private var polling: Job? = null
    private var networkWatch: Job? = null
    private var observedNetwork = false
    private var lastNetwork: Any? = null

    suspend fun client(reconnect: Boolean): LibraryClient {
        if (reconnect) return probe(notify = unreachable).await().getOrThrow()
        if (unreachable) throw LibraryError.Unreachable()
        val running = flight?.result?.takeUnless { it.isCompleted }
        return running?.await()?.getOrThrow() ?: client ?: probe(notify = false).await().getOrThrow()
    }

    /** Counts [changed] calls, so a hidden view can tell that its data is out of date. */
    var changes = 0
        private set

    /** The library changed, for example after a delete. Visible views load it again. */
    fun changed() {
        changes++
        val current = client ?: return
        listeners.toList().forEach { it(Result.success(current)) }
    }

    fun isCurrent(loaded: LibraryClient?): Boolean = loaded != null && loaded === client

    fun forget(failed: LibraryClient) {
        if (client === failed) {
            client = null
            unavailable.value = true
        }
    }

    fun watch(networks: Flow<Any?>, listener: (Result<LibraryClient>) -> Unit): () -> Unit {
        listeners += listener
        if (polling == null) {
            polling = scope.launch {
                unavailable.collectLatest { offline ->
                    if (offline) {
                        while (true) {
                            waitBeforeRetry()
                            if (listeners.isEmpty()) break
                            probe(notify = true).await()
                        }
                    }
                }
            }
            networkWatch = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var afterFlight: Job? = null
                networks.distinctUntilChanged().collect { network ->
                    if (listeners.isEmpty()) return@collect
                    val changed = observedNetwork && lastNetwork != network
                    val initiallyOffline = !observedNetwork && network == null
                    observedNetwork = true
                    lastNetwork = network
                    if (initiallyOffline && client == null && flight == null) unavailable.value = true
                    if (changed) {
                        val running = flight?.result
                        val retry = probe(notify = true)
                        afterFlight?.cancel()
                        if (running === retry) afterFlight = launch {
                            if (retry.await().exceptionOrNull() is LibraryError.Unreachable && listeners.isNotEmpty()) {
                                probe(notify = true)
                            }
                        }
                    }
                }
            }
        }
        return {
            listeners -= listener
            if (listeners.isEmpty()) {
                scope.launch {
                    // A tab switch can hide one load and show another in the same turn.
                    yield()
                    if (listeners.isEmpty()) {
                        polling?.cancel()
                        polling = null
                        networkWatch?.cancel()
                        networkWatch = null
                        flight?.result?.cancel()
                        flight = null
                    }
                }
            }
        }
    }

    private fun probe(notify: Boolean): Deferred<Result<LibraryClient>> {
        flight?.takeUnless { it.result.isCompleted }?.let {
            it.notify = it.notify || notify
            return it.result
        }
        val attempt = Probe(notify)
        attempt.result = scope.async(start = CoroutineStart.LAZY) {
            val result = try {
                Result.success(connect())
            } catch (error: LibraryError) {
                Result.failure(error)
            }
            val wasUnreachable = unreachable
            client = result.getOrNull()
            unavailable.value = result.exceptionOrNull() is LibraryError.Unreachable
            if (attempt.notify && (!wasUnreachable || !unreachable)) {
                listeners.toList().forEach { it(result) }
            }
            result
        }
        flight = attempt
        attempt.result.start()
        return attempt.result
    }

    private class Probe(var notify: Boolean) {
        lateinit var result: Deferred<Result<LibraryClient>>
    }

    private companion object {
        const val RETRY_MS = 30_000L
    }
}

private val LibraryError.priority: Int
    get() = when (this) {
        is LibraryError.KeyChanged -> 0
        is LibraryError.TrustRequired -> 1
        is LibraryError.WrongToken -> 2
        is LibraryError.NotALibrary -> 3
        is LibraryError.Server, is LibraryError.ResponseRead -> 4
        is LibraryError.Unreachable -> 5
    }
