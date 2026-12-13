package com.nickbevers.iglomusic.ui.playerconnect

import com.nickbevers.iglomusic.connection.PAIR_CODE
import com.nickbevers.iglomusic.connection.PAIR_PIN
import com.nickbevers.iglomusic.connection.PairedLibrary
import com.nickbevers.iglomusic.connection.PairingReply
import com.nickbevers.iglomusic.connection.PlayerConnection
import com.nickbevers.iglomusic.connection.PlayerConnectionTest.MemoryPreferences
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.connection.QrPairing
import com.nickbevers.iglomusic.connection.pairingLink
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.tls.PinnedTls
import com.nickbevers.iglomusic.playback.remote.FakePlayer
import com.nickbevers.iglomusic.playback.remote.HttpPlayerTransport
import com.nickbevers.iglomusic.playback.remote.PlayerHttpError
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.secure.TokenStore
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
    fun anOldPlayerPairsWithoutChangingTheLibrary() = runBlocking {
        FakePlayer().use { player ->
            val fingerprint = player.fingerprint
            val qr = requireNotNull(QrPairing.parse(pairingLink(
                origin = player.origin.url.removeSuffix("/"),
                fingerprint = fingerprint.replace(" ", ""),
            )))
            val token = "private_player_test_token"
            player.reply("/api/pair", FakePlayer.Reply(200, JSONObject().put("token", token).toString()))
            val rig = Rig(this, exchange = ::exchange)
            val savedHome = LibraryAddress.parse("https://old-library.local:8792")
            rig.library.save(savedHome, null, "saved_library_token", PAIR_PIN)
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
            assertEquals(savedHome, rig.library.addresses().home)
            assertEquals("saved_library_token", rig.libraryTokens.read())
            val request = player.requests.single()
            assertEquals("/api/pair", request.path)
            assertEquals("POST", request.method)
            assertEquals("1", request.headers["x-iglo-request"])
            assertEquals(null, request.headers["authorization"])
            assertEquals(PAIR_CODE, JSONObject(request.body).getString("code"))
        }
    }

    @Test
    fun confirmsAndSavesTheLibraryFromTheRedeemResponse() = runBlocking {
        FakePlayer().use { player ->
            val pin = player.fingerprint
            val qr = requireNotNull(QrPairing.parse(pairingLink(
                origin = player.origin.url.removeSuffix("/"),
                fingerprint = pin.replace(" ", ""),
            )))
            val home = LibraryAddress.parse("https://library.local:8792")
            val away = LibraryAddress.parse("https://away.local:8792")
            val token = "test_library_token"
            val details = JSONObject().put("origin", home.url.removeSuffix("/"))
                .put("fingerprint", PAIR_PIN.replace(" ", ":")).put("token", token)
            val body = JSONObject().put("token", "").put("library", details).toString()
            player.reply("/api/pair", FakePlayer.Reply(200, body))
            val rig = Rig(this, exchange = ::exchange)
            val oldHome = LibraryAddress.parse("https://old-library.local:8792")
            rig.library.save(oldHome, away, "old_library_token", PAIR_PIN)
            rig.model.confirmQr(qr)
            rig.model.pairQr(rig.confirmation())
            val confirmation = rig.awaitResult() as State.ConfirmQr
            val offer = requireNotNull(confirmation.library)
            assertEquals(home, offer.address)
            assertEquals(PAIR_PIN, offer.fingerprint)
            assertEquals(oldHome, offer.replacesHome)
            assertEquals(oldHome, rig.library.addresses().home)
            assertTrue(rig.saved.isEmpty())

            rig.model.pairQr(confirmation)
            assertEquals(State.SavedWithLibrary, rig.awaitResult())
            assertEquals(listOf(Triple(player.origin, "", pin)), rig.saved)
            assertEquals(LibraryConnection.Addresses(home, away), rig.library.addresses())
            assertEquals(token, rig.libraryTokens.read())
            assertNull(rig.library.replacedHome(PairedLibrary(home, PAIR_PIN, token)))
            assertFalse(rig.libraryPreferences.prefs.all.values.contains(token))
            assertEquals(1, player.requests.size)
        }
    }

    @Test
    fun warnsAboutAChangedLibraryPinAndKeepsTheTypedAwayAddressOnConfirm() = runBlocking {
        val home = LibraryAddress.parse("https://library.local:8792")
        val away = LibraryAddress.parse("https://typed-away.local:8792")
        val offered = PairedLibrary(home, PAIR_PIN, "")
        val rig = Rig(this, draftAway = away.url) { _, _, _ -> PairingReply("", offered) }
        val oldPin = "AAAA ".repeat(16).trim()
        rig.library.save(home, null, "old_library_token", oldPin)
        val qr = requireNotNull(QrPairing.parse(pairingLink()))
        rig.model.confirmQr(qr)
        rig.model.pairQr(rig.confirmation())
        val confirmation = rig.awaitResult() as State.ConfirmQr
        assertEquals(home, confirmation.library?.replacesHome)
        rig.model.cancelQr(confirmation)
        assertEquals(State.Ready, rig.model.state.value)
        assertNull(rig.library.addresses().away)
        assertEquals("old_library_token", rig.libraryTokens.read())
        assertTrue(rig.saved.isEmpty())

        rig.model.confirmQr(qr)
        rig.model.pairQr(rig.confirmation())
        rig.model.pairQr(rig.awaitResult() as State.ConfirmQr)
        assertEquals(State.SavedWithLibrary, rig.awaitResult())
        assertEquals(LibraryConnection.Addresses(home, away), rig.library.addresses())
        assertNull(rig.libraryTokens.read())
    }

    @Test
    fun savesTheLibraryAddressAndPinBeforeTheTokenAndClearsAnEmptyAwayDraft() = runBlocking {
        val home = LibraryAddress.parse("https://library.local:8792")
        val away = LibraryAddress.parse("https://away.local:8792")
        val oldHome = LibraryAddress.parse("https://old-library.local:8792")
        val preferences = MemoryPreferences("home" to oldHome.url, "away" to away.url)
        val offered = PairedLibrary(home, PAIR_PIN, "test_library_token")
        val savedToken = FakeTokenStore()
        val store = object : TokenStore by savedToken {
            override fun write(token: String) {
                assertEquals(home.url, preferences.prefs.getString("home", null))
                assertEquals(PAIR_PIN, preferences.prefs.getString("tls_pin", null))
                assertNull(preferences.prefs.getString("away", null))
                savedToken.write(token)
            }
        }
        val library = LibraryConnection(preferences.prefs, store)
        library.savePairing(offered, draftAway = "")
        assertEquals(LibraryConnection.Addresses(home, null), library.addresses())
        assertEquals(offered.token, savedToken.read())
    }

    @Test
    fun passesAnEmptyTokenToStorageToClearAnOldToken() = runTest {
        val qr = requireNotNull(QrPairing.parse(pairingLink()))
        val rig = Rig(backgroundScope) { _, _, _ -> PairingReply("") }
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
        val rig = Rig(backgroundScope) { _, _, code ->
            sent.add(code)
            PairingReply("")
        }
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
        val rig = Rig(backgroundScope) { _, _, code ->
            sent.add(code)
            PairingReply("")
        }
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

    @Test
    fun malformedLibraryOffersStillPairThePi() = runBlocking {
        FakePlayer().use { player ->
            val pin = player.fingerprint
            val qr = requireNotNull(QrPairing.parse(pairingLink(
                origin = player.origin.url.removeSuffix("/"),
                fingerprint = pin.replace(" ", ""),
            )))
            val invalidFields = listOf(
                "HTTP library" to ("origin" to "http://library.local:8792"),
                "bad fingerprint" to ("fingerprint" to "invalid"),
                "null token" to ("token" to JSONObject.NULL),
                "tab in token" to ("token" to "invalid\ttest_token"),
                "underscore in host" to ("origin" to "https://my_library.local:8792"),
            )
            for ((name, field) in invalidFields) {
                val (key, value) = field
                val library = JSONObject().put("origin", "https://library.local:8792")
                    .put("fingerprint", PAIR_PIN).put("token", "test_library_token").put(key, value)
                val token = "test_player_token"
                val body = JSONObject().put("token", token).put("library", library).toString()
                player.reply("/api/pair", FakePlayer.Reply(200, body))
                val rig = Rig(this, exchange = ::exchange)
                val oldHome = LibraryAddress.parse("https://old-library.local:8792")
                rig.library.save(oldHome, null, "saved_library_token", PAIR_PIN)
                rig.model.confirmQr(qr)
                rig.model.pairQr(rig.confirmation())
                assertEquals(name, State.Saved, rig.awaitResult())
                assertEquals(name, listOf(Triple(player.origin, token, pin)), rig.saved)
                assertEquals(name, oldHome, rig.library.addresses().home)
                assertEquals(name, "saved_library_token", rig.libraryTokens.read())
            }
        }
    }

    private suspend fun exchange(origin: PlayerOrigin, pin: String, code: String): PairingReply =
        HttpPlayerTransport(origin, null, PinnedTls(pin)).exchangePairingCode(code)

    private class Rig(
        scope: CoroutineScope,
        settings: PlayerConnection.Settings = PlayerConnection.Settings(null, null),
        draftAway: String? = null,
        exchange: suspend (PlayerOrigin, String, String) -> PairingReply,
    ) {
        val libraryPreferences = MemoryPreferences()
        val libraryTokens = FakeTokenStore()
        val library = LibraryConnection(libraryPreferences.prefs, libraryTokens)
        val saved = mutableListOf<Triple<PlayerOrigin, String?, String?>>()
        val model = PlayerConnectViewModel(
            loadSettings = { settings },
            probeKey = { error("Unexpected key probe.") },
            testConnection = { _, _, _ -> error("Unexpected manual test.") },
            save = { origin, token, pin -> saved.add(Triple(origin, token, pin)) },
            scope = scope,
            library = library,
            draftAway = draftAway,
            exchangeCode = exchange,
        )

        fun confirmation() = model.state.value as State.ConfirmQr

        suspend fun awaitResult(): State = withTimeout(10_000) {
            model.state.first { it != State.Testing }
        }
    }
}
