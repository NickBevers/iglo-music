package com.nickbevers.iglomusic.ui.library

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridScope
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.library.model.Artist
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
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.library.browsechips.BrowseChips
import com.nickbevers.iglomusic.ui.library.browserow.BrowseRow
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.offlinenotice.OfflineLibraryNotice
import com.nickbevers.iglomusic.ui.library.searchfield.LibrarySearchField
import com.nickbevers.iglomusic.ui.library.songcontrols.SongControls
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.loadpanel.LoadStatus
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.playlists.playlistbrowse.playlistBrowse
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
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
    LaunchedEffect(category, playlists) {
        if (category == LibraryCategory.PLAYLISTS) playlists.syncIfEmpty()
    }
    val query = model.query
    val categoryScroll = LibraryCategory.entries.map { entry ->
        key(entry.name) { rememberLazyGridState() }
    }
    val searchQuery = query.text.trim()
    val searchingLibrary = category.usesLibrarySearch(searchQuery)
    val resultsScroll = if (searchingLibrary) {
        key(searchQuery) { rememberLazyGridState() }
    } else {
        categoryScroll[category.ordinal]
    }
    val openAlbum: (String) -> Unit = { onDetail(DetailKind.ALBUM, it) }

    val results = if (searchingLibrary) {
        val search by model.search.state.collectAsStateWithLifecycle()
        val tracks = (search as? LibraryState.Loaded)?.data?.tracks.orEmpty()
        val playback = rememberPlaybackList(
            playbackController, remember(tracks) { tracks.map(PlaybackTrack::from) }, onQueueAdd,
            PlayContext(PlayContextKind.SONGS),
        )
        search.gridContent(onConnect, model.search::retry) { loaded ->
            val (artists, albums, tracks) = loaded.data
            if (artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()) {
                emptyMessage(R.string.library_no_matches)
            }
            if (artists.isNotEmpty()) {
                sectionHeading("search-artists", R.string.library_artists)
                artistRows(artists, onDetail)
            }
            if (albums.isNotEmpty()) {
                sectionHeading("search-albums", R.string.library_albums)
                albums(albums, loaded.client, covers, downloads.repository.takeIf { loaded.offline }, openAlbum)
            }
            if (tracks.isNotEmpty()) {
                sectionHeading("search-tracks", R.string.library_tracks)
                trackList(
                    playback, downloads, trackDownloads, playlists::add, numbered = false, showAlbum = true,
                    allowDownload = !loaded.offline, localCovers = covers.takeIf { loaded.offline },
                )
            }
        }
    } else {
        when (category) {
            LibraryCategory.SONGS -> {
                val songs by model.songResults.collectAsStateWithLifecycle()
                val sort by model.songSort.collectAsStateWithLifecycle()
                val scroll = categoryScroll[category.ordinal]
                val tracks = (songs as? LibraryState.Loaded)?.data.orEmpty()
                val playback = rememberPlaybackList(
                    playbackController, remember(tracks) { tracks.map(PlaybackTrack::from) }, onQueueAdd,
                    PlayContext(PlayContextKind.SONGS),
                )
                songs.gridContent(onConnect, model::retrySongs) { loaded ->
                    fullWidth("song-controls") {
                        SongControls(sort, onSort = {
                            if (it != sort) scroll.requestScrollToItem(0)
                            model.sortSongs(it)
                        })
                    }
                    if (loaded.data.isEmpty() && searchQuery.isNotEmpty()) {
                        emptyMessage(R.string.library_no_matches)
                    } else {
                        trackList(
                            playback, downloads, trackDownloads, playlists::add,
                            numbered = false, showAlbum = true, uniqueIds = true,
                            allowDownload = !loaded.offline, localCovers = covers.takeIf { loaded.offline },
                        )
                    }
                }
            }
            LibraryCategory.ARTISTS -> model.artists.gridContent(onConnect) {
                if (it.data.isEmpty()) emptyMessage(R.string.library_no_artists)
                artistRows(it.data, onDetail)
            }
            LibraryCategory.ALBUMS -> model.albums.gridContent(onConnect) { loaded ->
                if (loaded.data.isEmpty()) emptyMessage(R.string.library_no_albums)
                albums(loaded.data, loaded.client, covers, downloads.repository.takeIf { loaded.offline }, openAlbum)
            }
            LibraryCategory.GENRES -> model.genres.gridContent(onConnect) {
                if (it.data.isEmpty()) emptyMessage(R.string.library_no_genres)
                fullWidthItems(it.data, key = { genre -> "genre:${genre.id}" }) { genre ->
                    val name = genre.name.ifBlank { stringResource(R.string.offline_library_unknown_genre) }
                    BrowseRow(name, genre.tracks, genre.albums) {
                        onDetail(DetailKind.GENRE, genre.id)
                    }
                }
            }
            LibraryCategory.PLAYLISTS -> {
                val summaries by playlists.summaries.collectAsStateWithLifecycle(emptyList())
                LibraryGridContent {
                    playlistBrowse(summaries, playlists) { onDetail(DetailKind.PLAYLIST, it) }
                }
            }
        }
    }

    LaunchedEffect(scrollToTop, resultsScroll) {
        scrollToTop.collect { resultsScroll.requestScrollToItem(0) }
    }
    AlbumGrid(Modifier.imePadding(), state = resultsScroll) {
        fullWidth("library-heading") {
            ScreenHeading(stringResource(R.string.library_tab))
        }
        results.notice?.let { notice ->
            fullWidth("offline-notice") { OfflineLibraryNotice(notice.message, notice.retry) }
        }
        if (source != null && category != LibraryCategory.PLAYLISTS) {
            fullWidth("library-search") {
                LibrarySearchField(query, category == LibraryCategory.SONGS, model::updateQuery)
            }
        }
        fullWidth("library-categories") { BrowseChips(category, model::select) }
        results.items(this)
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

private fun LazyGridScope.artistRows(artists: List<Artist>, onDetail: (DetailKind, String) -> Unit) {
    fullWidthItems(artists, key = { "artist:${it.id}" }) { artist ->
        BrowseRow(artist.name, artist.tracks, artist.albums) { onDetail(DetailKind.ARTIST, artist.id) }
    }
}

private fun LazyGridScope.sectionHeading(key: String, title: Int) {
    fullWidth(key) {
        ScreenHeading(
            stringResource(title),
            Modifier.padding(top = IgloSpacing.sm, bottom = IgloSpacing.sm),
            section = true,
        )
    }
}

internal fun LazyGridScope.emptyMessage(message: Int) {
    fullWidth("empty-message") {
        Text(stringResource(message), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
