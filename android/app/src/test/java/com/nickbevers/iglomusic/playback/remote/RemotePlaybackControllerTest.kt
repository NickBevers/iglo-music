package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.connection.PlayerTarget
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackStatus
import com.nickbevers.iglomusic.playback.remote.RemotePlaybackController.Connection
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemotePlaybackControllerTest {
    @Test
    fun readsStateBeforeOpeningAndCoalescesEventsDuringTheRateLimitAndAnInflightRead() = runTest {
        val rig = Rig(this)
        val firstRead = CompletableDeferred<PlayerSnapshot>()
        rig.player.read = { firstRead.await() }
        rig.subscribe()
        assertEquals(listOf("state"), rig.player.calls.map(Call::path))

        firstRead.complete(snapshot(volume = 10, version = 200))
        runCurrent()
        assertEquals(listOf("state", "events"), rig.player.calls.map(Call::path))
        assertEquals(10, rig.controller.volume.value)

        val slowRead = CompletableDeferred<PlayerSnapshot>()
        rig.player.read = { slowRead.await() }
        repeat(30) {
            rig.player.stream?.state()
            runCurrent()
        }
        rig.advance(999)
        assertEquals(listOf(0L), rig.player.fetchTimes())
        rig.advance(1)
        assertEquals(listOf(0L, 1_000L), rig.player.fetchTimes())

        repeat(30) {
            rig.player.stream?.state()
            runCurrent()
        }
        rig.advance(1_500)
        assertEquals(listOf(0L, 1_000L), rig.player.fetchTimes())
        assertEquals(1, rig.player.maxConcurrentReads)
        rig.player.read = { snapshot(volume = 30, version = 1) }
        slowRead.complete(snapshot(volume = 20, version = 201))
        runCurrent()
        assertEquals(listOf(0L, 1_000L, 2_500L), rig.player.fetchTimes())
        assertEquals(30, rig.controller.volume.value)
        rig.advance(1_000)
        assertEquals(3, rig.player.fetchTimes().size)
    }

    @Test
    fun dropsAResponseThatArrivesAfterItsTargetWasReplaced() = runTest {
        val rig = Rig(this)
        val late = CompletableDeferred<Unit>()
        rig.player.read = {
            withContext(NonCancellable) { late.await() }
            snapshot(volume = 13)
        }
        rig.subscribe()
        val seen = mutableListOf<Int>()
        backgroundScope.launch { rig.controller.volume.toList(seen) }
        runCurrent()
        rig.targets.value = target("replacement_bearer")
        runCurrent()
        rig.player.read = { snapshot(volume = 42) }
        late.complete(Unit)
        runCurrent()
        assertEquals(42, rig.controller.volume.value)
        assertFalse(13 in seen)
    }

    @Test
    fun backsOffAtTheCapAndResetsOnNetworkChanges() = runTest {
        val rig = Rig(this)
        rig.player.streamError = IOException()
        rig.subscribe()
        val delays = listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L)
        for ((index, wait) in delays.withIndex()) {
            assertEquals(delays.take(index + 1), rig.backoffs)
            rig.advance(wait - 1)
            assertEquals(index + 1, rig.player.eventTimes().size)
            rig.advance(1)
        }
        assertEquals(7, rig.player.eventTimes().lastIndex)

        rig.player.streamError = null
        rig.network.value++
        runCurrent()
        rig.advance(1_000)
        assertEquals(9, rig.player.eventTimes().size)
        rig.player.stream?.drop()
        runCurrent()
        assertEquals(1_000L, rig.backoffs.last())

        rig.player.streamError = IOException()
        rig.advance(1_000)
        assertEquals(2_000L, rig.backoffs.last())
        rig.network.value++
        runCurrent()
        rig.advance(1_000)
        assertEquals(1_000L, rig.backoffs.last())
    }

    @Test
    fun onlyAStreamThatStaysOpenForTenSecondsResetsBackoff() = runTest {
        val rig = Rig(this)
        rig.player.streamError = IOException("The player returned an invalid event stream.")
        rig.subscribe()
        assertEquals(listOf(1_000L), rig.backoffs)
        rig.advance(1_000)
        assertEquals(listOf(1_000L, 2_000L), rig.backoffs)

        rig.player.streamError = null
        rig.advance(2_000)
        rig.advance(9_999)
        checkNotNull(rig.player.stream).drop()
        runCurrent()
        assertEquals(4_000L, rig.backoffs.last())

        rig.advance(4_000)
        rig.advance(10_000)
        checkNotNull(rig.player.stream).drop()
        runCurrent()
        assertEquals(1_000L, rig.backoffs.last())
    }

    @Test
    fun reconnectsAfterFortyFiveSecondsWithoutBytesAndGoesStaleAfterNinety() = runTest {
        val rig = Rig(this)
        rig.subscribe()
        rig.advance(44_999)
        assertEquals(Connection.Live, rig.controller.connection.value)
        assertTrue(rig.player.stream != null)
        rig.advance(1)
        assertNull(rig.player.stream)
        rig.advance(1_000)
        assertEquals(listOf(0L, 46_000L), rig.player.eventTimes())
        rig.player.read = { throw IOException() }
        rig.advance(89_999)
        assertEquals(Connection.Unreachable, rig.controller.connection.value)
        rig.advance(1)
        assertEquals(Connection.Stale, rig.controller.connection.value)
        assertNull(rig.controller.state.value.error)
    }

    @Test
    fun keepalivesResetSilenceAndPollsRunOnlyWithStateCollectors() = runTest {
        val rig = Rig(this)
        rig.advance(90_000)
        assertTrue(rig.player.calls.isEmpty())

        val observer = rig.subscribe()
        val subscribedAt = currentTime
        rig.advance(30_000)
        rig.player.stream?.keepalive()
        rig.advance(29_999)
        assertEquals(listOf(subscribedAt), rig.player.fetchTimes())
        rig.advance(1)
        assertEquals(listOf(subscribedAt, subscribedAt + 60_000), rig.player.fetchTimes())
        assertEquals(listOf(subscribedAt), rig.player.eventTimes())
        assertEquals(Connection.Live, rig.controller.connection.value)

        observer.cancel()
        runCurrent()
        assertNull(rig.player.stream)
        val requests = rig.player.calls.toList()
        rig.controller.next()
        rig.controller.setVolume(32)
        rig.network.value++
        rig.advance(120_000)
        assertEquals(requests, rig.player.calls)
    }

    @Test
    fun aKeepaliveKeepsTheStreamOpenButDoesNotRefreshAnUnreadableState() = runTest {
        val rig = Rig(this)
        rig.subscribe()
        rig.player.read = { throw IOException() }
        repeat(3) {
            rig.advance(30_000)
            rig.player.stream?.keepalive()
        }
        assertEquals(listOf(0L), rig.player.eventTimes())
        assertEquals(listOf(0L, 60_000L), rig.player.fetchTimes())
        assertEquals(Connection.Stale, rig.controller.connection.value)
    }

    @Test
    fun refusesToRetryUnauthorizedCommandsThroughNetworkChangesAndResubscription() = runTest {
        val rig = Rig(this)
        val messages = rig.observeErrors()
        var observer = rig.subscribe()
        rig.player.postError = PlayerHttpError(401)
        rig.controller.next()
        rig.controller.previous()
        runCurrent()
        assertEquals(Connection.Unauthorized, rig.controller.connection.value)
        assertEquals(listOf("api/next"), rig.player.posts().map(Call::path))
        assertEquals(listOf("The player token was rejected."), messages)
        assertNull(rig.controller.state.value.error)
        observer.cancel()
        runCurrent()
        observer = rig.subscribe()
        rig.network.value++
        rig.targets.value = target()
        rig.advance(120_000)
        assertEquals(listOf(0L), rig.player.fetchTimes())

        rig.targets.value = target("new_player_token")
        runCurrent()
        assertEquals(Connection.Live, rig.controller.connection.value)
        assertEquals(listOf(0L, 120_000L), rig.player.fetchTimes())
        observer.cancel()
    }

    @Test
    fun retriesWhenTheOriginOrPinChangesEvenWithTheSameEmptyToken() = runTest {
        val initial = target(token = null)
        val replacements = listOf(
            target(token = null, host = "other.local"),
            target(token = null, fingerprint = "B".repeat(64)),
        )
        for (replacement in replacements) {
            val rig = Rig(this)
            rig.targets.value = initial
            rig.player.read = { throw PlayerHttpError(401) }
            val observer = rig.subscribe()
            assertEquals(Connection.Unauthorized, rig.controller.connection.value)

            rig.player.read = { snapshot() }
            rig.targets.value = replacement
            runCurrent()
            assertEquals(Connection.Live, rig.controller.connection.value)
            assertEquals(2, rig.player.fetchTimes().size)
            observer.cancel()
            runCurrent()
        }
    }

    @Test
    fun refusesToRetryUnauthorizedStateAndStreamReads() = runTest {
        for (failState in listOf(true, false)) {
            val rig = Rig(this)
            if (failState) rig.player.read = { throw PlayerHttpError(401) }
            else rig.player.streamError = PlayerHttpError(401)
            val observer = rig.subscribe()
            assertEquals(Connection.Unauthorized, rig.controller.connection.value)
            val calls = rig.player.calls.toList()
            rig.advance(120_000)
            assertEquals(calls, rig.player.calls)
            observer.cancel()
            runCurrent()
        }
    }

    @Test
    fun mapsThePiStateAndInterpolatesPlayingPositionUpToDuration() = runTest {
        val rig = Rig(this)
        rig.player.read = {
            snapshot(status = "playing", position = 1.125, shuffle = true, repeat = "all", volume = 82)
        }
        rig.subscribe()
        val controller = rig.controller
        assertEquals(PlaybackStatus.PLAYING, controller.state.value.status)
        assertEquals(1_125L, controller.state.value.positionMs)
        assertEquals("a", controller.state.value.currentTrack?.id)
        assertEquals(listOf("a", "b"), controller.state.value.queue.map { it.id })
        assertEquals(true, controller.state.value.shuffle)
        assertEquals(PlaybackRepeat.ALL, controller.state.value.repeat)
        assertEquals(82, controller.volume.value)
        rig.advance(250)
        assertEquals(1_375L, controller.state.value.positionMs)
        rig.advance(1_500)
        assertEquals(2_500L, controller.state.value.positionMs)

        for ((raw, status) in listOf(
            "paused" to PlaybackStatus.PAUSED,
            "loading" to PlaybackStatus.BUFFERING,
            "stopped" to PlaybackStatus.STOPPED,
        )) {
            rig.replaceState(snapshot(status = raw, position = 0.125, repeat = "one", error = "Pi error"))
            assertEquals(status, controller.state.value.status)
            assertEquals(125L, controller.state.value.positionMs)
            assertEquals(PlaybackRepeat.ONE, controller.state.value.repeat)
            assertEquals("Pi error", controller.state.value.error)
        }
        rig.replaceState(snapshot(status = "stopped", ids = emptyList(), index = -1))
        assertEquals(-1, controller.state.value.currentIndex)
        assertEquals(0L, controller.state.value.positionMs)
        assertNull(controller.state.value.currentTrack)
        assertNull(controller.state.value.error)
    }

    @Test
    fun unknownDurationDoesNotCapPiPositionPositionTicksOrSeeks() = runTest {
        for (duration in listOf(0.0, -1.0)) {
            val rig = Rig(this)
            rig.player.read = { snapshot(status = "playing", position = 12.5, duration = duration) }
            val observer = rig.subscribe()
            val controller = rig.controller
            assertEquals(12_500L, controller.state.value.positionMs)
            rig.advance(250)
            assertEquals(12_750L, controller.state.value.positionMs)
            controller.seekTo(18_750)
            controller.play(controller.state.value.queue, startPositionMs = 20_250)
            runCurrent()
            assertEquals(listOf("api/seek", "api/play", "api/seek"), rig.player.posts().map(Call::path))
            assertEquals(18.75, rig.player.posts()[0].body?.getDouble("position"))
            assertEquals(20.25, rig.player.posts()[2].body?.getDouble("position"))
            observer.cancel()
            runCurrent()
        }
    }

    @Test
    fun fiveCommandsRunInOrderBeforeAStateFetchCanFinish() = runTest {
        val rig = Rig(this)
        rig.subscribe()
        val fetch = CompletableDeferred<PlayerSnapshot>()
        rig.player.read = { fetch.await() }
        rig.controller.next()
        rig.advance(1_000)
        assertEquals(listOf(0L, 1_000L), rig.player.fetchTimes())
        repeat(4) { rig.controller.next() }
        runCurrent()
        assertEquals(List(5) { "api/next" }, rig.player.posts().map(Call::path))
        assertEquals(1_000L, currentTime)
        fetch.complete(snapshot())
        runCurrent()
        rig.advance(1_000)
        assertEquals(listOf(0L, 1_000L, 2_000L), rig.player.fetchTimes())
        rig.advance(5_000)
        assertEquals(3, rig.player.fetchTimes().size)
    }

    @Test
    fun reportsCommandsDroppedWithoutASession() = runTest {
        val rig = Rig(this)
        val messages = rig.observeErrors()
        rig.controller.next()
        rig.controller.setVolume(35)
        runCurrent()
        assertEquals(List(2) { "Connect to the player before sending a command." }, messages)
        assertTrue(rig.player.calls.isEmpty())
    }

    @Test
    fun keepsSlotsForDuplicateOccurrencesAndTracksThatMoveOrSurviveRemoval() = runTest {
        val rig = Rig(this)
        rig.player.read = { snapshot(ids = listOf("a", "b", "a", "c")) }
        rig.subscribe()
        val (a, b, secondA, c) = rig.controller.state.value.queueSlots
        assertEquals(4, setOf(a, b, secondA, c).size)
        rig.replaceState(snapshot(ids = listOf("c", "a", "a", "b")))
        assertEquals(listOf(c, a, secondA, b), rig.controller.state.value.queueSlots)
        rig.replaceState(snapshot(ids = listOf("a", "c", "b")))
        assertEquals(listOf(a, c, b), rig.controller.state.value.queueSlots)
    }

    @Test
    fun uploadedPhoneSongsUseLibraryIdsForPlayAndQueue() = runTest {
        val mapping = MutableStateFlow(mapOf("local:sent" to "saved"))
        val rig = Rig(this, mapping)
        rig.subscribe()
        val controller = rig.controller
        val (a, b) = controller.state.value.queue
        val tracks = listOf(a.copy(id = "local:missing"), a.copy(id = "local:sent"), b)
        assertEquals(setOf("local:sent", "b"), controller.playableTracks(tracks).first())
        controller.play(tracks, 1)
        controller.addToQueue(tracks, next = true)
        runCurrent()
        val posts = rig.player.posts()
        assertEquals(2, posts.size)
        assertEquals(0, posts.first().body?.getInt("index"))
        for (post in posts) assertEquals("""["saved","b"]""", post.body?.getJSONArray("tracks").toString())
    }

    @Test
    fun phoneSongsStayOutOfAvailabilityChecksAndPiCommands() = runTest {
        val rig = Rig(this) { ids ->
            assertEquals(setOf("a", "b"), ids)
            ids
        }
        rig.subscribe()
        val controller = rig.controller
        val errors = rig.observeErrors()
        val (a, b) = controller.state.value.queue
        val phone = a.copy(id = "local:abc")
        val mixed = listOf(a, phone, b)
        assertEquals(listOf(setOf("a", "b")), controller.playableTracks(mixed).toList())
        controller.play(mixed, 2)
        controller.addToQueue(mixed, next = false)
        controller.play(listOf(phone))
        runCurrent()
        val posts = rig.player.posts()
        assertEquals(2, posts.size)
        assertEquals(1, posts.first().body?.getInt("index"))
        for (post in posts) assertEquals("""["a","b"]""", post.body?.getJSONArray("tracks").toString())
        assertEquals(listOf("phone", "phone", "phone"), errors)
    }

    @Test
    fun sendsCommandsInOrderAndCoalescesRefreshes() = FakePlayer().use { server ->
        runTest {
            val token = "private_player_test_token"
            val http = PlayerTarget(server.origin, server.fingerprint, token).transport()
            val rig = Rig(this)
            rig.player.send = { path, body -> runBlocking { http.post(path, body) } }
            rig.player.read = { snapshot(repeat = "all") }
            rig.subscribe()
            val controller = rig.controller
            val tracks = controller.state.value.queue
            var added = false
            controller.play(tracks, 1, true, startPositionMs = 1_250)
            controller.addToQueue(tracks, next = true) { added = true }
            controller.removeAt(1)
            controller.move(0, 1)
            controller.clear()
            controller.jumpTo(0)
            controller.playPause()
            controller.next()
            controller.previous()
            controller.previousTrack()
            controller.seekTo(99_000)
            controller.setShuffle(false)
            controller.setRepeat(PlaybackRepeat.ONE)
            controller.stop()
            controller.pause()

            controller.setVolume(20)
            rig.advance(40)
            controller.setVolume(30)
            rig.advance(59)
            controller.setVolume(40)
            rig.advance(99)
            assertFalse(rig.player.posts().any { it.path == "api/volume" })
            rig.advance(802)

            val expected = listOf(
                "api/play" to """{"tracks":["a","b"],"index":1,"shuffle":true}""",
                "api/seek" to """{"position":1.25}""",
                "api/queue/add" to """{"tracks":["a","b"],"next":true}""",
                "api/queue/remove" to """{"index":1}""",
                "api/queue/move" to """{"from":0,"to":1}""",
                "api/queue/clear" to null,
                "api/jump" to """{"index":0}""",
                "api/toggle" to null,
                "api/next" to null,
                "api/previous" to null,
                "api/jump" to """{"index":1}""",
                "api/seek" to """{"position":2.5}""",
                "api/shuffle" to """{"on":false}""",
                "api/repeat" to """{"mode":"one"}""",
                "api/stop" to null,
                "api/pause" to null,
                "api/volume" to """{"volume":40}""",
            )
            val posts = rig.player.posts()
            assertEquals(expected.map { it.first }, posts.map(Call::path))
            for ((post, pair) in posts.zip(expected)) {
                val expectedBody = pair.second
                if (expectedBody == null) assertNull(post.body)
                else {
                    val json = JSONObject(expectedBody)
                    val body = checkNotNull(post.body)
                    assertEquals(json.keys().asSequence().toSet(), body.keys().asSequence().toSet())
                    json.keys().forEach { key -> assertEquals(json.get(key).toString(), body.get(key).toString()) }
                }
            }
            val requests = server.requests.toList()
            assertEquals(expected.map { "/" + it.first }, requests.map { it.path })
            for ((request, post) in requests.zip(posts)) {
                assertEquals("POST", request.method)
                assertEquals("1", request.headers["x-iglo-request"])
                assertEquals("Bearer $token", request.headers["authorization"])
                assertFalse(request.path.contains(token))
                assertEquals(post.body?.toString().orEmpty(), request.body)
            }
            assertTrue(added)
            val calls = rig.player.calls.drop(2).map(Call::path)
            assertEquals(expected.map { it.first } + "state", calls)
        }
    }

    @Test
    fun waitsForDebounceBeforeSendingVolumeAndSkipsObsoleteTargets() = runTest {
        val rig = Rig(this)
        rig.subscribe()
        rig.controller.setVolume(10)
        runCurrent()
        rig.advance(75)
        rig.controller.setVolume(20)
        runCurrent()
        rig.advance(99)
        assertTrue(rig.player.posts().isEmpty())
        rig.advance(1)
        assertEquals(20, rig.player.posts().single().body?.getInt("volume"))
    }

    @Test
    fun reportsQueueAndLibraryErrorsOutsideThePlaybackState() = runTest {
        val rig = Rig(this)
        val messages = rig.observeErrors()
        rig.subscribe()
        rig.player.postError = PlayerHttpError(400)
        rig.controller.removeAt(88)
        runCurrent()
        rig.player.postError = PlayerHttpError(502)
        rig.controller.addToQueue(rig.controller.state.value.queue, false) { error("Add failed") }
        rig.advance(1_000)
        assertEquals(
            listOf("This action is invalid for the current queue.", "The player could not reach the library."),
            messages,
        )
        assertNull(rig.controller.state.value.error)
        assertEquals(Connection.Live, rig.controller.connection.value)
    }

    @Test
    fun emitsAllIdsUntilTheLibraryConfirmsWhichArePlayable() = runTest {
        val rig = Rig(this) { setOf("b", "other") }
        val tracks = snapshot().playback.queue
        assertEquals(listOf(setOf("a", "b"), setOf("b")), rig.controller.playableTracks(tracks).toList())
        val unknown = Rig(this)
        assertEquals(listOf(setOf("a", "b")), unknown.controller.playableTracks(tracks).toList())
        assertEquals(listOf(emptySet<String>()), rig.controller.unavailableQueueIds.toList())
    }

    private class Rig(
        private val scope: TestScope,
        mapping: MutableStateFlow<Map<String, String>>? = null,
        libraryTrackIds: suspend (Set<String>) -> Set<String>? = { null },
    ) {
        val targets = MutableStateFlow<PlayerTarget?>(target())
        val network = MutableStateFlow(0)
        val player = ScriptedTransport { scope.currentTime }
        val backoffs = mutableListOf<Long>()
        val controller = RemotePlaybackController(
            scope.backgroundScope, targets, { player }, network.map { Unit },
            { scope.currentTime }, {
                backoffs.add(it)
                it
            }, libraryTrackIds, phoneMessage = { "phone" }, phoneIds = mapping,
        )

        fun subscribe(): Job = scope.backgroundScope.launch { controller.state.collect {} }.also {
            scope.runCurrent()
        }

        fun observeErrors(): List<String> = mutableListOf<String>().also { errors ->
            scope.backgroundScope.launch { controller.queueErrors.toList(errors) }
            scope.runCurrent()
        }

        fun advance(ms: Long) {
            scope.advanceTimeBy(ms)
            scope.runCurrent()
        }

        fun replaceState(value: PlayerSnapshot) {
            player.read = { value }
            player.stream?.state()
            advance(1_000)
        }
    }

    private class Call(val time: Long, val path: String, val body: JSONObject? = null)

    private class ScriptedTransport(private val now: () -> Long) : PlayerTransport {
        val calls = mutableListOf<Call>()
        var read: suspend () -> PlayerSnapshot = { snapshot() }
        var streamError: IOException? = null
        var postError: IOException? = null
        var send: suspend (String, JSONObject?) -> Unit = { _, _ -> }
        var stream: Stream? = null
        var maxConcurrentReads = 0
        private var concurrentReads = 0

        fun posts() = calls.filter { it.path.startsWith("api/") }
        fun fetchTimes() = calls.filter { it.path == "state" }.map(Call::time)
        fun eventTimes() = calls.filter { it.path == "events" }.map(Call::time)

        override suspend fun getState(): PlayerSnapshot {
            calls.add(Call(now(), "state"))
            concurrentReads++
            maxConcurrentReads = maxOf(maxConcurrentReads, concurrentReads)
            try {
                return read()
            } finally {
                concurrentReads--
            }
        }

        override suspend fun post(path: String, body: JSONObject?) {
            calls.add(Call(now(), path, body))
            postError?.let { throw it }
            send(path, body)
        }

        override suspend fun openEvents(onOpen: () -> Unit, onRead: () -> Unit, onState: () -> Unit) {
            calls.add(Call(now(), "events"))
            streamError?.let { throw it }
            val open = Stream(onRead, onState)
            stream = open
            try {
                onOpen()
                open.closed.await()
            } finally {
                stream = null
            }
        }
    }

    private class Stream(val keepalive: () -> Unit, private val stateEvent: () -> Unit) {
        val closed = CompletableDeferred<Unit>()
        fun state() {
            keepalive()
            stateEvent()
        }
        fun drop() = closed.complete(Unit)
    }

    private companion object {
        fun target(
            token: String? = "current_player_token",
            host: String = "pi.local",
            fingerprint: String = "A".repeat(64),
        ) = PlayerTarget(PlayerOrigin.parseForPairing(host), fingerprint, token)

        fun snapshot(
            status: String = "paused",
            ids: List<String> = listOf("a", "b"),
            index: Int = 0,
            position: Double = 0.0,
            shuffle: Boolean = false,
            repeat: String = "off",
            volume: Int = 70,
            error: String? = null,
            version: Long = 1,
            duration: Double = 2.5,
        ) = PlayerSnapshot.fromJson(
            JSONObject(stateJson(status, ids, index, position, shuffle, repeat, volume, error, version, duration)),
        )
    }
}
