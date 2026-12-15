package com.nickbevers.iglomusic.ui.home

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.PlaylistPreview
import com.nickbevers.iglomusic.offline.history.HistoryContext
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackTrack
import java.time.Instant
import java.time.LocalDate

internal enum class HomeKind { ALBUM, PLAYLIST, ARTIST, SONG }

internal enum class HomeSection(val contextId: String) {
    QUICK_PICKS("quick-picks"),
    JUMP_BACK_IN("jump-back-in"),
    MOST_PLAYED("most-played"),
    PLAYLISTS("your-playlists"),
    RECENTLY_ADDED("recently-added"),
    REDISCOVER("rediscover"),
    DOWNLOADED("downloaded"),
    AVAILABLE("available"),
    ALBUMS("albums"),
    ARTISTS("artists");

    val playContext get() = PlayContext(PlayContextKind.SONGS, contextId)
}

internal data class HomeTile(
    val kind: HomeKind,
    val id: String,
    val key: String,
    val title: String,
    val artist: String?,
    val albumId: String?,
    val song: PlaybackTrack? = null,
    val playlistCoverCandidates: List<String> = emptyList(),
)

internal sealed interface HomeShelf {
    val section: HomeSection
    data class Songs(override val section: HomeSection, val tracks: List<PlaybackTrack>) : HomeShelf
    data class Tiles(override val section: HomeSection, val tiles: List<HomeTile>) : HomeShelf
}

internal fun HomeShelf.songs(): List<PlaybackTrack> = when (this) {
    is HomeShelf.Songs -> tracks
    is HomeShelf.Tiles -> tiles.mapNotNull { it.song }
}

internal class HomeCatalog(
    tracks: List<Track>,
    downloadedOnly: Boolean = false,
    libraryDates: Map<String, Instant> = emptyMap(),
) {
    val songs = tracks.map(PlaybackTrack::from)
    val byId = songs.associateBy { it.id }
    val albums = tracks.representatives(Track::albumId)
    val artists = tracks.representatives(Track::artistId)
    // The library reports album art when any track on that album has a cover.
    val playlistArtwork = tracks.asSequence()
        .filter { it.albumId.isNotBlank() && (downloadedOnly || it.cover || albums[it.albumId]?.cover == true) }
        .associate { it.id to it.albumId }
    val recentlyAdded = RecentlyAdded(tracks, libraryDates)
    // Song counts for the download check. The downloaded catalog only knows the songs on the phone.
    val albumSizes = if (downloadedOnly) emptyMap() else tracks.sizes(Track::albumId)
    val artistSizes = if (downloadedOnly) emptyMap() else tracks.sizes(Track::artistId)
    val dates = if (downloadedOnly) emptyMap() else buildMap {
        for (track in tracks) track.added?.let { put(track.id, it) }
    }
}

