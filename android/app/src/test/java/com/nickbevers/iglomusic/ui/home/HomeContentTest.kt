package com.nickbevers.iglomusic.ui.home

import com.nickbevers.iglomusic.offline.db.PlayEvent
import com.nickbevers.iglomusic.offline.db.PlaylistPreview
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.offline.history.MemoryPlayEventDao
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlayOutput
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackRepeat
import com.nickbevers.iglomusic.playback.PlaybackState
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.home.homeplaylistcover.playlistCoverImages
import com.nickbevers.iglomusic.ui.playback.PlaybackList
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeContentTest {
    @Test
    fun firstRunStartsWithRecentlyAddedThenRediscoverAndHidesEmptySections() = runTest {
        val songs = listOf(song("new", "album", 0), song("old", "another"))
        val fixture = fixture()
        val first = loadHomeShelves(HomeCatalog(songs), RecentlyAdded(songs), emptyList(), false, fixture.history, today)
        assertEquals(listOf(HomeSection.RECENTLY_ADDED, HomeSection.REDISCOVER), first.map { it.section })
        assertEquals(1, fixture.dao.scoreReads)

        val fixtureWithoutDates = fixture()
        val oldLibrary = loadHomeShelves(
            HomeCatalog(songs), RecentlyAdded(emptyList()), emptyList(), false, fixtureWithoutDates.history, today,
        )
        assertEquals(listOf(HomeSection.REDISCOVER), oldLibrary.map { it.section })

        val empty = loadHomeShelves(HomeCatalog(emptyList()), RecentlyAdded(emptyList()), emptyList(), false, fixture().history, today)
        assertTrue(empty.isEmpty())
    }

    @Test
    fun offlineWithEveryDownloadSkippedListsTheDownloads() = runTest {
        // Both songs were only skipped, so no history shelf takes them. Home must still show them.
        val first = song("first", "album", 0)
        val second = song("second", "album", 1)
        val history = fixture(skipped("first", 10), skipped("second", 20)).history
        val shelves = loadHomeShelves(
            HomeCatalog(listOf(first, second)), RecentlyAdded(emptyList()), emptyList(), true, history, today,
        )
        assertEquals(listOf(HomeSection.DOWNLOADED, HomeSection.ALBUMS, HomeSection.ARTISTS), shelves.map { it.section })
        assertEquals(listOf("first", "second"), shelves.songIds(HomeSection.DOWNLOADED))

        val online = loadHomeShelves(
            HomeCatalog(listOf(first, second)), RecentlyAdded(emptyList()), emptyList(), false, history, today,
        )
        assertTrue(HomeSection.DOWNLOADED !in online.map { it.section })
    }

    @Test
    fun offlineFiltersEveryShelfToDownloads() = runTest {
        val local = song("local", "album", 0)
        val localSingle = song("local-single", "other", 2)
        val previews = listOf(
            PlaylistPreview("remote-list", null, "Remote", 100, "remote-album", null),
            PlaylistPreview("local-list", "server-local", "Local", 50, "remote-album", "album"),
        )
        val fixture = fixture(
            played("local", "album", PlayContextKind.ARTIST, "artist", 1),
            played("remote", "album", PlayContextKind.ALBUM, "album", 2),
            played("remote-second", "album", PlayContextKind.PLAYLIST, "server-local", 3),
            played("remote-single", "remote-album", PlayContextKind.PLAYLIST, "remote-list", 4),
            played("remote-single", "remote-album", PlayContextKind.ALBUM, "remote-album", 5),
            played("remote-single", "remote-album", PlayContextKind.ARTIST, "other-artist", 6),
            played("local", "album", PlayContextKind.ALBUM, "album", 7),
            played("local", "album", PlayContextKind.PLAYLIST, "server-local", 8),
        )
        val shelves = loadHomeShelves(
            HomeCatalog(listOf(local, localSingle)), RecentlyAdded(listOf(local, localSingle)), previews, true, fixture.history, today,
        )
        assertEquals(
            listOf(
                HomeSection.QUICK_PICKS, HomeSection.MOST_PLAYED, HomeSection.JUMP_BACK_IN,
                HomeSection.PLAYLISTS, HomeSection.RECENTLY_ADDED, HomeSection.REDISCOVER, HomeSection.ALBUMS, HomeSection.ARTISTS,
            ),
            shelves.map { it.section },
        )
        assertEquals(listOf("local"), shelves.songIds(HomeSection.QUICK_PICKS))
        assertEquals(listOf("local"), shelves.songIds(HomeSection.MOST_PLAYED))
        assertEquals(listOf("local-single"), shelves.songIds(HomeSection.REDISCOVER))
        assertEquals(listOf("artist", "album", "local-list"), shelves.tiles(HomeSection.JUMP_BACK_IN).map { it.id })
        assertEquals(listOf("local-list"), shelves.tiles(HomeSection.PLAYLISTS).map { it.id })
        assertEquals(listOf("local", "local-single"), shelves.tiles(HomeSection.RECENTLY_ADDED).map { it.id })
        assertEquals("album", shelves.tiles(HomeSection.PLAYLISTS).single().albumId)
        assertEquals(1, fixture.dao.scoreReads)
    }

    @Test
    fun onlinePlaylistsAreNewestFirstEvenWithoutDownloads() = runTest {
        val previews = listOf(
            PlaylistPreview("first", null, "Old", 1, null, null),
            PlaylistPreview("second", null, "New", 2, null, null),
        )
        val shelves = loadHomeShelves(HomeCatalog(emptyList()), RecentlyAdded(emptyList()), previews, false, fixture().history, today)
        assertEquals(listOf(HomeSection.PLAYLISTS), shelves.map { it.section })
        assertEquals(listOf("second", "first"), shelves.tiles(HomeSection.PLAYLISTS).map { it.id })
    }

    @Test
    fun onlineShelvesIncludeSongsAlbumsAndPlaylistsWithoutDownloads() = runTest {
        val songs = listOf(song("local", "album", 0), song("remote", "remote-album", 1))
        val previews = listOf(PlaylistPreview("remote-list", null, "Remote", 100, "remote-album", null))
        val fixture = fixture(played("remote", "remote-album", PlayContextKind.ALBUM, "remote-album", 1))
        val shelves = loadHomeShelves(
            HomeCatalog(songs), RecentlyAdded(songs), previews, false, fixture.history, today,
        )
        assertEquals(listOf("remote"), shelves.songIds(HomeSection.QUICK_PICKS))
        assertEquals(listOf("remote-album"), shelves.tiles(HomeSection.JUMP_BACK_IN).map { it.id })
        assertEquals(listOf("remote"), shelves.songIds(HomeSection.MOST_PLAYED))
        assertEquals(listOf("remote-list"), shelves.tiles(HomeSection.PLAYLISTS).map { it.id })
        assertEquals(setOf("local", "remote"), shelves.tiles(HomeSection.RECENTLY_ADDED).map { it.id }.toSet())
        assertEquals(listOf("local"), shelves.songIds(HomeSection.REDISCOVER))
    }

    @Test
    fun tappingAQuickPickAndPlayAllPassTheWholeShelfAndItsContext() = runTest {
        val songs = listOf(song("first", "album"), song("second", "album"))
        val fixture = fixture(
            played("first", "album", PlayContextKind.SONGS, "songs", 1),
            played("second", "album", PlayContextKind.SONGS, "songs", 2),
        )
        val shelves = loadHomeShelves(HomeCatalog(songs), RecentlyAdded(songs), emptyList(), false, fixture.history, today)
        val shelf = shelves.first() as HomeShelf.Songs
        val player = TestPlayer()
        val playback = PlaybackList(player, shelves.flatMap { it.songs() }, setOf("first", "second"), null)
            .withTracks(shelf.songs(), shelf.section.playContext)
        requireNotNull(playback.row(1).play).invoke()
        playback.start(shuffle = false)

        val context = PlayContext(PlayContextKind.SONGS, "quick-picks")
        assertEquals(
            listOf(Start(listOf("first", "second"), 1, context), Start(listOf("first", "second"), 0, context)),
            player.starts,
        )
    }

    @Test
    fun onlineDropsRemovedSongsBeforeTakingSixteenPicks() = runTest {
        val catalog = HomeCatalog(listOf(song("kept", "album")))
        val removed = List(48) { played("gone$it", "album", PlayContextKind.SONGS, "songs", it.toLong()) }
        val history = fixture(*(removed + played("kept", "album", PlayContextKind.SONGS, "songs", 60)).toTypedArray())
        val shelves = loadHomeShelves(catalog, catalog.recentlyAdded, emptyList(), false, history.history, today)
        assertEquals(listOf("kept"), shelves.songIds(HomeSection.QUICK_PICKS))
        assertEquals(listOf("kept"), shelves.songIds(HomeSection.MOST_PLAYED))
        assertEquals(1, history.dao.scoreReads)
    }

    @Test
    fun bothPlaylistShelvesOnlyOfferArtFromSongsInTheCurrentLibrary() = runTest {
        val catalog = HomeCatalog(listOf(
            song("no-cover", "none").copy(cover = false),
            song("same-album", "a").copy(cover = false),
            song("a", "a"), song("b", "b"), song("c", "c"), song("d", "d"),
        ))
        val preview = PlaylistPreview(
            "mix", "share-id", "Mix", 1, "none", null,
            "gone-with-cached-art,no-cover,same-album,b,c,d",
        )
        val history = fixture(played("a", "a", PlayContextKind.PLAYLIST, "share-id", 1))
        val shelves = loadHomeShelves(catalog, catalog.recentlyAdded, listOf(preview), false, history.history, today)
        val expected = listOf("a", "b", "c", "d")
        assertEquals(expected, shelves.tiles(HomeSection.PLAYLISTS).single().playlistCoverCandidates)
        assertEquals(expected, shelves.tiles(HomeSection.JUMP_BACK_IN).single().playlistCoverCandidates)
    }

    @Test
    fun playlistOfOldAndCoverlessSongsOffersNoArtworkToTheLoader() = runTest {
        val catalog = HomeCatalog(listOf(song("coverless", "none").copy(cover = false)))
        val preview = PlaylistPreview("test", null, "Phone test", 1, null, null, "old-a,old-b,coverless")
        val shelves = loadHomeShelves(catalog, catalog.recentlyAdded, listOf(preview), false, fixture().history, today)
        val candidates = shelves.tiles(HomeSection.PLAYLISTS).single().playlistCoverCandidates
        assertTrue(candidates.isEmpty())
        val placeholderFiles = mapOf("old-a" to "orange", "old-b" to "blue", "none" to "orange")
        val images = playlistCoverImages(candidates) { placeholderFiles.getValue(it) }
        assertTrue(images.isEmpty())
    }

    private fun List<HomeShelf>.songIds(section: HomeSection) =
        (single { it.section == section } as HomeShelf.Songs).tracks.map { it.id }

    private fun List<HomeShelf>.tiles(section: HomeSection) =
        (single { it.section == section } as HomeShelf.Tiles).tiles

    private class Fixture(scope: TestScope, events: List<PlayEvent>) {
        val dao = MemoryPlayEventDao(events)
        val history = ListeningHistory(
            dao, { it() }, scope.backgroundScope, HOME_NOW::toEpochMilli, HOME_NOW::toEpochMilli, {},
            hasTrack = { false },
            io = StandardTestDispatcher(scope.testScheduler),
        )
    }

    private fun TestScope.fixture(vararg events: PlayEvent) = Fixture(this, events.toList())

    private data class Start(val songs: List<String>, val index: Int, val context: PlayContext?)

    private class TestPlayer : PlaybackController {
        val starts = mutableListOf<Start>()
        override val state = MutableStateFlow(PlaybackState())
        override val unavailableQueueIds = flowOf(emptySet<String>())
        override fun playableTracks(tracks: List<PlaybackTrack>) = flowOf(tracks.map { it.id }.toSet())
        override fun play(
            tracks: List<PlaybackTrack>, startIndex: Int, shuffle: Boolean, startPositionMs: Long?, context: PlayContext?,
        ) {
            starts += Start(tracks.map { it.id }, startIndex, context)
        }

        override fun stop() = Unit
        override fun addToQueue(tracks: List<PlaybackTrack>, next: Boolean, onAdded: () -> Unit) = Unit
        override fun removeAt(index: Int) = Unit
        override fun move(from: Int, to: Int) = Unit
        override fun clear() = Unit
        override fun jumpTo(index: Int) = Unit
        override fun playPause() = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun previousTrack() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun setShuffle(enabled: Boolean) = Unit
        override fun setRepeat(repeat: PlaybackRepeat) = Unit
    }

    private companion object {
        val today: LocalDate = LocalDate.of(2026, 12, 13)

        fun skipped(id: String, secondsAgo: Long) = PlayEvent(
            "$id:skip:$secondsAgo", id, HOME_NOW.minusSeconds(secondsAgo).toEpochMilli(), 2_000, false, true,
            PlayOutput.PHONE, null, null, id, "artist", "album", "album", 90_000,
        )

        fun played(id: String, album: String, kind: PlayContextKind, contextId: String, secondsAgo: Long) = PlayEvent(
            "$id:$secondsAgo", id, HOME_NOW.minusSeconds(secondsAgo).toEpochMilli(), 60_000, false, false,
            PlayOutput.PHONE, kind, contextId, id, "artist", album, album, 90_000,
        )
    }
}
