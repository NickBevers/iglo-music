package com.nickbevers.iglomusic.ui

import android.content.SharedPreferences
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.STATUS_JSON
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.connect.ConnectState
import com.nickbevers.iglomusic.ui.connect.ConnectViewModel
import com.nickbevers.iglomusic.ui.home.HomeViewModel
import com.nickbevers.iglomusic.ui.library.LibraryCategory
import com.nickbevers.iglomusic.ui.library.LibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelsTest {
    @Before
    fun setMain() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun resetMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun homeOffersConnectionAndRetriesAnErrorWithoutReloadingAfterSuccess() = runTest {
        val token = FakeTokenStore("test-token")
        val responseCode = AtomicInteger(503)
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            val path = request.requestURI.path
            requests += path
            when {
                request.header("Authorization") != "Bearer ${token.read()}" -> request.reply(401, "{}")
                path == "/api/status" -> request.reply(200, STATUS_JSON)
                path == "/api/albums" && responseCode.get() == 200 -> request.reply(200, "[]")
                path == "/api/albums" -> request.reply(responseCode.get(), """{"error":"unavailable"}""")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val home = HomeViewModel()
            home.albums.show(null)
            assertSame(LibraryState.NeedsConnection, home.albums.state.value)

            val source = LibrarySource(connection(server.address, token))
            home.albums.show(source)
            assertSame(LibraryState.Loading, home.albums.state.value)
            assertEquals(LibraryState.Error(R.string.library_server_error), home.albums.state.awaitResult())

            responseCode.set(200)
            home.albums.retry()
            assertSame(LibraryState.Loading, home.albums.state.value)
            val loaded = home.albums.state.awaitResult() as LibraryState.Loaded
            assertEquals(emptyList<Any>(), loaded.data)
            home.albums.show(source)
            assertSame(loaded, home.albums.state.value)
            assertEquals(listOf("/api/status", "/api/albums", "/api/status", "/api/albums"), requests.toList())
        }
    }

    @Test
    fun browseReportsTheMostSpecificFailureFromEitherAddress() = runTest {
        val port = ServerSocket().use {
            it.bind(InetSocketAddress("127.0.0.1", 0))
            it.localPort
        }
        val unreachable = LibraryAddress.parse("127.0.0.1:$port")
        FakeLibrary({ it.reply(401, "") }).use { wrongToken ->
            FakeLibrary({ it.reply(404, "<html>Error</html>", "text/html") }).use { notALibrary ->
                FakeLibrary({ it.reply(500, """{"error":"unavailable"}""") }).use { server ->
                    val connection = LibraryConnection(memoryPreferences(), FakeTokenStore())
                    val cases = listOf(
                        Triple(wrongToken.address, notALibrary.address, LibraryError.WrongToken::class.java),
                        Triple(notALibrary.address, server.address, LibraryError.NotALibrary::class.java),
                        Triple(server.address, unreachable, LibraryError.Server::class.java),
                    )
                    for ((first, second, expected) in cases) {
                        connection.save(first, second)
                        val homeError = runCatching { LibrarySource(connection).client(false) }.exceptionOrNull()
                        assertEquals(expected, homeError?.javaClass)
                        connection.save(second, first)
                        val awayError = runCatching { LibrarySource(connection).client(false) }.exceptionOrNull()
                        assertEquals(expected, awayError?.javaClass)
                    }
                }
            }
        }
    }

    @Test
    fun libraryKeepsLoadedCategoriesAndOnlySearchesForTheFinalQuery() = runTest {
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            requests += request.requestURI.toString()
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/albums", "/api/artists" -> request.reply(200, "[]")
                "/api/search" -> request.reply(200, """{"artists":[],"albums":[],"tracks":[]}""")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val library = LibraryViewModel()
            val source = LibrarySource(connection(server.address, FakeTokenStore()))
            library.show(source)
            val albums = library.albums.state.awaitResult()

            library.select(LibraryCategory.ARTISTS)
            val artists = library.artists.state.awaitResult()
            library.select(LibraryCategory.ALBUMS)
            assertSame(albums, library.albums.state.value)

            library.setQuery("old")
            advanceTimeBy(150)
            library.setQuery("new query")
            advanceTimeBy(299)
            assertSame(LibraryState.Loading, library.search.state.value)
            assertEquals(listOf("/api/status", "/api/albums", "/api/artists"), requests.toList())
            advanceTimeBy(1)
            val search = library.search.state.awaitResult()
            library.show(source)
            assertSame(search, library.search.state.value)
            library.select(LibraryCategory.ARTISTS)
            assertSame(artists, library.artists.state.value)
            assertEquals(
                listOf("/api/status", "/api/albums", "/api/artists", "/api/search?q=new%20query"),
                requests.toList(),
            )
        }
    }

    @Test
    fun connectKeepsTheSavedTokenUntilATestSucceeds() = runTest {
        val token = FakeTokenStore("old-token")
        val connection = LibraryConnection(memoryPreferences(), token)
        val model = ConnectViewModel(connection, token, onTokenRemoved = {})
        assertEquals(true, model.hasToken.awaitValue { it != null })
        FakeLibrary({ request ->
            val accepted = request.header("Authorization") == "Bearer new-token"
            request.reply(if (accepted) 200 else 401, STATUS_JSON)
        }).use { server ->
            model.test(server.address.url, "", null, replacing = false)
            assertSame(ConnectState.Testing, model.state.value)
            val failure = model.state.awaitValue { it is ConnectState.Failed } as ConnectState.Failed
            assertTrue(failure.result.home is LibraryError.WrongToken)
            assertNull(failure.result.away)
            assertNull(connection.addresses().home)
            assertEquals("old-token", token.read())

            model.test(server.address.url, "", "new-token", replacing = true)
            val success = model.state.awaitValue { it is ConnectState.Saved } as ConnectState.Saved
            assertEquals(LibraryConnection.Location.HOME, success.result.location)
            assertEquals(server.address, connection.addresses().home)
            assertEquals("new-token", token.read())
        }
    }

    private fun connection(address: LibraryAddress, token: FakeTokenStore): LibraryConnection =
        LibraryConnection(memoryPreferences(mapOf("home" to address.url, "last_answer" to "HOME")), token)

    private fun memoryPreferences(initial: Map<String, String> = emptyMap()): SharedPreferences {
        val settings = initial.toMutableMap()
        return proxy(SharedPreferences::class.java) { method, args ->
            when (method) {
                "getString" -> settings[args[0]] ?: args[1]
                "edit" -> {
                    val changes = mutableMapOf<String, String?>()
                    proxy(SharedPreferences.Editor::class.java) { editMethod, editArgs ->
                        when (editMethod) {
                            "putString" -> changes[editArgs[0] as String] = editArgs[1] as String?
                            "remove" -> changes[editArgs[0] as String] = null
                            "apply" -> changes.forEach { (key, value) ->
                                if (value == null) settings.remove(key) else settings[key] = value
                            }
                            else -> error("Unexpected editor method $editMethod")
                        }
                    }
                }
                else -> error("Unexpected preferences method $method")
            }
        }
    }

    private fun <T> proxy(type: Class<T>, call: (String, Array<out Any?>) -> Any?): T =
        checkNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            val result = call(method.name, args.orEmpty())
            if (method.returnType == type) proxy else result
        }))

    private suspend fun <T> StateFlow<LibraryState<T>>.awaitResult(): LibraryState<T> =
        awaitValue { it != LibraryState.Loading }

    private suspend fun <T> StateFlow<T>.awaitValue(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { first { predicate(it) } }
        }
}
