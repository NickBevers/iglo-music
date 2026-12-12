package com.nickbevers.iglomusic.ui.library.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.library.LibraryCatalog
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.observeLibraryNetwork
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

internal enum class DetailKind(val path: String, val pinKind: PinKind? = null) {
    ARTIST("artist", PinKind.ARTIST),
    ALBUM("album", PinKind.ALBUM),
    GENRE("genre"),
    PLAYLIST("playlist", PinKind.PLAYLIST),
}

internal sealed interface LibraryDetail {
    data class Albums(val title: String, val albums: List<Album>, val localTracks: List<Track>? = null) : LibraryDetail
    data class AlbumPage(val album: AlbumView) : LibraryDetail
}

internal class LibraryDetailViewModel(
    private val kind: DetailKind,
    offline: Flow<LibraryCatalog>,
    networks: Flow<Any?> = emptyFlow(),
) : ViewModel() {
    val artistSongs = LibraryLoad<List<Track>>(viewModelScope) { artistTracks(it) }
    val detail = LibraryLoad(
        viewModelScope, offline,
        readOffline = { id ->
            when (val page = page(id)) {
                is LibraryDetail.Albums -> page.copy(
                    localTracks = if (kind == DetailKind.ARTIST) artistTracks(id) else genreTracks(id),
                )
                else -> page
            }
        },
    ) { page(it) }
    private var artistJob: Job? = null
    private var artistId: String? = null
    private var artistSource: LibrarySource? = null
    private var visible = false
    private var networkChanged = false

    init {
        viewModelScope.observeLibraryNetwork(networks) {
            if (visible) detail.revalidate(reconnect = true) else networkChanged = true
        }
    }

    fun show(source: LibrarySource?, id: String) {
        visible = true
        detail.show(source, id, revalidate = true, reconnect = networkChanged)
        networkChanged = false
        if (kind != DetailKind.ARTIST) return
        if (artistId != id || artistSource !== source) {
            artistId = id
            artistSource = source
            artistSongs.reset()
        }
        artistJob?.cancel()
        artistJob = viewModelScope.launch {
            var client: LibraryClient? = null
            detail.state.collect { state ->
                val updated = (state as? LibraryState.Loaded)?.takeIf { it.data != null }?.client
                if (updated != null && updated !== client) {
                    artistSongs.show(source, id, revalidate = true)
                } else if (updated == null) {
                    artistSongs.hide()
                }
                client = updated
            }
        }
    }

    fun hide() {
        visible = false
        artistJob?.cancel()
        artistJob = null
        artistSongs.hide()
        detail.hide()
    }

    private suspend fun LibraryCatalog.page(id: String): LibraryDetail? = when (kind) {
        DetailKind.ARTIST -> artist(id)?.let { LibraryDetail.Albums(it.name, it.albumList) }
        DetailKind.ALBUM -> album(id)?.let(LibraryDetail::AlbumPage)
        DetailKind.GENRE -> findGenre(id)?.let { LibraryDetail.Albums(it.name, it.albumList) }
        DetailKind.PLAYLIST -> error("Playlists use the local detail screen.")
    }
}
