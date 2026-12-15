package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.playback.forPi
import com.nickbevers.iglomusic.offline.phone.isPhoneId
import android.net.ConnectivityManager
import android.os.SystemClock
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.connection.PlayerTarget
import com.nickbevers.iglomusic.connection.defaultPlayerNetworkChanges
import com.nickbevers.iglomusic.playback.Handoff
import com.nickbevers.iglomusic.playback.PLAY_CHECKPOINT_MS
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayEnd
import com.nickbevers.iglomusic.playback.PlayKey
import com.nickbevers.iglomusic.playback.PlayOutput
import com.nickbevers.iglomusic.playback.PlayRecorder
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackStatus
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.playback.StreamingAccess
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private const val EVENT_SILENCE_MS = 45_000L

internal class RemotePlaybackController(
    scope: CoroutineScope,
    private val targets: Flow<PlayerTarget?>,
    private val transportFor: (PlayerTarget) -> PlayerTransport,
    private val networkChanges: Flow<Unit> = flowOf(Unit),
    private val now: () -> Long,
    private val retryDelay: (Long) -> Long = { Random.nextLong(it * 8 / 10, it + 1) },
    private val libraryTrackIds: suspend (Set<String>) -> Set<String>? = { null },
    private val history: PiPlayHistory? = null,
    private val savedContext: PiQueueContext? = null,
    private val phoneMessage: (() -> String)? = null,
    private val phoneIds: StateFlow<Map<String, String>>? = null,
) : PlaybackController {
    constructor(
        scope: CoroutineScope,
        player: PlayerConnection,
        connectivity: ConnectivityManager,
        streamingAccess: StreamingAccess,
        listeningHistory: ListeningHistory,
        savedContext: PiQueueContext,
        phoneMessage: () -> String,
        phoneIds: StateFlow<Map<String, String>>,
    ) : this(
        scope, player.targets, { it.transport() }, defaultPlayerNetworkChanges(connectivity),
        SystemClock::elapsedRealtime, libraryTrackIds = streamingAccess::libraryTrackIds,
        history = PiPlayHistory(
            PlayRecorder(PlayOutput.PI, System::currentTimeMillis, listeningHistory::canResume, listeningHistory::record),
            SystemClock::elapsedRealtime,
        ),
        savedContext = savedContext, phoneMessage = phoneMessage, phoneIds = phoneIds,
    )

    enum class Connection { Connecting, Live, Stale, Unauthorized, Unreachable }

    private val connectionState = MutableStateFlow(Connection.Connecting)
    val connection: StateFlow<Connection> = connectionState
    private val playerVolume = MutableStateFlow(100)
    val volume: StateFlow<Int> = playerVolume
    private val errors = MutableSharedFlow<String>(extraBufferCapacity = 16)
    override val queueErrors: Flow<String> = errors
    override val unavailableQueueIds = flowOf(emptySet<String>())

    private val playback = MutableStateFlow(PlaybackState())
    private val stateLock = Any()
    private var snapshot = playback.value
    private var sampledAt = 0L
    private var queueContext: PlayContext? = null
    private var contextQueue: List<String>? = null
    private var expectedQueue: List<String>? = null
    private var editedQueue = false
    private var historyVersion = 0L
    private var writingHistory = 0
    private var persistedQueue: PiQueueContext.Saved? = null
    private val slots = PlayerQueueSlots()
    private var lastOrigin: PlayerOrigin? = null
    private val active = AtomicReference<Session?>()
    private var rejectedTarget: PlayerTarget? = null
    private val writes = Mutex()
    private val retries = MutableStateFlow(0)

    override val state = flow {
        coroutineScope {
            launch { targets.collectLatest(::connect) }
            emitAll(playback)
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(), playback.value)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun playableTracks(tracks: List<PlaybackTrack>): Flow<Set<String>> {
        val mappings = phoneIds?.takeIf { tracks.any { it.id.isPhoneId() } } ?: flowOf(emptyMap())
        return mappings.transformLatest { mapping ->
            val ids = tracks.mapNotNull { track -> track.forPi(mapping)?.let { track.id to it.id } }.toMap()
            emit(ids.keys)
            if (ids.isNotEmpty()) {
                val confirmed = libraryTrackIds(ids.values.toSet())
                if (confirmed != null) emit(ids.filterValues { it in confirmed }.keys)
            }
        }.distinctUntilChanged()
    }

    override fun play(
        tracks: List<PlaybackTrack>, startIndex: Int, shuffle: Boolean, startPositionMs: Long?, context: PlayContext?,
    ) {
        if (tracks.isEmpty()) return clear()
        if (tracks.any { it.id.isPhoneId() }) {
            val mapping = phoneIds?.value.orEmpty()
            val mapped = tracks.map { it.forPi(mapping) }
            if (null in mapped) phoneMessage?.let { errors.tryEmit(it()) }
            if (mapped.getOrNull(startIndex) == null) return
            val index = mapped.take(startIndex).count { it != null }
            play(mapped.filterNotNull(), index, shuffle, startPositionMs, context)
            return
        }
        val duration = tracks.getOrNull(startIndex)?.durationMs
        val body = playBody(tracks, startIndex, shuffle)
        enqueue {
            transport.post("api/play", body)
            replaceQueueContext(tracks, context, end = PlayEnd.MOVED_ON)
            if (startPositionMs != null) transport.post("api/seek", seekBody(startPositionMs, duration))
        }
    }

    override fun addToQueue(tracks: List<PlaybackTrack>, next: Boolean, onAdded: () -> Unit) {
        if (tracks.isEmpty()) return
        val mapping = phoneIds?.value.orEmpty()
        val queue = tracks.mapNotNull { it.forPi(mapping) }
        if (queue.size != tracks.size) phoneMessage?.let { errors.tryEmit(it()) }
        if (queue.isEmpty()) return
        val body = json("tracks" to trackIds(queue), "next" to next)
        enqueue {
            transport.post("api/queue/add", body)
            synchronized(stateLock) { editedQueue = true }
            onAdded()
        }
    }

    override fun removeAt(index: Int) = enqueue {
        transport.post("api/queue/remove", json("index" to index))
        synchronized(stateLock) { editedQueue = true }
    }
    override fun move(from: Int, to: Int) = post("api/queue/move", json("from" to from, "to" to to))
    override fun clear() = enqueue {
        transport.post("api/queue/clear", null)
        replaceQueueContext(emptyList(), null, end = PlayEnd.STOPPED)
    }
    override fun jumpTo(index: Int) = enqueue {
        transport.post("api/jump", json("index" to index))
        synchronized(stateLock) {
            if (snapshot.currentIndex != index) history?.finish(PlayEnd.MOVED_ON) else history?.seek(0)
        }
    }
    override fun playPause() = post("api/toggle")
    override fun next() = enqueue {
        transport.post("api/next", null)
        finishHistory(PlayEnd.MOVED_ON)
    }
    override fun previous() = enqueue {
        transport.post("api/previous", null)
        synchronized(stateLock) {
            val position = snapshot.positionMs + if (snapshot.status == PlaybackStatus.PLAYING) now() - sampledAt else 0
            if (snapshot.currentIndex > 0 && position <= 3_000) history?.finish(PlayEnd.MOVED_ON)
            else history?.seek(0)
        }
    }
    override fun stop() = enqueue {
        transport.post("api/stop", null)
        finishHistory(PlayEnd.STOPPED)
    }
    fun pause() = post("api/pause")
    override fun setShuffle(enabled: Boolean) = post("api/shuffle", json("on" to enabled))
    override fun setRepeat(repeat: PlaybackRepeat) = post("api/repeat", json("mode" to repeat.name.lowercase()))

    override fun previousTrack() = enqueue {
        val state = synchronized(stateLock) { snapshot }
        if (state.queue.size < 2) return@enqueue
        val index = when {
            state.currentIndex > 0 -> state.currentIndex - 1
            state.currentIndex == 0 && state.repeat == PlaybackRepeat.ALL -> state.queue.lastIndex
            else -> return@enqueue
        }
        transport.post("api/jump", json("index" to index))
        finishHistory(PlayEnd.MOVED_ON)
    }

    override fun seekTo(positionMs: Long) = enqueue {
        val duration = synchronized(stateLock) { snapshot.currentTrack?.durationMs }
        val position = positionMs.coerceAtLeast(0).cappedAtDuration(duration)
        transport.post("api/seek", seekBody(position, duration))
        synchronized(stateLock) { history?.seek(position) }
    }

    fun setVolume(volume: Int) {
        val session = active.get()
        if (session == null) reportNoSession() else session.volumeTarget.value = VolumeTarget(volume.coerceIn(0, 100))
    }

    fun stepVolume(direction: Int): Int {
        val from = active.get()?.volumeTarget?.value?.value ?: volume.value
        return steppedPiVolume(from, direction).also(::setVolume)
    }

    fun retry() {
        retries.updateAndGet { it + 1 }
    }

    suspend fun withHandoff(block: suspend (Handoff.Pi) -> Handoff.Result): Handoff.Result = writes.withLock {
        val target = targets.first() ?: throw Handoff.Failed(Handoff.Problem.PI_UNREACHABLE)
        val transport = transportFor(target)
        val pi = object : Handoff.Pi {
            override suspend fun freshState(): PlaybackState = try {
                val state = transport.getState().playback
                synchronized(stateLock) {
                    if (target.origin != lastOrigin) resetOrigin(target.origin)
                    observeHistory(state.copy(queueSlots = slots.update(state.queue)), target.origin)
                }
            } catch (error: IOException) {
                val problem = if (error is PlayerHttpError && error.code == 401) Handoff.Problem.PI_TOKEN
                    else Handoff.Problem.PI_UNREACHABLE
                throw Handoff.Failed(problem)
            }

            override suspend fun pause() {
                command("api/pause")
                synchronized(stateLock) { history?.pause() }
            }
            override suspend fun play(queue: Handoff.Queue) {
                command("api/play", playBody(queue.tracks, queue.index, false))
                replaceQueueContext(
                    queue.tracks, queue.context, key = queue.playKey, index = queue.index, end = PlayEnd.STOPPED,
                )
            }
            override suspend fun seek(positionMs: Long) = command("api/seek", seekBody(positionMs, null))
            override suspend fun repeat(repeat: PlaybackRepeat) =
                command("api/repeat", json("mode" to repeat.name.lowercase()))
            override suspend fun resume() = command("api/resume")
            override suspend fun stop() {
                command("api/stop")
                finishHistory(PlayEnd.STOPPED)
            }

            private suspend fun command(path: String, body: JSONObject? = null) {
                try {
                    transport.post(path, body)
                } catch (error: PlayerHttpError) {
                    throw when (error.code) {
                        400 -> Handoff.Failed(Handoff.Problem.PI_QUEUE)
                        401 -> Handoff.Failed(Handoff.Problem.PI_TOKEN)
                        else -> error
                    }
                } catch (_: IOException) {
                    throw Handoff.Failed(Handoff.Problem.PI_UNREACHABLE)
                }
            }
        }
        try {
            historyWrite { block(pi) }
        } finally {
            active.get()?.requestState()
        }
    }

    private class VolumeTarget(val value: Int)

    private fun post(path: String, body: JSONObject? = null) = enqueue { transport.post(path, body) }

    private fun enqueue(command: suspend Session.() -> Unit) {
        val sent = active.get()?.commands?.trySend { execute(command) }
        if (sent?.isSuccess != true) reportNoSession()
    }

    private fun reportNoSession() {
        errors.tryEmit("Connect to the player before sending a command.")
    }

    private suspend fun connect(target: PlayerTarget?) {
        val origin = target?.origin
        synchronized(stateLock) {
            if (origin != lastOrigin) resetOrigin(origin)
        }
        if (target == null) {
            connectionState.value = Connection.Unreachable
            return
        }
        if (rejectedTarget?.sameSettingsAs(target) == true) {
            connectionState.value = Connection.Unauthorized
            return
        }
        rejectedTarget = null
        connectionState.value = Connection.Connecting
        val session = Session(transportFor(target))
        active.set(session)
        try {
            session.run()
        } catch (_: Unauthorized) {
            rejectedTarget = target
            session.deactivate()
            connectionState.value = Connection.Unauthorized
            errors.tryEmit("The player token was rejected.")
        } finally {
            session.deactivate()
            synchronized(stateLock) {
                history?.disconnect()
                persistQueue(snapshot)
            }
        }
    }

    private class Unauthorized : Exception()
    private class FetchResult(val request: Long, val succeeded: Boolean)

    private inner class Session(val transport: PlayerTransport) {
        val commands = Channel<suspend Session.() -> Unit>(Channel.UNLIMITED)
        val volumeTarget = MutableStateFlow<VolumeTarget?>(null)
        private val requested = MutableStateFlow(0L)
        private val completed = MutableStateFlow(FetchResult(0L, false))

        private val healthLock = Any()
        private val lastRead = MutableStateFlow(now())
        private var failed = false

        fun deactivate() = synchronized(healthLock) {
            active.compareAndSet(this, null)
            commands.cancel()
        }

        suspend fun run(): Unit = coroutineScope {
            launch {
                combine(networkChanges, retries) { _, _ -> Unit }.collectLatest { followEvents() }
            }
            launch { fetchStates() }
            launch {
                while (true) {
                    delay(60_000)
                    requestState()
                }
            }
            launch {
                playback.map { it.status }.distinctUntilChanged().collectLatest { status ->
                    if (status != PlaybackStatus.PLAYING) return@collectLatest
                    while (true) {
                        delay(250)
                        samplePosition()
                    }
                }
            }
            if (history != null) launch {
                playback.map { it.status }.distinctUntilChanged().collectLatest { status ->
                    if (status != PlaybackStatus.PLAYING) return@collectLatest
                    while (true) {
                        delay(PLAY_CHECKPOINT_MS)
                        requestState()
                    }
                }
            }
            launch {
                lastRead.collectLatest { readAt ->
                    delay((readAt + 90_000 - now()).coerceAtLeast(0))
                    synchronized(healthLock) { updateHealth() }
                }
            }
            launch {
                volumeTarget.collectLatest { target ->
                    if (target == null) return@collectLatest
                    delay(100)
                    commands.send {
                        if (volumeTarget.value === target) {
                            execute {
                                if (volumeTarget.value !== target) return@execute
                                try {
                                    transport.post("api/volume", json("volume" to target.value))
                                    playerVolume.value = target.value
                                } finally {
                                    volumeTarget.compareAndSet(target, null)
                                }
                            }
                        }
                    }
                }
            }
            for (command in commands) command(this@Session)
        }

        suspend fun execute(command: suspend Session.() -> Unit) {
            try {
                writes.withLock { historyWrite { command(this) } }
            } catch (error: IOException) {
                if (error is PlayerHttpError && error.code == 401) throw Unauthorized()
                reportCommandFailure(error)
            }
            requestState()
        }

        private suspend fun followEvents() {
            var backoff = 1_000L
            while (true) {
                if (fetchAfterRequest() && followStream()) backoff = 1_000
                delay(retryDelay(backoff))
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        }

        private suspend fun followStream(): Boolean = coroutineScope {
            val openedAt = AtomicReference<Long?>(null)
            val lastByte = MutableStateFlow(now())
            val stream = launch {
                fun receivedBytes() {
                    lastByte.value = now()
                }
                try {
                    transport.openEvents(
                        onOpen = {
                            openedAt.set(now())
                            receivedBytes()
                        },
                        onRead = ::receivedBytes,
                        onState = { requestState() },
                    )
                } catch (error: IOException) {
                    if (error is PlayerHttpError && error.code == 401) throw Unauthorized()
                }
            }
            val watchdog = launch {
                lastByte.collectLatest { readAt ->
                    delay((readAt + EVENT_SILENCE_MS - now()).coerceAtLeast(0))
                    if (now() - lastByte.value >= EVENT_SILENCE_MS) stream.cancel()
                }
            }
            stream.join()
            watchdog.cancel()
            openedAt.get()?.let { now() - it >= 10_000 } == true
        }

        fun requestState(): Long = requested.updateAndGet { it + 1 }

        private suspend fun fetchAfterRequest(): Boolean {
            val request = requestState()
            return completed.first { it.request >= request }.succeeded
        }

        // Requests waiting for the rate limit share a fetch. Requests during a fetch share the next one.
        // This worker is the only publisher, so an older response cannot overwrite a newer one.
        private suspend fun fetchStates() {
            var nextFetchAt = now()
            while (true) {
                requested.first { it > completed.value.request }
                delay((nextFetchAt - now()).coerceAtLeast(0))
                val request = requested.value
                nextFetchAt = now() + 1_000
                completed.value = FetchResult(request, fetch())
            }
        }

        private suspend fun fetch(): Boolean =
            try {
                val version = synchronized(stateLock) { historyVersion }
                val received = transport.getState()
                currentCoroutineContext().ensureActive()
                val state = received.playback
                synchronized(stateLock) {
                    val observed = state.copy(queueSlots = slots.update(state.queue))
                    val origin = lastOrigin
                    snapshot = if (writingHistory == 0 && historyVersion == version && origin != null) {
                        observeHistory(observed, origin)
                    } else observed.copy(context = queueContext, playKey = history?.key)
                    sampledAt = now()
                    playback.value = snapshot
                }
                playerVolume.value = received.volume
                readSucceeded()
                true
            } catch (error: IOException) {
                if (error is PlayerHttpError && error.code == 401) throw Unauthorized()
                readFailed()
                false
            }

        private fun readSucceeded() = synchronized(healthLock) {
            if (active.get() !== this) return@synchronized
            lastRead.value = now()
            failed = false
            connectionState.value = Connection.Live
        }

        private fun readFailed() = synchronized(healthLock) {
            failed = true
            updateHealth()
        }

        private fun updateHealth() {
            if (active.get() !== this) return
            if (now() - lastRead.value >= 90_000) {
                if (connectionState.value != Connection.Stale) synchronized(stateLock) {
                    history?.disconnect()
                    persistQueue(snapshot)
                }
                connectionState.value = Connection.Stale
            } else if (failed) connectionState.value = Connection.Unreachable
        }
    }

    private suspend fun <T> historyWrite(command: suspend () -> T): T {
        synchronized(stateLock) { writingHistory++ }
        try {
            return command()
        } finally {
            synchronized(stateLock) {
                writingHistory--
                historyVersion++
            }
        }
    }

    private fun finishHistory(end: PlayEnd) {
        synchronized(stateLock) {
            history?.finish(end)
            persistQueue(snapshot)
        }
    }

    private fun resetOrigin(origin: PlayerOrigin?) {
        history?.replace(end = PlayEnd.STOPPED)
        lastOrigin = origin
        queueContext = null
        persistedQueue = null
        contextQueue = null
        expectedQueue = null
        editedQueue = false
        slots.update(emptyList())
        snapshot = PlaybackState()
        playback.value = snapshot
        playerVolume.value = 100
    }

    private fun replaceQueueContext(
        tracks: List<PlaybackTrack>,
        context: PlayContext?,
        key: PlayKey? = null,
        index: Int = -1,
        end: PlayEnd,
    ) = synchronized(stateLock) {
        val trackId = tracks.getOrNull(index)?.id
        history?.replace(key, trackId, end)
        val ids = tracks.map { it.id }.sorted()
        contextQueue = ids
        expectedQueue = ids
        editedQueue = false
        queueContext = context
        persistedQueue = null
        lastOrigin?.let { savedContext?.save(it, ids, PiQueueContext.Saved(context, key, trackId, index)) }
    }

    private fun observeHistory(state: PlaybackState, origin: PlayerOrigin): PlaybackState {
        val ids = state.queue.map { it.id }.sorted()
        val expected = expectedQueue
        expectedQueue = null
        if (expected != null && ids != expected) history?.replace(end = PlayEnd.STOPPED)
        if (contextQueue != ids) {
            if (!editedQueue) {
                val saved = savedContext?.load(origin, ids)
                queueContext = saved?.context
                if (contextQueue == null && saved?.playKey != null && state.currentIndex == saved.index &&
                    state.currentTrack?.id == saved.trackId &&
                    (state.repeat == PlaybackRepeat.OFF || state.positionMs >= saved.positionMs)
                ) history?.replace(saved.playKey, saved.trackId, PlayEnd.STOPPED)
            }
            contextQueue = ids
            persistedQueue = null
        }
        editedQueue = false
        history?.observe(state, queueContext)
        persistQueue(state)
        return state.copy(context = queueContext, playKey = history?.key)
    }

    private fun persistQueue(state: PlaybackState) {
        val origin = lastOrigin ?: return
        val ids = contextQueue ?: return
        val key = history?.key
        val prior = persistedQueue
        if (prior != null && prior.context == queueContext && prior.playKey == key &&
            prior.trackId == state.currentTrack?.id && prior.index == state.currentIndex
        ) return
        val value = PiQueueContext.Saved(queueContext, key, state.currentTrack?.id, state.currentIndex, state.positionMs)
        savedContext?.save(origin, ids, value)
        persistedQueue = value
    }

    private fun reportCommandFailure(error: IOException) {
        val message = when ((error as? PlayerHttpError)?.code) {
            400 -> "This action is invalid for the current queue."
            502 -> "The player could not reach the library."
            else -> "Could not send the command to the player."
        }
        errors.tryEmit(message)
    }

    private fun samplePosition() = synchronized(stateLock) {
        val state = snapshot
        if (state.status != PlaybackStatus.PLAYING) return
        val duration = state.currentTrack?.durationMs ?: return
        val elapsed = (now() - sampledAt).coerceAtLeast(0)
        val position = state.positionMs + elapsed.coerceAtMost(Long.MAX_VALUE - state.positionMs)
        playback.value = state.copy(positionMs = position.cappedAtDuration(duration))
    }
}

private fun json(vararg fields: Pair<String, Any>): JSONObject = JSONObject().apply {
    for ((key, value) in fields) put(key, value)
}

private fun trackIds(tracks: List<PlaybackTrack>) = JSONArray(tracks.map { it.id })

private fun playBody(tracks: List<PlaybackTrack>, index: Int, shuffle: Boolean) =
    json("tracks" to trackIds(tracks), "index" to index, "shuffle" to shuffle)

internal fun steppedPiVolume(volume: Int, direction: Int): Int =
    (volume + direction.coerceIn(-1, 1) * 5).coerceIn(0, 100)

private fun seekBody(positionMs: Long, durationMs: Long?): JSONObject {
    val position = positionMs.coerceAtLeast(0).cappedAtDuration(durationMs)
    return json("position" to position / 1000.0)
}
