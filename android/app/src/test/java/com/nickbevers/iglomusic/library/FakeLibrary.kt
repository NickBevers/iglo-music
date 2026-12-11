package com.nickbevers.iglomusic.library

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import kotlin.concurrent.thread

internal class FakeLibrary(respond: (Exchange) -> Unit) : AutoCloseable {
    private val server = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
    val address = LibraryAddress.parse("127.0.0.1:${server.localPort}")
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
                respond(Exchange(it))
            }
        }
    }

    override fun close() {
        server.close()
        worker.join()
    }

    class Exchange(private val socket: Socket) {
        val requestURI: URI
        private val requestHeaders = mutableMapOf<String, String>()
        val responseHeaders = mutableMapOf<String, String>()

        init {
            val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            requestURI = URI(reader.readLine().split(' ')[1])
            while (true) {
                val line = reader.readLine()
                if (line.isNullOrEmpty()) break
                requestHeaders[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
            }
        }

        fun header(name: String): String? = requestHeaders[name.lowercase()]

        fun reply(code: Int, body: String, type: String = "application/json") =
            reply(code, body.toByteArray(Charsets.UTF_8), type)

        fun reply(code: Int, body: ByteArray, type: String) {
            val head = buildString {
                append("HTTP/1.1 $code Test\r\n")
                append("Content-Type: $type\r\n")
                append("Content-Length: ${body.size}\r\n")
                append("Connection: close\r\n")
                responseHeaders.forEach { (key, value) -> append("$key: $value\r\n") }
                append("\r\n")
            }
            val output = socket.getOutputStream()
            output.write(head.toByteArray(Charsets.ISO_8859_1))
            output.write(body)
            output.flush()
        }
    }
}

internal const val STATUS_JSON = """{"tracks":1,"albums":1,"artists":1,"genres":0,"scanning":false}"""
