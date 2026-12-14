package com.nickbevers.iglomusic.ui.library

import com.nickbevers.iglomusic.library.LibraryAddress
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal class SearchTestServer(withAddedDates: Boolean = false) : AutoCloseable {
    private val server = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
    val address = LibraryAddress.parse("http://127.0.0.1:${server.localPort}")
    val rejectSearch = AtomicBoolean()
    val emptySearch = AtomicBoolean()

    private val added = if (withAddedDates) """, "added":"2026-12-01T10:00:00Z"""" else ""
    private val tracks = listOf("one", "two", "three", "four").joinToString(",") { name ->
        """{"id":"$name","path":"$name.flac","title":"Mix $name","artist":"Artist",
            "albumArtist":"Artist","album":"Record","albumId":"mix","artistId":"artist","duration":5$added}"""
    }
    private val worker = thread(name = "SearchTestServer", isDaemon = true) {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (error: SocketException) {
                if (server.isClosed) break
                throw error
            }
            try {
                socket.use {
                    it.soTimeout = 2_000
                    val reader = it.getInputStream().bufferedReader()
                    val path = reader.readLine()?.split(' ')?.getOrNull(1)?.substringBefore('?') ?: return@use
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    val (status, body) = response(path)
                    val bytes = body.toByteArray()
                    val headers = "HTTP/1.1 $status\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    it.getOutputStream().apply {
                        write(headers.toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            } catch (_: IOException) {
                // Leaving a screen can cancel its request.
            }
        }
    }

    private fun response(path: String): Pair<String, String> = when (path) {
        "/api/status" -> "200 OK" to """{"tracks":4,"albums":1,"artists":1,"genres":0,"scanning":false}"""
        "/api/tracks" -> "200 OK" to "[$tracks]"
        "/api/playlists" -> "200 OK" to "[]"
        "/api/search" -> when {
            rejectSearch.get() -> "401 Unauthorized" to "{}"
            emptySearch.get() -> "200 OK" to """{"artists":[],"tracks":[],"albums":[]}"""
            else -> "200 OK" to """{"artists":[],"tracks":[$tracks],"albums":[{${album("Mix album")}}]}"""
        }
        "/api/albums/mix" -> "200 OK" to """{${album("Album detail")},"trackList":[$tracks]}"""
        else -> "404 Not Found" to "{}"
    }

    private fun album(name: String): String =
        """"id":"mix","name":"$name","artist":"Artist","artistId":"artist","tracks":4,"duration":20"""

    override fun close() {
        server.close()
        worker.join()
    }
}
