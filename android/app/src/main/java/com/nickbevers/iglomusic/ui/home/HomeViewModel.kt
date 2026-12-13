package com.nickbevers.iglomusic.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.offline.db.PlaylistPreview
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeFeed(
    val shelves: List<HomeShelf>,
    val downloaded: Boolean,
)

@OptIn(FlowPreview::class)
internal class HomeViewModel(
    private val offline: Flow<LibraryCatalog>,
    private val playlists: Flow<List<PlaylistPreview>>,
    private val historyChanges: Flow<*>,
    private val history: ListeningHistory,
    private val networks: Flow<*>,
    private val selection: MutableStateFlow<Boolean>,
) : ViewModel() {
    constructor(app: IgloMusicApplication) : this(
        app.offlineRepository.downloadedLibrary, app.playlistRepository.previews, app.historyChanges,
        app.listeningHistory, app.defaultNetwork, app.homeDownloaded,
    )

    private val library = LibraryLoad(viewModelScope, offline) {
        val songs = tracks()
        withContext(Dispatchers.Default) { HomeCatalog(songs) }
    }
    private val feed = MutableStateFlow<LibraryState<HomeFeed>>(LibraryState.Loading)
    val state = feed.asStateFlow()
    private var observing: Job? = null
    private var source: LibrarySource? = null
    private var recentlyAdded: RecentlyAdded? = null
    private var lastPlaylistArtwork = emptyMap<String, String>()
    private var networkChanged = false

    init {
        viewModelScope.launch {
            networks.drop(1).collect {
                if (observing?.isActive == true) library.revalidate(reconnect = true)
                else networkChanged = true
            }
        }
    }

    fun show(source: LibrarySource?) {
        hide()
        if (this.source !== source) {
            this.source = source
            recentlyAdded = null
            lastPlaylistArtwork = emptyMap()
            feed.value = LibraryState.Loading
        }
        library.show(source, revalidate = networkChanged, reconnect = networkChanged)
        networkChanged = false
        observing = viewModelScope.launch {
            combine(library.state, selection) { state, selected ->
                when (state) {
                    is LibraryState.Loaded -> state to useDownloaded(state.offline, selected)
                    else -> state to false
                }
            }.distinctUntilChanged().collectLatest { (state, downloaded) ->
                when (state) {
                    is LibraryState.Loaded -> {
                        if (!state.offline) {
                            recentlyAdded = state.data.recentlyAdded
                            lastPlaylistArtwork = state.data.playlistArtwork
                        }
                        val added = recentlyAdded ?: state.data.recentlyAdded
                        val artwork = if (state.offline) withContext(Dispatchers.Default) {
                            lastPlaylistArtwork.filterKeys { it in state.data.byId }
                        } else state.data.playlistArtwork
                        val catalogs = if (downloaded && !state.offline) {
                            offline.map { downloadedLibrary ->
                                withContext(Dispatchers.Default) { HomeCatalog(downloadedLibrary.tracks()) }
                            }
                        } else flowOf(state.data)
                        combine(catalogs, playlists, historyChanges.debounce(500)) { catalog, playlists, _ ->
                            catalog to playlists
                        }.collectLatest { (catalog, playlists) ->
                            val shelves = withContext(Dispatchers.Default) {
                                loadHomeShelves(
                                    catalog, added, playlists, downloaded, history, LocalDate.now(),
                                    artwork = artwork,
                                )
                            }
                            feed.value = LibraryState.Loaded(HomeFeed(shelves, downloaded), state.client)
                        }
                    }
                    LibraryState.Loading -> if (feed.value !is LibraryState.Loaded) feed.value = LibraryState.Loading
                    LibraryState.NeedsConnection -> feed.value = LibraryState.NeedsConnection
                    is LibraryState.Error -> feed.value = state
                }
            }
        }
    }

    fun selectDownloaded(downloaded: Boolean) {
        selection.value = downloaded
    }

    fun retry() = library.retry()

    fun hide() {
        observing?.cancel()
        observing = null
        library.hide()
    }
}
