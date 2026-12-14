package com.nickbevers.iglomusic.ui.library

import com.nickbevers.iglomusic.library.SongIndex
import com.nickbevers.iglomusic.library.SongSort
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.PlayScore
import com.nickbevers.iglomusic.offline.history.ForYouRanking
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SongIndexTest {
    private val songs = SongIndex(
        listOf(
            track("z", "zulu", "Álex", "Médley"),
            track("a", "Álpha", "Zoë", "Best of"),
            track("b", "Beta", "bravo", "Àlbum"),
            track("c", "Alpha", "Café", "Café Sessions"),
        ),
        Locale.ENGLISH,
    )

    @Test
    fun sortsFoldedTitlesArtistsAndAlbums() {
        assertEquals(listOf("c", "a", "b", "z"), ids(SongSort.TITLE))
        assertEquals(listOf("z", "b", "c", "a"), ids(SongSort.ARTIST))
        assertEquals(listOf("b", "a", "c", "z"), ids(SongSort.ALBUM))
    }

    @Test
    fun sortsUsingLocaleAndKeepsTheFirstTrackForEachId() {
        val swedish = SongIndex(
            listOf(
                track("a", "Älg", "Älg", "Älg"),
                track("z", "Zebra", "Zebra", "Zebra"),
                track("a", "A different track", "Artist", "Album"),
            ),
            Locale.forLanguageTag("sv"),
        )
        listOf(SongSort.TITLE, SongSort.ARTIST, SongSort.ALBUM).forEach { sort ->
            assertEquals(listOf("Zebra", "Älg"), swedish.filter(sort, "").map { it.title })
        }
    }

    @Test
    fun filtersAcrossFieldsWithoutChangingTheSortOrder() {
        assertEquals(listOf("c", "a"), ids(SongSort.TITLE, "  aLPhA   "))
        assertEquals(listOf("a"), ids(SongSort.ALBUM, "ZOE\u0308 best"))
        assertEquals(listOf("z"), ids(SongSort.TITLE, "medley"))
        assertEquals(listOf("c"), ids(SongSort.TITLE, "CAFE sessions"))
        assertEquals(emptyList<String>(), ids(SongSort.TITLE, "alex best"))
        assertEquals(ids(SongSort.ARTIST), ids(SongSort.ARTIST, " "))
    }

    @Test
    fun filteringKeepsTheForYouOrder() {
        val now = Instant.parse("2026-12-14T12:00:00Z")
        val ranking = ForYouRanking(Clock.fixed(now, ZoneOffset.UTC)) { 8 }.snapshot(
            listOf(PlayScore("play", "a", now.toEpochMilli(), played = true, skipped = false)),
        )
        val ranked = songs.withForYou(ranking)
        assertEquals(listOf("a", "c"), ranked.filter(SongSort.FOR_YOU, "alpha").map { it.id })
        assertEquals(ranked.sortedTracks(SongSort.FOR_YOU), ranked.filter(SongSort.FOR_YOU, " "))
    }

    private fun ids(sort: SongSort, query: String = "") = songs.filter(sort, query).map { it.id }

    private fun track(id: String, title: String, artist: String, album: String) = Track(
        id = id, path = "$id.flac", title = title, artist = artist, albumArtist = artist,
        album = album, albumId = id, artistId = id, genres = emptyList(), number = 1,
        disc = 1, year = 2026, duration = 10.0, cover = false, bpm = 0.0,
    )
}
