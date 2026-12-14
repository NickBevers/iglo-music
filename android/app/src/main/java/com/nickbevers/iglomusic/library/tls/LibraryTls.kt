package com.nickbevers.iglomusic.library.tls

import com.nickbevers.iglomusic.library.LibraryAddress
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

internal fun fingerprint(certificate: X509Certificate): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded)
    val hex = "0123456789ABCDEF"
    return buildString {
        digest.forEachIndexed { index, byte ->
            if (index > 0 && index % 2 == 0) append(' ')
            val unsigned = byte.toInt() and 0xff
            append(hex[unsigned ushr 4])
            append(hex[unsigned and 0xf])
        }
    }
}

internal class PeerKeyChanged(val fingerprint: String) : CertificateException()

private fun leaf(chain: Array<out X509Certificate>?): X509Certificate =
    chain?.firstOrNull() ?: throw CertificateException("The library did not present a certificate.")

internal class LibraryTrustManager(private val pin: String) : LibraryServerTrustManager() {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val presented = fingerprint(leaf(chain))
        if (presented != pin) throw PeerKeyChanged(presented)
    }
}

internal abstract class LibraryServerTrustManager : X509TrustManager {
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Client certificates are not supported.")
    }
}

internal class PinnedTls(pin: String) {
    private val factory = socketFactory(LibraryTrustManager(pin))
    private val verifier = HostnameVerifier { _, session ->
        // The key identifies the library at both addresses.
        try {
            val certificate = session.peerCertificates.firstOrNull() as? X509Certificate
            certificate != null && fingerprint(certificate) == pin
        } catch (_: SSLPeerUnverifiedException) {
            false
        }
    }

    fun configure(connection: HttpsURLConnection) {
        connection.sslSocketFactory = factory
        connection.hostnameVerifier = verifier
    }
}

private fun socketFactory(trustManager: X509TrustManager): SSLSocketFactory =
    SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }.socketFactory

private object ProbeTrustManager : LibraryServerTrustManager() {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        leaf(chain)
    }
}

internal fun probeFingerprint(address: LibraryAddress, timeoutMs: Int, onSocket: (Closeable) -> Unit = {}): String {
    check(address.isEncrypted)
    val uri = URI(address.url)
    val host = uri.host.removeSurrounding("[", "]")
    val port = if (uri.port == -1) 443 else uri.port
    // This socket only performs a TLS handshake. It has no access to the token.
    return Socket().use { socket ->
        onSocket(socket)
        socket.connect(InetSocketAddress(host, port), timeoutMs)
        socket.soTimeout = timeoutMs
        val factory = socketFactory(ProbeTrustManager)
        (factory.createSocket(socket, host, port, true) as SSLSocket).use { tls ->
            tls.startHandshake()
            fingerprint(tls.session.peerCertificates.first() as X509Certificate)
        }
    }
}
