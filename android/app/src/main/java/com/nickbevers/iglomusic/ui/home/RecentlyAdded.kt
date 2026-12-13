package com.nickbevers.iglomusic.ui.home

import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.playback.PlaybackTrack
import java.time.Duration
import java.time.Instant

internal class RecentlyAdded(tracks: List<Track>) {
    private data class Entry(val newest: Instant, val track: Track, val album: Boolean = false)

    private val entries = buildList {
        val dated = tracks.filter { it.added != null }
            .sortedWith(compareByDescending<Track> { it.added }.thenBy { it.id })
        for ((albumId, songs) in dated.groupBy { it.albumId }) {
            if (albumId.isBlank()) {
                songs.forEach { add(Entry(checkNotNull(it.added), it)) }
                continue
            }
            var start = 0
            while (start < songs.size) {
                val newest = checkNotNull(songs[start].added)
                var end = start + 1
                while (end < songs.size) {
                    val previous = checkNotNull(songs[end - 1].added)
                    val added = checkNotNull(songs[end].added)
                    if (Duration.between(added, previous) > Duration.ofHours(24)) break
                    end++
                }
                if (end - start >= 3) {
                    add(Entry(newest, songs[start], album = true))
                    start = end
                } else {
                    add(Entry(newest, songs[start]))
                    start++
                }
            }
        }
    }.sortedWith(compareByDescending<Entry> { it.newest }.thenBy { it.track.id })

    fun tiles(downloaded: Set<String>? = null, downloadedAlbums: Map<String, Track> = emptyMap()): List<HomeTile> =
        entries.asSequence().mapNotNull { entry ->
            val song = entry.track
            if (entry.album) {
                val cover = if (downloaded == null) song else downloadedAlbums[song.albumId] ?: return@mapNotNull null
                HomeTile(
                    HomeKind.ALBUM, song.albumId, "added:${song.albumId}:${entry.newest}",
                    song.album, song.albumArtist.ifBlank { song.artist }, cover.albumId,
                )
            } else {
                if (downloaded != null && song.id !in downloaded) return@mapNotNull null
                HomeTile(HomeKind.SONG, song.id, "added:${song.id}", song.title, song.artist, song.albumId, PlaybackTrack.from(song))
            }
        }.take(16).toList()
}
