package com.nickbevers.iglomusic.playback.remote

import android.net.ConnectivityManager
import android.os.SystemClock
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.connection.PlayerTarget
import com.nickbevers.iglomusic.connection.defaultPlayerNetworkChanges
import com.nickbevers.iglomusic.playback.Handoff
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
) : PlaybackController {
    constructor(
        scope: CoroutineScope,
        player: PlayerConnection,
        connectivity: ConnectivityManager,
        streamingAccess: StreamingAccess,
    ) : this(
        scope, player.targets, { it.transport() }, defaultPlayerNetworkChanges(connectivity),
        SystemClock::elapsedRealtime, libraryTrackIds = streamingAccess::libraryTrackIds,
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

    override fun playableTracks(tracks: List<PlaybackTrack>): Flow<Set<String>> = flow {
        val ids = tracks.mapTo(mutableSetOf()) { it.id }
        emit(ids)
        if (ids.isNotEmpty()) {
            val confirmed = libraryTrackIds(ids)?.intersect(ids)
            if (confirmed != null && confirmed != ids) emit(confirmed)
        }
    }

    override fun play(tracks: List<PlaybackTrack>, startIndex: Int, shuffle: Boolean, startPositionMs: Long?) {
        if (tracks.isEmpty()) return clear()
        val duration = tracks.getOrNull(startIndex)?.durationMs
        val body = playBody(tracks, startIndex, shuffle)
        enqueue {
            transport.post("api/play", body)
            if (startPositionMs != null) transport.post("api/seek", seekBody(startPositionMs, duration))
        }
    }

    override fun addToQueue(tracks: List<PlaybackTrack>, next: Boolean, onAdded: () -> Unit) {
        if (tracks.isEmpty()) return
        val body = json("tracks" to trackIds(tracks), "next" to next)
        enqueue {
            transport.post("api/queue/add", body)
            onAdded()
        }
    }

    override fun removeAt(index: Int) = post("api/queue/remove", json("index" to index))
    override fun move(from: Int, to: Int) = post("api/queue/move", json("from" to from, "to" to to))
    override fun clear() = post("api/queue/clear")
    override fun jumpTo(index: Int) = post("api/jump", json("index" to index))
    override fun playPause() = post("api/toggle")
    override fun next() = post("api/next")
    override fun previous() = post("api/previous")
    override fun stop() = post("api/stop")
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
    }

    override fun seekTo(positionMs: Long) = enqueue {
        val duration = synchronized(stateLock) { snapshot.currentTrack?.durationMs }
        transport.post("api/seek", seekBody(positionMs, duration))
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
                transport.getState().playback
            } catch (error: IOException) {
                val problem = if (error is PlayerHttpError && error.code == 401) Handoff.Problem.PI_TOKEN
                    else Handoff.Problem.PI_UNREACHABLE
                throw Handoff.Failed(problem)
            }

            override suspend fun pause() = command("api/pause")
            override suspend fun play(queue: Handoff.Queue) =
                command("api/play", playBody(queue.tracks, queue.index, false))
            override suspend fun seek(positionMs: Long) = command("api/seek", seekBody(positionMs, null))
            override suspend fun repeat(repeat: PlaybackRepeat) =
                command("api/repeat", json("mode" to repeat.name.lowercase()))
            override suspend fun resume() = command("api/resume")
            override suspend fun stop() = command("api/stop")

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
            block(pi)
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
        if (origin != lastOrigin) {
            lastOrigin = origin
            synchronized(stateLock) {
                slots.update(emptyList())
                snapshot = PlaybackState()
                playback.value = snapshot
            }
            playerVolume.value = 100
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
                writes.withLock { command(this) }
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
                val received = transport.getState()
                currentCoroutineContext().ensureActive()
                val state = received.playback
                synchronized(stateLock) {
                    snapshot = state.copy(queueSlots = slots.update(state.queue))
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
            if (now() - lastRead.value >= 90_000) connectionState.value = Connection.Stale
            else if (failed) connectionState.value = Connection.Unreachable
        }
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