internal suspend fun loadHomeShelves(
    catalog: HomeCatalog,
    recentlyAdded: RecentlyAdded,
    playlists: List<PlaylistPreview>,
    downloadedOnly: Boolean,
    history: ListeningHistory,
    today: LocalDate,
    artwork: Map<String, String> = catalog.playlistArtwork,
): List<HomeShelf> {
    if (downloadedOnly && catalog.songs.isEmpty()) return emptyList()
    val visiblePlaylists = playlists.filter { !downloadedOnly || it.downloadedAlbumId != null }
        .sortedWith(compareByDescending<PlaylistPreview> { it.updatedAt }.thenBy { it.localId })
    val playlistsById = buildMap {
        for (playlist in visiblePlaylists) {
            put(playlist.localId, playlist)
            playlist.serverId?.let { put(it, playlist) }
        }
    }
    fun contextTile(history: HistoryContext): HomeTile? {
        val id = history.context.id ?: return null
        val last = history.lastPlay
        return when (history.context.kind) {
            PlayContextKind.ALBUM -> {
                val track = catalog.albums[id]
                if ((downloadedOnly || id.isPhoneId()) && track == null) return null
                track?.albumTile() ?: HomeTile(HomeKind.ALBUM, id, "album:$id", last.album, last.artist, id)
            }
            PlayContextKind.PLAYLIST -> playlistsById[id]?.tile(downloadedOnly, artwork)
            PlayContextKind.ARTIST -> {
                val track = if (downloadedOnly) {
                    catalog.byId[last.trackId]?.artistId?.let(catalog.artists::get) ?: return null
                } else catalog.artists[id]
                if (id.isPhoneId() && track == null) return null
                track?.artistTile() ?: HomeTile(HomeKind.ARTIST, id, "artist:$id", last.artist, null, last.albumId)
            }
            PlayContextKind.SONGS -> null
        }
    }
    val shelves = history.homeShelves(catalog.songs, today, catalog.byId.keys, downloadedOnly) { contextTile(it) != null }
    return buildList {
        if (shelves.recent.isNotEmpty()) add(HomeShelf.Songs(HomeSection.QUICK_PICKS, shelves.recent.mapNotNull { catalog.byId[it.trackId] }))
        val contexts = shelves.contexts.mapNotNull(::contextTile).distinctBy { it.key }
        if (shelves.mostPlayed.isNotEmpty()) add(HomeShelf.Songs(HomeSection.MOST_PLAYED, shelves.mostPlayed.mapNotNull(catalog.byId::get)))
        if (contexts.isNotEmpty()) add(HomeShelf.Tiles(HomeSection.JUMP_BACK_IN, contexts))
        if (visiblePlaylists.isNotEmpty()) {
            add(HomeShelf.Tiles(HomeSection.PLAYLISTS, visiblePlaylists.map { it.tile(downloadedOnly, artwork) }))
        }
        val added = recentlyAdded.tiles()
        if (added.isNotEmpty()) add(HomeShelf.Tiles(HomeSection.RECENTLY_ADDED, added))
        val hasHistory = shelves.recent.isNotEmpty() || shelves.mostPlayed.isNotEmpty() || contexts.isNotEmpty()
        if (downloadedOnly && !hasHistory) {
            val section = if (catalog.songs.any { it.id.isPhoneId() }) HomeSection.AVAILABLE else HomeSection.DOWNLOADED
            add(HomeShelf.Songs(section, catalog.songs))
        } else if (shelves.rediscover.isNotEmpty()) {
            add(HomeShelf.Songs(HomeSection.REDISCOVER, shelves.rediscover))
        }
        if (downloadedOnly) {
            if (catalog.albums.isNotEmpty()) {
                add(HomeShelf.Tiles(HomeSection.ALBUMS, catalog.albums.values.map(Track::albumTile)))
            }
            if (catalog.artists.isNotEmpty()) {
                add(HomeShelf.Tiles(HomeSection.ARTISTS, catalog.artists.values.map(Track::artistTile)))
            }
        }
    }
}

private fun Track.albumTile() = HomeTile(HomeKind.ALBUM, albumId, "album:$albumId", album, owner, albumId)

private fun Track.artistTile() = HomeTile(HomeKind.ARTIST, artistId, "artist:$artistId", owner, null, albumId)

private val Track.owner get() = albumArtist.ifBlank { artist }

private fun List<Track>.sizes(key: (Track) -> String): Map<String, Int> =
    asSequence().map(key).filter(String::isNotBlank).groupingBy { it }.eachCount()

private fun List<Track>.representatives(key: (Track) -> String): Map<String, Track> = buildMap {
    for (song in this@representatives) {
        val id = key(song)
        val current = get(id)
        if (id.isNotBlank() && (current == null || (!current.cover && song.cover))) put(id, song)
    }
}

private fun PlaylistPreview.tile(downloadedOnly: Boolean, artwork: Map<String, String>) = HomeTile(
    HomeKind.PLAYLIST, localId, "playlist:$localId", name, null,
    if (downloadedOnly) downloadedAlbumId else albumId,
    playlistCoverCandidates = artworkTrackIds?.split(',').orEmpty().mapNotNull(artwork::get),
)
