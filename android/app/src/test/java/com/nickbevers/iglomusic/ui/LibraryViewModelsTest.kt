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
import com.nickbevers.iglomusic.library.SongSort
import com.nickbevers.iglomusic.library.tls.LIBRARY_PIN
import com.nickbevers.iglomusic.library.tls.TestTlsLibrary
import com.nickbevers.iglomusic.library.tls.fingerprint
import com.nickbevers.iglomusic.library.tls.testCertificate
import com.nickbevers.iglomusic.offline.FakeOfflineStorage
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.connect.ConnectState
import com.nickbevers.iglomusic.ui.connect.ConnectViewModel
import com.nickbevers.iglomusic.ui.home.HomeShelf
import com.nickbevers.iglomusic.offline.history.MemoryPlayEventDao
import com.nickbevers.iglomusic.ui.home.HomeViewModel
import com.nickbevers.iglomusic.ui.library.LibraryCategory
import com.nickbevers.iglomusic.ui.library.LibraryViewModel
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.LibraryDetail
import com.nickbevers.iglomusic.ui.library.detail.LibraryDetailViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelsTest {
    @get:Rule val folder = TemporaryFolder()

    @Before
    fun setMain() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun resetMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun homeOffersConnectionAndRetriesAnErrorWithoutReloadingTheCatalogOnFilterChanges() = runTest {
        val token = FakeTokenStore("test-token")
        val responseCode = AtomicInteger(503)
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            val path = request.requestURI.path
            requests += path
            when {
                request.header("Authorization") != "Bearer ${token.read()}" -> request.reply(401, "{}")
                path == "/api/status" -> request.reply(200, STATUS_JSON)
                path == "/api/tracks" && responseCode.get() == 200 -> request.reply(200, "[]")
                path == "/api/tracks" -> request.reply(responseCode.get(), """{"error":"unavailable"}""")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val home = homeModel()
            home.show(null)
            assertSame(LibraryState.NeedsConnection, home.state.awaitResult())

            val source = LibrarySource(connection(server.address, token))
            home.show(source)
            assertEquals(LibraryState.Error(R.string.library_server_error), home.state.awaitResult())

            responseCode.set(200)
            home.retry()
            val loaded = home.state.awaitValue { it is LibraryState.Loaded } as LibraryState.Loaded
            assertTrue(loaded.data.shelves.isEmpty())
            home.selectDownloaded(true)
            val filtered = home.state.awaitValue { it is LibraryState.Loaded && it.data.downloaded } as LibraryState.Loaded
            assertEquals(listOf("saved"), (filtered.data.shelves.single() as HomeShelf.Songs).tracks.map { it.id })
            home.hide()
            home.show(source)
            assertSame(filtered, home.state.value)
            advanceTimeBy(600)
            runCurrent()
            home.hide()
            assertEquals(listOf("/api/status", "/api/tracks", "/api/status", "/api/tracks"), requests.toList())
        }
    }

    @Test
    fun homeForcesDownloadedWhenTheLibraryIsUnreachableAndStopsReadingWhenHidden() = runTest {
        val port = ServerSocket().use {
            it.bind(InetSocketAddress("127.0.0.1", 0))
            it.localPort
        }
        val selection = MutableStateFlow(false)
        val changes = MutableStateFlow(0)
        val dao = MemoryPlayEventDao()
        val home = homeModel(selection, changes, dao)
        val connection = connection(LibraryAddress.parse("http://127.0.0.1:$port"), FakeTokenStore())

        home.show(LibrarySource(connection))
        val loaded = home.state.awaitValue { it is LibraryState.Loaded } as LibraryState.Loaded
        assertTrue(loaded.offline)
        assertTrue(loaded.data.downloaded)
        assertEquals(false, selection.value)
        assertEquals(listOf("saved"), (loaded.data.shelves.single() as HomeShelf.Songs).tracks.map { it.id })

        home.hide()
        changes.value++
        runCurrent()
        assertEquals(1, dao.scoreReads)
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
    fun resumeRevalidatesWithoutLoadingAndReusesTheIndexForUnchangedTracks() = runTest {
        val requests = ConcurrentLinkedQueue<String>()
        val resumed = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val trackRequests = AtomicInteger()
        FakeLibrary({ request ->
            requests += request.requestURI.path
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> {
                    if (trackRequests.incrementAndGet() == 2) {
                        resumed.complete(Unit)
                        release.await(5, TimeUnit.SECONDS)
                    }
                    request.reply(200, "[${libraryTrackJson("song")}]")
                }
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val networks = MutableStateFlow<String?>("wifi")
            val library = LibraryViewModel(memoryPreferences(), emptyFlow(), networks)
            val source = LibrarySource(connection(server.address, FakeTokenStore()))
            try {
                library.show(source)
                val loaded = library.songResults.awaitValue { it is LibraryState.Loaded }
                val first = library.songIndex.value as LibraryState.Loaded
                val seen = mutableListOf<LibraryState<*>>()
                backgroundScope.launch { library.songResults.collect { seen.add(it) } }
                runCurrent()
                library.hide()
                networks.value = "other wifi"
                runCurrent()
                library.show(source)
                resumed.await()
                assertSame(loaded, library.songResults.value)
                release.countDown()

                val refreshed = library.songIndex.awaitValue {
                    it is LibraryState.Loaded && it.client !== first.client
                } as LibraryState.Loaded
                assertSame(first.data, refreshed.data)
                assertTrue(seen.none { it == LibraryState.Loading })
                assertEquals(listOf("/api/status", "/api/tracks", "/api/status", "/api/tracks"), requests.toList())
            } finally {
                release.countDown()
                library.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun failedResumeRevalidationReplacesServerSongsWithCurrentDownloads() = runTest {
        val reachable = AtomicBoolean(true)
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> if (reachable.get()) request.reply(
                    200, "[${libraryTrackJson("saved")},${libraryTrackJson("server")}]",
                ) else Unit
                else -> Unit
            }
        }).use { server ->
            val library = LibraryViewModel(memoryPreferences(), offlineRepository(backgroundScope).downloadedLibrary)
            val source = LibrarySource(connection(server.address, FakeTokenStore()))
            try {
                library.show(source)
                val online = library.songResults.awaitValue { it is LibraryState.Loaded } as LibraryState.Loaded
                assertEquals(listOf("saved", "server"), online.data.map { it.id })

                reachable.set(false)
                library.hide()
                library.show(source)
                assertSame(online, library.songResults.value)
                val offline = library.songResults.awaitValue { it is LibraryState.Loaded && it.offline } as LibraryState.Loaded
                assertEquals(listOf("saved"), offline.data.map { it.id })
                assertEquals(R.string.offline_library_notice, offline.notice)
            } finally {
                library.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun defaultNetworkLossAndRegainRevalidateTheVisibleLibrary() = runTest {
        val reachable = AtomicBoolean(true)
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            requests += request.requestURI.path
            if (reachable.get()) {
                when (request.requestURI.path) {
                    "/api/status" -> request.reply(200, STATUS_JSON)
                    "/api/tracks" -> request.reply(200, "[${libraryTrackJson("server")}]")
                    else -> request.reply(404, "{}")
                }
            }
        }).use { server ->
            val networks = MutableStateFlow<String?>("wifi")
            val library = LibraryViewModel(memoryPreferences(), offlineRepository(backgroundScope).downloadedLibrary, networks)
            try {
                library.show(LibrarySource(connection(server.address, FakeTokenStore())))
                library.songResults.awaitValue { it is LibraryState.Loaded && !it.offline }

                reachable.set(false)
                networks.value = null
                val offline = library.songResults.awaitValue { it is LibraryState.Loaded && it.offline } as LibraryState.Loaded
                assertEquals("saved", offline.data.single().id)
                assertTrue(requests.count { it == "/api/status" } >= 2)

                reachable.set(true)
                networks.value = "wifi"
                val online = library.songResults.awaitValue { it is LibraryState.Loaded && !it.offline } as LibraryState.Loaded
                assertEquals("server", online.data.single().id)
                assertNull(online.notice)
                assertEquals(2, requests.count { it == "/api/tracks" })
            } finally {
                library.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun serverErrorOffersRetryInsteadOfCollectingOffline() = runTest {
        val response = AtomicInteger(503)
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                else -> request.reply(response.get(), "[]")
            }
        }).use { server ->
            val storage = FakeOfflineStorage()
            val repository = OfflineRepository(
                storage, OfflineFileStore(folder.root), { error("Unused client") }, NoOpDownloadScheduler,
                browseScope = backgroundScope,
            )
            val library = LibraryViewModel(memoryPreferences(), repository.downloadedLibrary)
            try {
                library.show(LibrarySource(connection(server.address, FakeTokenStore())))
                assertEquals(
                    LibraryState.Error(R.string.library_server_error),
                    library.songResults.awaitResult(),
                )
                assertEquals(0, storage.trackObservers)

                response.set(200)
                library.retrySongs()
                val loaded = library.songResults.awaitValue { it is LibraryState.Loaded } as LibraryState.Loaded
                assertNull(loaded.notice)
            } finally {
                library.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun artistSongsRetryKeepsTheArtistPageAndGenreDoesNotFetchSongs() = runTest {
        val response = AtomicInteger(503)
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            val path = request.requestURI.path
            requests += path
            when (path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/artists/artist", "/api/genres/genre" -> request.reply(
                    200, """{"id":"id","name":"Name","albums":0,"tracks":0,"albumList":[]}""",
                )
                "/api/artists/artist/tracks" -> request.reply(response.get(), "[]")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val source = LibrarySource(connection(server.address, FakeTokenStore()))
            val artist = LibraryDetailViewModel(DetailKind.ARTIST, kotlinx.coroutines.flow.emptyFlow())
            val genre = LibraryDetailViewModel(DetailKind.GENRE, kotlinx.coroutines.flow.emptyFlow())
            try {
                artist.show(source, "artist")
                val page = artist.detail.state.awaitResult() as LibraryState.Loaded
                assertEquals("Name", (page.data as LibraryDetail.Albums).title)
                assertEquals(LibraryState.Error(R.string.library_server_error), artist.artistSongs.state.awaitResult())
                response.set(200)
                artist.artistSongs.retry()
                assertTrue(artist.artistSongs.state.awaitResult() is LibraryState.Loaded)
                assertSame(page, artist.detail.state.value)
                genre.show(source, "genre")
                assertTrue(genre.detail.state.awaitResult() is LibraryState.Loaded)
                assertEquals(1, requests.count { it.startsWith("/api/genres/") })
            } finally {
                artist.viewModelScope.cancel()
                genre.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun unreachableLibraryShowsDownloadedSongsAndTheirGroups() = runTest {
        val storage = FakeOfflineStorage()
        val saved = TrackEntity("saved", "Café", "Singer", "Record", "record", 2, 5.0, "flac", 5,
            albumArtist = "Band", disc = 1, genre = "Folk", year = 2020)
        val unknown = saved.copy(id = "unknown", title = "Before", number = 1, genre = null, year = null)
        val pending = saved.copy(id = "pending", title = "Pending", album = "Other", albumId = "other",
            artist = "Other", albumArtist = "Other", genre = "Pop")
        storage.transaction {
            storage.tracks().upsert(listOf(saved, unknown, pending, pending.copy(id = "failed"), pending.copy(id = "cached")))
            storage.downloads().upsert(DownloadEntity("saved", DownloadState.DONE, updatedAt = 1))
            storage.downloads().upsert(DownloadEntity("unknown", DownloadState.DONE, updatedAt = 1))
            storage.downloads().upsert(DownloadEntity("pending", DownloadState.RUNNING, updatedAt = 1))
            storage.downloads().upsert(DownloadEntity("failed", DownloadState.FAILED, updatedAt = 1))
        }
        val files = OfflineFileStore(folder.root)
        for (track in listOf(saved, unknown)) {
            files.song(track.id, track.extension).apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1))
            }
        }
        val repository = OfflineRepository(
            storage, files, { error("Offline reads use Room") }, NoOpDownloadScheduler, browseScope = backgroundScope,
        )
        val offline = repository.downloadedLibrary
        val reachable = java.util.concurrent.atomic.AtomicBoolean(false)
        val serverTrack = """{"id":"server","path":"server.flac","title":"Server","artist":"Artist",
            "albumArtist":"Artist","album":"Album","albumId":"album","artistId":"artist","duration":5}"""
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> if (reachable.get()) request.reply(200, "[$serverTrack]") else Unit
                else -> Unit
            }
        }).use { server ->
            val source = LibrarySource(connection(server.address, FakeTokenStore()))
            val library = LibraryViewModel(memoryPreferences(), offline)
            val details = mutableListOf<LibraryDetailViewModel>()
            try {
                library.show(source)
                val songs = library.songResults.awaitValue { it is LibraryState.Loaded } as LibraryState.Loaded
                assertEquals(R.string.offline_library_notice, songs.notice)
                assertEquals(listOf("unknown", "saved"), songs.data.map { it.id })
                assertEquals(PlaybackTrack.from(saved), PlaybackTrack.from(songs.data.last()))

                library.updateQuery(TextFieldValue("CAFE singer record"))
                val filtered = library.songResults.awaitValue {
                    it is LibraryState.Loaded && it.data.size == 1
                } as LibraryState.Loaded
                assertEquals("saved", filtered.data.single().id)
                library.updateQuery(TextFieldValue())
                library.select(LibraryCategory.PLAYLISTS)
                runCurrent()
                assertEquals(0, storage.trackObservers)

                library.select(LibraryCategory.ARTISTS)
                val artists = library.artists.state.awaitResult() as LibraryState.Loaded
                assertEquals(R.string.offline_library_notice, artists.notice)
                val artist = artists.data.single()
                assertEquals("Band", artist.name)
                assertEquals(2, artist.tracks)
                val artistPage = LibraryDetailViewModel(DetailKind.ARTIST, offline).also(details::add)
                artistPage.detail.show(source, artist.id)
                val artistDetail = artistPage.detail.state.awaitResult() as LibraryState.Loaded
                assertEquals(listOf("unknown", "saved"), (artistDetail.data as LibraryDetail.Albums).localTracks?.map { it.id })

                library.select(LibraryCategory.ALBUMS)
                val albums = library.albums.state.awaitResult() as LibraryState.Loaded
                assertEquals(R.string.offline_library_notice, albums.notice)
                val album = albums.data.single()
                assertEquals(2020, album.year)
                assertEquals(2, album.tracks)
                val albumPage = LibraryDetailViewModel(DetailKind.ALBUM, offline).also(details::add)
                albumPage.detail.show(source, album.id)
                val albumDetail = albumPage.detail.state.awaitResult() as LibraryState.Loaded
                assertEquals(listOf("unknown", "saved"), (albumDetail.data as LibraryDetail.AlbumPage).album.trackList.map { it.id })

                library.select(LibraryCategory.GENRES)
                val genres = library.genres.state.awaitResult() as LibraryState.Loaded
                assertEquals(R.string.offline_library_notice, genres.notice)
                assertEquals(listOf("Folk", ""), genres.data.map { it.name })
                val genrePage = LibraryDetailViewModel(DetailKind.GENRE, offline).also(details::add)
                for ((genre, song) in genres.data.zip(listOf("saved", "unknown"))) {
                    genrePage.detail.show(source, genre.id)
                    val genreDetail = genrePage.detail.state.awaitResult() as LibraryState.Loaded
                    assertEquals(R.string.offline_library_notice, genreDetail.notice)
                    assertEquals(song, (genreDetail.data as LibraryDetail.Albums).localTracks?.single()?.id)
                }

                library.updateQuery(TextFieldValue("cafe record"))
                val search = library.search.state.awaitResult() as LibraryState.Loaded
                assertEquals("saved", search.data.tracks.single().id)
                val downloadedQueries = storage.downloadedQueries
                library.updateQuery(TextFieldValue("before record"))
                val updatedSearch = library.search.state.awaitValue {
                    it is LibraryState.Loaded && it.data.tracks.singleOrNull()?.id == "unknown"
                } as LibraryState.Loaded
                assertEquals(R.string.offline_library_notice, updatedSearch.notice)
                assertEquals(downloadedQueries, storage.downloadedQueries)
                library.updateQuery(TextFieldValue())
                library.select(LibraryCategory.SONGS)
                library.songResults.awaitValue { it is LibraryState.Loaded && it.data.size == 2 }
                storage.transaction {
                    storage.downloads().update(storage.downloadRows.getValue("unknown").copy(state = DownloadState.QUEUED))
                }
                library.songResults.awaitValue { it is LibraryState.Loaded && it.data.map { track -> track.id } == listOf("saved") }

                reachable.set(true)
                library.refreshOffline()
                val online = library.songResults.awaitValue { it is LibraryState.Loaded && !it.offline } as LibraryState.Loaded
                assertNull(online.notice)
                assertEquals("server", online.data.single().id)

            } finally {
                details.forEach { it.viewModelScope.cancel() }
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
                val browse = homeModel()
                browse.show(LibrarySource(connection))
                assertEquals(LibraryState.Error(R.string.library_key_changed), browse.state.awaitResult())
                browse.hide()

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

    private suspend fun TestScope.homeModel(
        selection: MutableStateFlow<Boolean> = MutableStateFlow(false),
        changes: StateFlow<Int> = MutableStateFlow(0),
        dao: MemoryPlayEventDao = MemoryPlayEventDao(),
    ): HomeViewModel {
        val history = ListeningHistory(
            dao, { it() }, backgroundScope, { 1000L }, { 1000L }, {},
            hasTrack = { false },
            io = StandardTestDispatcher(testScheduler),
        )
        return HomeViewModel(
            offlineRepository(backgroundScope).downloadedLibrary,
            flowOf(emptyList()), changes, history, emptyFlow<Unit>(), selection,
        )
    }

    private suspend fun offlineRepository(scope: CoroutineScope): OfflineRepository {
        val storage = FakeOfflineStorage()
        val files = OfflineFileStore(folder.root)
        val saved = TrackEntity("saved", "Saved", "Artist", "Album", "album", 1, 5.0, "flac", 1)
        storage.transaction {
            storage.tracks().upsert(listOf(saved, saved.copy(id = "missing"), saved.copy(id = "pending")))
            storage.downloads().upsert(DownloadEntity("saved", DownloadState.DONE, updatedAt = 1))
            storage.downloads().upsert(DownloadEntity("missing", DownloadState.DONE, updatedAt = 1))
            storage.downloads().upsert(DownloadEntity("pending", DownloadState.QUEUED, updatedAt = 1))
        }
        files.song("saved", "flac").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        return OfflineRepository(storage, files, { error("Unused client") }, NoOpDownloadScheduler, browseScope = scope)
    }

    private fun libraryTrackJson(id: String) =
        """{"id":"$id","path":"$id.flac","title":"$id","artist":"Artist",
            "albumArtist":"Artist","album":"Album","albumId":"album","artistId":"artist","duration":5}"""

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
                            "apply", "commit" -> {
                                changes.forEach { (key, value) ->
                                    if (value == null) settings.remove(key) else settings[key] = value
                                }
                                true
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
