package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryUploadTest {
    @Test
    fun mapsEveryStatusAndMessage() = runBlocking {
        val cases = listOf(
            Triple(201, UploadState.DONE, R.string.upload_done),
            Triple(200, UploadState.DUPLICATE, R.string.upload_duplicate),
            Triple(400, UploadState.BAD_NAME, R.string.upload_bad_name),
            Triple(401, UploadState.WRONG_TOKEN, R.string.upload_pair),
            Triple(403, UploadState.NO_TOKEN, R.string.upload_no_token),
            Triple(409, UploadState.NAME_TAKEN, R.string.upload_name_taken),
            Triple(413, UploadState.TOO_BIG, R.string.upload_too_big),
            Triple(415, UploadState.BAD_FORMAT, R.string.upload_format),
            Triple(500, UploadState.SERVER, R.string.upload_server),
            Triple(302, UploadState.INVALID_RESPONSE, R.string.library_not_a_library),
        )
        TestTlsLibrary { request ->
            val code = request.readBody().toInt()
            request.reply(code, """{"duplicate":${code == 200},"track":{"id":"song"}}""")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            for ((code, state, message) in cases) {
                val result = client.upload("song.mp3", 3) { code.toString().byteInputStream() }
                assertEquals(code.toString(), UploadResult(state, "song".takeIf { code < 300 }), result)
                assertEquals(message, result.state.message)
            }
        }
    }

    @Test
    fun streamsBeforeReadingTheWholeSong() = runBlocking {
        val received = CountDownLatch(1)
        val size = 8 * 1024 * 1024
        var headers = emptyList<String?>()
        TestTlsLibrary { request ->
            headers = listOf(request.method, request.requestURI.rawPath, request.requestURI.query,
                request.header("X-Iglo-Request"), request.header("Authorization"))
            request.consume(size) { received.countDown() }
            request.reply(201, """{"duplicate":false,"track":{"id":"saved"}}""")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            val source = object : InputStream() {
                var sent = 0
                override fun read(): Int = error("Expected a bounded buffer")
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    assertTrue(length <= 64 * 1024)
                    if (sent == size) return -1
                    if (sent == size / 2) assertTrue(received.await(3, TimeUnit.SECONDS))
                    return minOf(length, size - sent).also { sent += it }
                }
            }
            assertEquals(UploadResult(UploadState.DONE, "saved"), client.upload("A + B.flac", size.toLong()) { source })
        }
        assertEquals(listOf("POST", "/api/upload", "name=A + B.flac", "1", "Bearer test_bearer"), headers)
    }

    @Test
    fun missingTokenAndPlainHttpNeverOpenTheFile() = runBlocking {
        val client = LibraryClient(LibraryAddress.parse("http://127.0.0.1"), { null }, { PinnedTls(LIBRARY_PIN) })
        val failure = runCatching { client.upload("a.mp3", 1) { error("Opened file") } }.exceptionOrNull()
        assertTrue(failure is LibraryError.TrustRequired)
    }

    @Test
    fun withoutAPhoneTokenTheLibrarySaysWhyAndNoFileIsSent() = runBlocking {
        for ((code, state) in listOf(403 to UploadState.NO_TOKEN, 401 to UploadState.WRONG_TOKEN)) {
            var auth: String? = "unset"
            var length: String? = null
            TestTlsLibrary(token = null) { request ->
                auth = request.header("Authorization")
                length = request.header("Content-Length")
                request.reply(code, """{"error":"no"}""")
            }.use { server ->
                val client = LibraryClient(server.address, { null }, { PinnedTls(LIBRARY_PIN) })
                assertEquals(UploadResult(state), client.upload("a.mp3", 1) { error("Opened file") })
            }
            assertEquals(null, auth)
            assertEquals("0", length)
        }
    }

    @Test
    fun unknownSizeUsesChunksAndMalformedSuccessDoesNotMarkTheSong() = runBlocking {
        var body: String? = null
        TestTlsLibrary { request ->
            if (request.header("Transfer-Encoding") == "chunked") body = request.readChunks()
            request.reply(201, """{"duplicate":false}""")
        }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            val result = client.upload("song.mp3", null) { "music".byteInputStream() }
            assertEquals(UploadResult(UploadState.INVALID_RESPONSE), result)
        }
        assertEquals("music", body)
    }

    @Test
    fun unreadableFileIsTerminal() = runBlocking {
        TestTlsLibrary { }.use { server ->
            val client = LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) })
            assertEquals(UploadResult(UploadState.FILE), client.upload("song.mp3", 3) { throw IOException() })
        }
    }
}
