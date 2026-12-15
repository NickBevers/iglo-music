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
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class HomeFeed(
    val shelves: List<HomeShelf>,
    @get:StringRes val offlineNotice: Int?,
    val albumSizes: Map<String, Int> = emptyMap(),
    val artistSizes: Map<String, Int> = emptyMap(),
)

@OptIn(FlowPreview::class)
internal class HomeViewModel(
    offline: Flow<LibraryCatalog>,
    private val playlists: Flow<List<PlaylistPreview>>,
    private val historyChanges: Flow<*>,
    private val history: ListeningHistory,
    networks: Flow<Any?>,
    private val refreshPlaylists: suspend () -> Unit = {},
    freshOffline: Flow<LibraryCatalog> = offline,
    private val phone: StateFlow<LibraryCatalog>? = null,
) : ViewModel() {
    constructor(app: IgloMusicApplication) : this(
        app.offlineRepository.downloadedLibrary, app.playlistRepository.previews, app.historyChanges,
        app.listeningHistory, app.defaultNetwork, app.syncScheduler::syncNow, app.offlineRepository.freshDownloadedLibrary, app.phoneMusic.catalog,
    )

    @Volatile private var libraryDates = emptyMap<String, Instant>()
    private val library = LibraryLoad(
        viewModelScope, offline, phone = phone, offlineWithoutSource = true, freshOffline = freshOffline, networks = networks,
        readOffline = { HomeCatalog(tracks(), downloadedOnly = true, libraryDates = libraryDates) },
    ) {
        val songs = tracks()
        withContext(Dispatchers.Default) { HomeCatalog(songs) }
    }
    private val feed = MutableStateFlow<LibraryState<HomeFeed>>(LibraryState.Loading)
    val state = feed.asStateFlow()
    private val refreshing = MutableStateFlow(false)
    val isRefreshing = refreshing.asStateFlow()
    private val renderedCatalog = MutableStateFlow<LibraryState<HomeCatalog>?>(null)
    private var observing: Job? = null
    private var refreshJob: Job? = null
    private var source: LibrarySource? = null

    fun show(source: LibrarySource?) {
        hide()
        if (this.source !== source) {
            this.source = source
            libraryDates = emptyMap()
            feed.value = LibraryState.Loading
        }
        if (source == null && phone == null) {
            feed.value = LibraryState.NeedsConnection
            return
        }
        library.show(source)
        observing = viewModelScope.launch {
            library.state.collectLatest { state ->
                when (state) {
                    is LibraryState.Loaded -> {
                        val catalog = state.data
                        if (!state.offline) libraryDates = catalog.dates
                        var firstHistory = true
                        val updates = historyChanges.debounce {
                            if (firstHistory) {
                                firstHistory = false
                                0L
                            } else 500L
                        }
                        combine(playlists, updates) { previews, _ -> previews }
                            .collectLatest { previews ->
                                val shelves = withContext(Dispatchers.Default) {
                                    loadHomeShelves(
                                        catalog, catalog.recentlyAdded, previews, state.offline, history, LocalDate.now(),
                                    )
                                }
                                val notice = state.notice
                                val data = HomeFeed(shelves, notice, catalog.albumSizes, catalog.artistSizes)
                                feed.value = LibraryState.Loaded(data, state.client, state.checking)
                                renderedCatalog.value = state
                            }
                    }
                    LibraryState.Loading -> if (feed.value !is LibraryState.Loaded) feed.value = LibraryState.Loading
                    LibraryState.ReadingDownloads -> if (feed.value !is LibraryState.Loaded) {
                        feed.value = LibraryState.ReadingDownloads
                    }
                    LibraryState.NeedsConnection -> feed.value = LibraryState.NeedsConnection
                    is LibraryState.Error -> {
                        val previous = feed.value as? LibraryState.Loaded
                        feed.value = if (previous != null && (refreshing.value || previous.data.offlineNotice != null)) {
                            previous.copy(data = previous.data.copy(offlineNotice = R.string.offline_library_notice))
                        } else state
                        renderedCatalog.value = state
                    }
                }
            }
        }
    }

    fun refresh(): Boolean {
        val source = source ?: return false
        val current = feed.value as? LibraryState.Loaded ?: return false
        if (refreshing.value || observing?.isActive != true) return false
        refreshing.value = true
        val job = viewModelScope.launch {
            val load = library.refresh(
                source, reloadDownloads = current.data.offlineNotice != null, refreshOnline = refreshPlaylists,
            ) ?: return@launch
            load.join()
            if (!load.isCancelled) {
                combine(renderedCatalog, library.state) { rendered, latest -> rendered == latest }.first { it }
            }
        }
        refreshJob = job
        job.invokeOnCompletion {
            if (refreshJob === job) {
                refreshJob = null
                refreshing.value = false
            }
        }
        return true
    }

    fun retry() {
        val loaded = feed.value as? LibraryState.Loaded
        if (loaded?.data?.offlineNotice != null) refresh() else if (!refreshing.value) library.retry()
    }

    fun hide() {
        observing?.cancel()
        observing = null
        val job = refreshJob
        refreshJob = null
        job?.cancel()
        refreshing.value = false
        renderedCatalog.value = null
        library.hide()
    }
}
