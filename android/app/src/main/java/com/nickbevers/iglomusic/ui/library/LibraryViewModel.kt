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
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.SongIndex
import com.nickbevers.iglomusic.library.SongSort
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.library.model.SearchResult
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.observeLibraryNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

internal enum class LibraryCategory(@get:StringRes val label: Int) {
    SONGS(R.string.library_songs),
    ARTISTS(R.string.library_artists),
    ALBUMS(R.string.library_albums),
    GENRES(R.string.library_genres),
    PLAYLISTS(R.string.library_playlists),
}

internal class LibraryViewModel(
    private val preferences: SharedPreferences,
    offline: Flow<LibraryCatalog>? = null,
    networks: Flow<Any?> = emptyFlow(),
) : ViewModel() {
    private val songs = LibraryLoad<List<Track>>(viewModelScope, offline) { tracks() }
    internal val songIndex = songs.state
        .runningFold<LibraryState<List<Track>>, LibraryState<SongIndex>>(LibraryState.Loading) { previous, state ->
            state.mapLoaded { tracks ->
                withContext(Dispatchers.Default) {
                    (previous as? LibraryState.Loaded)?.data?.update(tracks) ?: SongIndex(tracks)
                }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState.Loading)
    private val currentSongSort = MutableStateFlow(SongSort.TITLE)
    val songSort = currentSongSort.asStateFlow()
    private val songQuery = MutableStateFlow("")
    val songResults = combine(songIndex, songSort, songQuery) { state, sort, query ->
        state.mapLoaded { index -> withContext(Dispatchers.Default) { index.filter(sort, query) } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState.Loading)

    val artists = LibraryLoad<List<Artist>>(viewModelScope, offline) { artists() }
    val albums = LibraryLoad<List<Album>>(viewModelScope, offline) { albums() }
    val genres = LibraryLoad<List<Genre>>(viewModelScope, offline) { genres() }
    val search = LibraryLoad<SearchResult>(viewModelScope, offline) { search(it) }

    private val currentCategory = MutableStateFlow(
        preferences.getString(CATEGORY, null).let { saved ->
            LibraryCategory.entries.firstOrNull { it.name == saved } ?: LibraryCategory.SONGS
        },
    )
    val category = currentCategory.asStateFlow()
    var query by mutableStateOf(TextFieldValue())
        private set
    private var source: LibrarySource? = null

    private var activeLoad: LibraryLoad<*>? = null
    private var visible = true
    private var networkChanged = false

    init {
        viewModelScope.observeLibraryNetwork(networks) {
            networkChanged = true
            activeLoad?.let {
                it.revalidate(reconnect = true)
                networkChanged = false
            }
        }
    }

    fun show(source: LibrarySource?) {
        visible = true
        if (this.source !== source) {
            this.source = source
            songs.reset()
            artists.reset()
            albums.reset()
            genres.reset()
            search.reset()
        }
        loadSelection(revalidate = true)
    }

    fun hide() {
        visible = false
        activeLoad?.hide()
        activeLoad = null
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
        val text = query.text.trim()
        if (text == previous) return
        if (category.value == LibraryCategory.SONGS) songQuery.value = text else loadSelection()
    }

    fun refreshOffline() {
        activeLoad?.refreshOffline()
    }

    private fun selectedLoad(): LibraryLoad<*>? =
        if (category.value.usesLibrarySearch(query.text.trim())) search else when (category.value) {
            LibraryCategory.SONGS -> songs
            LibraryCategory.ARTISTS -> artists
            LibraryCategory.ALBUMS -> albums
            LibraryCategory.GENRES -> genres
            LibraryCategory.PLAYLISTS -> null
        }

    private fun loadSelection(revalidate: Boolean = false) {
        if (!visible) return
        val text = query.text.trim()
        val load = selectedLoad()
        if (activeLoad !== load) {
            activeLoad?.hide()
            activeLoad = load
        }
        if (load !== search) search.reset()
        if (load === songs) songQuery.value = text
        val reconnect = load != null && networkChanged
        if (load === search) {
            search.show(source, text, debounceMs = 300, filterOffline = true, revalidate = revalidate, reconnect = reconnect)
        } else {
            load?.show(source, revalidate = revalidate, reconnect = reconnect)
        }
        if (reconnect) networkChanged = false
    }

    companion object {
        private const val CATEGORY = "category"

        val Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as IgloMusicApplication
                LibraryViewModel(
                    app.getSharedPreferences("library_browse", Context.MODE_PRIVATE),
                    app.offlineRepository.downloadedLibrary,
                    app.defaultNetwork,
                )
            }
        }
    }
}

internal fun LibraryCategory.usesLibrarySearch(query: String): Boolean =
    this != LibraryCategory.SONGS && this != LibraryCategory.PLAYLISTS && query.isNotBlank()

private inline fun <T, R> LibraryState<T>.mapLoaded(map: (T) -> R): LibraryState<R> = when (this) {
    is LibraryState.Loaded -> LibraryState.Loaded(map(data), client)
    LibraryState.NeedsConnection -> LibraryState.NeedsConnection
    LibraryState.Loading -> LibraryState.Loading
    is LibraryState.Error -> this
}
