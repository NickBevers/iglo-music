package com.nickbevers.iglomusic.library

import android.content.SharedPreferences
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import com.nickbevers.iglomusic.library.tls.fingerprint
import com.nickbevers.iglomusic.library.tls.testCertificate
import com.nickbevers.iglomusic.secure.FakeTokenStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

class LibraryConnectionTest {
    @Test
    fun resolvesHomeThenAwayAndRemembersWhichAnswered() = runTest {
        val requests = ConcurrentLinkedQueue<String>()
        val homeCode = AtomicInteger(500)
        val awayCode = AtomicInteger(200)
        FakeLibrary({
            requests.add("home")
            it.reply(homeCode.get(), STATUS_JSON)
        }).use { home ->
            FakeLibrary({
                requests.add("away")
                it.reply(awayCode.get(), STATUS_JSON)
            }).use { away ->
                val preferences = memoryPreferences()
                val store = FakeTokenStore()
                val connection = LibraryConnection(preferences, store)
                connection.save(home.address, away.address)

                val first = connection.resolve() as LibraryConnection.Result.Connected
                assertEquals(LibraryConnection.Location.AWAY, first.location)
                assertEquals(away.address, first.address)
                assertEquals(1, first.status.tracks)
                assertEquals(listOf("home", "away"), requests.toList())

                requests.clear()
                val reopened = LibraryConnection(preferences, store)
                assertEquals(LibraryConnection.Addresses(home.address, away.address), reopened.addresses())
                homeCode.set(200)
                val second = reopened.resolve() as LibraryConnection.Result.Connected
                assertEquals(LibraryConnection.Location.AWAY, second.location)
                assertEquals(listOf("away"), requests.toList())

                requests.clear()
                awayCode.set(500)
                val third = reopened.resolve() as LibraryConnection.Result.Connected
                assertEquals(LibraryConnection.Location.HOME, third.location)
                assertEquals(listOf("away", "home"), requests.toList())

                requests.clear()
                reopened.resolve()
                assertEquals(listOf("home"), requests.toList())
            }
        }
    }

    @Test
    fun testsDraftAndReturnsSeparateErrorsWithoutSavingIt() = runTest {
        val store = FakeTokenStore("saved_bearer")
        val connection = LibraryConnection(memoryPreferences(), store)
        val draft = "draft_bearer"
        FakeLibrary({
            val matches = it.header("Authorization") == "Bearer $draft"
            it.reply(if (matches) 401 else 500, "{}")
        }).use { home ->
            FakeLibrary({ it.reply(200, "<html>Welcome</html>", "text/html") }).use { away ->
                val failed = connection.test(home.address, away.address, draft) as LibraryConnection.Result.Failed
                assertTrue(failed.home is LibraryError.WrongToken)
                assertTrue(failed.away is LibraryError.NotALibrary)
                assertFalse(failed.toString().contains(draft))
            }
            val failed = connection.test(home.address, null, draft) as LibraryConnection.Result.Failed
            assertNull(failed.away)
        }
        assertTrue(store.read() == "saved_bearer")
        assertEquals(LibraryConnection.Addresses(null, null), connection.addresses())
    }

    @Test
    fun testFallsBackAndUsesDraftWithoutReplacingSavedToken() = runTest {
        val store = FakeTokenStore("saved_bearer")
        val connection = LibraryConnection(memoryPreferences(), store)
        val draft = "draft_bearer"
        FakeLibrary({ it.reply(401, "{}") }).use { home ->
            FakeLibrary({
                val matches = it.header("Authorization") == "Bearer $draft"
                it.reply(if (matches) 200 else 401, STATUS_JSON)
            }).use { away ->
                val result = connection.test(home.address, away.address, draft) as LibraryConnection.Result.Connected
                assertEquals(away.address, result.address)
                assertFalse(result.toString().contains(draft))
                assertFalse(connection.toString().contains(draft))
            }
        }
        assertTrue(store.read() == "saved_bearer")
    }

