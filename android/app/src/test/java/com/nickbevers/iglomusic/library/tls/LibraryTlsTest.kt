package com.nickbevers.iglomusic.library.tls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

class LibraryTlsTest {
    @Test
    fun formatsTheSpkiDigestInUppercaseGroups() {
        assertEquals(LIBRARY_PIN, fingerprint(testCertificate("library")))
    }

    @Test
    fun matchesTheGoLibraryFingerprint() {
        val certificate = checkNotNull(javaClass.getResourceAsStream("/tls/go-library-cert.pem")).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        assertEquals(
            "4BC6 F44F B52B 6469 6E92 C1E9 EB4E 9842 AB65 CC07 339F EFE1 4968 75DB E101 93FE",
            fingerprint(certificate),
        )
    }

    @Test
    fun acceptsOnlyThePinnedLeaf() {
        val library = testCertificate("library")
        val unrelated = testCertificate("other-library")
        val manager = LibraryTrustManager(LIBRARY_PIN)

        manager.checkServerTrusted(arrayOf(library), "EC")
        val changed = assertThrows(PeerKeyChanged::class.java) {
            manager.checkServerTrusted(arrayOf(unrelated, library), "EC")
        }
        assertEquals(fingerprint(unrelated), changed.fingerprint)
        assertThrows(CertificateException::class.java) {
            manager.checkServerTrusted(emptyArray(), "EC")
        }
    }
}
