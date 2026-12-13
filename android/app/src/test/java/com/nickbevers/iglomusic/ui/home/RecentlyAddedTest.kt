package com.nickbevers.iglomusic.ui.home

import com.nickbevers.iglomusic.library.model.Track
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentlyAddedTest {
    @Test
    fun threeSongsFromTheSameAlbumMakeAnAlbumTile() {
        val songs = listOf(song("a", "album", 0), song("b", "album", 1), song("c", "album", 2))
        val tile = RecentlyAdded(songs).tiles().single()
        assertEquals(HomeKind.ALBUM, tile.kind)
        assertEquals("album", tile.id)
        assertEquals("album", tile.albumId)
    }

    @Test
    fun twoSongsFromTheSameAlbumStayAsSongTiles() {
        val songs = listOf(song("a", "album", 2), song("b", "album", 0))
        val tiles = RecentlyAdded(songs).tiles()
        assertEquals(listOf("b", "a"), tiles.map { it.song?.id })
        assertTrue(tiles.all { it.kind == HomeKind.SONG })
    }

    @Test
    fun anAlbumBatchAndSingleSongsShareOneNewestFirstShelf() {
        val songs = listOf(
            song("single-old", "other", 12), song("single-new", "other", 0),
            song("a", "album", 2), song("b", "album", 3), song("c", "album", 4),
            song("undated", "album"),
        )
        val tiles = RecentlyAdded(songs).tiles()
        assertEquals(listOf("single-new", "album", "single-old"), tiles.map { it.id })
        assertEquals(listOf(HomeKind.SONG, HomeKind.ALBUM, HomeKind.SONG), tiles.map { it.kind })
    }

    @Test
    fun chainsSongsAcrossAdjacentGapsOfUpToTwentyFourHours() {
        val songs = listOf(
            song("a", "album", 0), song("b", "album", 12), song("c", "album", 24),
            song("d", "album", 25), song("e", "album", 37),
            song("f", "chain", 0), song("g", "chain", 23), song("h", "chain", 46),
            song("separate", "chain", 71),
        )
        val tiles = RecentlyAdded(songs).tiles()
        assertEquals(listOf("album", "chain"), tiles.filter { it.kind == HomeKind.ALBUM }.map { it.id })
        assertEquals(setOf("separate"), tiles.filter { it.kind == HomeKind.SONG }.map { it.id }.toSet())
    }

    @Test
    fun noDatedSongsHideTheShelfAndOnlySixteenTilesCanAppear() {
        assertTrue(RecentlyAdded(listOf(song("old", "album"))).tiles().isEmpty())
        val tiles = RecentlyAdded(List(20) { song("song$it", "album$it", it.toLong()) }).tiles()
        assertEquals(List(16) { "song$it" }, tiles.map { it.id })
    }

    @Test
    fun readsRfc3339DatesAndAcceptsOlderLibraries() {
        val json = JSONObject().apply {
            for (field in listOf("id", "path", "title", "artist", "albumArtist", "album", "albumId", "artistId")) {
                put(field, field)
            }
            put("duration", 90.0)
        }
        assertNull(Track.fromJson(json).added)
        json.put("added", "2026-12-13T04:05:06.123Z")
        assertEquals(Instant.parse("2026-12-13T04:05:06.123Z"), Track.fromJson(json).added)
        json.put("added", "unknown")
        assertNull(Track.fromJson(json).added)
    }
}

internal val HOME_NOW: Instant = Instant.parse("2026-12-13T12:00:00Z")

internal fun song(id: String, album: String, hoursAgo: Long? = null, artist: String = "artist") = Track(
    id, "$id.flac", id, artist, artist, album, album, artist, emptyList(),
    1, 1, 2026, 90.0, true, 0.0, added = hoursAgo?.let { HOME_NOW.minusSeconds(it * 3_600) },
)
