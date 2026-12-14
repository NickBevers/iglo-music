package com.nickbevers.iglomusic.ui.library.libraryscreen

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.albums
import com.nickbevers.iglomusic.ui.albumgrid.emptyMessage
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.LibrarySyncRefresh
import com.nickbevers.iglomusic.ui.browsing.refreshablelibrary.RefreshableLibrary
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.library.browsechips.BrowseChips
import com.nickbevers.iglomusic.ui.library.artistrow.ArtistRow
import com.nickbevers.iglomusic.ui.library.genrecard.GenreCard
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.LibraryCategory
import com.nickbevers.iglomusic.ui.library.LibraryViewModel
import com.nickbevers.iglomusic.ui.library.offlinenotice.OfflineNoticeLayout
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.loadpanel.LoadStatus
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistbrowse.playlistBrowse
import kotlinx.coroutines.flow.Flow

@Composable
internal fun LibraryScreen(
    source: LibrarySource?,
    covers: CoverLoader,
    onConnect: () -> Unit,
    scrollToTop: Flow<Unit>,
    downloads: DownloadsViewModel,
    playbackController: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    playlists: PlaylistViewModel,
    model: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory),
    onDetail: (DetailKind, String) -> Unit,
) {
    LifecycleResumeEffect(model, source) {
        model.show(source)
        onPauseOrDispose { model.hide() }
    }
    LibrarySyncRefresh(downloads, model::refreshOffline)
    val category by model.category.collectAsStateWithLifecycle()
    val isRefreshing by model.isRefreshing.collectAsStateWithLifecycle()
    val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
    val completePins by downloads.repository.completePins.collectAsStateWithLifecycle(emptySet())
    LaunchedEffect(category, playlists) {
        if (category == LibraryCategory.PLAYLISTS) playlists.syncIfEmpty()
    }
    val categoryScroll = LibraryCategory.entries.map { entry ->
        key(entry.name) { rememberLazyGridState() }
    }
    val resultsScroll = categoryScroll[category.ordinal]
    val songScroll = categoryScroll[LibraryCategory.SONGS.ordinal]
    val sort by model.songSort.collectAsStateWithLifecycle()
    var lastSort by rememberSaveable { mutableStateOf(sort.name) }
    LaunchedEffect(sort, songScroll) {
        if (lastSort != sort.name) {
            songScroll.requestScrollToItem(0)
            lastSort = sort.name
        }
    }
    val openAlbum: (String) -> Unit = { onDetail(DetailKind.ALBUM, it) }

    val results = when (category) {
        LibraryCategory.SONGS -> {
            val songs by model.songResults.collectAsStateWithLifecycle()
            val tracks = (songs as? LibraryState.Loaded)?.data.orEmpty()
            val playback = rememberPlaybackList(
                playbackController, remember(tracks) { tracks.map(PlaybackTrack::from) }, onQueueAdd,
                PlayContext(PlayContextKind.SONGS),
            )
            songs.gridContent(onConnect, model::retrySongs) { loaded ->
                trackList(
                    playback, downloads, trackDownloads, playlists::add, covers, loaded.client,
                    numbered = false, showAlbum = true, uniqueIds = true, allowDownload = !loaded.offline,
                    onDetail = onDetail,
                )
            }
        }
        LibraryCategory.ARTISTS -> model.artists.gridContent(onConnect) {
            if (it.data.isEmpty()) emptyMessage(R.string.library_no_artists)
            fullWidthItems(it.data, key = { entry -> "artist:${entry.artist.id}" }) { entry ->
                val artist = entry.artist
                val albumId = entry.firstAlbum?.takeIf { album -> it.offline || album.cover != null }?.id
                ArtistRow(
                    artist.name, artist.tracks, artist.albums, albumId, it.client, covers, downloads.repository,
                    downloaded = (PinKind.ARTIST to artist.id) in completePins,
                    showDivider = entry != it.data.last(),
                ) { onDetail(DetailKind.ARTIST, artist.id) }
            }
        }
        LibraryCategory.ALBUMS -> model.albums.gridContent(onConnect) { loaded ->
            if (loaded.data.isEmpty()) emptyMessage(R.string.library_no_albums)
            albums(
                loaded.data, loaded.client, covers, downloads.repository.takeIf { loaded.offline }, completePins, openAlbum,
            )
        }
        LibraryCategory.GENRES -> model.genres.gridContent(onConnect) { loaded ->
            if (loaded.data.isEmpty()) emptyMessage(R.string.library_no_genres)
            items(loaded.data, key = { genre -> "genre:${genre.id}" }) { genre ->
                GenreCard(genre, covers, loaded.client, downloads.repository.takeIf { loaded.offline }) {
                    onDetail(DetailKind.GENRE, genre.id)
                }
            }
        }
        LibraryCategory.PLAYLISTS -> {
            val summaries by playlists.summaries.collectAsStateWithLifecycle(emptyList())
            val connection by model.playlists.state.collectAsStateWithLifecycle()
            LibraryGridContent(offline = source != null && (connection as? LibraryState.Loaded)?.notice != null) {
                playlistBrowse(summaries, playlists, completePins) { onDetail(DetailKind.PLAYLIST, it) }
            }
        }
    }

    LaunchedEffect(scrollToTop, resultsScroll) {
        scrollToTop.collect { resultsScroll.requestScrollToItem(0) }
    }
    val columns = when (category) {
        LibraryCategory.ALBUMS, LibraryCategory.GENRES -> 3
        else -> null
    }
    val refresh: () -> Boolean = model::refresh
    OfflineNoticeLayout(results.offline, { refresh() }) {
        RefreshableLibrary(isRefreshing, refresh, enabled = source != null || category == LibraryCategory.PLAYLISTS) { refreshAction ->
            BoxWithConstraints {
                val scrollWidth = maxWidth
                AlbumGrid(
                    state = resultsScroll, columnCount = columns, topPadding = 0.dp, gridModifier = refreshAction,
                ) {
                    fullWidth("library-categories") {
                        BrowseChips(category, model::select, Modifier.requiredWidth(scrollWidth))
                    }
                    results.items(this)
                }
            }
        }
    }
}

private class LibraryGridContent(
    val offline: Boolean = false,
    val items: LazyGridScope.() -> Unit,
)

@Composable
private fun <T> LibraryLoad<T>.gridContent(
    onConnect: () -> Unit,
    content: LazyGridScope.(LibraryState.Loaded<T>) -> Unit,
): LibraryGridContent {
    val result by state.collectAsStateWithLifecycle()
    return result.gridContent(onConnect, ::retry, content)
}

private fun <T> LibraryState<T>.gridContent(
    onConnect: () -> Unit,
    onRetry: () -> Unit,
    content: LazyGridScope.(LibraryState.Loaded<T>) -> Unit,
): LibraryGridContent = when (this) {
    is LibraryState.Loaded -> LibraryGridContent(offline = notice != null) {
        content(this@gridContent)
    }
    else -> LibraryGridContent {
        fullWidth("library-status") { LoadStatus(this@gridContent, onConnect, onRetry) }
    }
}
