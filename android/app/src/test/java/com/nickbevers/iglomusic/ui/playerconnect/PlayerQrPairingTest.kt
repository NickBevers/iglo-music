package com.nickbevers.iglomusic.ui.playerconnect

import com.nickbevers.iglomusic.connection.PAIR_CODE
import com.nickbevers.iglomusic.connection.PAIR_PIN
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.connection.QrPairing
import com.nickbevers.iglomusic.connection.pairingLink
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.playback.remote.FakePlayer
import com.nickbevers.iglomusic.playback.remote.HttpPlayerTransport
import com.nickbevers.iglomusic.playback.remote.PlayerHttpError
import com.nickbevers.iglomusic.ui.playerconnect.PlayerConnectViewModel.Problem
import com.nickbevers.iglomusic.ui.playerconnect.PlayerConnectViewModel.State
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerQrPairingTest {
    @Test
    fun sendsTheCodeOnlyAfterPairAndSavesTheReturnedTokenAndPin() = runBlocking {
        FakePlayer().use { player ->
            val fingerprint = player.fingerprint
            val qr = requireNotNull(QrPairing.parse(pairingLink(
                origin = player.origin.url.removeSuffix("/"),
                fingerprint = fingerprint.replace(" ", ""),
            )))
            val token = "private_player_test_token"
            player.reply("/api/pair", FakePlayer.Reply(200, JSONObject().put("token", token).toString()))
            val rig = Rig(this, exchange = ::exchange)
            rig.model.confirmQr(qr)
            val confirmation = rig.confirmation()
            assertEquals(qr.hostPort, confirmation.hostPort)
            assertEquals(fingerprint, confirmation.pin)
            assertTrue(player.requests.isEmpty())
            assertTrue(rig.saved.isEmpty())

            rig.model.pairQr(confirmation)
            rig.model.pairQr(confirmation)
            assertEquals(State.Saved, rig.awaitResult())
            assertEquals(listOf(Triple(player.origin, token, fingerprint)), rig.saved)
            val request = player.requests.single()
            assertEquals("/api/pair", request.path)
            assertEquals("POST", request.method)
            assertEquals("1", request.headers["x-iglo-request"])
            assertEquals(null, request.headers["authorization"])
            assertEquals(PAIR_CODE, JSONObject(request.body).getString("code"))
        }
    }

    @Test
    fun passesAnEmptyTokenToStorageToClearAnOldToken() = runTest {
        val qr = requireNotNull(QrPairing.parse(pairingLink()))
        val rig = Rig(backgroundScope) { _, _, _ -> "" }
        rig.model.confirmQr(qr)
        rig.model.pairQr(rig.confirmation())
        runCurrent()
        assertEquals(State.Saved, rig.model.state.value)
        assertEquals(listOf(Triple(qr.origin, "", PAIR_PIN)), rig.saved)
    }

    @Test
    fun reportsExpiredRateLimitedAndNetworkErrors() = runTest {
        val errors = listOf(
            PlayerHttpError(403) to Problem.EXPIRED_CODE,
            PlayerHttpError(429) to Problem.TOO_MANY_TRIES,
            IOException() to Problem.QR_UNREACHABLE,
        )
        for ((failure, problem) in errors) {
            val rig = Rig(backgroundScope) { _, _, _ -> throw failure }
            rig.model.confirmQr(requireNotNull(QrPairing.parse(pairingLink())))
            rig.model.pairQr(rig.confirmation())
            runCurrent()
            assertEquals(State.Error(problem), rig.model.state.value)
            assertTrue(rig.saved.isEmpty())
        }
    }

    @Test
    fun aDifferentKeySendsNoCodeAndCannotBeTrusted() = runBlocking {
        FakePlayer().use { player ->
            val qr = requireNotNull(QrPairing.parse(pairingLink(origin = player.origin.url.removeSuffix("/"))))
            val rig = Rig(this, exchange = ::exchange)
            rig.model.confirmQr(qr)
            val confirmation = rig.confirmation()
            rig.model.pairQr(confirmation)
            val error = State.Error(Problem.PIN_MISMATCH)
            assertEquals(error, rig.awaitResult())
            rig.model.trustKey()
            rig.model.pairQr(confirmation)
            assertEquals(error, rig.model.state.value)
            assertTrue(player.requests.isEmpty())
            assertTrue(rig.saved.isEmpty())
        }
    }

    @Test
    fun consumesEachLinkOnceAndWaitsForConfirmation() = runTest {
        val links = PairingLinks()
        val rig = Rig(backgroundScope) { _, _, _ -> error("The code was sent without confirmation.") }
        links.offer(pairingLink())
        assertTrue(rig.model.receiveLink(links))
        val confirmation = rig.confirmation()
        assertEquals("pi.local:8793", confirmation.hostPort)
        assertEquals(PAIR_PIN, confirmation.pin)
        assertFalse(rig.model.receiveLink(links))
        rig.model.cancelQr(confirmation)
        rig.model.pairQr(confirmation)
        assertEquals(State.Ready, rig.model.state.value)
        assertFalse(rig.model.receiveLink(links))
        assertFalse(rig.model.receiveLink(PairingLinks()))
        runCurrent()
    }

    @Test
    fun warnsWhenTheSavedOriginOrPinChanges() = runTest {
        val origin = PlayerOrigin.parseForPairing("pi.local")
        val settings = PlayerConnection.Settings(origin, PAIR_PIN)
        val rig = Rig(backgroundScope, settings) { _, _, _ -> error("Unexpected exchange.") }
        runCurrent()
        val inputs = listOf(
            pairingLink() to null,
            pairingLink(origin = "https://pi.local:8443") to "pi.local",
            pairingLink(origin = "https://other.local:8793") to "pi.local",
            pairingLink(fingerprint = "A".repeat(64)) to "pi.local",
        )
        for ((link, replacedHost) in inputs) {
            rig.model.confirmQr(requireNotNull(QrPairing.parse(link)))
            val confirmation = rig.confirmation()
            assertEquals(replacedHost, confirmation.replacesHost)
            rig.model.cancelQr(confirmation)
        }

        val migrated = Rig(backgroundScope, settings.copy(fingerprint = null)) { _, _, _ -> error("Unexpected exchange.") }
        runCurrent()
        migrated.model.confirmQr(requireNotNull(QrPairing.parse(pairingLink(origin = "https://other.local:8793"))))
        assertNull(migrated.confirmation().replacesHost)
    }

    @Test
    fun discardsAnotherLinkAndSendsOnlyTheCodeOnTheSheet() = runTest {
        val links = PairingLinks()
        val sent = mutableListOf<String>()
        val rig = Rig(backgroundScope) { _, _, code -> sent.add(code); "" }
        links.offer(pairingLink())
        assertTrue(rig.model.receiveLink(links))
        val shown = rig.confirmation()
        links.offer(pairingLink(code = "1".repeat(16)))
        assertFalse(rig.model.receiveLink(links))
        assertSame(shown, rig.model.state.value)
        assertNull(links.take())
        rig.model.pairQr(shown)
        runCurrent()
        assertEquals(listOf(PAIR_CODE), sent)
    }

    @Test
    fun aStaleButtonCannotSubmitAnotherCodeForTheSamePi() = runTest {
        val sent = mutableListOf<String>()
        val rig = Rig(backgroundScope) { _, _, code -> sent.add(code); "" }
        rig.model.confirmQr(requireNotNull(QrPairing.parse(pairingLink())))
        val first = rig.confirmation()
        rig.model.cancelQr(first)
        val secondCode = "2".repeat(16)
        rig.model.confirmQr(requireNotNull(QrPairing.parse(pairingLink(code = secondCode))))
        val second = rig.confirmation()
        rig.model.pairQr(first)
        runCurrent()
        assertSame(second, rig.model.state.value)
        assertTrue(sent.isEmpty())
        rig.model.pairQr(second)
        runCurrent()
        assertEquals(listOf(secondCode), sent)
    }

    @Test
    fun malformedPairingRepliesReportAnUnexpectedResponse() = runBlocking {
        FakePlayer().use { player ->
            val qr = requireNotNull(QrPairing.parse(pairingLink(
                origin = player.origin.url.removeSuffix("/"),
                fingerprint = player.fingerprint.replace(" ", ""),
            )))
            val badReplies = listOf("{}", "{\"token\":null}", "{\"token\":42}", "{\"token\":", "{\"token\":\"\"} extra")
            for (body in badReplies) {
                player.reply("/api/pair", FakePlayer.Reply(200, body))
                val rig = Rig(this, exchange = ::exchange)
                rig.model.confirmQr(qr)
                rig.model.pairQr(rig.confirmation())
                assertEquals(body, State.Error(Problem.RESPONSE), rig.awaitResult())
                assertTrue(rig.saved.isEmpty())
            }
        }
    }

    private suspend fun exchange(origin: PlayerOrigin, pin: String, code: String): String =
        HttpPlayerTransport(origin, null, PinnedTls(pin)).exchangePairingCode(code)

    private class Rig(
        scope: CoroutineScope,
        settings: PlayerConnection.Settings = PlayerConnection.Settings(null, null),
        exchange: suspend (PlayerOrigin, String, String) -> String,
    ) {
        val saved = mutableListOf<Triple<PlayerOrigin, String?, String?>>()
        val model = PlayerConnectViewModel(
            loadSettings = { settings },
            probeKey = { error("Unexpected key probe.") },
            testConnection = { _, _, _ -> error("Unexpected manual test.") },
            save = { origin, token, pin -> saved.add(Triple(origin, token, pin)) },
            scope = scope,
            exchangeCode = exchange,
        )

        fun confirmation() = model.state.value as State.ConfirmQr

        suspend fun awaitResult(): State = withTimeout(10_000) {
            model.state.first { it != State.Testing }
        }
    }
}
