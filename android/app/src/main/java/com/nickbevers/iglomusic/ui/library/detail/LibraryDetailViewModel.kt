package com.nickbevers.iglomusic.ui.library.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.library.model.Playlist
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad

internal enum class DetailKind(val path: String, val pinKind: PinKind? = null) {
    ARTIST("artist", PinKind.ARTIST),
    ALBUM("album", PinKind.ALBUM),
    GENRE("genre"),
    PLAYLIST("playlist", PinKind.PLAYLIST),
}

internal sealed interface LibraryDetail {
    data class Albums(val title: String, val albums: List<Album>) : LibraryDetail
    data class AlbumPage(val album: AlbumView) : LibraryDetail
    data class PlaylistPage(val playlist: Playlist) : LibraryDetail
}

internal class LibraryDetailViewModel(kind: DetailKind) : ViewModel() {
    val artistSongs = LibraryLoad<List<Track>>(viewModelScope) { artistTracks(it) }
    val detail = LibraryLoad<LibraryDetail>(viewModelScope) { id ->
        when (kind) {
            DetailKind.ARTIST -> artist(id).let { LibraryDetail.Albums(it.name, it.albumList) }
            DetailKind.ALBUM -> LibraryDetail.AlbumPage(album(id))
            DetailKind.GENRE -> genre(id).let { LibraryDetail.Albums(it.name, it.albumList) }
            DetailKind.PLAYLIST -> LibraryDetail.PlaylistPage(playlist(id))
        }
    }
}
