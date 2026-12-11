package com.nickbevers.iglomusic.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import javax.net.ssl.HttpsURLConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class TrackStreamTest {
    @Test
    fun readsFullAndPartialTracksThroughThePinnedConnection() {
        val requests = ConcurrentLinkedQueue<Pair<String, String?>>()
        val defaultTls = HttpsURLConnection.getDefaultSSLSocketFactory()
        TestTlsLibrary { request ->
            val range = request.header("Range")
            requests += request.requestURI.toString() to range
            when (range) {
                "bytes=3-" -> {
                    request.responseHeaders["Content-Range"] = "bytes 3-5/6"
                    request.reply(206, "def", "audio/mpeg")
                }
                "bytes=1-2" -> {
                    request.responseHeaders["Content-Range"] = "bytes 1-2/6"
                    request.reply(206, "bc", "audio/mpeg")
                }
                "bytes=6-" -> {
                    request.responseHeaders["Content-Range"] = "bytes */6"
                    request.reply(416, "", "audio/mpeg")
                }
                else -> request.reply(200, "abcdef", "audio/mpeg")
            }
        }.use { server ->
            val client = endpoint(server)
            assertRead(client, 0, -1, "abcdef")
            assertRead(client, 3, -1, "def")
            assertRead(client, 1, 2, "bc")
            assertRead(client, 6, -1, "")
            assertEquals(listOf(null, "bytes=3-", "bytes=1-2", "bytes=6-"), requests.map { it.second })
            assertEquals(List(4) { "/api/tracks/track_a/file" }, requests.map { it.first })
            assertEquals(List(4) { "Bearer test_bearer" }, server.authorizationHeaders.toList())
            assertSame(defaultTls, HttpsURLConnection.getDefaultSSLSocketFactory())
        }
    }

    @Test
    fun rejectsWrongPinsAndDoesNotFollowRedirects() {
        TestTlsLibrary(keyName = "other-library").use { server ->
            assertThrows(IOException::class.java) { TrackStream.open(endpoint(server), "track_a", 0, -1) }
            assertEquals(emptyList<String>(), server.authorizationHeaders.toList())
        }
        TestTlsLibrary().use { destination ->
            TestTlsLibrary { request ->
                request.responseHeaders["Location"] = destination.address.url
                request.reply(302, "")
            }.use { source ->
                assertThrows(IOException::class.java) { TrackStream.open(endpoint(source), "track_a", 0, -1) }
                assertEquals(listOf("Bearer test_bearer"), source.authorizationHeaders.toList())
                assertEquals(emptyList<String>(), destination.authorizationHeaders.toList())
            }
        }
    }

    @Test
    fun rejectsInvalidOrIgnoredSeekRanges() {
        TestTlsLibrary { request ->
            request.responseHeaders["Content-Range"] = "bytes 1-2/6"
            request.reply(206, "bc", "audio/mpeg")
        }.use { server ->
            assertThrows(IOException::class.java) { TrackStream.open(endpoint(server), "track_a", 2, 2) }
        }
        TestTlsLibrary { request -> request.reply(200, "abcdef", "audio/mpeg") }.use { server ->
            assertThrows(IOException::class.java) { TrackStream.open(endpoint(server), "track_a", 2, -1) }
        }
    }

    @Test
    fun interruptedStreamReopensAtTheLastReadByte() {
        val ranges = ConcurrentLinkedQueue<String>()
        TestTlsLibrary { request ->
            val range = request.header("Range")
            ranges.add(range.orEmpty())
            if (range == null) {
                request.reply(200, "abc".toByteArray(), "audio/mpeg", contentLength = 6)
            } else {
                request.responseHeaders["Content-Range"] = "bytes 3-5/6"
                request.reply(206, "def", "audio/mpeg")
            }
        }.use { server ->
            var failures = 0
            val endpoint = endpoint(server) { failures++ }
            val bytes = ByteArray(6)
            var position = 0
            val error = TrackStream.open(endpoint, "track_a", 0, -1).use { stream ->
                assertThrows(DataSourceException::class.java) {
                    while (position < bytes.size) {
                        val count = stream.read(bytes, position, bytes.size - position)
                        check(count > 0)
                        position += count
                    }
                }
            }
            assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, error.reason)
            assertEquals(3, position)
            assertEquals(1, failures)
            val policy = PlaybackLoadPolicy()
            assertEquals(
                DefaultLoadErrorHandlingPolicy().getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA),
                policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA),
            )
            assertRead(endpoint, position.toLong(), -1, "def")
            assertEquals(listOf("", "bytes=3-"), ranges.toList())
        }
    }

    @Test
    fun returnsTheActualLengthOfAShortPartialResponse() {
        TestTlsLibrary { request ->
            assertEquals("bytes=3-12", request.header("Range"))
            request.responseHeaders["Content-Range"] = "bytes 3-5/6"
            request.reply(206, "def", "audio/mpeg")
        }.use { server ->
            assertRead(endpoint(server), 3, 10, "def")
        }
    }

    @Test
    fun clientErrorsRefusePlaybackWithoutInvalidatingTheEndpoint() {
        TestTlsLibrary { it.reply(404, "") }.use { server ->
            val endpoint = endpoint(server) { error("A missing track does not invalidate the endpoint.") }
            val error = assertThrows(PlaybackRefusal::class.java) {
                TrackStream.open(endpoint, "track_a", 0, -1)
            }
            assertEquals(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, error.reason)
        }
    }

    private fun endpoint(server: TestTlsLibrary, failed: () -> Unit = {}): StreamingEndpoint =
        StreamingEndpoint(
            LibraryClient(server.address, { "test_bearer" }, { PinnedTls(LIBRARY_PIN) }),
            onConnectionFailure = failed,
            checkNetwork = {},
        )

    private fun assertRead(client: StreamingEndpoint, position: Long, length: Long, expected: String) {
        TrackStream.open(client, "track_a", position, length).use { stream ->
            assertEquals(expected.length.toLong(), stream.length)
            val bytes = ByteArray(2)
            val actual = buildString {
                while (true) {
                    val count = stream.read(bytes, 0, bytes.size)
                    if (count == -1) break
                    append(String(bytes, 0, count, Charsets.UTF_8))
                }
            }
            assertEquals(expected, actual)
        }
    }
}
