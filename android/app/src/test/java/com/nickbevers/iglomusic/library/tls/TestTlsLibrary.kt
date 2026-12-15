package com.nickbevers.iglomusic.library.tls

import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.STATUS_JSON
import java.io.IOException
import java.net.InetSocketAddress
import java.net.SocketException
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentLinkedQueue
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

internal class TestTlsLibrary(
    keyName: String = "library",
    // Null runs the fake without a token, like a library with no -token-file.
    private val token: String? = "test_bearer",
    private val respond: (FakeLibrary.Exchange) -> Unit = { it.reply(200, STATUS_JSON) },
) : AutoCloseable {
    private val server = testServerTlsContext(keyName).serverSocketFactory.createServerSocket().apply {
        bind(InetSocketAddress("127.0.0.1", 0))
    }
    val address = LibraryAddress.parse("https://127.0.0.1:${server.localPort}")
    val authorizationHeaders = ConcurrentLinkedQueue<String>()
    private val worker = thread(name = "TestTlsLibrary", isDaemon = true) {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (error: SocketException) {
                if (server.isClosed) break
                throw error
            }
            socket.use {
                it.soTimeout = 2_000
                val request = try {
                    FakeLibrary.Exchange.read(it)
                } catch (error: IOException) {
                    // A rejected handshake can close the socket before the TLS alert arrives.
                    if (error !is SSLException && error !is SocketException) throw error
                    null
                }
                if (request != null) {
                    val authorization = request.header("Authorization").orEmpty()
                    authorizationHeaders.add(authorization)
                    val ok = token == null || authorization == "Bearer $token"
                    if (ok) respond(request) else request.reply(401, "")
                }
            }
        }
    }

    override fun close() {
        server.close()
        worker.join()
    }
}

internal fun testServerTlsContext(keyName: String): SSLContext {
    val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
    keyManagers.init(loadTestKeystore(keyName), password)
    return SSLContext.getInstance("TLS").apply { init(keyManagers.keyManagers, null, null) }
}

private val password get() = "testonly".toCharArray()

private fun loadTestKeystore(keyName: String): KeyStore = KeyStore.getInstance("PKCS12").apply {
    checkNotNull(TestTlsLibrary::class.java.getResourceAsStream("/tls/$keyName.p12")).use {
        load(it, password)
    }
}

internal fun testCertificate(keyName: String): X509Certificate =
    loadTestKeystore(keyName).getCertificate("library") as X509Certificate

internal const val LIBRARY_PIN = "1301 7999 4E90 FA95 CE31 E63E 0CE5 9F90 16FA AAEE 8B36 3FD0 7109 F422 AB4E 4ECC"
