package com.nickbevers.iglomusic.ui.search

import androidx.annotation.StringRes
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.foldForSearch
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.offline.db.PlaylistSummary

internal const val SEARCH_PREVIEW_SIZE = 3

private val searchSpaces = Regex("[\\s\\p{Z}]+")

internal fun String.normalizedSearch() = foldForSearch().trim().replace(searchSpaces, " ")

internal enum class SearchGroup(@get:StringRes val label: Int) {
    SONGS(R.string.library_songs),
    ALBUMS(R.string.library_albums),
    ARTISTS(R.string.library_artists),
    PLAYLISTS(R.string.library_playlists),
}

internal class SearchGroups(
    result: SearchResult,
    summaries: List<PlaylistSummary>,
    query: String,
) {
    val songs = result.tracks
    val albums = result.albums
    val artists = result.artists
    val playlists = query.normalizedSearch().split(' ').let { words ->
        summaries.filter {
            val name = it.playlist.name.normalizedSearch()
            !it.playlist.deleted && words.all { word -> word in name }
        }
    }

    val visible = buildList {
        if (songs.isNotEmpty()) add(SearchGroup.SONGS)
        if (albums.isNotEmpty()) add(SearchGroup.ALBUMS)
        if (artists.isNotEmpty()) add(SearchGroup.ARTISTS)
        if (playlists.isNotEmpty()) add(SearchGroup.PLAYLISTS)
    }
}
