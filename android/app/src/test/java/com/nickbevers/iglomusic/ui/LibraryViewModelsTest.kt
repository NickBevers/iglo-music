package com.nickbevers.iglomusic.ui

import android.content.SharedPreferences
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.STATUS_JSON
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import com.nickbevers.iglomusic.library.tls.fingerprint
import com.nickbevers.iglomusic.library.tls.testCertificate
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.connect.ConnectState
import com.nickbevers.iglomusic.ui.connect.ConnectViewModel
import com.nickbevers.iglomusic.ui.home.HomeViewModel
import com.nickbevers.iglomusic.ui.library.LibraryCategory
import com.nickbevers.iglomusic.ui.library.LibraryViewModel
import com.nickbevers.iglomusic.ui.library.SongSort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
            assertEquals(LibraryState.Error(R.string.library_unreachable), home.albums.state.awaitResult())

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
        val unreachable = LibraryAddress.parse("http://127.0.0.1:$port")
        FakeLibrary({ it.reply(401, "") }).use { wrongToken ->
            FakeLibrary({ it.reply(404, "<html>Error</html>", "text/html") }).use { notALibrary ->
                FakeLibrary({ it.reply(500, """{"error":"unavailable"}""") }).use { server ->
                    val connection = LibraryConnection(memoryPreferences(), FakeTokenStore())
                    val cases = listOf(
                        Triple(wrongToken.address, notALibrary.address, LibraryError.WrongToken::class.java),
                        Triple(notALibrary.address, server.address, LibraryError.NotALibrary::class.java),
                        Triple(server.address, unreachable, LibraryError.Unreachable::class.java),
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
    fun libraryDefaultsToSongsAndKeepsTheSavedChip() = runTest {
        val preferences = memoryPreferences()
        val library = LibraryViewModel(preferences)
        try {
            assertEquals(LibraryCategory.SONGS, library.category.value)
            library.select(LibraryCategory.GENRES)
            val reopened = LibraryViewModel(preferences)
            try {
                assertEquals(LibraryCategory.GENRES, reopened.category.value)
            } finally {
                reopened.viewModelScope.cancel()
            }
        } finally {
            library.viewModelScope.cancel()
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
            val library = LibraryViewModel(memoryPreferences(mapOf("category" to "ALBUMS")))
            try {
                val source = LibrarySource(connection(server.address, FakeTokenStore()))
                assertEquals(LibraryCategory.ALBUMS, library.category.value)
                library.show(source)
                val albums = library.albums.state.awaitResult()

                library.select(LibraryCategory.ARTISTS)
                val artists = library.artists.state.awaitResult()
                library.select(LibraryCategory.ALBUMS)
                assertSame(albums, library.albums.state.value)

                library.updateQuery(TextFieldValue("old"))
                advanceTimeBy(150)
                val query = TextFieldValue(" new query ", selection = TextRange(4))
                library.updateQuery(query)
                advanceTimeBy(299)
                assertSame(LibraryState.Loading, library.search.state.value)
                assertEquals(listOf("/api/status", "/api/albums", "/api/artists"), requests.toList())
                advanceTimeBy(1)
                val search = library.search.state.awaitResult()
                assertTrue(search is LibraryState.Loaded)
                library.show(source)
                assertSame(search, library.search.state.value)
                library.select(LibraryCategory.ARTISTS)
                assertEquals(query, library.query)
                assertSame(search, library.search.state.value)
                library.updateQuery(TextFieldValue())
                assertSame(artists, library.artists.state.value)
                assertEquals(
                    listOf("/api/status", "/api/albums", "/api/artists", "/api/search?q=new%20query"),
                    requests.toList(),
                )
            } finally {
                library.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun songsFilterLocallyAndTheSameTextSearchesOnAnotherChip() = runTest {
        val requests = ConcurrentLinkedQueue<String>()
        val track = """{"id":"song","path":"song.flac","title":"Café","artist":"Artist",
            "albumArtist":"Artist","album":"Album","albumId":"album","artistId":"artist","duration":5}"""
        FakeLibrary({ request ->
            requests += request.requestURI.toString()
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> request.reply(200, "[$track]")
                "/api/search" -> request.reply(200, """{"artists":[],"albums":[],"tracks":[$track]}""")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val library = LibraryViewModel(memoryPreferences())
            val source = LibrarySource(connection(server.address, FakeTokenStore()))
            try {
                library.show(source)
                val songs = library.songResults.awaitValue { it is LibraryState.Loaded } as LibraryState.Loaded
                assertEquals(listOf("song"), songs.data.map { it.id })
                assertEquals(SongSort.TITLE, library.songSort.value)
                library.sortSongs(SongSort.ALBUM)
                val query = TextFieldValue("unknown", selection = TextRange(2))
                library.updateQuery(query)
                library.songResults.awaitValue { it is LibraryState.Loaded && it.data.isEmpty() }
                advanceTimeBy(300)
                runCurrent()
                assertEquals(listOf("/api/status", "/api/tracks"), requests.toList())

                library.select(LibraryCategory.ALBUMS)
                assertEquals(query, library.query)
                val search = library.search.state.awaitResult() as LibraryState.Loaded
                assertEquals(listOf("song"), search.data.tracks.map { it.id })

                library.select(LibraryCategory.SONGS)
                assertEquals(query, library.query)
                assertEquals(SongSort.ALBUM, library.songSort.value)
                val filtered = library.songResults.value as LibraryState.Loaded
                assertTrue(filtered.data.isEmpty())
                library.updateQuery(TextFieldValue("CAFE artist album"))
                library.songResults.awaitValue { it is LibraryState.Loaded && it.data.isNotEmpty() }
                assertEquals(listOf("/api/status", "/api/tracks", "/api/search?q=unknown"), requests.toList())
            } finally {
                library.viewModelScope.cancel()
            }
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

    @Test
    fun connectCanCancelThenTrustAndContinueWithTheDraftToken() = runTest {
        val token = FakeTokenStore()
        val connection = LibraryConnection(memoryPreferences(), token)
        val model = ConnectViewModel(connection, token, onTokenRemoved = {})
        assertEquals(false, model.hasToken.awaitValue { it != null })

        TestTlsLibrary().use { server ->
            model.test(server.address.url, "", "test_bearer", replacing = false)
            val first = model.state.awaitValue { it is ConnectState.CheckKey } as ConnectState.CheckKey
            assertEquals(LIBRARY_PIN, first.fingerprint)
            assertEquals(false, first.changed)

            model.cancelTrust()
            assertSame(ConnectState.Ready, model.state.value)
            assertNull(connection.addresses().home)
            assertTrue(server.authorizationHeaders.isEmpty())

            model.test(server.address.url, "", "test_bearer", replacing = false)
            assertEquals(first, model.state.awaitValue { it is ConnectState.CheckKey })
            model.trustKey()
            model.state.awaitValue { it is ConnectState.Saved }
            assertEquals("test_bearer", token.read())
            assertEquals(listOf("Bearer test_bearer"), server.authorizationHeaders.toList())
        }
    }

    @Test
    fun connectKeepsTheSavedPinWhenTheTrustedDraftFails() = runTest {
        val token = FakeTokenStore("test_bearer")
        val preferences = memoryPreferences()
        val connection = LibraryConnection(preferences, token)
        TestTlsLibrary().use { saved ->
            connection.save(saved.address, null, fingerprint = LIBRARY_PIN)
            TestTlsLibrary("other-library").use { draft ->
                val model = ConnectViewModel(connection, token, onTokenRemoved = {})
                assertEquals(true, model.hasToken.awaitValue { it != null })
                model.test(draft.address.url, "", "wrong_bearer", replacing = true)
                model.state.awaitValue { it is ConnectState.CheckKey }
                assertTrue(draft.authorizationHeaders.isEmpty())

                model.trustKey()
                val failed = model.state.awaitValue { it is ConnectState.Failed } as ConnectState.Failed
                assertTrue(failed.result.home is LibraryError.WrongToken)
                assertEquals(listOf("Bearer wrong_bearer"), draft.authorizationHeaders.toList())
                assertEquals(LIBRARY_PIN, preferences.getString("tls_pin", null))
                assertEquals(LibraryConnection.Addresses(saved.address, null), connection.addresses())
                assertEquals("test_bearer", token.read())
                assertTrue(connection.resolve() is LibraryConnection.Result.Connected)
            }
        }
    }

    @Test
    fun connectKeepsTheSavedPinWhenTheTrustedRetryIsCancelled() = runTest {
        val token = FakeTokenStore("test_bearer")
        val preferences = memoryPreferences()
        val connection = LibraryConnection(preferences, token)
        TestTlsLibrary().use { saved ->
            connection.save(saved.address, null, fingerprint = LIBRARY_PIN)
            TestTlsLibrary("other-library").use { draft ->
                val model = ConnectViewModel(connection, token, onTokenRemoved = {})
                assertEquals(true, model.hasToken.awaitValue { it != null })
                model.test(draft.address.url, "", null, replacing = false)
                model.state.awaitValue { it is ConnectState.CheckKey }

                model.trustKey()
                assertSame(ConnectState.Testing, model.state.value)
                model.viewModelScope.cancel()
                runCurrent()

                assertEquals(LIBRARY_PIN, preferences.getString("tls_pin", null))
                assertEquals(LibraryConnection.Addresses(saved.address, null), connection.addresses())
                assertTrue(draft.authorizationHeaders.isEmpty())
                assertTrue(connection.resolve() is LibraryConnection.Result.Connected)
            }
        }
    }

    @Test
    fun browseReportsTheChangedKeyAndConnectCanReplaceIt() = runTest {
        val token = FakeTokenStore("test_bearer")
        val connection = LibraryConnection(memoryPreferences(), token)

        FakeLibrary({ it.reply(401, "{}") }).use { home ->
            TestTlsLibrary("other-library").use { away ->
                connection.save(home.address, away.address, fingerprint = LIBRARY_PIN)
                val browse = HomeViewModel()
                browse.albums.show(LibrarySource(connection))
                assertEquals(LibraryState.Error(R.string.library_key_changed), browse.albums.state.awaitResult())

                val model = ConnectViewModel(connection, token, onTokenRemoved = {})
                assertEquals(true, model.hasToken.awaitValue { it != null })
                model.test(home.address.url, away.address.url, null, replacing = false)
                val key = model.state.awaitValue { it is ConnectState.CheckKey } as ConnectState.CheckKey
                assertTrue(key.changed)
                assertEquals(away.address, key.address)
                assertEquals(fingerprint(testCertificate("other-library")), key.fingerprint)
                assertTrue(away.authorizationHeaders.isEmpty())

                model.trustKey()
                model.state.awaitValue { it is ConnectState.Saved }
                assertEquals(listOf("Bearer test_bearer"), away.authorizationHeaders.toList())
                assertEquals(1, connection.client(away.address).status().tracks)
            }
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
