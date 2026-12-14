package com.nickbevers.iglomusic.ui.home

import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.playback.PlaybackTrack
import java.time.Duration
import java.time.Instant

internal class RecentlyAdded(tracks: List<Track>, knownDates: Map<String, Instant> = emptyMap()) {
    private data class Entry(val newest: Instant, val track: Track, val album: Boolean = false)

    private val entries = buildList {
        val dated = tracks.mapNotNull { track ->
            val date = knownDates[track.id] ?: track.added
            date?.let { Entry(it, track) }
        }
            .sortedWith(compareByDescending<Entry> { it.newest }.thenBy { it.track.id })
        for ((albumId, songs) in dated.groupBy { it.track.albumId }) {
            if (albumId.isBlank()) {
                addAll(songs)
                continue
            }
            var start = 0
            while (start < songs.size) {
                var end = start + 1
                while (end < songs.size) {
                    val previous = songs[end - 1].newest
                    val added = songs[end].newest
                    if (Duration.between(added, previous) > Duration.ofHours(24)) break
                    end++
                }
                if (end - start >= 3) {
                    add(songs[start].copy(album = true))
                    start = end
                } else {
                    add(songs[start])
                    start++
                }
            }
        }
    }.sortedWith(compareByDescending<Entry> { it.newest }.thenBy { it.track.id })

    fun tiles(): List<HomeTile> =
        entries.asSequence().map { entry ->
            val song = entry.track
            if (entry.album) {
                HomeTile(
                    HomeKind.ALBUM, song.albumId, "added:${song.albumId}:${entry.newest}",
                    song.album, song.albumArtist.ifBlank { song.artist }, song.albumId,
                )
            } else {
                HomeTile(HomeKind.SONG, song.id, "added:${song.id}", song.title, song.artist, song.albumId, PlaybackTrack.from(song))
            }
        }.take(16).toList()
}
