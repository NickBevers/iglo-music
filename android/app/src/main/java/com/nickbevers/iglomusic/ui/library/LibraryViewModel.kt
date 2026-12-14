package com.nickbevers.iglomusic.ui.library

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.LibraryError
import com.nickbevers.iglomusic.library.SongIndex
import com.nickbevers.iglomusic.library.SongSort
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.library.model.Genre
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.history.ForYouRanking
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.observeLibraryNetwork
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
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
    freshOffline: Flow<LibraryCatalog>? = offline,
    private val refreshPlaylists: suspend () -> Unit = {},
    private val history: ListeningHistory? = null,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {
    private val songs = LibraryLoad<List<Track>>(viewModelScope, offline, freshOffline = freshOffline) { tracks() }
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
    private val ranker = ForYouRanking(clock)
    private val rankingSnapshot = MutableStateFlow<ForYouRanking.Snapshot?>(null)
    val forYouRanking = rankingSnapshot.asStateFlow()
    val forYouIndex = combine(songIndex, forYouRanking) { state, ranking ->
        when (state) {
            is LibraryState.Loaded -> if (ranking == null) LibraryState.Loading else withContext(Dispatchers.Default) {
                LibraryState.Loaded(state.data.withForYou(ranking), state.client)
            }
            LibraryState.NeedsConnection -> LibraryState.NeedsConnection
            LibraryState.Loading -> LibraryState.Loading
            is LibraryState.Error -> state
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState.Loading)
    val songResults = combine(songIndex, forYouIndex, songSort) { index, ranked, sort ->
        val state = if (sort == SongSort.FOR_YOU) ranked else index
        state.mapLoaded { songs -> withContext(Dispatchers.Default) { songs.sortedTracks(sort) } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryState.Loading)

    val artists = LibraryLoad(viewModelScope, offline, freshOffline = freshOffline) {
        val entries = artists()
        val firstAlbums = if (entries.isEmpty()) emptyMap() else try {
            firstAlbumsByArtist(albums())
        } catch (_: LibraryError) {
            emptyMap()
        }
        entries.map { artist -> ArtistEntry(artist, firstAlbums[artist.id]) }
    }
    val albums = LibraryLoad<List<Album>>(viewModelScope, offline, freshOffline = freshOffline) { albums() }
    val genres = LibraryLoad(viewModelScope, offline, readOffline = { genres() }, freshOffline = freshOffline) {
        val entries = genres()
        val coverAlbums = if (entries.isEmpty()) emptyMap() else try {
            withContext(Dispatchers.Default) { coverAlbumsByGenre(albums()) }
        } catch (_: LibraryError) {
            emptyMap()
        }
        entries.map { genre -> genre.copy(coverAlbumId = coverAlbums[genre.name.lowercase()]) }
    }

    val playlists = LibraryLoad(viewModelScope, offline, offlineWithoutSource = true, freshOffline = freshOffline) {}
    private val refreshing = MutableStateFlow(false)
    val isRefreshing = refreshing.asStateFlow()
    private var refreshJob: Job? = null

    private val currentCategory = MutableStateFlow(
        preferences.getString(CATEGORY, null).let { saved ->
            LibraryCategory.entries.firstOrNull { it.name == saved } ?: LibraryCategory.SONGS
        },
    )
    val category = currentCategory.asStateFlow()
    private var source: LibrarySource? = null

    private var activeLoad: LibraryLoad<*>? = null
    private var visible = true
    private var networkChanged = false
    private var searchingForYou = false
    private var rankingJob: Job? = null
    private var rankingRefresh = 0
    private var lastRanking: Triple<LocalDate, Int, Int>? = null

    init {
        viewModelScope.observeLibraryNetwork(networks) {
            networkChanged = true
            if (!refreshing.value) revalidateNetwork()
        }
    }

    fun show(source: LibrarySource?) {
        visible = true
        updateSource(source)
        loadSelection(revalidate = true)
        watchRanking(refresh = true)
    }

    private fun updateSource(source: LibrarySource?) {
        if (this.source !== source) {
            this.source = source
            songs.reset()
            artists.reset()
            albums.reset()
            genres.reset()
            playlists.reset()
        }
    }

    fun hide() {
        visible = false
        stopRefresh()
        loadSelection()
        watchRanking()
    }

    fun select(category: LibraryCategory) {
        if (currentCategory.value == category) return
        currentCategory.value = category
        preferences.edit().putString(CATEGORY, category.name).apply()
        loadSelection()
        watchRanking(refresh = true)
    }

    fun sortSongs(sort: SongSort) {
        currentSongSort.value = sort
        if (sort != SongSort.FOR_YOU) {
            rankingSnapshot.value = null
            lastRanking = null
        }
        watchRanking(refresh = true)
    }

    fun searchForYou(visible: Boolean, source: LibrarySource? = null) {
        searchingForYou = visible
        if (visible) updateSource(source)
        loadSelection(revalidate = visible && !this.visible)
        watchRanking()
    }

    private fun watchRanking(refresh: Boolean = false) {
        val active = songSort.value == SongSort.FOR_YOU &&
            (searchingForYou || visible && category.value == LibraryCategory.SONGS)
        if (!active || refresh) {
            rankingJob?.cancel()
            rankingJob = null
        }
        if (!active || rankingJob != null) return
        if (refresh) rankingRefresh++
        rankingJob = viewModelScope.launch {
            combine(rankingDays(), history?.clears ?: flowOf(0)) { day, clears ->
                Triple(day, clears, rankingRefresh)
            }.collectLatest { key ->
                if (key == lastRanking) return@collectLatest
                val events = history?.rankingEvents().orEmpty()
                rankingSnapshot.value = withContext(Dispatchers.Default) { ranker.snapshot(events) }
                lastRanking = key
            }
        }
    }

    private fun rankingDays(): Flow<LocalDate> = flow {
        while (true) {
            val now = clock.instant().atZone(clock.zone)
            val today = now.toLocalDate()
            emit(today)
            val tomorrow = today.plusDays(1).atStartOfDay(clock.zone)
            delay(Duration.between(now, tomorrow).toMillis().coerceIn(1, 60_000))
        }
    }.distinctUntilChanged()

    fun retrySongs() = songs.retry()

    fun refreshOffline() {
        if (!refreshing.value) activeLoad?.refreshOffline()
    }

    fun refresh(): Boolean {
        val load = activeLoad ?: return false
        if (!visible || refreshing.value) return false
        refreshing.value = true
        val job = load.refresh(source, keepOnError = true, reconnect = load === playlists) {
            if (load === playlists) refreshPlaylists()
        }
        if (job == null) {
            refreshing.value = false
            return false
        }
        refreshJob = job
        job.invokeOnCompletion {
            if (refreshJob === job) {
                refreshJob = null
                refreshing.value = false
                if (networkChanged) revalidateNetwork()
            }
        }
        return true
    }

    private fun stopRefresh() {
        val job = refreshJob
        refreshJob = null
        job?.cancel()
        refreshing.value = false
    }

    private fun revalidateNetwork() {
        activeLoad?.let {
            it.revalidate(reconnect = true)
            networkChanged = false
        }
    }

    private fun selectedLoad(): LibraryLoad<*> =
        when (category.value) {
            LibraryCategory.SONGS -> songs
            LibraryCategory.ARTISTS -> artists
            LibraryCategory.ALBUMS -> albums
            LibraryCategory.GENRES -> genres
            LibraryCategory.PLAYLISTS -> playlists
        }

    private fun loadSelection(revalidate: Boolean = false) {
        val load = when {
            visible -> selectedLoad()
            searchingForYou -> songs
            else -> null
        }
        if (activeLoad !== load) {
            stopRefresh()
            activeLoad?.hide()
            activeLoad = load
        }
        val reconnect = load != null && networkChanged
        load?.show(source, revalidate = revalidate, reconnect = reconnect)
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
                    freshOffline = app.offlineRepository.freshDownloadedLibrary,
                    refreshPlaylists = app.syncScheduler::syncNow,
                    history = app.listeningHistory,
                )
            }
        }
    }
}

private inline fun <T, R> LibraryState<T>.mapLoaded(map: (T) -> R): LibraryState<R> = when (this) {
    is LibraryState.Loaded -> LibraryState.Loaded(map(data), client)
    LibraryState.NeedsConnection -> LibraryState.NeedsConnection
    LibraryState.Loading -> LibraryState.Loading
    is LibraryState.Error -> this
}


private fun coverAlbumsByGenre(albums: List<Album>): Map<String, String> = buildMap {
    for (album in albums) {
        if (album.cover.isNullOrBlank()) continue
        for (genre in album.genres) {
            putIfAbsent(genre.lowercase(), album.id)
        }
    }
}

internal data class ArtistEntry(val artist: Artist, val firstAlbum: Album?)

internal fun firstAlbumsByArtist(albums: List<Album>): Map<String, Album> = buildMap {
    for (album in albums) {
        val first = get(album.artistId)
        if (first == null || album.year > first.year) put(album.artistId, album)
    }
}