    @Test
    fun savesReplacesAndRemovesTokenApartFromAddresses() = runTest {
        val preferences = memoryPreferences()
        val store = FakeTokenStore()
        val connection = LibraryConnection(preferences, store)
        val home = LibraryAddress.parse("home.local")
        val away = LibraryAddress.parse("away.local")
        val token = "new_bearer"
        connection.save(home, away, token)
        assertTrue(store.read() == token)
        assertEquals(home.url, preferences.getString("home", null))
        assertEquals(away.url, preferences.getString("away", null))
        connection.save(home, null)
        assertTrue(store.read() == token)
        connection.removeToken()
        assertNull(store.read())
        assertEquals(LibraryConnection.Addresses(home, null), connection.addresses())
    }

    @Test
    fun probesWithoutHttpThenUsesTheSavedPinForBothAddresses() = runTest {
        val preferences = memoryPreferences()
        val token = FakeTokenStore("test_bearer")
        val connection = LibraryConnection(preferences, token)

        TestTlsLibrary().use { home ->
            val probe = connection.test(home.address, null) as LibraryConnection.Result.NeedsTrust
            assertEquals(LIBRARY_PIN, probe.fingerprint)
            assertTrue(home.authorizationHeaders.isEmpty())

            assertTrue(connection.test(home.address, null, fingerprint = probe.fingerprint) is LibraryConnection.Result.Connected)
            assertNull(preferences.getString("tls_pin", null))
            home.authorizationHeaders.clear()
            TestTlsLibrary().use { away ->
                connection.save(home.address, away.address, fingerprint = probe.fingerprint)
                val reopened = LibraryConnection(preferences, token)
                assertEquals(1, reopened.client(home.address).status().tracks)
                assertEquals(1, reopened.client(away.address).status().tracks)
                assertEquals(listOf("Bearer test_bearer"), home.authorizationHeaders.toList())
                assertEquals(listOf("Bearer test_bearer"), away.authorizationHeaders.toList())
            }
        }
    }

    @Test
    fun refusesAChangedKeyEvenOnTheAwayAddress() = runTest {
        val connection = LibraryConnection(memoryPreferences(), FakeTokenStore("test_bearer"))
        FakeLibrary({ it.reply(401, "{}") }).use { home ->
            TestTlsLibrary("other-library").use { away ->
                connection.save(home.address, away.address, fingerprint = LIBRARY_PIN)
                val result = connection.resolve() as LibraryConnection.Result.Failed
                assertTrue(result.home is LibraryError.WrongToken)
                val changed = result.away as LibraryError.KeyChanged
                assertEquals(fingerprint(testCertificate("other-library")), changed.fingerprint)
                assertTrue(away.authorizationHeaders.isEmpty())
            }
        }
    }

    private fun memoryPreferences(): SharedPreferences {
        val values = mutableMapOf<String, String>()
        return proxy(SharedPreferences::class.java) { method, args ->
            when (method) {
                "getString" -> values[args[0]] ?: args[1]
                "edit" -> {
                    val changes = mutableMapOf<String, String?>()
                    proxy(SharedPreferences.Editor::class.java) { editMethod, editArgs ->
                        when (editMethod) {
                            "putString" -> changes[editArgs[0] as String] = editArgs[1] as String?
                            "remove" -> changes[editArgs[0] as String] = null
                            "apply", "commit" -> {
                                changes.forEach { (key, value) ->
                                    if (value == null) values.remove(key) else values[key] = value
                                }
                                true
                            }
                            else -> error("Unexpected editor method: $editMethod")
                        }
                    }
                }
                else -> error("Unexpected preference method: $method")
            }
        }
    }

    private fun <T : Any> proxy(type: Class<T>, call: (String, Array<out Any?>) -> Any?): T {
        val instance = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            val result = call(method.name, args.orEmpty())
            if (method.returnType == type) proxy else result
        }
        return requireNotNull(type.cast(instance))
    }
}
