package com.nickbevers.iglomusic.ui.library

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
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
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.browsing.LibrarySyncRefresh
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.library.browsechips.BrowseChips
import com.nickbevers.iglomusic.ui.library.artistrow.ArtistRow
import com.nickbevers.iglomusic.ui.library.genrecard.GenreCard
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.offlinenotice.OfflineLibraryNotice
import com.nickbevers.iglomusic.ui.library.songcontrols.SongControls
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.loadpanel.LoadStatus
import com.nickbevers.iglomusic.ui.addbutton.AddButton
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
                ) { onDetail(DetailKind.ARTIST, artist.id) }
            }
        }
        LibraryCategory.ALBUMS -> model.albums.gridContent(onConnect) { loaded ->
            if (loaded.data.isEmpty()) emptyMessage(R.string.library_no_albums)
            albums(
                loaded.data, loaded.client, covers, downloads.repository.takeIf { loaded.offline }, completePins, openAlbum,
            )
        }
        LibraryCategory.GENRES -> model.genres.gridContent(onConnect) {
            if (it.data.isEmpty()) emptyMessage(R.string.library_no_genres)
            items(it.data, key = { genre -> "genre:${genre.id}" }) { genre ->
                GenreCard(genre) { onDetail(DetailKind.GENRE, genre.id) }
            }
        }
        LibraryCategory.PLAYLISTS -> {
            val summaries by playlists.summaries.collectAsStateWithLifecycle(emptyList())
            LibraryGridContent {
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
    BoxWithConstraints {
        val scrollWidth = maxWidth
        AlbumGrid(state = resultsScroll, columnCount = columns, topPadding = 0.dp) {
            fullWidth("library-categories") {
                BrowseChips(
                    category, model::select, Modifier.requiredWidth(scrollWidth),
                    trailing = when (category) {
                        LibraryCategory.SONGS -> {
                            {
                                SongControls(sort, onSort = {
                                    if (it != sort) songScroll.requestScrollToItem(0)
                                    model.sortSongs(it)
                                })
                            }
                        }
                        LibraryCategory.PLAYLISTS -> {
                            { AddButton(stringResource(R.string.playlist_new), onClick = { playlists.newPlaylist() }) }
                        }
                        else -> null
                    },
                )
            }
            results.notice?.let { notice ->
                fullWidth("offline-notice") { OfflineLibraryNotice(notice.message, notice.retry) }
            }
            results.items(this)
        }
    }
}

private class LibraryGridContent(
    val notice: OfflineNotice? = null,
    val items: LazyGridScope.() -> Unit,
)

private class OfflineNotice(val message: Int, val retry: () -> Unit)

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
    is LibraryState.Loaded -> LibraryGridContent(notice = notice?.let { OfflineNotice(it, onRetry) }) {
        content(this@gridContent)
    }
    else -> LibraryGridContent {
        fullWidth("library-status") { LoadStatus(this@gridContent, onConnect, onRetry) }
    }
}

internal fun LazyGridScope.emptyMessage(message: Int) {
    fullWidth("empty-message") {
        Text(stringResource(message), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
