package com.nickbevers.iglomusic.ui

import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.FakeLibrary
import com.nickbevers.iglomusic.library.LibraryCatalog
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
import com.nickbevers.iglomusic.offline.db.PlayEvent
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.db.PlaylistPreview
import com.nickbevers.iglomusic.offline.db.PlaylistSummary
import com.nickbevers.iglomusic.offline.db.TrackEntity
import com.nickbevers.iglomusic.offline.download.NoOpDownloadScheduler
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlayOutput
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.secure.FakeTokenStore
import com.nickbevers.iglomusic.secure.TokenStore
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.connect.ConnectState
import com.nickbevers.iglomusic.ui.connect.ConnectViewModel
import com.nickbevers.iglomusic.ui.home.HomeSection
import com.nickbevers.iglomusic.ui.home.HomeShelf
import com.nickbevers.iglomusic.offline.history.MemoryPlayEventDao
import com.nickbevers.iglomusic.ui.home.HomeViewModel
import com.nickbevers.iglomusic.ui.home.songs
import com.nickbevers.iglomusic.ui.library.LibraryCategory
import com.nickbevers.iglomusic.ui.library.LibraryViewModel
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.detail.LibraryDetail
import com.nickbevers.iglomusic.ui.library.detail.LibraryDetailViewModel
import com.nickbevers.iglomusic.ui.search.RecentSearchStore
import com.nickbevers.iglomusic.ui.search.SEARCH_PREVIEW_SIZE
import com.nickbevers.iglomusic.ui.search.SearchGroup
import com.nickbevers.iglomusic.ui.search.SearchGroups
import com.nickbevers.iglomusic.ui.search.SearchViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun homeOffersConnectionAndRetriesIntoTheWholeLibrary() = runViewModelTest {
        val token = FakeTokenStore("test-token")
        val responseCode = AtomicInteger(503)
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            val path = request.requestURI.path
            requests += path
            when {
                request.header("Authorization") != "Bearer ${token.read()}" -> request.reply(401, "{}")
                path == "/api/status" -> request.reply(200, STATUS_JSON)
                path == "/api/tracks" && responseCode.get() == 200 ->
                    request.reply(200, "[${libraryTrackJson("saved")},${libraryTrackJson("remote")}]")
                path == "/api/tracks" -> request.reply(responseCode.get(), """{"error":"unavailable"}""")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val home = homeModel()
            home.show(null)
            assertSame(LibraryState.NeedsConnection, home.state.awaitResult())

            val source = source(connection(server.address, token))
            home.show(source)
            assertEquals(LibraryState.Error(R.string.library_server_error), home.state.awaitResult())

            responseCode.set(200)
            home.retry()
            // The Home state follows the load a step later, so it can still show the old error here.
            // Wait for the reload itself.
            val loaded = home.state.awaitValue { it is LibraryState.Loaded && !it.checking } as LibraryState.Loaded
            assertNull(loaded.data.offlineNotice)
            assertEquals(setOf("saved", "remote"), loaded.data.shelves.flatMap { it.songs() }.map { it.id }.toSet())
            home.hide()
            home.show(source)
            assertSame(loaded, home.state.value)
            testScope.advanceTimeBy(600)
            testScope.runCurrent()
            assertEquals(listOf("/api/status", "/api/tracks", "/api/status", "/api/tracks"), requests.toList())
        }
    }

    @Test
    fun homeBuildsAnOfflineDashboardWithoutHistory() = runViewModelTest {
        val port = ServerSocket().use {
            it.bind(InetSocketAddress("127.0.0.1", 0))
            it.localPort
        }
        val changes = MutableStateFlow(0)
        val dao = MemoryPlayEventDao()
        val home = homeModel(changes = changes, dao = dao)
        val connection = connection(LibraryAddress.parse("http://127.0.0.1:$port"), FakeTokenStore())

        home.show(source(connection))
        val loaded = home.state.awaitResult() as LibraryState.Loaded
        assertTrue(loaded.offline)
        assertEquals(R.string.offline_library_notice, loaded.data.offlineNotice)
        assertEquals(
            listOf(HomeSection.RECENTLY_ADDED, HomeSection.DOWNLOADED, HomeSection.ALBUMS, HomeSection.ARTISTS),
            loaded.data.shelves.map { it.section },
        )
        val songs = loaded.data.shelves.single { it.section == HomeSection.DOWNLOADED } as HomeShelf.Songs
        assertEquals(listOf("saved"), songs.tracks.map { it.id })
        val recent = loaded.data.shelves.single { it.section == HomeSection.RECENTLY_ADDED }
        assertEquals("saved", recent.songs().single().id)

        val readsWhileVisible = dao.scoreReads
        home.hide()
        changes.value++
        testScope.runCurrent()
        assertEquals(readsWhileVisible, dao.scoreReads)
    }

    @Test
    fun homeBuildsHistoryShelvesFromDownloadedSongsOnly() = runViewModelTest {
        val history = MemoryPlayEventDao(listOf(
            homePlay("saved", PlayContextKind.ARTIST, "server-artist"),
            homePlay("remote", PlayContextKind.ALBUM, "album"),
        ))
        val home = homeModel(
            networks = flowOf(null),
            dao = history,
            playlists = flowOf(listOf(PlaylistPreview("mix", null, "Mix", 100, "album", "album", "saved,remote"))),
        )
        val files = OfflineFileStore(folder.root)
        files.song("missing", "flac").writeBytes(byteArrayOf(1))
        home.show(source(connection(LibraryAddress.parse("http://127.0.0.1:1"), FakeTokenStore())))
        val loaded = home.state.awaitResult() as LibraryState.Loaded

        assertTrue(loaded.offline)
        val shelves = loaded.data.shelves.associateBy { it.section }
        assertEquals(setOf(
            HomeSection.QUICK_PICKS, HomeSection.MOST_PLAYED, HomeSection.JUMP_BACK_IN, HomeSection.PLAYLISTS,
            HomeSection.RECENTLY_ADDED, HomeSection.REDISCOVER, HomeSection.ALBUMS, HomeSection.ARTISTS,
        ), shelves.keys)
        assertEquals("saved", shelves.getValue(HomeSection.MOST_PLAYED).songs().single().id)
        assertEquals("missing", shelves.getValue(HomeSection.REDISCOVER).songs().single().id)
        val artist = (shelves.getValue(HomeSection.ARTISTS) as HomeShelf.Tiles).tiles.single()
        val jumpBack = (shelves.getValue(HomeSection.JUMP_BACK_IN) as HomeShelf.Tiles).tiles.single()
        assertEquals(artist, jumpBack)
        val playlist = (shelves.getValue(HomeSection.PLAYLISTS) as HomeShelf.Tiles).tiles.single()
        assertEquals(listOf("album"), playlist.playlistCoverCandidates)
    }

    @Test
    fun homeKeepsTheOfflineEmptyStateWithoutDownloads() = runViewModelTest {
        val home = homeModel(
            networks = flowOf(null),
            playlists = flowOf(listOf(PlaylistPreview("missing", null, "Missing", 100, "album", "album"))),
        )
        assertTrue(OfflineFileStore(folder.root).song("saved", "flac").delete())
        home.show(source(connection(LibraryAddress.parse("http://127.0.0.1:1"), FakeTokenStore())))
        val loaded = home.state.awaitResult() as LibraryState.Loaded

        assertTrue(loaded.offline)
        assertEquals(R.string.offline_library_notice, loaded.data.offlineNotice)
        assertTrue(loaded.data.shelves.isEmpty())
    }

    @Test
    fun homeRemovesTheOfflineNoticeAndRestoresTheWholeLibraryWhenTheNetworkReturns() = runViewModelTest {
        val network = MutableStateFlow<Any?>(null)
        val reachable = AtomicBoolean(true)
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            requests += request.requestURI.path
            when (request.requestURI.path) {
                "/api/status" -> if (reachable.get()) request.reply(200, STATUS_JSON)
                "/api/tracks" -> request.reply(200, "[${libraryTrackJson("saved")},${libraryTrackJson("remote")}]")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val home = homeModel(networks = network)
            home.show(source(connection(server.address, FakeTokenStore())))
            val offline = home.state.awaitValue { it is LibraryState.Loaded && it.offline && !it.checking } as LibraryState.Loaded
            assertEquals(R.string.offline_library_notice, offline.data.offlineNotice)
            assertEquals(listOf("saved"), offline.data.shelves.flatMap { it.songs() }.map { it.id }.distinct())
            assertTrue(requests.isEmpty())

            network.value = Any()
            val online = home.state.awaitValue { it is LibraryState.Loaded && !it.offline } as LibraryState.Loaded
            assertNull(online.data.offlineNotice)
            assertEquals(setOf("saved", "remote"), online.data.shelves.flatMap { it.songs() }.map { it.id }.toSet())
            assertEquals(listOf("/api/status", "/api/tracks"), requests.toList())

            reachable.set(false)
            network.value = null
            val offlineAgain = home.state.awaitValue { it is LibraryState.Loaded && it.offline && !it.checking } as LibraryState.Loaded
            assertEquals(R.string.offline_library_notice, offlineAgain.data.offlineNotice)
            assertEquals(listOf("saved"), offlineAgain.data.shelves.flatMap { it.songs() }.map { it.id }.distinct())
            assertEquals(1, requests.count { it == "/api/tracks" })
            assertTrue(requests.count { it == "/api/status" } >= 2)
        }
    }

    @Test
    fun homeRefreshKeepsShelvesAndIgnoresAnotherPullUntilReloadFinishes() = runViewModelTest {
        val loads = AtomicInteger()
        val releasePlaylists = CompletableDeferred<Unit>()
        val refreshingPlaylists = CompletableDeferred<Unit>()
        val previews = MutableStateFlow(emptyList<PlaylistPreview>())
        val history = MemoryPlayEventDao()
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> {
                    val id = if (loads.incrementAndGet() == 1) "old" else "new"
                    val track = libraryTrackJson(id).dropLast(1) + ""","added":"2026-01-01T00:00:00Z"}"""
                    request.reply(200, "[$track]")
                }
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val home = homeModel(dao = history, playlists = previews, refreshPlaylists = {
                refreshingPlaylists.complete(Unit)
                releasePlaylists.await()
                previews.value = listOf(PlaylistPreview("mix", null, "Mix", 100, null, null))
            })
            home.show(source(connection(server.address, FakeTokenStore())))
            val previous = home.state.awaitResult()

            assertFalse(home.isRefreshing.value)
            assertTrue(home.refresh())
            withContext(Dispatchers.Default) { withTimeout(5_000) { refreshingPlaylists.await() } }
            assertTrue(home.isRefreshing.value)
            assertSame(previous, home.state.value)
            assertFalse(home.refresh())

            releasePlaylists.complete(Unit)
            home.isRefreshing.awaitValue { !it }
            val current = home.state.value as LibraryState.Loaded
            val recent = current.data.shelves.single { it.section == HomeSection.RECENTLY_ADDED }
            val playlists = current.data.shelves.single { it.section == HomeSection.PLAYLISTS } as HomeShelf.Tiles
            assertEquals("new", recent.songs().single().id)
            assertEquals("mix", playlists.tiles.single().id)
            assertTrue(history.scoreReads >= 2)
            assertEquals(2, loads.get())
        }
    }

    @Test
    fun homeRefreshKeepsShelvesAndShowsTheOfflineNoticeAfterAnError() = runViewModelTest {
        val status = AtomicInteger(200)
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> request.reply(status.get(), "[${libraryTrackJson("remote")}]")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val home = homeModel()
            home.show(source(connection(server.address, FakeTokenStore())))
            val previous = home.state.awaitResult() as LibraryState.Loaded

            status.set(503)
            assertTrue(home.refresh())
            assertTrue(home.isRefreshing.value)
            assertSame(previous, home.state.value)
            home.isRefreshing.awaitValue { !it }

            val current = home.state.value as LibraryState.Loaded
            assertSame(previous.data.shelves, current.data.shelves)
            assertEquals(R.string.offline_library_notice, current.data.offlineNotice)
        }
    }

    @Test
    fun homeRefreshWhileOfflineRereadsDownloadsAndWaitsForTheLibrary() = runViewModelTest {
        val requests = AtomicInteger()
        val reachable = AtomicBoolean(false)
        val attemptedTracks = CompletableDeferred<Unit>()
        val finishDownloadRead = CompletableDeferred<Unit>()
        val repo = offlineRepository(testScope.backgroundScope)
        FakeLibrary({ request ->
            requests.incrementAndGet()
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> {
                    attemptedTracks.complete(Unit)
                    if (reachable.get()) request.reply(200, "[${libraryTrackJson("remote")}]")
                }
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            testScope.backgroundScope.launch { repo.downloadedLibrary.collect {} }
            val home = homeModel(
                networks = MutableStateFlow<Any?>(null),
                repo = repo,
                freshOffline = repo.freshDownloadedLibrary.onStart { finishDownloadRead.await() },
            )
            home.show(source(connection(server.address, FakeTokenStore())))
            val previous = home.state.awaitResult() as LibraryState.Loaded
            assertTrue(previous.offline)
            assertEquals(0, requests.get())
            OfflineFileStore(folder.root).song("missing", "flac").writeBytes(byteArrayOf(1))

            assertTrue(home.refresh())
            withContext(Dispatchers.Default) { withTimeout(5_000) { attemptedTracks.await() } }
            assertTrue(home.isRefreshing.value)
            assertSame(previous, home.state.value)
            finishDownloadRead.complete(Unit)
            home.isRefreshing.awaitValue { !it }

            val current = home.state.value as LibraryState.Loaded
            assertTrue(current.offline)
            assertEquals(R.string.offline_library_notice, current.data.offlineNotice)
            val downloaded = current.data.shelves.single { it.section == HomeSection.DOWNLOADED }
            assertEquals(setOf("missing", "saved"), downloaded.songs().map { it.id }.toSet())
            assertTrue(requests.get() >= 2)

            reachable.set(true)
            home.retry()
            assertTrue(home.isRefreshing.value)
            home.isRefreshing.awaitValue { !it }
            val online = home.state.value as LibraryState.Loaded
            assertFalse(online.offline)
            assertNull(online.data.offlineNotice)
        }
    }

    @Test
    fun homeRefreshClearsWhenHomeHidesOrTheViewModelJobIsCancelled() = runViewModelTest {
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> request.reply(200, "[${libraryTrackJson("remote")}]")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val source = source(connection(server.address, FakeTokenStore()))
            val home = homeModel()
            home.show(source)
            home.state.awaitResult()

            assertTrue(home.refresh())
            home.hide()
            assertFalse(home.isRefreshing.value)
            assertFalse(home.refresh())

            home.show(source)
            assertTrue(home.refresh())
            home.viewModelScope.coroutineContext.job.cancelAndJoin()
            assertFalse(home.isRefreshing.value)
        }
    }

    @Test
    fun browseReportsTheMostSpecificFailureFromEitherAddress() = runViewModelTest {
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
                        val homeError = runCatching { source(connection).client(false) }.exceptionOrNull()
                        assertEquals(expected, homeError?.javaClass)
                        connection.save(second, first)
                        val awayError = runCatching { source(connection).client(false) }.exceptionOrNull()
                        assertEquals(expected, awayError?.javaClass)
                    }
                }
            }
        }
    }

    @Test
    fun libraryDefaultsToSongsAndKeepsTheSavedChip() = runViewModelTest {
        val preferences = memoryPreferences()
        val library = LibraryViewModel(preferences).track()
        assertEquals(LibraryCategory.SONGS, library.category.value)
        library.select(LibraryCategory.GENRES)
        val reopened = LibraryViewModel(preferences).track()
        assertEquals(LibraryCategory.GENRES, reopened.category.value)
    }

    @Test
    fun fourOfflineTabsMakeOneConnectionAttempt() = runViewModelTest {
        val connects = AtomicInteger()
        val tokenStore = object : TokenStore by FakeTokenStore() {
            override fun read(): String? {
                connects.incrementAndGet()
                return null
            }
        }
        FakeLibrary({}).use { server ->
            val connection = LibraryConnection(memoryPreferences(), tokenStore)
            connection.save(server.address, null)
            val library = LibraryViewModel(memoryPreferences(), offlineRepository(testScope.backgroundScope).downloadedLibrary).track()
            library.show(source(connection))
            assertTrue((library.songResults.awaitResult() as LibraryState.Loaded).offline)
            library.select(LibraryCategory.ALBUMS)
            assertTrue((library.albums.state.awaitResult() as LibraryState.Loaded).offline)
            library.select(LibraryCategory.ARTISTS)
            assertTrue((library.artists.state.awaitResult() as LibraryState.Loaded).offline)
            library.select(LibraryCategory.GENRES)
            assertTrue((library.genres.state.awaitResult() as LibraryState.Loaded).offline)
            library.hide()
            assertEquals(1, connects.get())
        }
    }

    @Test
    fun libraryKeepsLoadedCategoriesWhenSwitchingChips() = runViewModelTest {
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/albums", "/api/artists" -> request.reply(200, "[]")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val library = LibraryViewModel(memoryPreferences(mapOf("category" to "ALBUMS"))).track()
            library.show(source(connection(server.address, FakeTokenStore())))
            val albums = library.albums.state.awaitResult()
            library.select(LibraryCategory.ARTISTS)
            library.artists.state.awaitResult()
            library.select(LibraryCategory.ALBUMS)
            assertSame(albums, library.albums.state.value)
        }
    }

    @Test
    fun searchDebouncesAndGroupsTheFinalQuery() = runViewModelTest {
        val requests = ConcurrentLinkedQueue<String>()
        val tracks = (1..4).joinToString(",") { libraryTrackJson("song$it") }
        val payload = """{
            "artists":[{"id":"artist","name":"Artist","albums":1,"tracks":4}],
            "albums":[{"id":"album","name":"Album","artist":"Artist","artistId":"artist","tracks":4,"duration":20}],
            "tracks":[$tracks]
        }"""
        FakeLibrary({ request ->
            requests += request.requestURI.toString()
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/search" -> request.reply(200, payload)
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val search = SearchViewModel(SavedStateHandle(), RecentSearchStore(memoryPreferences()), emptyFlow(), emptyFlow()).track()
            search.show(source(connection(server.address, FakeTokenStore())))
            search.updateQuery("old")
            testScope.advanceTimeBy(150)
            search.updateQuery("  cafe mix  ")
            testScope.advanceTimeBy(249)
            testScope.runCurrent()
            assertSame(LibraryState.Loading, search.results.value)
            assertTrue(requests.isEmpty())

            testScope.advanceTimeBy(1)
            testScope.runCurrent()
            val result = search.results.awaitResult() as LibraryState.Loaded
            val matching = PlaylistEntity("mix", null, "Café Mix", null, false, false, false, null, 0)
            val summaries = listOf(
                PlaylistSummary(matching, 4),
                PlaylistSummary(matching.copy(localId = "other", name = "Other"), 1),
                PlaylistSummary(matching.copy(localId = "deleted", deleted = true), 1),
            )
            val groups = SearchGroups(result.data.result, summaries, result.data.query)
            assertEquals(SearchGroup.entries, groups.visible)
            assertEquals(SEARCH_PREVIEW_SIZE + 1, groups.songs.size)
            assertEquals("album", groups.albums.single().id)
            assertEquals("artist", groups.artists.single().id)
            assertEquals("mix", groups.playlists.single().playlist.localId)
            assertEquals(listOf("/api/status", "/api/search?q=cafe%20mix"), requests.toList())

            search.updateQuery("")
            assertSame(LibraryState.Loading, search.results.value)
        }
    }

    @Test
    fun recentSearchesPersistDedupeLimitAndClear() {
        val preferences = memoryPreferences()
        val store = RecentSearchStore(preferences)
        assertTrue(store.read().isEmpty())
        assertEquals(listOf(" Café   Mix "), store.add(" Café   Mix "))
        assertEquals(listOf("CAFE mix"), store.add("CAFE mix"))
        assertEquals(listOf("CAFE mix"), store.add("   "))
        repeat(11) { store.add("Search $it") }
        assertEquals((10 downTo 1).map { "Search $it" }, RecentSearchStore(preferences).read())
        assertEquals("search 4", store.add("search 4").first())
        assertEquals(10, store.read().size)
        assertEquals(1, store.read().count { it.equals("search 4", ignoreCase = true) })
        store.clear()
        assertTrue(RecentSearchStore(preferences).read().isEmpty())
    }

    @Test
    fun offlineSearchDebouncesAndOnlyReturnsCompletedDownloadsWithFiles() = runViewModelTest {
        val repo = offlineRepository(testScope.backgroundScope)
        val search = SearchViewModel(SavedStateHandle(), RecentSearchStore(memoryPreferences()), repo.downloadedLibrary, flowOf(null)).track()
        val requests = ConcurrentLinkedQueue<String>()
        FakeLibrary({ request ->
            requests += request.requestURI.toString()
            request.reply(503, "{}")
        }).use { server ->
            search.show(source(connection(server.address, FakeTokenStore())))
            search.updateQuery(" artist ")
            testScope.advanceTimeBy(249)
            testScope.runCurrent()
            assertSame(LibraryState.ReadingDownloads, search.results.value)
            testScope.advanceTimeBy(1)
            testScope.runCurrent()
            val result = search.results.awaitResult() as LibraryState.Loaded
            assertTrue(result.offline)
            val local = PlaylistEntity("mix", null, "Artist Mix", null, false, false, false, null, 0)
            val groups = SearchGroups(result.data.result, listOf(PlaylistSummary(local, 1)), result.data.query)
            assertEquals(SearchGroup.entries, groups.visible)
            assertEquals("saved", groups.songs.single().id)
            assertEquals("Artist", groups.artists.single().name)
            assertEquals("album", groups.albums.single().id)
            assertEquals("mix", groups.playlists.single().playlist.localId)
            assertTrue(requests.isEmpty())
        }
    }

    @Test
    fun searchKeepsResultsAndTheirQueryUntilTheDebouncedRequestCompletes() = runViewModelTest {
        val requested = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/search" -> {
                    val query = request.requestURI.query.substringAfter("q=")
                    if (query == "next") {
                        requested.complete(Unit)
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    val track = libraryTrackJson(query)
                    request.reply(200, """{"artists":[],"albums":[],"tracks":[$track]}""")
                }
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val model = SearchViewModel(SavedStateHandle(), RecentSearchStore(memoryPreferences()), emptyFlow(), emptyFlow()).track()
            try {
                model.show(source(connection(server.address, FakeTokenStore())))
                model.updateQuery("first")
                val first = model.results.awaitResult() as LibraryState.Loaded
                model.updateQuery("next")
                testScope.advanceTimeBy(249)
                testScope.runCurrent()
                assertFalse(requested.isCompleted)
                assertSame(first, model.results.value)
                assertEquals("first", first.data.query)

                testScope.advanceTimeBy(1)
                testScope.runCurrent()
                requested.await()
                assertSame(first, model.results.value)
                release.countDown()

                val next = model.results.awaitValue { it is LibraryState.Loaded && it.data.query == "next" }
                assertEquals("next", (next as LibraryState.Loaded).data.result.tracks.single().id)
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun searchStaysOfflineAfterAnUnreachableRequestUntilTheNetworkChanges() = runViewModelTest {
        val network = MutableStateFlow<Any?>(Any())
        val reachable = AtomicBoolean(true)
        val requests = ConcurrentLinkedQueue<String>()
        val offline = offlineRepository(testScope.backgroundScope).downloadedLibrary
        FakeLibrary({ request ->
            requests += request.requestURI.toString()
            when (request.requestURI.path) {
                "/api/status" -> if (reachable.get()) request.reply(200, STATUS_JSON)
                "/api/search" -> if (reachable.get()) {
                    request.reply(200, """{"artists":[],"albums":[],"tracks":[${libraryTrackJson("server")}]}""")
                }
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val model = SearchViewModel(SavedStateHandle(), RecentSearchStore(memoryPreferences()), offline, network).track()
            model.show(source(connection(server.address, FakeTokenStore())))
            model.updateQuery("artist")
            val online = model.results.awaitResult() as LibraryState.Loaded
            assertFalse(online.offline)

            reachable.set(false)
            model.updateQuery("saved")
            val fallback = model.results.awaitValue { it is LibraryState.Loaded && it.offline && !it.checking } as LibraryState.Loaded
            assertEquals("saved", fallback.data.result.tracks.single().id)
            val failedRequests = requests.toList()

            reachable.set(true)
            model.updateQuery("")
            model.updateQuery("album")
            val cached = model.results.awaitResult() as LibraryState.Loaded
            assertTrue(cached.offline)
            assertEquals(failedRequests, requests.toList())

            reachable.set(false)
            network.value = null
            model.updateQuery("saved album")
            val downloaded = model.results.awaitValue {
                it is LibraryState.Loaded && it.data.query == "saved album"
            }
            assertTrue((downloaded as LibraryState.Loaded).offline)
            reachable.set(true)
            network.value = Any()
            testScope.advanceTimeBy(100)
            model.updateQuery("artist")
            val restored = model.results.awaitValue { it is LibraryState.Loaded && !it.offline } as LibraryState.Loaded
            assertEquals("artist", restored.data.query)
            assertEquals("server", restored.data.result.tracks.single().id)
            assertEquals("/api/search?q=artist", requests.last())
        }
    }

    @Test
    fun searchRestoresQueryExpandedGroupAndInitialFocusFlagFromSavedState() = runViewModelTest {
        val handle = SavedStateHandle()
        val store = RecentSearchStore(memoryPreferences())
        val offline = offlineRepository(testScope.backgroundScope).downloadedLibrary
        val first = SearchViewModel(handle, store, offline, emptyFlow()).track()
        try {
            first.show(null)
            first.updateQuery(" artist ")
            first.opened()
            first.results.awaitResult()
            first.expandGroup(SearchGroup.ALBUMS)
        } finally {
            first.viewModelScope.coroutineContext.job.cancelAndJoin()
        }

        val restoredHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        val restored = SearchViewModel(restoredHandle, store, offline, emptyFlow()).track()
        assertEquals(" artist ", restored.query.value)
        assertFalse(restored.firstOpen.value)
        restored.show(null)
        val result = restored.results.awaitResult() as LibraryState.Loaded
        assertEquals("artist", result.data.query)
        assertEquals(result.data.query, restored.expandedQuery.value)
        assertEquals(SearchGroup.ALBUMS, restored.expanded.value)
        restored.collapseGroup()
        assertNull(restored.expanded.value)
    }

    @Test
    fun libraryRefreshKeepsSongsVisibleAndReloadsOnlineAndOffline() = runViewModelTest {
        val reads = AtomicInteger()
        val reloading = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val repo = offlineRepository(testScope.backgroundScope)
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> when (reads.incrementAndGet()) {
                    1 -> request.reply(200, "[${libraryTrackJson("first")}]")
                    2 -> {
                        reloading.complete(Unit)
                        release.await(5, TimeUnit.SECONDS)
                        request.reply(200, "[${libraryTrackJson("updated")}]")
                    }
                    else -> Unit
                }
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val model = LibraryViewModel(
                memoryPreferences(), repo.downloadedLibrary, freshOffline = repo.freshDownloadedLibrary,
            ).track()
            model.show(source(connection(server.address, FakeTokenStore())))
            val previous = model.songResults.awaitResult()
            try {
                assertTrue(model.refresh())
                withContext(Dispatchers.Default) { withTimeout(5_000) { reloading.await() } }
                assertTrue(model.isRefreshing.value)
                assertFalse(model.refresh())
                assertSame(previous, model.songResults.value)
            } finally {
                release.countDown()
            }
            model.isRefreshing.awaitValue { !it }
            model.songResults.awaitValue { it is LibraryState.Loaded && it.data.single().id == "updated" }

            assertTrue(model.refresh())
            model.isRefreshing.awaitValue { !it }
            val saved = model.songResults.awaitValue { it is LibraryState.Loaded && it.offline && !it.checking } as LibraryState.Loaded
            assertEquals(listOf("saved"), saved.data.map { it.id })
            OfflineFileStore(folder.root).song("missing", "flac").writeBytes(byteArrayOf(1))
            assertTrue(model.refresh())
            model.isRefreshing.awaitValue { !it }
            val refreshed = model.songResults.awaitValue { it is LibraryState.Loaded && it.data.size == 2 } as LibraryState.Loaded
            assertTrue(refreshed.offline)
            assertEquals(setOf("missing", "saved"), refreshed.data.map { it.id }.toSet())
        }
    }

    @Test
    fun resumeRevalidatesWithoutLoadingAndReusesTheIndexForUnchangedTracks() = runViewModelTest {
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
            val library = LibraryViewModel(memoryPreferences(), emptyFlow(), networks).track()
            val source = source(connection(server.address, FakeTokenStore()))
            try {
                library.show(source)
                val loaded = library.songResults.awaitResult()
                val first = library.songIndex.value as LibraryState.Loaded
                val seen = mutableListOf<LibraryState<*>>()
                testScope.backgroundScope.launch { library.songResults.collect { seen.add(it) } }
                testScope.runCurrent()
                library.hide()
                networks.value = "other wifi"
                testScope.runCurrent()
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
            }
        }
    }

    @Test
    fun forYouKeepsPlaybackAndSearchOnOneOrderUntilRefreshAndClear() = runViewModelTest {
        val now = Instant.parse("2026-12-14T12:00:00Z")
        val time = now.toEpochMilli()
        val dao = MemoryPlayEventDao()
        val history = ListeningHistory(
            dao, { it() }, testScope.backgroundScope, { time }, { time }, {},
            hasTrack = { true }, io = StandardTestDispatcher(testScope.testScheduler),
        )
        val offline = offlineRepository(testScope.backgroundScope).downloadedLibrary
        val tracks = listOf("saved", "songA", "songB", "songC", "songD", "songE")
        val response = tracks.joinToString(",", "[", "]", transform = ::libraryTrackJson)
        FakeLibrary({ request ->
            when (request.requestURI.path) {
                "/api/status" -> request.reply(200, STATUS_JSON)
                "/api/tracks" -> request.reply(200, response)
                "/api/search" -> request.reply(200, """{"artists":[],"albums":[],"tracks":$response}""")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val source = source(connection(server.address, FakeTokenStore()))
            val library = LibraryViewModel(
                memoryPreferences(), offline, history = history, clock = Clock.fixed(now, ZoneOffset.UTC),
            ).track()
            library.show(source)
            assertEquals(SongSort.TITLE, library.songSort.value)
            library.sortSongs(SongSort.FOR_YOU)
            val fallback = (library.songResults.awaitResult() as LibraryState.Loaded)
                .data.map { it.id }
            val favorite = fallback.last()
            history.record(PlayEvent(
                "play", favorite, time, 30_000, true, false, PlayOutput.PHONE,
                null, null, favorite, "Artist", "Album", "album", 60_000,
            ))
            testScope.runCurrent()
            assertEquals(1, dao.scoreReads)

            library.hide()
            library.show(source)
            val ranked = (library.songResults.awaitValue {
                it is LibraryState.Loaded && it.data.first().id == favorite
            } as LibraryState.Loaded).data.map { it.id }
            assertEquals(2, dao.scoreReads)

            library.hide()
            val search = SearchViewModel(
                SavedStateHandle(), RecentSearchStore(memoryPreferences()), offline, emptyFlow(), library,
            ).track()
            search.show(source)
            search.updateQuery("song")
            val matches = search.results.awaitResult() as LibraryState.Loaded
            assertEquals(ranked.filter { it.startsWith("song") }, matches.data.result.tracks.map { it.id })
            assertEquals(2, dao.scoreReads)

            history.clear()
            library.songResults.awaitValue { it is LibraryState.Loaded && it.data.map { track -> track.id } == fallback }
            assertEquals(3, dao.scoreReads)
            search.show(null)
            search.updateQuery("saved")
            val downloaded = search.results.awaitValue { it is LibraryState.Loaded && it.offline && !it.checking } as LibraryState.Loaded
            assertEquals(listOf("saved"), downloaded.data.result.tracks.map { it.id })
        }
    }

    @Test
    fun failedResumeRevalidationReplacesServerSongsWithCurrentDownloads() = runViewModelTest {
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
            val library = LibraryViewModel(memoryPreferences(), offlineRepository(testScope.backgroundScope).downloadedLibrary).track()
            val source = source(connection(server.address, FakeTokenStore()))
            library.show(source)
            val online = library.songResults.awaitResult() as LibraryState.Loaded
            assertEquals(listOf("saved", "server"), online.data.map { it.id })

            reachable.set(false)
            library.hide()
            library.show(source)
            assertSame(online, library.songResults.value)
            val offline = library.songResults.awaitValue { it is LibraryState.Loaded && it.offline && !it.checking } as LibraryState.Loaded
            assertEquals(listOf("saved"), offline.data.map { it.id })
            assertEquals(R.string.offline_library_notice, offline.notice)
        }
    }

    @Test
    fun defaultNetworkLossAndRegainRevalidateTheVisibleLibrary() = runViewModelTest {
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
            val library = LibraryViewModel(memoryPreferences(), offlineRepository(testScope.backgroundScope).downloadedLibrary, networks).track()
            library.show(source(connection(server.address, FakeTokenStore())))
            library.songResults.awaitValue { it is LibraryState.Loaded && !it.offline }

            reachable.set(false)
            networks.value = null
            val offline = library.songResults.awaitValue { it is LibraryState.Loaded && it.offline && !it.checking } as LibraryState.Loaded
            assertEquals("saved", offline.data.single().id)
            assertTrue(requests.count { it == "/api/status" } >= 2)

            reachable.set(true)
            networks.value = "wifi"
            val online = library.songResults.awaitValue { it is LibraryState.Loaded && !it.offline } as LibraryState.Loaded
            assertEquals("server", online.data.single().id)
            assertNull(online.notice)
            assertEquals(2, requests.count { it == "/api/tracks" })
        }
    }

    @Test
    fun serverErrorOffersRetryInsteadOfCollectingOffline() = runViewModelTest {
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
                browseScope = testScope.backgroundScope,
            )
            val library = LibraryViewModel(memoryPreferences(), repository.downloadedLibrary).track()
            library.show(source(connection(server.address, FakeTokenStore())))
            assertEquals(
                LibraryState.Error(R.string.library_server_error),
                library.songResults.awaitResult(),
            )
            assertEquals(0, storage.trackObservers)

            response.set(200)
            library.retrySongs()
            val loaded = library.songResults.awaitValue { it is LibraryState.Loaded && !it.checking } as LibraryState.Loaded
            assertNull(loaded.notice)
        }
    }

    @Test
    fun artistSongsRetryKeepsTheArtistPageAndGenreLoadsSongs() = runViewModelTest {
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
                "/api/genres/genre/tracks" -> request.reply(200, "[]")
                else -> request.reply(404, "{}")
            }
        }).use { server ->
            val source = source(connection(server.address, FakeTokenStore()))
            val artist = LibraryDetailViewModel(DetailKind.ARTIST, kotlinx.coroutines.flow.emptyFlow()).track()
            val genre = LibraryDetailViewModel(DetailKind.GENRE, kotlinx.coroutines.flow.emptyFlow()).track()
            artist.show(source, "artist")
            val page = artist.detail.state.awaitResult() as LibraryState.Loaded
            assertEquals("Name", (page.data as LibraryDetail.Albums).title)
            assertEquals(LibraryState.Error(R.string.library_server_error), artist.groupSongs.state.awaitResult())
            response.set(200)
            artist.groupSongs.retry()
            assertTrue(artist.groupSongs.state.awaitResult() is LibraryState.Loaded)
            assertSame(page, artist.detail.state.value)
            genre.show(source, "genre")
            assertTrue(genre.detail.state.awaitResult() is LibraryState.Loaded)
            assertTrue(genre.groupSongs.state.awaitResult() is LibraryState.Loaded)
            assertEquals(1, requests.count { it == "/api/genres/genre/tracks" })
        }
    }

    @Test
    fun unreachableLibraryShowsDownloadedSongsAndTheirGroups() = runViewModelTest {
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
            storage, files, { error("Offline reads use Room") }, NoOpDownloadScheduler, browseScope = testScope.backgroundScope,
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
            val source = source(connection(server.address, FakeTokenStore()))
            val library = LibraryViewModel(memoryPreferences(), offline).track()
            library.show(source)
            val songs = library.songResults.awaitResult() as LibraryState.Loaded
            assertEquals(R.string.offline_library_notice, songs.notice)
            assertEquals(listOf("unknown", "saved"), songs.data.map { it.id })
            val savedPlayback = PlaybackTrack.from(songs.data.last())

            library.select(LibraryCategory.PLAYLISTS)
            testScope.runCurrent()
            assertEquals(0, storage.trackObservers)

            library.select(LibraryCategory.ARTISTS)
            val artists = library.artists.state.awaitResult() as LibraryState.Loaded
            assertEquals(R.string.offline_library_notice, artists.notice)
            val artist = artists.data.single().artist
            assertEquals("Band", artist.name)
            assertEquals(2, artist.tracks)
            assertEquals(PlaybackTrack.from(saved).copy(artistId = artist.id), savedPlayback)
            val artistPage = LibraryDetailViewModel(DetailKind.ARTIST, offline).track()
            artistPage.detail.show(source, artist.id)
            val artistDetail = artistPage.detail.state.awaitResult() as LibraryState.Loaded
            assertEquals(listOf("unknown", "saved"), (artistDetail.data as LibraryDetail.Albums).localTracks?.map { it.id })

            library.select(LibraryCategory.ALBUMS)
            val albums = library.albums.state.awaitResult() as LibraryState.Loaded
            assertEquals(R.string.offline_library_notice, albums.notice)
            val album = albums.data.single()
            assertEquals(2020, album.year)
            assertEquals(2, album.tracks)
            val albumPage = LibraryDetailViewModel(DetailKind.ALBUM, offline).track()
            albumPage.detail.show(source, album.id)
            val albumDetail = albumPage.detail.state.awaitResult() as LibraryState.Loaded
            assertEquals(listOf("unknown", "saved"), (albumDetail.data as LibraryDetail.AlbumPage).album.trackList.map { it.id })

            library.select(LibraryCategory.GENRES)
            val genres = library.genres.state.awaitResult() as LibraryState.Loaded
            assertEquals(R.string.offline_library_notice, genres.notice)
            assertEquals(listOf("Folk", ""), genres.data.map { it.name })
            val genrePage = LibraryDetailViewModel(DetailKind.GENRE, offline).track()
            for ((genre, song) in genres.data.zip(listOf("saved", "unknown"))) {
                genrePage.detail.show(source, genre.id)
                val genreDetail = genrePage.detail.state.awaitResult() as LibraryState.Loaded
                assertEquals(R.string.offline_library_notice, genreDetail.notice)
                assertEquals(song, (genreDetail.data as LibraryDetail.Albums).localTracks?.single()?.id)
            }

            library.select(LibraryCategory.SONGS)
            library.songResults.awaitValue { it is LibraryState.Loaded && it.data.size == 2 }
            storage.transaction {
                storage.downloads().update(storage.downloadRows.getValue("unknown").copy(state = DownloadState.QUEUED))
            }
            library.songResults.awaitValue { it is LibraryState.Loaded && it.data.map { track -> track.id } == listOf("saved") }

            reachable.set(true)
            library.retrySongs()
            val online = library.songResults.awaitValue { it is LibraryState.Loaded && !it.offline } as LibraryState.Loaded
            assertNull(online.notice)
            assertEquals("server", online.data.single().id)
        }
    }

    @Test
    fun connectKeepsTheSavedTokenUntilATestSucceeds() = runViewModelTest {
        val token = FakeTokenStore("old-token")
        val connection = LibraryConnection(memoryPreferences(), token)
        val model = ConnectViewModel(connection, token, onTokenRemoved = {}).track()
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
    fun connectCanCancelThenTrustAndContinueWithTheDraftToken() = runViewModelTest {
        val token = FakeTokenStore()
        val connection = LibraryConnection(memoryPreferences(), token)
        val model = ConnectViewModel(connection, token, onTokenRemoved = {}).track()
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
    fun connectKeepsTheSavedPinWhenTheTrustedDraftFails() = runViewModelTest {
        val token = FakeTokenStore("test_bearer")
        val preferences = memoryPreferences()
        val connection = LibraryConnection(preferences, token)
        TestTlsLibrary().use { saved ->
            connection.save(saved.address, null, fingerprint = LIBRARY_PIN)
            TestTlsLibrary("other-library").use { draft ->
                val model = ConnectViewModel(connection, token, onTokenRemoved = {}).track()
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
    fun connectKeepsTheSavedPinWhenTheTrustedRetryIsCancelled() = runViewModelTest {
        val token = FakeTokenStore("test_bearer")
        val preferences = memoryPreferences()
        val connection = LibraryConnection(preferences, token)
        TestTlsLibrary().use { saved ->
            connection.save(saved.address, null, fingerprint = LIBRARY_PIN)
            TestTlsLibrary("other-library").use { draft ->
                val model = ConnectViewModel(connection, token, onTokenRemoved = {}).track()
                assertEquals(true, model.hasToken.awaitValue { it != null })
                model.test(draft.address.url, "", null, replacing = false)
                model.state.awaitValue { it is ConnectState.CheckKey }

                model.trustKey()
                assertSame(ConnectState.Testing, model.state.value)
                model.viewModelScope.coroutineContext.job.cancelAndJoin()

                assertEquals(LIBRARY_PIN, preferences.getString("tls_pin", null))
                assertEquals(LibraryConnection.Addresses(saved.address, null), connection.addresses())
                assertTrue(draft.authorizationHeaders.isEmpty())
                assertTrue(connection.resolve() is LibraryConnection.Result.Connected)
            }
        }
    }

    @Test
    fun browseReportsTheChangedKeyAndConnectCanReplaceIt() = runViewModelTest {
        val token = FakeTokenStore("test_bearer")
        val connection = LibraryConnection(memoryPreferences(), token)

        FakeLibrary({ it.reply(401, "{}") }).use { home ->
            TestTlsLibrary("other-library").use { away ->
                connection.save(home.address, away.address, fingerprint = LIBRARY_PIN)
                val browse = homeModel()
                try {
                    browse.show(source(connection))
                    assertEquals(LibraryState.Error(R.string.library_key_changed), browse.state.awaitResult())
                } finally {
                    browse.viewModelScope.coroutineContext.job.cancelAndJoin()
                }

                val model = ConnectViewModel(connection, token, onTokenRemoved = {}).track()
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

    // These servers run on real threads. LibraryLoadTest advances the retry clock directly.
    private fun ViewModelTestScope.source(connection: LibraryConnection) =
        LibrarySource(connection, testScope.backgroundScope, waitBeforeRetry = { awaitCancellation() })

    private suspend fun ViewModelTestScope.homeModel(
        changes: StateFlow<Int> = MutableStateFlow(0),
        dao: MemoryPlayEventDao = MemoryPlayEventDao(),
        networks: Flow<Any?> = emptyFlow(),
        playlists: Flow<List<PlaylistPreview>> = flowOf(emptyList()),
        refreshPlaylists: suspend () -> Unit = {},
        repo: OfflineRepository? = null,
        freshOffline: Flow<LibraryCatalog>? = null,
    ): HomeViewModel {
        val repository = repo ?: offlineRepository(testScope.backgroundScope)
        val history = ListeningHistory(
            dao, { it() }, testScope.backgroundScope, { 1000L }, { 1000L }, {},
            hasTrack = { false },
            io = StandardTestDispatcher(testScope.testScheduler),
        )
        return HomeViewModel(
            repository.downloadedLibrary, playlists, changes, history, networks, refreshPlaylists,
            freshOffline ?: repository.freshDownloadedLibrary,
        ).track()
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

    private fun homePlay(id: String, kind: PlayContextKind, contextId: String) = PlayEvent(
        id, id, 1000, 60_000, false, false, PlayOutput.PHONE, kind, contextId, id, "Artist", "Album", "album", 90_000,
    )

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
                "contains" -> args[0] in settings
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
        awaitValue {
            it != LibraryState.Loading && it != LibraryState.ReadingDownloads &&
                (it !is LibraryState.Loaded || !it.checking)
        }

    private suspend fun <T> StateFlow<T>.awaitValue(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { first { predicate(it) } }
        }
}
