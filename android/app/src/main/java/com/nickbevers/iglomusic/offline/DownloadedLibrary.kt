package com.nickbevers.iglomusic.offline

import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.SongIndex
import com.nickbevers.iglomusic.library.SongSort
import com.nickbevers.iglomusic.library.foldForSearch
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.ArtistView
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.library.model.GenreView
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.DownloadedTrack
import com.nickbevers.iglomusic.offline.db.TrackEntity
import java.time.Instant
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class DownloadedLibrary private constructor(rows: List<DownloadedTrack>, phone: List<Track>? = null) : LibraryCatalog {
    private val songs = run {
        val artistIds = mutableMapOf<String, String>()
        val tracks = phone?.asSequence() ?: rows.asSequence().map { (row, downloadedAt) ->
            val owner = row.owner
            row.libraryTrack(owner, artistIds.getOrPut(owner) { artistId(owner) }, downloadedAt)
        }
        tracks.map { track ->
            OrderedTrack(track, sortKey(track.albumArtist), sortKey(track.album), sortKey(track.title))
        }.sortedWith(trackOrder).map { it.track }.toList()
    }
    private val songIndex by lazy { SongIndex(songs) }
    private val artistGroups by lazy { songs.groupBy { it.artistId } }
    private val albumGroups by lazy { songs.groupBy { it.albumId } }
    private val prefix = if (phone == null) "" else "local:"
    private val genreGroups by lazy {
        val genreIds = mutableMapOf<String, String>()
        songs.groupBy { track ->
            prefix + (track.genres.firstOrNull()?.let { name -> genreIds.getOrPut(name) { groupId("genre", name) } }
                ?: UNKNOWN_GENRE_ID)
        }
    }

    override suspend fun tracks(): List<Track> = songs

    override suspend fun artists(): List<Artist> = artistGroups.map { (id, tracks) ->
        Artist(id, tracks.first().albumArtist, tracks.distinctBy { it.albumId }.size, tracks.size)
    }

    override suspend fun artist(id: String): ArtistView? = artistGroups[id]?.let { tracks ->
        val albums = tracks.albums().sortedByDescending { it.year }
        ArtistView(id, tracks.first().albumArtist, albums.size, tracks.size, albums)
    }

    override suspend fun artistTracks(id: String): List<Track> = artistGroups[id].orEmpty()

    override suspend fun albums(): List<Album> = albumGroups.values.map { it.summary() }

    override suspend fun album(id: String): AlbumView? = albumGroups[id]?.let { tracks ->
        with(tracks.summary()) {
            AlbumView(id, name, artist, artistId, year, genres, this.tracks, duration, cover, tracks)
        }
    }

    override suspend fun genres(): List<Genre> = genreGroups.map { (id, tracks) ->
        Genre(
            id, tracks.genreName(), tracks.distinctBy { it.albumId }.size, tracks.size,
            coverAlbumId = tracks.first().albumId.takeIf(String::isNotBlank),
        )
    }.sortedWith(compareBy<Genre> { it.id == UNKNOWN_GENRE_ID }.thenBy { sortKey(it.name) })

    override suspend fun findGenre(id: String): GenreView? = genreGroups[id]?.let { tracks ->
        val albums = tracks.albums()
        GenreView(id, tracks.genreName(), albums.size, tracks.size, albums)
    }

    override suspend fun genreTracks(id: String): List<Track> = genreGroups[id].orEmpty()

    override suspend fun search(query: String): SearchResult {
        val words = query.foldForSearch().split(spaces).filter(String::isNotBlank)
        fun matches(text: String): Boolean = text.foldForSearch().let { name -> words.all { it in name } }
        return SearchResult(
            artists().filter { matches(it.name) },
            albums().filter { matches("${it.name} ${it.artist}") },
            songIndex.filter(SongSort.TITLE, query),
        )
    }

    private fun List<Track>.genreName(): String = first().genres.firstOrNull().orEmpty()

    private fun List<Track>.albums(): List<Album> = distinctBy { it.albumId }.map {
        albumGroups.getValue(it.albumId).summary()
    }

    private fun List<Track>.summary(): Album = with(first()) {
        Album(
            albumId, album, albumArtist, artistId, maxOf { it.year }, flatMap { it.genres }.distinct(),
            this@summary.size, sumOf { it.duration }, cover = albumId.takeIf { cover },
        )
    }

    companion object {
        private const val UNKNOWN_GENRE_ID = "unknown-genre"

        fun phone(tracks: List<Track>) = DownloadedLibrary(emptyList(), tracks)

        suspend fun load(rows: List<DownloadedTrack>, files: FileStore): DownloadedLibrary {
            val present = withContext(Dispatchers.IO) {
                rows.filter { files.song(it.track.id, it.track.extension).isRegularFile() }
            }
            return withContext(Dispatchers.Default) { DownloadedLibrary(present) }
        }
    }
}

private fun TrackEntity.libraryTrack(owner: String, artistId: String, downloadedAt: Long): Track = Track(
    id, "$id.$extension", title, artist, owner, album, albumId, artistId,
    listOfNotNull(genre?.takeIf(String::isNotBlank)), number, disc ?: 0, year ?: 0, durationSec, cover = false, bpm = 0.0, size = size, added = Instant.ofEpochMilli(downloadedAt),
)

private data class OrderedTrack(val track: Track, val artistKey: String, val albumKey: String, val titleKey: String)

private val trackOrder = compareBy<OrderedTrack> { it.artistKey }
    .thenBy { it.albumKey }
    .thenBy { it.track.disc }
    .thenBy { it.track.number }
    .thenBy { it.titleKey }
    .thenBy { it.track.id }

// Match Go strings.Fields with a character class supported on Android.
private val spaces = Regex("[\t\n\u000B\u000C\r\u0085\\p{Z}]+")

private fun sortKey(name: String): String = foldedName(name).removePrefix("the ")

private fun foldedName(name: String): String = buildString {
    name.replace(spaces, " ").trim(' ').codePoints().forEach { appendCodePoint(Character.toLowerCase(it)) }
}

private val TrackEntity.owner: String get() = albumArtist?.ifBlank { artist } ?: artist

/** The artist id the library gives an album artist or artist name. */
private fun artistId(owner: String): String = groupId("artist", owner)

/** Each downloaded song with the album and artist ids the library gives it. */
internal fun List<DownloadedTrack>.songKeys(): List<SongKeys> {
    val artistIds = HashMap<String, String>()
    return map { (row) -> SongKeys(row.id, row.albumId, artistIds.getOrPut(row.owner) { artistId(row.owner) }) }
}

private fun groupId(kind: String, name: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest("$kind\u0000${foldedName(name)}".toByteArray())
    return hash.take(8).joinToString("") { "%02x".format(it) }
}
