package com.nickbevers.iglomusic.library

import java.io.BufferedReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import kotlin.concurrent.thread

internal class FakeLibrary(respond: (Exchange) -> Unit) : AutoCloseable {
    private val server = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
    val address = LibraryAddress.parse("http://127.0.0.1:${server.localPort}")
    private val worker = thread(name = "FakeLibrary", isDaemon = true) {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (error: SocketException) {
                if (server.isClosed) break
                throw error
            }
            socket.use {
                it.soTimeout = 2_000
                respond(checkNotNull(Exchange.read(it)))
            }
        }
    }

    override fun close() {
        server.close()
        worker.join()
    }

    class Exchange private constructor(
        private val socket: Socket,
        private val reader: BufferedReader,
        val method: String,
        val requestURI: URI,
    ) {
        private val requestHeaders = mutableMapOf<String, String>()
        val responseHeaders = mutableMapOf<String, String>()

        init {
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrEmpty()) break
                requestHeaders[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
            }
        }

        fun header(name: String): String? = requestHeaders[name.lowercase()]

        fun readChunks(): String = buildString {
            while (true) {
                val length = reader.readLine().substringBefore(';').toInt(16)
                if (length == 0) break
                repeat(length) { append(reader.read().toChar()) }
                check(reader.readLine().isEmpty())
            }
            check(reader.readLine().isEmpty())
        }

        fun consume(size: Int, onData: () -> Unit) {
            val buffer = CharArray(8192)
            var remaining = size
            while (remaining > 0) {
                val count = reader.read(buffer, 0, minOf(buffer.size, remaining))
                check(count > 0)
                onData()
                remaining -= count
            }
        }

        fun readBody(): String {
            val length = header("Content-Length")?.toInt() ?: 0
            val bytes = ByteArray(length) { reader.read().also { check(it >= 0) }.toByte() }
            return bytes.toString(Charsets.UTF_8)
        }

        fun reply(code: Int, body: String, type: String = "application/json") =
            reply(code, body.toByteArray(Charsets.UTF_8), type)

        fun reply(
            code: Int,
            body: ByteArray,
            type: String,
            contentLength: Int = body.size,
            beforeBody: (() -> Unit)? = null,
        ) {
            val head = buildString {
                append("HTTP/1.1 $code Test\r\n")
                append("Content-Type: $type\r\n")
                append("Content-Length: $contentLength\r\n")
                append("Connection: close\r\n")
                responseHeaders.forEach { (key, value) -> append("$key: $value\r\n") }
                append("\r\n")
            }
            val output = socket.getOutputStream()
            output.write(head.toByteArray(Charsets.ISO_8859_1))
            output.flush()
            beforeBody?.invoke()
            output.write(body)
            output.flush()
        }

        companion object {
            fun read(socket: Socket): Exchange? {
                val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val requestLine = reader.readLine() ?: return null
                val (method, path) = requestLine.split(' ')
                return Exchange(socket, reader, method, URI(path))
            }
        }
    }
}

internal const val STATUS_JSON = """{"tracks":1,"albums":1,"artists":1,"genres":0,"scanning":false}"""
