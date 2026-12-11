package com.nickbevers.iglomusic.ui.library

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.library.model.Playlist
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

internal enum class LibraryCategory(@get:StringRes val label: Int) {
    SONGS(R.string.library_songs),
    ARTISTS(R.string.library_artists),
    ALBUMS(R.string.library_albums),
    GENRES(R.string.library_genres),
    PLAYLISTS(R.string.library_playlists),
}

internal class LibraryViewModel(private val preferences: SharedPreferences) : ViewModel() {
    private val songs = LibraryLoad<SongIndex>(viewModelScope) {
        val tracks = tracks()
        withContext(Dispatchers.Default) { SongIndex(tracks) }
    }
    private val currentSongSort = MutableStateFlow(SongSort.TITLE)
    val songSort = currentSongSort.asStateFlow()
    private val songQuery = MutableStateFlow("")
    val songResults = combine(songs.state, songSort, songQuery) { state, sort, query ->
        when (state) {
            is LibraryState.Loaded -> withContext(Dispatchers.Default) {
                LibraryState.Loaded(state.data.filter(sort, query), state.client)
            }
            LibraryState.NeedsConnection -> LibraryState.NeedsConnection
            LibraryState.Loading -> LibraryState.Loading
            is LibraryState.Error -> state
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState.Loading)

    val artists = LibraryLoad<List<Artist>>(viewModelScope) { artists() }
    val albums = LibraryLoad<List<Album>>(viewModelScope) { albums() }
    val genres = LibraryLoad<List<Genre>>(viewModelScope) { genres() }
    val playlists = LibraryLoad<List<Playlist>>(viewModelScope) { playlists() }
    val search = LibraryLoad<SearchResult>(viewModelScope) { search(it) }

    private val currentCategory = MutableStateFlow(
        preferences.getString(CATEGORY, null).let { saved ->
            LibraryCategory.entries.firstOrNull { it.name == saved } ?: LibraryCategory.SONGS
        },
    )
    val category = currentCategory.asStateFlow()
    var query by mutableStateOf(TextFieldValue())
        private set
    private var source: LibrarySource? = null

    fun show(source: LibrarySource?) {
        if (this.source !== source) {
            this.source = source
            songs.reset()
            artists.reset()
            albums.reset()
            genres.reset()
            playlists.reset()
            search.reset()
        }
        loadSelection()
    }

    fun select(category: LibraryCategory) {
        if (currentCategory.value == category) return
        currentCategory.value = category
        preferences.edit().putString(CATEGORY, category.name).apply()
        loadSelection()
    }

    fun sortSongs(sort: SongSort) {
        currentSongSort.value = sort
    }

    fun retrySongs() = songs.retry()

    fun updateQuery(value: TextFieldValue) {
        val previous = query.text.trim()
        query = if (value.text.length <= 200) value else value.copy(text = value.text.take(200))
        if (query.text.trim() != previous) loadSelection()
    }

    private fun loadSelection() {
        val category = currentCategory.value
        val text = query.text.trim()
        if (category.usesLibrarySearch(text)) {
            search.show(source, text, debounceMs = 300)
            return
        }

        search.reset()
        when (category) {
            LibraryCategory.SONGS -> {
                songQuery.value = text
                songs.show(source)
            }
            LibraryCategory.ARTISTS -> artists.show(source)
            LibraryCategory.ALBUMS -> albums.show(source)
            LibraryCategory.GENRES -> genres.show(source)
            LibraryCategory.PLAYLISTS -> playlists.show(source)
        }
    }

    companion object {
        private const val CATEGORY = "category"

        val Factory = viewModelFactory {
            initializer {
                val context = checkNotNull(this[APPLICATION_KEY])
                LibraryViewModel(context.getSharedPreferences("library_browse", Context.MODE_PRIVATE))
            }
        }
    }
}

internal fun LibraryCategory.usesLibrarySearch(query: String): Boolean =
    this != LibraryCategory.SONGS && query.isNotBlank()
