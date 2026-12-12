package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.secure.FakeTokenStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class LibraryClientTest {
    @Test
    fun mapsConnectionRefused() = runTest {
        val port = ServerSocket().use {
            it.bind(InetSocketAddress("127.0.0.1", 0))
            it.localPort
        }
        val client = LibraryClient(LibraryAddress.parse("http://127.0.0.1:$port"), FakeTokenStore())
        val error = client.failure()
        assertTrue(error is LibraryError.Unreachable)
        assertEquals(R.string.library_unreachable, error.stringRes())
    }

    @Test
    fun mapsUnauthorizedAndServerErrors() = runTest {
        val code = AtomicInteger(401)
        FakeLibrary({ it.reply(code.get(), """{"error":"Request failed"}""") }).use { library ->
            val client = LibraryClient(library.address, FakeTokenStore())
            val unauthorized = client.failure()
            assertTrue(unauthorized is LibraryError.WrongToken)
            assertEquals(R.string.library_wrong_token, unauthorized.stringRes())
            code.set(404)
            val serverError = client.failure() as LibraryError.Server
            assertEquals(404, serverError.code)
            assertEquals(R.string.library_server_error, serverError.stringRes())
        }
    }

    @Test
    fun rejectsHtmlAndWrongJson() = runTest {
        val bodies = ConcurrentLinkedQueue(
            listOf(
                "<html><title>Welcome</title></html>" to "text/html",
                """{"status":"ok"}""" to "application/json",
                """{"tracks":"1","albums":1,"artists":1,"genres":0,"scanning":false}""" to "application/json",
                "[]" to "application/json",
                "$STATUS_JSON {}" to "application/json",
            ),
        )
        FakeLibrary({
            val (body, type) = bodies.remove()
            it.reply(200, body, type)
        }).use { library ->
            val client = LibraryClient(library.address, FakeTokenStore())
            repeat(5) {
                val error = client.failure()
                assertTrue(error is LibraryError.NotALibrary)
                assertEquals(R.string.library_not_a_library, error.stringRes())
            }
        }
    }

    @Test
    fun reportsTemporaryHttpStatusesAsServerErrorsRegardlessOfTheBody() = runTest {
        val responses = ConcurrentLinkedQueue(
            listOf(
                Triple(404, "<html>Error</html>", "text/html"),
                Triple(408, "", "text/plain"),
                Triple(429, """{"error":"Too many requests"}""", "application/json"),
                Triple(500, """{"error":"Unavailable"}""", "application/json"),
                Triple(502, "<html>Error</html>", "text/html"),
                Triple(599, "", "text/plain"),
            ),
        )
        FakeLibrary({
            val (code, body, type) = responses.remove()
            it.reply(code, body, type)
        }).use { library ->
            val client = LibraryClient(library.address, FakeTokenStore())
            assertTrue(client.failure() is LibraryError.NotALibrary)
            for (code in listOf(408, 429, 500, 502, 599)) {
                val error = client.failure() as LibraryError.Server
                assertEquals(code, error.code)
                assertTrue(error.retryable)
                assertEquals(R.string.library_server_error, error.stringRes())
            }
        }
    }

    @Test
    fun ioFailureAfterResponseHeadersIsAReadError() = runTest {
        FakeLibrary({ it.reply(200, "audio") }).use { library ->
            val client = LibraryClient(library.address, FakeTokenStore())
            val error = runCatching {
                client.trackFile("song", offset = 0, validator = null) {
                    throw java.io.IOException("Interrupted read")
                }
            }.exceptionOrNull()
            assertTrue(error is LibraryError.ResponseRead)
        }
    }

    @Test
    fun readsListsDetailsAndSearch() = runTest {
        val artist = """{"id":"a1","name":"Artist","albums":1,"tracks":1}"""
        val album = """{"id":"b1","name":"Album","artist":"Artist","artistId":"a1","tracks":1,"duration":2}"""
        val genre = """{"id":"g1","name":"Genre","albums":1,"tracks":1}"""
        val playlist = """{"name":"Road / Café +#?%","count":1}"""
        val track = """{"id":"t1","path":"song.flac","title":"Song","artist":"Artist",
            "albumArtist":"Artist","album":"Album","albumId":"b1","artistId":"a1","duration":2}"""
        val replies = mapOf(
            "/api/status" to STATUS_JSON,
            "/api/tracks" to "[${track.replace("t1", "t2")},$track]",
            "/api/tracks/t1" to track,
            "/api/artists/a1/tracks" to "[$track]",
            "/api/artists" to "[$artist]",
            "/api/artists/a1" to """{${artist.drop(1).dropLast(1)},"albumList":[$album]}""",
            "/api/albums" to "[$album]",
            "/api/albums/b1" to """{${album.drop(1).dropLast(1)},"trackList":[$track]}""",
            "/api/genres" to "[$genre]",
            "/api/genres/g1" to """{${genre.drop(1).dropLast(1)},"albumList":[$album]}""",
            "/api/playlists" to "[$playlist]",
            "/api/playlists/Road%20%2F%20Caf%C3%A9%20%2B%23%3F%25" to """{${playlist.drop(1).dropLast(1)},"tracks":[$track]}""",
            "/api/search?q=Caf%C3%A9%20%2B%26" to """{"artists":[$artist],"albums":[$album],"tracks":[$track]}""",
        )
        FakeLibrary({ exchange ->
            val body = replies[exchange.requestURI.toASCIIString()]
            if (body == null) exchange.reply(404, """{"error":"Missing fixture"}""") else exchange.reply(200, body)
        }).use { library ->
            val client = LibraryClient(library.address, FakeTokenStore())
            assertEquals(1, client.status().tracks)
            assertEquals(listOf("t2", "t1"), client.tracks().map { it.id })
            assertEquals("Song", client.track("t1")?.title)
            assertNull(client.track("missing"))
            assertEquals(listOf("t1"), client.artistTracks("a1").map { it.id })
            assertEquals("a1", client.artists().single().id)
            assertEquals("b1", client.artist("a1").albumList.single().id)
            assertEquals("b1", client.albums().single().id)
            assertEquals("t1", client.album("b1").trackList.single().id)
            assertEquals("g1", client.genres().single().id)
            assertEquals("b1", client.genre("g1").albumList.single().id)
            assertEquals("Road / Café +#?%", client.playlists().single().name)
            assertEquals("t1", client.playlist("Road / Café +#?%").tracks.single().id)
            assertEquals("Song", client.search("Café +&").tracks.single().title)
        }
    }

    @Test
    fun coverUsesEncodedIdAndSizeAndMaps404ToNull() = runTest {
        val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())
        val missingCovers = ConcurrentLinkedQueue(listOf("""{"error":"no cover"}""", "", "<html>Error</html>", "{}"))
        val requests = AtomicInteger()
        FakeLibrary({
            when {
                it.requestURI.toASCIIString() != "/api/albums/a%2Fb/cover?size=160" ->
                    it.reply(400, """{"error":"unexpected request"}""")
                requests.getAndIncrement() == 0 -> it.reply(200, jpeg, "image/jpeg")
                else -> it.reply(404, missingCovers.remove())
            }
        }).use { library ->
            val client = LibraryClient(library.address, FakeTokenStore())
            assertArrayEquals(jpeg, client.cover("a/b", 160))
            assertNull(client.cover("a/b", 160))
            assertNull(client.cover("a/b", 160))
            repeat(2) {
                val error = runCatching { client.cover("a/b", 160) }.exceptionOrNull()
                assertTrue(error is LibraryError.NotALibrary)
            }
        }
    }

    @Test
    fun bearerStaysOutOfUrlsExceptionsAndLogHook() = runTest {
        val token = "test_bearer_93ZN8"
        val urls = ConcurrentLinkedQueue<String>()
        val authorized = ConcurrentLinkedQueue<Boolean>()
        val stamped = ConcurrentLinkedQueue<Boolean>()
        val logs = mutableListOf<String>()
        val responses = ConcurrentLinkedQueue(
            listOf(401 to token, 500 to token, 200 to """{"tracks":"$token"}"""),
        )
        val store = FakeTokenStore(token)
        FakeLibrary({
            urls.add(it.requestURI.toASCIIString())
            authorized.add(it.header("Authorization") == "Bearer $token")
            stamped.add(it.header("X-Iglo-Request") != null)
            val (code, body) = responses.remove()
            it.reply(code, body)
        }).use { library ->
            val client = LibraryClient(library.address, store) { logs.add(it.stackTraceToString()) }
            assertFalse(client.toString().contains(token))
            assertFalse(store.toString().contains(token))
            repeat(3) {
                val failure = client.failure()
                assertFalse(failure.message.orEmpty().contains(token))
                assertFalse(failure.toString().contains(token))
                assertFalse(failure.stackTraceToString().contains(token))
            }
        }
        assertEquals(List(3) { "/api/status" }, urls.toList())
        assertEquals(List(3) { true }, authorized.toList())
        assertEquals(List(3) { false }, stamped.toList())
        assertEquals(3, logs.size)
        assertTrue(logs.none { token in it })
    }

    @Test
    fun rejectsInvalidHeaderCharactersWithoutExposingToken() = runTest {
        val requests = AtomicInteger()
        val token = "test_bearer\r\n"
        FakeLibrary({
            requests.incrementAndGet()
            it.reply(200, STATUS_JSON)
        }).use { library ->
            val client = LibraryClient(library.address, FakeTokenStore(token))
            val error = client.failure()
            assertTrue(error is LibraryError.WrongToken)
            assertFalse(error.stackTraceToString().contains(token.trim()))
        }
        assertEquals(0, requests.get())
    }

    @Test
    fun doesNotForwardBearerToRedirectTarget() = runTest {
        val targetRequests = AtomicInteger()
        FakeLibrary({
            targetRequests.incrementAndGet()
            it.reply(200, STATUS_JSON)
        }).use { target ->
            FakeLibrary({
                it.responseHeaders["Location"] = "${target.address.url}api/status"
                it.reply(302, """{"error":"redirected"}""")
            }).use { origin ->
                val client = LibraryClient(origin.address, FakeTokenStore("test_bearer"))
                assertTrue(client.failure() is LibraryError.NotALibrary)
            }
        }
        assertEquals(0, targetRequests.get())
    }

    private suspend fun LibraryClient.failure(): LibraryError {
        try {
            status()
        } catch (error: LibraryError) {
            return error
        }
        throw AssertionError("Expected the library request to fail.")
    }
}
