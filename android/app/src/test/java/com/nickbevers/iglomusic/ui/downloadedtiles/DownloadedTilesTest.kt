package com.nickbevers.iglomusic.ui.downloadedtiles

import com.nickbevers.iglomusic.offline.SongKeys
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PlaylistEntryTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadedTilesTest {
    private val album = PinKind.ALBUM to "album"
    private val artist = PinKind.ARTIST to "artist"
    private val playlist = PinKind.PLAYLIST to "list"
    private val songs = listOf(song("a"), song("b"), song("c"))

    @Test
    fun albumAndArtistShowWhenEverySongWasDownloadedOneByOne() {
        val shown = tiles(downloadedIds = setOf("a", "b", "c"))

        assertTrue(album in shown)
        assertTrue(artist in shown)
    }

    @Test
    fun oneMissingSongHidesTheCheck() {
        val shown = tiles(downloadedIds = setOf("a", "b"))

        assertFalse(album in shown)
        assertFalse(artist in shown)
    }

    @Test
    fun songsOfAnotherAlbumDoNotFillThisOne() {
        val shown = tiles(
            songs = listOf(song("a"), song("b"), song("x", albumId = "other")),
            downloadedIds = setOf("a", "b", "x"),
        )

        assertFalse(album in shown)
        assertTrue(artist in shown)
    }

    @Test
    fun emptyAlbumArtistAndPlaylistNeverShow() {
        val shown = tiles(
            songs = emptyList(),
            albumSizes = mapOf("album" to 0),
            artistSizes = mapOf("artist" to 0),
            downloadedIds = setOf("a"),
        )

        assertEquals(emptySet<Pair<PinKind, String>>(), shown)
    }

    @Test
    fun aCompletePinShowsWithoutTheSongs() {
        val shown = tiles(downloadedIds = emptySet(), completePins = setOf(album, playlist))

        assertTrue(album in shown)
        assertTrue(playlist in shown)
        assertFalse(artist in shown)
    }

    @Test
    fun theDownloadedCatalogDoesNotInferAlbumsOrArtists() {
        val shown = tiles(downloadedIds = setOf("a", "b", "c"), offlineCatalog = true)

        assertFalse(album in shown)
        assertFalse(artist in shown)
    }

    @Test
    fun theDownloadedCatalogStillShowsPinsAndPlaylists() {
        val shown = tiles(
            downloadedIds = setOf("a", "b", "c"),
            completePins = setOf(artist),
            playlistTracks = listOf(entry("a"), entry("b")),
            offlineCatalog = true,
        )

        assertEquals(setOf(artist, playlist), shown)
    }

    @Test
    fun albumsTheScreenDoesNotListAreNotInferred() {
        val shown = tiles(albumSizes = emptyMap(), artistSizes = emptyMap(), downloadedIds = setOf("a", "b", "c"))

        assertEquals(emptySet<Pair<PinKind, String>>(), shown)
    }

    @Test
    fun playlistShowsWhenEveryEntryIsDownloaded() {
        val shown = tiles(downloadedIds = setOf("a", "b"), playlistTracks = listOf(entry("a"), entry("b")))

        assertTrue(playlist in shown)
    }

    @Test
    fun playlistWithTheSameSongTwiceShowsWhenItIsDownloaded() {
        val shown = tiles(downloadedIds = setOf("a"), playlistTracks = listOf(entry("a"), entry("a")))

        assertTrue(playlist in shown)
    }

    @Test
    fun playlistWithAMissingSongDoesNotShow() {
        val shown = tiles(downloadedIds = setOf("a"), playlistTracks = listOf(entry("a"), entry("b")))

        assertFalse(playlist in shown)
    }

    @Test
    fun playlistWithAnUnavailableSongDoesNotShow() {
        val shown = tiles(
            downloadedIds = setOf("a", "b"),
            playlistTracks = listOf(entry("a"), entry("b", unavailable = true)),
        )

        assertFalse(playlist in shown)
    }

    @Test
    fun emptyPlaylistDoesNotShow() {
        val shown = tiles(downloadedIds = setOf("a"), playlistTracks = emptyList())

        assertFalse(playlist in shown)
    }

    private fun tiles(
        songs: List<SongKeys> = this.songs,
        albumSizes: Map<String, Int> = mapOf("album" to 3),
        artistSizes: Map<String, Int> = mapOf("artist" to 3),
        playlistTracks: List<PlaylistEntryTrack> = emptyList(),
        downloadedIds: Set<String>,
        completePins: Set<Pair<PinKind, String>> = emptySet(),
        offlineCatalog: Boolean = false,
    ) = downloadedTiles(songs, albumSizes, artistSizes, playlistTracks, downloadedIds, completePins, offlineCatalog)

    private fun song(id: String, albumId: String = "album") = SongKeys(id, albumId, "artist")

    private fun entry(trackId: String, unavailable: Boolean = false) = PlaylistEntryTrack("list", trackId, unavailable)
}
