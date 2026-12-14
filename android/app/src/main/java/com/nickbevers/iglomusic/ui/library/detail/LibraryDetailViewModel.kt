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
    val groupSongs = LibraryLoad<List<Track>>(viewModelScope) { groupTracks(it) }
    val detail = LibraryLoad(
        viewModelScope, offline,
        readOffline = { id ->
            when (val page = page(id)) {
                is LibraryDetail.Albums -> page.copy(localTracks = groupTracks(id))
                else -> page
            }
        },
    ) { page(it) }
    private var groupJob: Job? = null
    private var groupId: String? = null
    private var groupSource: LibrarySource? = null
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
        if (kind != DetailKind.ARTIST && kind != DetailKind.GENRE) return
        if (groupId != id || groupSource !== source) {
            groupId = id
            groupSource = source
            groupSongs.reset()
        }
        groupJob?.cancel()
        groupJob = viewModelScope.launch {
            var client: LibraryClient? = null
            detail.state.collect { state ->
                val updated = (state as? LibraryState.Loaded)?.takeIf { it.data != null }?.client
                if (updated != null && updated !== client) {
                    groupSongs.show(source, id, revalidate = true)
                } else if (updated == null) {
                    groupSongs.hide()
                }
                client = updated
            }
        }
    }

    fun hide() {
        visible = false
        groupJob?.cancel()
        groupJob = null
        groupSongs.hide()
        detail.hide()
    }

    private suspend fun LibraryCatalog.groupTracks(id: String): List<Track> =
        if (kind == DetailKind.ARTIST) artistTracks(id) else genreTracks(id)

    private suspend fun LibraryCatalog.page(id: String): LibraryDetail? = when (kind) {
        DetailKind.ARTIST -> artist(id)?.let { LibraryDetail.Albums(it.name, it.albumList) }
        DetailKind.ALBUM -> album(id)?.let(LibraryDetail::AlbumPage)
        DetailKind.GENRE -> findGenre(id)?.let { LibraryDetail.Albums(it.name, it.albumList) }
        DetailKind.PLAYLIST -> error("Playlists use the local detail screen.")
    }
}
