package com.nickbevers.iglomusic.connection

import java.net.URLEncoder
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal const val PAIR_CODE = "7KQ2M9XRB4TZ1HPW"
internal val PAIR_PIN = "AB12 ".repeat(16).trim()

internal fun pairingLink(
    origin: String = "https://pi.local:8793",
    version: String = "1",
    fingerprint: String = PAIR_PIN.replace(" ", "").lowercase(),
    code: String = PAIR_CODE,
): String = "iglomusic://pair?v=$version&origin=${URLEncoder.encode(origin, "UTF-8")}&fp=$fingerprint&code=$code"

class QrPairingTest {
    @Test
    fun parsesAValidCodeAndNormalizesTheFingerprint() {
        val pairing = requireNotNull(QrPairing.parse(pairingLink()))
        assertEquals("https://pi.local:8793/", pairing.origin.url)
        assertEquals("pi.local:8793", pairing.hostPort)
        assertEquals(PAIR_PIN, pairing.fingerprint)
        assertEquals(PAIR_CODE, pairing.code)
    }

    @Test
    fun keepsAnExplicitDefaultPortAndBracketsInTheConfirmation() {
        val pairing = requireNotNull(QrPairing.parse(pairingLink(origin = "https://[fd00::1]:443")))
        assertEquals("https://[fd00::1]/", pairing.origin.url)
        assertEquals("[fd00::1]:443", pairing.hostPort)
    }

    @Test
    fun requiresHttpsWithAHostAndPortAndNoOtherParts() {
        val invalid = listOf(
            "http://pi.local:8793", "https://pi.local", "https://:8793", "https://pi.local:65536",
            "https://pi.local:8793/music", "https://pi.local:8793/", "https://pi.local:8793?music",
            "https://pi.local:8793#music", "https://me@pi.local:8793",
        )
        invalid.forEach { assertNull(it, QrPairing.parse(pairingLink(origin = it))) }
    }

    @Test
    fun rejectsWrongVersionsFingerprintsAndCodes() {
        val invalid = listOf(
            pairingLink(version = "2"),
            pairingLink(fingerprint = "A".repeat(63)),
            pairingLink(fingerprint = "G" + "A".repeat(63)),
            pairingLink(code = PAIR_CODE.dropLast(1)),
            pairingLink(code = "I" + PAIR_CODE.drop(1)),
        )
        invalid.forEach { assertNull(QrPairing.parse(it)) }
    }

    @Test
    fun acceptsUnknownParametersAndLowercaseCodes() {
        val link = pairingLink(code = PAIR_CODE.lowercase()) + "&extra=ignore%26me&future"
        assertEquals(PAIR_CODE, QrPairing.parse(link)?.code)
    }

    @Test
    fun rejectsWrongLinkPartsAndDuplicateKnownParameters() {
        val link = pairingLink()
        assertNull(QrPairing.parse(link.replace("iglomusic://pair", "iglomusic://other")))
        assertNull(QrPairing.parse(link.replace("iglomusic://pair", "iglomusic://pair/")))
        assertNull(QrPairing.parse("$link&%63ode=$PAIR_CODE"))
        assertNull(QrPairing.parse("$link#fragment"))
    }

    @Test
    fun rejectsMalformedEscapesInNamesAndValues() {
        for (escape in listOf("%zz", "%", "%4")) {
            assertNull(QrPairing.parse(pairingLink(code = PAIR_CODE + escape)))
            assertNull(QrPairing.parse(pairingLink() + "&extra$escape=value"))
        }
    }

    @Test
    fun arbitraryInputsNeverThrow() {
        val random = Random(154)
        val queryCharacters = "abcdefghijklmnopqrstuvwxyz0123456789:%&?=/#[]+"
        repeat(600) { index ->
            val tail = buildString {
                repeat(random.nextInt(0, 100)) {
                    append(if (index % 2 == 0) queryCharacters.random(random) else random.nextInt(65536).toChar())
                }
            }
            val input = when (index % 3) {
                0 -> tail
                1 -> "iglomusic://pair?$tail"
                else -> pairingLink() + "&$tail"
            }
            QrPairing.parse(input)
        }
    }
}
