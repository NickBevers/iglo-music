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
            requests.add(listOf(request.method, request.requestURI.rawPath, request.requestURI.rawQuery,
                request.header("X-Iglo-Request")))
            request.reply(204, "")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            assertEquals(LibraryDeleteResult.DONE, client.deleteTrack("a b.c"))
            assertEquals(LibraryDeleteResult.DONE, client.deleteAlbum("album/1", 3))
            assertEquals(
                listOf(
                    listOf("DELETE", "/api/tracks/a%20b%2Ec", null, "1"),
                    listOf("DELETE", "/api/albums/album%2F1", "count=3", "1"),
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
            val unexpected = runCatching { client.deleteAlbum("502", 1) }.exceptionOrNull()
            assertTrue(unexpected is LibraryError.Server && unexpected.code == 502)
        }
    }

    @Test
    fun anAlbumConflictSaysWhyWithoutTheServerText() = runBlocking {
        val bodies = mapOf(
            "split" to """{"error":"the songs of this album are in more than one folder; delete them one by one"}""",
            "count" to """{"error":"the album changed; reload it and try again"}""",
            "other" to """{"error":"something else"}""",
            "empty" to "",
        )
        TestTlsLibrary { request ->
            request.reply(409, bodies.getValue(request.requestURI.rawPath.substringAfterLast('/')))
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            assertEquals(LibraryDeleteResult.SPLIT_ALBUM, client.deleteAlbum("split", 2))
            assertEquals(LibraryDeleteResult.ALBUM_CHANGED, client.deleteAlbum("count", 2))
            assertEquals(LibraryDeleteResult.CHANGED, client.deleteAlbum("other", 2))
            assertEquals(LibraryDeleteResult.CHANGED, client.deleteAlbum("empty", 2))
            assertEquals(LibraryDeleteResult.CHANGED, client.deleteTrack("split"))
            assertEquals(R.string.library_delete_split_album, LibraryDeleteResult.SPLIT_ALBUM.message)
            assertEquals(R.string.library_delete_album_changed, LibraryDeleteResult.ALBUM_CHANGED.message)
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
        assertTrue(runCatching { plain.deleteAlbum("a", 1) }.exceptionOrNull() is LibraryError.TrustRequired)
    }
}
