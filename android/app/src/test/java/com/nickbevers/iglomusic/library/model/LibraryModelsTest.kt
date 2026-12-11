package com.nickbevers.iglomusic.library.model

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LibraryModelsTest {
    @Test
    fun status() {
        val minimal = """{"tracks":0,"albums":0,"artists":0,"genres":0,"scanning":false}"""
        val full = """{"tracks":3,"albums":2,"artists":1,"genres":4,"scanning":true,
            "scanned":"2026-01-02T03:04:05Z","error":"Scan failed"}"""
        assertEquals(Status(3, 2, 1, 4, true, "2026-01-02T03:04:05Z", "Scan failed"), Status.fromJson(JSONObject(full)))
        val empty = Status(0, 0, 0, 0, false, null, null)
        assertEquals(empty, Status.fromJson(JSONObject(minimal)))
        assertEquals(empty, Status.fromJson(JSONObject(minimal).put("scanned", "").put("error", JSONObject.NULL)))
        rejectsRequiredFields(minimal, Status::fromJson)
        rejects(JSONObject(minimal).put("scanning", "false"), Status::fromJson)
    }

    @Test
    fun artistAndGenre() {
        val artist = """{"id":"a1","name":"Artist","albums":2,"tracks":3}"""
        val genre = """{"id":"g1","name":"Genre","albums":2,"tracks":3}"""
        assertEquals(Artist("a1", "Artist", 2, 3), Artist.fromJson(JSONObject(artist)))
        assertEquals(Genre("g1", "Genre", 2, 3), Genre.fromJson(JSONObject(genre)))
        assertEquals(Artist("a1", "Artist", 0, 0), Artist.fromJson(JSONObject(artist).put("albums", 0).put("tracks", 0)))
        assertEquals(Genre("g1", "Genre", 0, 0), Genre.fromJson(JSONObject(genre).put("albums", 0).put("tracks", 0)))
        rejectsRequiredFields(artist, Artist::fromJson)
        rejectsRequiredFields(genre, Genre::fromJson)
        rejects(JSONObject(artist).put("id", ""), Artist::fromJson)
        rejects(JSONObject(genre).put("name", ""), Genre::fromJson)
        rejects(JSONObject(genre).put("tracks", 1.5), Genre::fromJson)
    }

    @Test
    fun album() {
        assertEquals(Album("b1", "Album", "Artist", "a1", 1999, listOf("Rock"), 1, 12.5, "t1"), Album.fromJson(fullAlbum()))
        val minimal = Album("b1", "Album", "Artist", "a1", 0, emptyList(), 1, 12.5, null)
        assertEquals(minimal, Album.fromJson(JSONObject(album)))
        assertEquals(minimal, Album.fromJson(JSONObject(album).put("year", JSONObject.NULL).put("cover", "").put("genres", JSONObject.NULL)))
        rejectsRequiredFields(album, Album::fromJson)
        rejects(JSONObject(album).put("genres", ""), Album::fromJson)
    }

    @Test
    fun track() {
        val minimal = Track("t1", "Artist/Album/song.flac", "Song", "Artist", "Artist", "Album", "b1", "a1", emptyList(), 0, 0, 0, 12.5, false, 0.0)
        val full = minimal.copy(genres = listOf("Rock"), number = 2, disc = 1, year = 1999, cover = true, bpm = 123.5)
        assertEquals(full, Track.fromJson(fullTrack()))
        assertEquals(minimal, Track.fromJson(JSONObject(track)))
        assertEquals(minimal, Track.fromJson(JSONObject(track).put("number", JSONObject.NULL).put("bpm", JSONObject.NULL).put("genres", JSONArray())))
        assertEquals("", Track.fromJson(JSONObject(track).put("albumArtist", "")).albumArtist)
        rejectsRequiredFields(track, Track::fromJson)
        rejects(JSONObject(track).put("bpm", ""), Track::fromJson)
    }

    @Test
    fun playlistListItemsAndDetail() {
        val minimal = """{"name":"Road trip","count":0}"""
        val empty = Playlist("Road trip", emptyList(), 0, 0)
        val tracks = JSONArray().put(fullTrack())
        assertEquals(
            Playlist("Road trip", listOf(Track.fromJson(fullTrack())), 1, 2),
            Playlist.fromJson(JSONObject(minimal).put("tracks", tracks).put("count", 1).put("missing", 2)),
        )
        assertEquals(empty, Playlist.fromJson(JSONObject(minimal)))
        assertEquals(empty, Playlist.fromJson(JSONObject(minimal).put("tracks", JSONObject.NULL).put("missing", JSONObject.NULL)))
        rejectsRequiredFields(minimal, Playlist::fromJson)
        rejects(JSONObject(minimal).put("tracks", ""), Playlist::fromJson)
    }

    @Test
    fun artistAlbumAndGenreViews() {
        val artist = """{"id":"a1","name":"Artist","albums":1,"tracks":1,"albumList":[]}"""
        val genre = """{"id":"g1","name":"Genre","albums":1,"tracks":1,"albumList":[]}"""
        val albumView = JSONObject(album).put("trackList", JSONArray())
        val albums = JSONArray().put(fullAlbum())
        val tracks = JSONArray().put(fullTrack())
        assertEquals(listOf(Album.fromJson(fullAlbum())), ArtistView.fromJson(JSONObject(artist).put("albumList", albums)).albumList)
        assertEquals(listOf(Album.fromJson(fullAlbum())), GenreView.fromJson(JSONObject(genre).put("albumList", albums)).albumList)
        assertEquals(listOf(Track.fromJson(fullTrack())), AlbumView.fromJson(JSONObject(albumView.toString()).put("trackList", tracks)).trackList)
        assertEquals(ArtistView("a1", "Artist", 1, 1, emptyList()), ArtistView.fromJson(JSONObject(artist)))
        assertEquals(GenreView("g1", "Genre", 1, 1, emptyList()), GenreView.fromJson(JSONObject(genre)))
        assertEquals(AlbumView("b1", "Album", "Artist", "a1", 0, emptyList(), 1, 12.5, null, emptyList()), AlbumView.fromJson(albumView))
        rejectsRequiredFields(artist, ArtistView::fromJson)
        rejectsRequiredFields(genre, GenreView::fromJson)
        rejectsRequiredFields(albumView.toString(), AlbumView::fromJson)
    }

    @Test
    fun search() {
        val minimal = """{"artists":[],"albums":[],"tracks":[]}"""
        val artist = JSONObject("""{"id":"a1","name":"Artist","albums":1,"tracks":1}""")
        val full = JSONObject(minimal)
            .put("artists", JSONArray().put(artist))
            .put("albums", JSONArray().put(fullAlbum()))
            .put("tracks", JSONArray().put(fullTrack()))
        assertEquals(
            SearchResult(listOf(Artist.fromJson(artist)), listOf(Album.fromJson(fullAlbum())), listOf(Track.fromJson(fullTrack()))),
            SearchResult.fromJson(full),
        )
        assertEquals(SearchResult(emptyList(), emptyList(), emptyList()), SearchResult.fromJson(JSONObject(minimal)))
        rejectsRequiredFields(minimal, SearchResult::fromJson)
        rejects(JSONObject(minimal).put("tracks", JSONArray().put(JSONObject.NULL)), SearchResult::fromJson)
    }

    private fun rejectsRequiredFields(body: String, parse: (JSONObject) -> Any) {
        val keys = JSONObject(body).keys().asSequence().toList()
        for (key in keys) {
            rejects(JSONObject(body).apply { remove(key) }, parse)
            rejects(JSONObject(body).put(key, JSONObject.NULL), parse)
        }
    }

    private fun rejects(json: JSONObject, parse: (JSONObject) -> Any) {
        assertThrows(JSONException::class.java) { parse(json) }
    }

    private fun fullAlbum() = JSONObject(album)
        .put("year", 1999).put("genres", JSONArray().put("Rock")).put("cover", "t1")

    private fun fullTrack() = JSONObject(track)
        .put("genres", JSONArray().put("Rock")).put("number", 2).put("disc", 1)
        .put("year", 1999).put("cover", true).put("bpm", 123.5)

    private companion object {
        const val album = """{"id":"b1","name":"Album","artist":"Artist","artistId":"a1","tracks":1,"duration":12.5}"""
        const val track = """{"id":"t1","path":"Artist/Album/song.flac","title":"Song","artist":"Artist",
            "albumArtist":"Artist","album":"Album","albumId":"b1","artistId":"a1","duration":12.5}"""
    }
}
