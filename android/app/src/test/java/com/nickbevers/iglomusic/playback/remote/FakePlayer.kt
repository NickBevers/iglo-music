package com.nickbevers.iglomusic.playback.remote

import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.library.tls.fingerprint
import com.nickbevers.iglomusic.library.tls.testCertificate
import com.nickbevers.iglomusic.library.tls.testServerTlsContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

internal class FakePlayer(keyName: String = "library", https: Boolean = true) : AutoCloseable {
    class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    class Reply(
        val code: Int,
        val body: String = "",
        val delayMs: Long = 0,
        val location: String? = null,
    )

    private val server = (if (https) testServerTlsContext(keyName).serverSocketFactory.createServerSocket()
        else ServerSocket()).apply { bind(InetSocketAddress("127.0.0.1", 0)) }
    val origin = PlayerOrigin.parse("${if (https) "https" else "http"}://127.0.0.1:${server.localPort}")
    val fingerprint = fingerprint(testCertificate(keyName))
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val streams = LinkedBlockingQueue<Socket>()
    private val scripts = ConcurrentHashMap<String, ConcurrentLinkedQueue<Reply>>()
    val requests = ConcurrentLinkedQueue<Request>()
    @Volatile
    var state = stateJson()
    @Volatile
    var eventContentType = "text/event-stream"

    private val listener = thread(name = "FakePlayer accept", isDaemon = true) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (error: IOException) {
                if (server.isClosed) break
                throw error
            }
            clients.add(client)
            thread(name = "FakePlayer request", isDaemon = true) {
                try {
                    handle(client)
                } catch (_: IOException) {
                    // A client can leave while the server is writing.
                } finally {
                    clients.remove(client)
                    client.close()
                }
            }
        }
    }

    fun reply(path: String, vararg replies: Reply) {
        scripts.computeIfAbsent(path) { ConcurrentLinkedQueue() }.addAll(replies.toList())
    }

    fun stream(): Stream = Stream(checkNotNull(streams.poll(5, TimeUnit.SECONDS)))

    class Stream(private val client: Socket) {
        fun stateEvent() = client.send("event: state\r\ndata:\r\n\r\n")
        fun keepalive() = client.send(": keepalive\n\n")
        fun drop() = client.close()
    }

    private fun handle(client: Socket) {
        client.soTimeout = 5_000
        val reader = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val (method, path) = reader.readLine()?.split(' ') ?: return
        val headers = buildMap {
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrEmpty()) break
                put(line.substringBefore(':').lowercase(), line.substringAfter(':').trim())
            }
        }
        val bytes = ByteArray(headers["content-length"]?.toInt() ?: 0) { reader.read().toByte() }
        requests.add(Request(method, path, headers, bytes.toString(Charsets.UTF_8)))
        val script = scripts[path]?.poll()
        if (script == null && path == "/api/events") {
            client.send("HTTP/1.1 200 OK\r\nContent-Type: $eventContentType\r\nConnection: close\r\n\r\n")
            streams.add(client)
            client.soTimeout = 0
            reader.read()
            return
        }
        val reply = script ?: if (path == "/api/state") Reply(200, state) else Reply(204)
        if (reply.delayMs > 0) Thread.sleep(reply.delayMs)
        val payload = reply.body.toByteArray(Charsets.UTF_8)
        client.send(buildString {
            append("HTTP/1.1 ${reply.code} Test\r\nContent-Type: application/json\r\n")
            reply.location?.let { append("Location: $it\r\n") }
            append("Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n")
        })
        client.getOutputStream().write(payload)
    }

    override fun close() {
        server.close()
        listener.join()
        clients.forEach(Socket::close)
    }
}

private fun Socket.send(text: String) {
    getOutputStream().write(text.toByteArray(Charsets.UTF_8))
    getOutputStream().flush()
}

internal fun stateJson(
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
): String = JSONObject()
    .put("state", status)
    .put("queue", JSONArray(ids.map { trackJson(it, duration) }))
    .put("index", index)
    .put("position", position)
    .put("shuffle", shuffle)
    .put("repeat", repeat)
    .put("volume", volume)
    .put("error", error)
    .put("version", version)
    .toString()

private fun trackJson(id: String, duration: Double) = JSONObject()
    .put("id", id)
    .put("path", "$id.flac")
    .put("title", id)
    .put("artist", "Artist")
    .put("albumArtist", "Artist")
    .put("album", "Album")
    .put("albumId", "album")
    .put("artistId", "artist")
    .put("duration", duration)
