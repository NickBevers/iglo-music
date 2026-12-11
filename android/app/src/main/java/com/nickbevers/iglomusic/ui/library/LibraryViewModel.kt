package com.nickbevers.iglomusic.ui.library

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.library.model.Playlist
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class LibraryCategory(@get:StringRes val label: Int) {
    ARTISTS(R.string.library_artists),
    ALBUMS(R.string.library_albums),
    GENRES(R.string.library_genres),
    PLAYLISTS(R.string.library_playlists),
}

internal class LibraryViewModel : ViewModel() {
    val artists = LibraryLoad<List<Artist>>(viewModelScope) { artists() }
    val albums = LibraryLoad<List<Album>>(viewModelScope) { albums() }
    val genres = LibraryLoad<List<Genre>>(viewModelScope) { genres() }
    val playlists = LibraryLoad<List<Playlist>>(viewModelScope) { playlists() }
    val search = LibraryLoad<SearchResult>(viewModelScope) { search(it) }

    private val currentCategory = MutableStateFlow(LibraryCategory.ALBUMS)
    val category = currentCategory.asStateFlow()
    private val currentQuery = MutableStateFlow("")
    val query = currentQuery.asStateFlow()
    private var source: LibrarySource? = null

    fun show(source: LibrarySource?) {
        if (this.source !== source) {
            this.source = source
            artists.reset()
            albums.reset()
            genres.reset()
            playlists.reset()
            search.reset()
        }
        loadSelection()
    }

    fun select(category: LibraryCategory) {
        currentCategory.value = category
        setQuery("")
    }

    fun setQuery(query: String) {
        val previous = currentQuery.value.trim()
        currentQuery.value = query
        if (query.isBlank() && previous.isNotEmpty()) search.reset()
        loadSelection()
    }

    private fun loadSelection() {
        val query = currentQuery.value.trim()
        if (query.isNotEmpty()) {
            search.show(source, query, debounceMs = 300)
        } else {
            when (currentCategory.value) {
                LibraryCategory.ARTISTS -> artists.show(source)
                LibraryCategory.ALBUMS -> albums.show(source)
                LibraryCategory.GENRES -> genres.show(source)
                LibraryCategory.PLAYLISTS -> playlists.show(source)
            }
        }
    }
}
