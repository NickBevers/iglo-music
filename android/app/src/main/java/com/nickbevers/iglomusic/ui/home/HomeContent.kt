package com.nickbevers.iglomusic.ui.home

import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.PlaylistPreview
import com.nickbevers.iglomusic.offline.history.HistoryContext
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackTrack
import java.time.LocalDate

internal enum class HomeKind { ALBUM, PLAYLIST, ARTIST, SONG }

internal enum class HomeSection(val contextId: String) {
    QUICK_PICKS("quick-picks"),
    JUMP_BACK_IN("jump-back-in"),
    MOST_PLAYED("most-played"),
    PLAYLISTS("your-playlists"),
    RECENTLY_ADDED("recently-added"),
    REDISCOVER("rediscover"),
    DOWNLOADED("downloaded");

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

internal class HomeCatalog(tracks: List<Track>) {
    val songs = tracks.map(PlaybackTrack::from)
    val byId = songs.associateBy { it.id }
    val albums = tracks.representatives(Track::albumId)
    val artists = tracks.representatives(Track::artistId)
    // The library reports album art when any track on that album has a cover.
    val playlistArtwork = tracks.asSequence()
        .filter { it.albumId.isNotBlank() && (it.cover || albums[it.albumId]?.cover == true) }
        .associate { it.id to it.albumId }
    val recentlyAdded = RecentlyAdded(tracks)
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
    val downloaded = catalog.byId.keys.takeIf { downloadedOnly }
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
                if (downloadedOnly && track == null) return null
                HomeTile(HomeKind.ALBUM, id, "album:$id", track?.album ?: last.album, track?.owner ?: last.artist, id)
            }
            PlayContextKind.PLAYLIST -> playlistsById[id]?.tile(downloadedOnly, artwork)
            PlayContextKind.ARTIST -> {
                val track = catalog.artists[id]
                if (downloadedOnly && track == null) return null
                HomeTile(
                    HomeKind.ARTIST, id, "artist:$id", track?.owner ?: last.artist,
                    null, track?.albumId ?: last.albumId,
                )
            }
            PlayContextKind.SONGS -> null
        }
    }
    val shelves = history.homeShelves(catalog.songs, today, catalog.byId.keys) { contextTile(it) != null }
    return buildList {
        if (shelves.recent.isNotEmpty()) add(HomeShelf.Songs(HomeSection.QUICK_PICKS, shelves.recent.mapNotNull { catalog.byId[it.trackId] }))
        val contexts = shelves.contexts.mapNotNull(::contextTile).distinctBy { it.key }
        if (shelves.mostPlayed.isNotEmpty()) add(HomeShelf.Songs(HomeSection.MOST_PLAYED, shelves.mostPlayed.mapNotNull(catalog.byId::get)))
        if (contexts.isNotEmpty()) add(HomeShelf.Tiles(HomeSection.JUMP_BACK_IN, contexts))
        if (visiblePlaylists.isNotEmpty()) {
            add(HomeShelf.Tiles(HomeSection.PLAYLISTS, visiblePlaylists.map { it.tile(downloadedOnly, artwork) }))
        }
        val added = recentlyAdded.tiles(downloaded, catalog.albums)
        if (added.isNotEmpty()) add(HomeShelf.Tiles(HomeSection.RECENTLY_ADDED, added))
        if (shelves.rediscover.isNotEmpty()) add(HomeShelf.Songs(HomeSection.REDISCOVER, shelves.rediscover))
        // Offline, the shelves above only show downloads that the history points at. Without
        // history, Home would look empty while songs are on the phone, so list those instead.
        if (isEmpty() && downloadedOnly && catalog.songs.isNotEmpty()) {
            add(HomeShelf.Songs(HomeSection.DOWNLOADED, catalog.songs))
        }
    }
}

private val Track.owner get() = albumArtist.ifBlank { artist }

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
