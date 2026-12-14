package com.nickbevers.iglomusic.library

import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.history.ForYouRanking
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

internal enum class SongSort { FOR_YOU, TITLE, ARTIST, ALBUM }

internal class SongIndex private constructor(
    private val tracks: List<Track>,
    private val locale: Locale,
    private val sorted: Map<SongSort, List<Song>>,
) {
    constructor(tracks: List<Track>, locale: Locale = Locale.getDefault()) : this(tracks, locale, index(tracks, locale))

    fun update(tracks: List<Track>): SongIndex =
        if (this.tracks == tracks) this else SongIndex(tracks, locale)

    fun withForYou(ranking: ForYouRanking.Snapshot): SongIndex {
        val songs = sorted.getValue(SongSort.TITLE).associateBy { it.track.id }
        val ranked = ranking.rank(songs.keys.toList()).map(songs::getValue)
        return SongIndex(tracks, locale, sorted + (SongSort.FOR_YOU to ranked))
    }

    fun sortedTracks(sort: SongSort): List<Track> = sorted.getValue(sort).map { it.track }

    fun filter(sort: SongSort, query: String, limit: Int = Int.MAX_VALUE): List<Track> {
        val words = query.foldForSearch().trim().split(whitespace).filter(String::isNotEmpty)
        return sorted.getValue(sort).asSequence()
            .filter { song ->
                words.all { it in song.title || it in song.artist || it in song.album }
            }
            .take(limit)
            .map { it.track }
            .toList()
    }
}

private class Song(val track: Track) {
    val title = track.title.foldForSearch()
    val artist = track.artist.foldForSearch()
    val album = track.album.foldForSearch()
}

private fun index(tracks: List<Track>, locale: Locale): Map<SongSort, List<Song>> {
    val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
    val byArtist = compareBy<Song, String>(collator) { it.track.artist }
    val byAlbum = compareBy<Song, String>(collator) { it.track.album }
    val byTitle = compareBy<Song, String>(collator) { it.track.title }
        .then(byArtist).then(byAlbum).thenBy { it.track.id }
    val songs = tracks.distinctBy { it.id }.map(::Song)
    return mapOf(
        SongSort.TITLE to songs.sortedWith(byTitle),
        SongSort.ARTIST to songs.sortedWith(byArtist.then(byTitle)),
        SongSort.ALBUM to songs.sortedWith(byAlbum.then(byTitle)),
    )
}

private val marks = Regex("\\p{M}+")
private val whitespace = Regex("\\s+")

internal fun String.foldForSearch(): String =
    Normalizer.normalize(lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(marks, "")
