package com.nickbevers.iglomusic.connection

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import com.nickbevers.iglomusic.playback.remote.FakePlayer
import com.nickbevers.iglomusic.playback.remote.stateJson
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.secure.KeystoreTokenStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerConnectionTest {
    @Test
    fun pureMigrationNormalizesTheLegacyAddressAndKeepsAValidNewAddress() {
        assertEquals(PlayerOrigin.parse("pi.local"), migratePlayerOrigin(null, " Pi.Local "))
        assertEquals(PlayerOrigin.parse("new.local"), migratePlayerOrigin("new.local", "old.local"))
        assertEquals(PlayerOrigin.parse("old.local"), migratePlayerOrigin("https://", "old.local"))
        assertNull(migratePlayerOrigin(null, "http://pi.local/invalid"))
    }

    @Test
    fun migratesOnceAndRemovesOnlyTheOldPlayerSettings() = runBlocking {
        val old = MemoryPreferences("player_origin" to "pi.local", "signed_out" to true, "unrelated" to "keep")
        val current = MemoryPreferences()
        val tokenStore = FakeTokenStore()
        val player = PlayerConnection(current.prefs, old.prefs, tokenStore)
        assertTrue(old.prefs.contains("player_origin"))
        val settings = player.settings()
        assertEquals("https://pi.local:8793/", settings.origin?.url)
        assertTrue(settings.needsPairing)
        assertNull(player.targets.first())
        assertFalse(old.prefs.contains("player_origin"))
        assertFalse(old.prefs.contains("signed_out"))
        assertEquals("keep", old.prefs.getString("unrelated", null))
        assertNull(tokenStore.read())

        old.prefs.edit().putString("player_origin", "old-shell.local").apply()
        current.prefs.edit().remove("player_origin").apply()
        assertNull(PlayerConnection(current.prefs, old.prefs, tokenStore).settings().origin)
    }

    @Test
    fun migratesFromTheOriginalLauncherFileInReleaseAndDebug() = runBlocking {
        val builds = mapOf(
            "com.nickbevers.iglomusic" to "MainActivity",
            "com.nickbevers.iglomusic.debug" to "com.nickbevers.iglomusic.MainActivity",
        )
        for ((applicationId, legacyFile) in builds) {
            val old = MemoryPreferences("player_origin" to "http://old-pi.local:8791/", "signed_out" to true)
            val current = MemoryPreferences()
            val files = mapOf(legacyFile to old.prefs, "player_connection" to current.prefs)
            val context = object : ContextWrapper(null) {
                override fun getPackageName() = applicationId

                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                    assertEquals(Context.MODE_PRIVATE, mode)
                    return files.getValue(name)
                }
            }

            val settings = PlayerConnection(context, FakeTokenStore()).settings()
            assertEquals("https://old-pi.local:8793/", settings.origin?.url)
            assertTrue(settings.needsPairing)
            assertFalse(old.prefs.contains("player_origin"))
            assertFalse(old.prefs.contains("signed_out"))
        }
    }

    @Test
    fun testsDraftAndSavedConnectionAndKeepsTokenOutOfPreferences() = runBlocking {
        FakePlayer().use { player ->
            val saved = MemoryPreferences()
            val store = FakeTokenStore()
            val connection = PlayerConnection(saved.prefs, MemoryPreferences().prefs, store)
            val token = "private_player_test_token"
            assertEquals(PlayerConnection.TestResult.Unreachable, connection.test())
            assertEquals(PlayerConnection.TestResult.Ok, connection.test(player.origin, token, player.fingerprint))
            assertEquals("Bearer $token", player.requests.single().headers["authorization"])
            assertNull(connection.settings().origin)
            assertNull(store.read())

            connection.save(player.origin, token, player.fingerprint)
            val reopened = PlayerConnection(saved.prefs, MemoryPreferences().prefs, store)
            assertEquals(player.origin, reopened.settings().origin)
            assertEquals(token, store.read())
            assertFalse(reopened.toString().contains(token))
            assertFalse(saved.prefs.all.values.any { it.toString().contains(token) })
            player.reply("/api/state", FakePlayer.Reply(401), FakePlayer.Reply(502))
            assertEquals(PlayerConnection.TestResult.Unauthorized, reopened.test())
            assertEquals(PlayerConnection.TestResult.Other(502), reopened.test())
            assertTrue(player.requests.all {
                it.method == "GET" && it.path == "/api/state" && it.headers["authorization"] == "Bearer $token"
            })
            reopened.save(player.origin, token = "")
            assertNull(store.read())
            assertEquals(PlayerConnection.TestResult.Ok, reopened.test())
            assertNull(player.requests.last().headers["authorization"])
        }
    }

    @Test
    fun probesTlsWithoutTheTokenAndStoresTheApprovedPinWithItsOrigin() = runBlocking {
        val token = "private_player_test_token"
        val saved = MemoryPreferences()
        val store = FakeTokenStore()
        val connection = PlayerConnection(saved.prefs, MemoryPreferences().prefs, store)
        TestTlsLibrary(token = token, respond = { it.reply(200, stateJson()) }).use { server ->
            val address = PlayerOrigin.parse(server.address.url)
            assertEquals(LIBRARY_PIN, connection.probeKey(address))
            assertEquals(PlayerConnection.TestResult.Unreachable, connection.test(address, token))
            assertTrue(server.authorizationHeaders.isEmpty())
            assertEquals(PlayerConnection.TestResult.Ok, connection.test(address, token, LIBRARY_PIN))
            connection.save(address, token, LIBRARY_PIN)
            val reopened = PlayerConnection(saved.prefs, MemoryPreferences().prefs, store)
            assertEquals(LIBRARY_PIN, reopened.settings().fingerprint)
            assertEquals(PlayerConnection.TestResult.Ok, reopened.test())
            assertEquals(listOf("Bearer $token", "Bearer $token"), server.authorizationHeaders.toList())
            assertEquals(PlayerConnection.TestResult.Unreachable, reopened.test(fingerprint = "wrong pin"))
            assertEquals(2, server.authorizationHeaders.size)
        }
        FakePlayer().use { player ->
            assertEquals(PlayerConnection.TestResult.Ok, connection.test(player.origin, fingerprint = player.fingerprint))
            assertNull(player.requests.single().headers["authorization"])
            connection.save(player.origin, fingerprint = player.fingerprint)
            assertEquals(player.fingerprint, connection.settings().fingerprint)
            assertNull(store.read())
        }
    }

    @Test
    fun draftFingerprintNeverReusesTheSavedTokenUnlessThePinMatches() = runBlocking {
        FakePlayer(keyName = "other-library").use { player ->
            val connection = PlayerConnection(MemoryPreferences().prefs, MemoryPreferences().prefs, FakeTokenStore())
            val savedToken = "private_player_saved_token"
            val draftToken = "private_player_draft_token"
            connection.save(player.origin, savedToken, LIBRARY_PIN)

            assertEquals(PlayerConnection.TestResult.Ok, connection.test(fingerprint = player.fingerprint))
            assertNull(player.requests.last().headers["authorization"])
            assertEquals(PlayerConnection.TestResult.Ok, connection.test(token = draftToken, fingerprint = player.fingerprint))
            assertEquals("Bearer $draftToken", player.requests.last().headers["authorization"])
            assertEquals(LIBRARY_PIN, connection.settings().fingerprint)

            connection.save(player.origin, fingerprint = player.fingerprint)
            assertEquals(PlayerConnection.TestResult.Ok, connection.test(fingerprint = player.fingerprint.lowercase()))
            assertEquals("Bearer $savedToken", player.requests.last().headers["authorization"])
        }
    }

    @Test
    fun savesLowercaseColonsAndUnseparatedPinsInCanonicalForm() = runBlocking {
        val origin = PlayerOrigin.parseForPairing("pi.local")
        for (input in listOf(LIBRARY_PIN.lowercase(), LIBRARY_PIN.replace(' ', ':'), LIBRARY_PIN.replace(" ", ""))) {
            val prefs = MemoryPreferences()
            val connection = PlayerConnection(prefs.prefs, MemoryPreferences().prefs, FakeTokenStore())
            connection.save(origin, fingerprint = input)
            assertEquals(LIBRARY_PIN, prefs.prefs.getString("player_pin", null))
            assertEquals(LIBRARY_PIN, connection.settings().fingerprint)
        }
        val connection = PlayerConnection(MemoryPreferences().prefs, MemoryPreferences().prefs, FakeTokenStore())
        for (invalid in listOf("", "A".repeat(63), "A".repeat(65), "G" + "A".repeat(63), "ﬀ" + "A".repeat(62))) {
            val error = runCatching { connection.save(origin, fingerprint = invalid) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
        }
        assertNull(connection.settings().origin)
    }

    @Test
    fun pairingDefaultsToHttpsAndNeverConnectsToTheMigratedCleartextAddress() = runBlocking {
        assertEquals("https://pi.local:8793/", PlayerOrigin.parseForPairing("Pi.Local").url)
        assertEquals("https://pi.local:8443/", PlayerOrigin.parseForPairing("pi.local:8443").url)
        assertEquals("https://[::1]:8793/", PlayerOrigin.parseForPairing("[::1]").url)
        assertTrue(runCatching { PlayerOrigin.parseForPairing("http://pi.local:8791") }.isFailure)
        FakePlayer(https = false).use { player ->
            val old = MemoryPreferences("player_origin" to player.origin.url, "signed_out" to true)
            val token = "private_player_test_token"
            val store = FakeTokenStore(token)
            val saved = MemoryPreferences("player_pin" to LIBRARY_PIN)
            val connection = PlayerConnection(saved.prefs, old.prefs, store)
            assertEquals("https://127.0.0.1:8793/", connection.settings().origin?.url)
            assertTrue(connection.settings().needsPairing)
            assertNull(connection.targets.first())
            assertEquals(PlayerConnection.TestResult.Unreachable, connection.test())
            assertEquals(PlayerConnection.TestResult.Unreachable, connection.test(player.origin, token, LIBRARY_PIN))
            assertTrue(runCatching { connection.save(player.origin, token, LIBRARY_PIN) }.isFailure)
            assertTrue(runCatching { PlayerTarget(player.origin, LIBRARY_PIN, token).transport().getState() }.isFailure)
            assertTrue(player.requests.isEmpty())
        }
    }

    @Test
    fun defersMigrationAndTokenReadToIo() = runBlocking {
        val caller = Thread.currentThread()
        val hooks = mutableListOf<String>()
        val origin = PlayerOrigin.parseForPairing("pi.local")
        val old = MemoryPreferences("signed_out" to true, onCommit = {
            assertFalse(Thread.currentThread() === caller)
            hooks.add("commit")
        })
        val store = object : com.nickbevers.iglomusic.secure.TokenStore by FakeTokenStore() {
            override fun read(): String {
                assertFalse(Thread.currentThread() === caller)
                hooks.add("token")
                return "private_player_test_token"
            }
        }
        val current = MemoryPreferences("player_origin" to origin.url, "player_pin" to LIBRARY_PIN)
        val connection = PlayerConnection(current.prefs, old.prefs, store)
        assertTrue(hooks.isEmpty())
        assertEquals(origin, connection.settings().origin)
        assertEquals(listOf("commit", "token"), hooks)
        assertEquals(origin, connection.targets.first()?.origin)
        assertEquals(listOf("commit", "token"), hooks)
    }

    @Test
    fun libraryKeystoreDefaultsKeepTheExistingPrefsAliasAndMessage() {
        val context = object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                assertEquals("library_token", name)
                assertEquals(Context.MODE_PRIVATE, mode)
                return MemoryPreferences(commitSucceeds = false).prefs
            }
        }
        val store = KeystoreTokenStore(context)
        val alias = KeystoreTokenStore::class.java.getDeclaredField("keyAlias")
        alias.isAccessible = true
        assertEquals("iglo_music_library_token", alias.get(store))
        assertNull(store.read())
        assertEquals(
            "Could not remove the library token.",
            runCatching { store.remove() }.exceptionOrNull()?.message,
        )
    }

    internal class MemoryPreferences(
        vararg initial: Pair<String, Any>,
        private val commitSucceeds: Boolean = true,
        private val onCommit: () -> Unit = {},
    ) {
        private val values = mutableMapOf(*initial)

        val prefs: SharedPreferences = proxy(SharedPreferences::class.java) { method, args ->
            when (method) {
                "getAll" -> values.toMap()
                "getBoolean", "getString" -> values[args[0]] ?: args[1]
                "contains" -> args[0] in values
                "edit" -> editor()
                else -> error("Unexpected preferences call $method.")
            }
        }

        private fun editor(): SharedPreferences.Editor {
            val updates = mutableMapOf<String, Any?>()
            fun apply() = updates.forEach { (key, value) ->
                if (value == null) values.remove(key) else values[key] = value
            }
            return proxy(SharedPreferences.Editor::class.java) { method, args ->
                when (method) {
                    "putBoolean", "putString" -> updates.put(args[0] as String, args[1])
                    "remove" -> updates.put(args[0] as String, null)
                    "apply" -> apply()
                    "commit" -> commitSucceeds.also {
                        onCommit()
                        if (it) apply()
                    }
                    else -> error("Unexpected editor call $method.")
                }
            }
        }

        private fun <T : Any> proxy(type: Class<T>, call: (String, Array<out Any?>) -> Any?): T {
            val proxy = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
                val result = call(method.name, args.orEmpty())
                if (method.returnType == type) instance else result
            }
            return requireNotNull(type.cast(proxy))
        }
    }
}
