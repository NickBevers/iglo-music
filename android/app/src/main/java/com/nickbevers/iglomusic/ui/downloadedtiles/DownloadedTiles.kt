package com.nickbevers.iglomusic.ui.downloadedtiles

import com.nickbevers.iglomusic.offline.SongKeys
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PlaylistEntryTrack

/**
 * The albums, artists and playlists that show the download check.
 *
 * This is for display only. Menus that offer to remove a download keep using the real pins.
 *
 * A complete pin always counts. An album or artist also counts when the phone has as many of
 * its songs as the screen's catalog says it holds. [albumSizes] and [artistSizes] give those
 * counts, and [songs] say which album and artist each song belongs to. A playlist counts when
 * it has entries and every entry is a song on the phone.
 *
 * When [offlineCatalog] is true the screen only knows the songs on the phone, so the counts
 * would always match. Albums and artists then count only by their pin.
 */
internal fun downloadedTiles(
    songs: List<SongKeys>,
    albumSizes: Map<String, Int>,
    artistSizes: Map<String, Int>,
    playlistTracks: List<PlaylistEntryTrack>,
    downloadedIds: Set<String>,
    completePins: Set<Pair<PinKind, String>>,
    offlineCatalog: Boolean,
): Set<Pair<PinKind, String>> = buildSet {
    addAll(completePins)
    if (!offlineCatalog && (albumSizes.isNotEmpty() || artistSizes.isNotEmpty())) {
        val albums = HashMap<String, Int>()
        val artists = HashMap<String, Int>()
        val counted = HashSet<String>()
        for (song in songs) {
            if (song.id !in downloadedIds || !counted.add(song.id)) continue
            if (song.albumId.isNotBlank()) albums.merge(song.albumId, 1, Int::plus)
            if (song.artistId.isNotBlank()) artists.merge(song.artistId, 1, Int::plus)
        }
        addComplete(PinKind.ALBUM, albumSizes, albums)
        addComplete(PinKind.ARTIST, artistSizes, artists)
    }
    val playlists = HashMap<String, Boolean>()
    for (entry in playlistTracks) {
        val complete = !entry.unavailable && entry.trackId in downloadedIds
        playlists[entry.localId] = (playlists[entry.localId] ?: true) && complete
    }
    for ((id, complete) in playlists) {
        if (complete) add(PinKind.PLAYLIST to id)
    }
}

private fun MutableSet<Pair<PinKind, String>>.addComplete(
    kind: PinKind,
    sizes: Map<String, Int>,
    downloaded: Map<String, Int>,
) {
    for ((id, count) in downloaded) {
        val size = sizes[id] ?: continue
        if (size > 0 && count >= size) add(kind to id)
    }
}
