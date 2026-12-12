package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.connection.PlayerTarget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTransportTest {
    @Test
    fun readsAndWritesAlongsideTheStreamAndOnlySendsTokenInAuthorization() = runBlocking {
        withTimeout(10_000) {
            FakePlayer().use { player ->
                val token = "private_player_test_token"
                val target = PlayerTarget(player.origin, player.fingerprint, token)
                val transport = target.transport()
                assertFalse(target.toString().contains(token))
                assertFalse(transport.toString().contains(token))
                assertEquals(70, transport.getState().volume)

                player.eventContentType = "Text/Event-Stream; charset=utf-8"
                val opened = CompletableDeferred<Unit>()
                val read = CompletableDeferred<Unit>()
                val state = CompletableDeferred<Unit>()
                val streamJob = async {
                    transport.openEvents(
                        { opened.complete(Unit) }, { read.complete(Unit) }, { state.complete(Unit) },
                    )
                }
                val stream = withContext(Dispatchers.IO) { player.stream() }
                opened.await()
                stream.keepalive()
                read.await()
                assertFalse(state.isCompleted)
                stream.stateEvent()
                state.await()

                player.reply("/api/state", FakePlayer.Reply(200, stateJson(volume = 75), delayMs = 20))
                assertEquals(75, transport.getState().volume)
                transport.post("api/volume", JSONObject().put("volume", 42))
                stream.drop()
                streamJob.await()

                assertEquals(
                    listOf("/api/state", "/api/events", "/api/state", "/api/volume"),
                    player.requests.map { it.path },
                )
                for (request in player.requests) {
                    assertEquals("Bearer $token", request.headers["authorization"])
                    assertFalse(request.path.contains(token))
                    assertFalse(request.body.contains(token))
                    assertFalse(request.toString().contains(token))
                    assertTrue(request.headers.filterKeys { it != "authorization" }.values.none { token in it })
                    assertEquals(if (request.method == "POST") "1" else null, request.headers["x-iglo-request"])
                }
                assertEquals(42, JSONObject(player.requests.last().body).getInt("volume"))
            }
        }
    }

    @Test
    fun rejectsAnHttpSuccessThatIsNotAnEventStream() = runBlocking {
        FakePlayer().use { player ->
            val transport = PlayerTarget(player.origin, player.fingerprint, null).transport()
            player.eventContentType = "text/html"
            val failure = runCatching {
                transport.openEvents(
                    { error("Opened an invalid stream.") },
                    { error("Read an invalid stream.") },
                    { error("Parsed an invalid stream.") },
                )
            }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertEquals("/api/events", player.requests.single().path)
        }
    }

    @Test
    fun returnsHttpCodesWithoutExposingTheResponseBodyOrFollowingRedirects() = runBlocking {
        FakePlayer().use { player ->
            val token = "private_player_test_token"
            val transport = PlayerTarget(player.origin, player.fingerprint, token).transport()
            for (code in listOf(302, 400, 401, 502)) {
                player.reply("/api/pause", FakePlayer.Reply(code, token, location = player.origin.url + "redirect"))
                val error = runCatching { transport.post("api/pause", null) }.exceptionOrNull() as PlayerHttpError
                assertEquals(code, error.code)
                assertFalse(error.toString().contains(token))
            }
            assertEquals(List(4) { "/api/pause" }, player.requests.map { it.path })
            assertTrue(player.requests.all { it.body.isEmpty() && it.headers["x-iglo-request"] == "1" })
            player.state = stateJson(error = "Player rejected $token.")
            assertEquals("Player rejected [redacted].", transport.getState().playback.error)
        }
    }
}
