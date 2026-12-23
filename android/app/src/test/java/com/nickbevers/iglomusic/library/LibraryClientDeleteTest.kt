package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryClientDeleteTest {
    @Test
    fun deletesSendTheMethodPathTokenAndRequestHeader() = runBlocking {
        val requests = LinkedBlockingQueue<List<String?>>()
        TestTlsLibrary { request ->
            requests.add(listOf(request.method, request.requestURI.rawPath, request.header("X-Iglo-Request")))
            request.reply(204, "")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            assertEquals(LibraryDeleteResult.DONE, client.deleteTrack("a b.c"))
            assertEquals(LibraryDeleteResult.DONE, client.deleteAlbum("album/1"))
            assertEquals(
                listOf(
                    listOf("DELETE", "/api/tracks/a%20b%2Ec", "1"),
                    listOf("DELETE", "/api/albums/album%2F1", "1"),
                ),
                requests.toList(),
            )
            assertEquals(listOf("Bearer test_bearer", "Bearer test_bearer"), server.authorizationHeaders.toList())
        }
    }

    @Test
    fun mapsEveryAnswerToAMessage() = runBlocking {
        val cases = listOf(
            Triple(204, LibraryDeleteResult.DONE, R.string.library_delete_done),
            Triple(403, LibraryDeleteResult.NO_TOKEN, R.string.library_delete_no_token),
            Triple(404, LibraryDeleteResult.MISSING, R.string.library_delete_missing),
            Triple(409, LibraryDeleteResult.CHANGED, R.string.library_delete_changed),
            Triple(500, LibraryDeleteResult.PARTIAL, R.string.library_delete_partial),
        )
        TestTlsLibrary { request ->
            val code = request.requestURI.rawPath.substringAfterLast('/').toInt()
            request.reply(code, if (code == 204) "" else """{"error":"No"}""")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            for ((code, result, message) in cases) {
                assertEquals(code.toString(), result, client.deleteTrack(code.toString()))
                assertEquals(message, result.message)
            }
            val unexpected = runCatching { client.deleteAlbum("502") }.exceptionOrNull()
            assertTrue(unexpected is LibraryError.Server && unexpected.code == 502)
        }
    }

    @Test
    fun aRejectedTokenAsksToPairAgain() = runBlocking {
        TestTlsLibrary { error("The library accepted a wrong token") }.use { server ->
            val client = LibraryClient(server.address, { "wrong" }, { PinnedTls(LIBRARY_PIN) })
            assertEquals(LibraryDeleteResult.WRONG_TOKEN, client.deleteTrack("a"))
            assertEquals(R.string.library_delete_wrong_token, LibraryDeleteResult.WRONG_TOKEN.message)
        }
    }

    @Test
    fun noTokenOrPlainHttpNeverSendsADelete() = runBlocking {
        TestTlsLibrary { error("Sent a delete") }.use { server ->
            val client = LibraryClient(server.address, { null }, { PinnedTls(LIBRARY_PIN) })
            assertTrue(runCatching { client.deleteTrack("a") }.exceptionOrNull() is LibraryError.WrongToken)
            assertTrue(server.authorizationHeaders.isEmpty())
        }
        val plain = LibraryClient(LibraryAddress.parse("http://127.0.0.1:1"), { "test_bearer" })
        assertTrue(runCatching { plain.deleteAlbum("a") }.exceptionOrNull() is LibraryError.TrustRequired)
    }
}
