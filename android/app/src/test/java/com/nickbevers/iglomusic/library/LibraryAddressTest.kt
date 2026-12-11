package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.connection.PlayerOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryAddressTest {
    @Test
    fun bareHostUsesLibraryPortAndRemoteKeepsItsPort() {
        assertEquals("http://iglo.local:8790/", LibraryAddress.parse(" Iglo.Local ").url)
        assertEquals("http://iglo.local:8791/", PlayerOrigin.parse("Iglo.Local").url)
    }

    @Test
    fun hostWithPortAndExplicitSchemes() {
        assertEquals("http://iglo.local:8000/", LibraryAddress.parse("iglo.local:8000").url)
        val http = LibraryAddress.parse("http://iglo.local:80/")
        assertEquals("http://iglo.local/", http.url)
        assertFalse(http.isEncrypted)
        val https = LibraryAddress.parse("HTTPS://IGLO.LOCAL")
        assertEquals("https://iglo.local/", https.url)
        assertTrue(https.isEncrypted)
        assertEquals("https://iglo.local:8790/", LibraryAddress.parse("https://iglo.local:8790").url)
    }

    @Test
    fun bracketedIpv6Hosts() {
        assertEquals("http://[::1]:8790/", LibraryAddress.parse("[::1]").url)
        assertEquals("https://[fd00::1]:8443/", LibraryAddress.parse("https://[FD00::1]:8443").url)
    }

    @Test
    fun invalidAddressesAreRejected() {
        listOf(
            "", "  ", "j unk", "ftp://iglo.local", "::1", "[::1", "iglo.local:",
            "iglo.local:65536", "iglo.local:0", "http://user:pass@iglo.local",
            "iglo.local/music", "iglo.local?x=1", "iglo.local#foo", "iglo%2elocal", "iglo\\home",
        ).forEach { input ->
            assertThrows(input, IllegalArgumentException::class.java) { LibraryAddress.parse(input) }
        }
    }
}
