package com.nickbevers.iglomusic.ui.home

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeFeed(
    val shelves: List<HomeShelf>,
    @get:StringRes val offlineNotice: Int?,
)

@OptIn(FlowPreview::class)
internal class HomeViewModel(
    offline: Flow<LibraryCatalog>,
    private val playlists: Flow<List<PlaylistPreview>>,
    private val historyChanges: Flow<*>,
    private val history: ListeningHistory,
    networks: Flow<Any?>,
) : ViewModel() {
    constructor(app: IgloMusicApplication) : this(
        app.offlineRepository.downloadedLibrary, app.playlistRepository.previews, app.historyChanges,
        app.listeningHistory, app.defaultNetwork,
    )

    private val library = LibraryLoad(viewModelScope, offline, offlineWithoutSource = true) {
        val songs = tracks()
        withContext(Dispatchers.Default) { HomeCatalog(songs) }
    }
    private val feed = MutableStateFlow<LibraryState<HomeFeed>>(LibraryState.Loading)
    val state = feed.asStateFlow()
    private var observing: Job? = null
    private var source: LibrarySource? = null
    private var recentlyAdded: RecentlyAdded? = null
    private var lastPlaylistArtwork = emptyMap<String, String>()
    private var networkAvailable = true
    private var networkChanged = false

    init {
        viewModelScope.launch {
            var observedNetwork = false
            networks.distinctUntilChanged().collect { network ->
                val available = network != null
                val changed = observedNetwork || networkAvailable != available
                observedNetwork = true
                networkAvailable = available
                if (changed) {
                    networkChanged = true
                    if (observing?.isActive == true) loadCatalog()
                }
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
        if (source == null) {
            feed.value = LibraryState.NeedsConnection
            return
        }
        loadCatalog()
        observing = viewModelScope.launch {
            library.state.collectLatest { state ->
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
                        combine(playlists, historyChanges.debounce(500)) { previews, _ -> previews }
                            .collectLatest { previews ->
                                val shelves = withContext(Dispatchers.Default) {
                                    loadHomeShelves(
                                        state.data, added, previews, state.offline, history, LocalDate.now(),
                                        artwork = artwork,
                                    )
                                }
                                val notice = R.string.offline_library_notice.takeIf { state.offline }
                                feed.value = LibraryState.Loaded(HomeFeed(shelves, notice), state.client)
                            }
                    }
                    LibraryState.Loading -> if (feed.value !is LibraryState.Loaded) feed.value = LibraryState.Loading
                    LibraryState.NeedsConnection -> feed.value = LibraryState.NeedsConnection
                    is LibraryState.Error -> feed.value = state
                }
            }
        }
    }

    private fun loadCatalog() {
        val activeSource = source.takeIf { networkAvailable }
        library.show(activeSource, revalidate = networkChanged, reconnect = networkChanged)
        networkChanged = false
    }

    fun retry() = library.retry()

    fun hide() {
        observing?.cancel()
        observing = null
        library.hide()
    }
}
