package com.nickbevers.iglomusic.ui.search

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.playback.PlayContext
import com.nickbevers.iglomusic.playback.PlayContextKind
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.library.trackrow.trackCover
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.albumgrid.emptyMessage
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloadedtiles.rememberDownloadedTiles
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.library.browserow.BrowseRow
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.loadpanel.LoadStatus
import com.nickbevers.iglomusic.ui.playback.QueueAddResult
import com.nickbevers.iglomusic.ui.playback.rememberPlaybackList
import com.nickbevers.iglomusic.ui.playlists.PlaylistViewModel
import com.nickbevers.iglomusic.ui.search.recentsearches.recentSearches
import com.nickbevers.iglomusic.ui.search.searchbar.SearchBar
import com.nickbevers.iglomusic.ui.search.searchempty.SearchEmpty
import com.nickbevers.iglomusic.ui.search.searchsection.SearchSection
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun SearchScreen(
    model: SearchViewModel,
    source: LibrarySource?,
    covers: CoverLoader,
    downloads: DownloadsViewModel,
    controller: PlaybackController,
    onQueueAdd: (QueueAddResult) -> Unit,
    playlists: PlaylistViewModel,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onDetail: (DetailKind, String) -> Unit,
) {
    LifecycleResumeEffect(model, source) {
        model.show(source)
        onPauseOrDispose { model.hide() }
    }
    val query by model.query.collectAsStateWithLifecycle()
    val expandedGroup by model.expanded.collectAsStateWithLifecycle()
    val expandedQuery by model.expandedQuery.collectAsStateWithLifecycle()
    val firstOpen by model.firstOpen.collectAsStateWithLifecycle()
    val recents by model.recents.collectAsStateWithLifecycle()
    val result by model.results.collectAsStateWithLifecycle()
    val summaries by playlists.summaries.collectAsStateWithLifecycle(emptyList())
    val trackDownloads by downloads.trackDownloads.collectAsStateWithLifecycle()
    val completePins by downloads.repository.completePins.collectAsStateWithLifecycle(emptySet())
    val loaded = result as? LibraryState.Loaded
    val matches = loaded?.data
    val online = loaded?.offline == false
    LaunchedEffect(online, playlists) {
        if (online) playlists.syncIfEmpty()
    }
    val groups = remember(matches, summaries, source) {
        matches?.let { SearchGroups(it.result, if (source == null) emptyList() else summaries, it.query) }
    }
    val albumSizes = remember(groups) { groups?.albums.orEmpty().associate { it.id to it.tracks } }
    val artistSizes = remember(groups) { groups?.artists.orEmpty().associate { it.id to it.tracks } }
    val downloadedTiles = rememberDownloadedTiles(
        downloads.repository, trackDownloads?.downloadedIds.orEmpty(), completePins, loaded?.offline != false,
        albumSizes, artistSizes,
    )
    val tracks = groups?.songs.orEmpty()
    val playback = rememberPlaybackList(
        controller, remember(tracks) { tracks.map(PlaybackTrack::from) }, onQueueAdd,
        PlayContext(PlayContextKind.SONGS),
    )
    val expanded = expandedGroup?.takeIf { expandedQuery == matches?.query && it in groups?.visible.orEmpty() }
    BackHandler(enabled = expanded != null, onBack = model::collapseGroup)
    val focus = LocalFocusManager.current
    fun finishQuery() {
        model.saveQuery()
        focus.clearFocus()
    }
    fun open(kind: DetailKind, id: String) {
        finishQuery()
        onDetail(kind, id)
    }

    Column(Modifier.fillMaxSize()) {
        SearchBar(
            query,
            firstOpen = firstOpen,
            onOpened = model::opened,
            onQueryChange = model::updateQuery,
            onSubmit = ::finishQuery,
            onBack = {
                if (expanded == null) onBack() else model.collapseGroup()
            },
        )
        key(matches?.query, expanded) {
            AlbumGrid {
                if (query.isNotBlank()) {
                    fullWidth("search-results-heading") {
                        Text(
                            stringResource(R.string.search_results_for, matches?.query ?: query.trim()),
                            Modifier.semantics { heading() }.padding(bottom = IgloSpacing.xs),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    }
                }
                when {
                    query.isBlank() -> {
                        if (recents.isEmpty()) {
                            fullWidth("search-empty") { SearchEmpty() }
                        } else {
                            recentSearches(recents, model::clearRecents) {
                                model.updateQuery(it)
                                finishQuery()
                            }
                        }
                    }
                    loaded == null || groups == null -> fullWidth("search-status") {
                        LoadStatus(result, onConnect, model::retry, announceLoading = false)
                    }
                    else -> {
                        val visible = expanded?.let(::listOf) ?: groups.visible
                        if (visible.isEmpty()) emptyMessage(R.string.search_no_results)
                        if (loaded.notice != null) {
                            fullWidth("search-offline") {
                                Text(
                                    stringResource(if (source == null) R.string.search_no_library else R.string.search_downloaded_only),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        val limit = if (expanded == null) SEARCH_PREVIEW_SIZE else Int.MAX_VALUE
                        visible.forEach { group ->
                            val seeAll = if (expanded == null) {
                                {
                                    finishQuery()
                                    model.expandGroup(group)
                                }
                            } else null
                            fullWidth("search-heading:${group.name}") {
                                SearchSection(stringResource(group.label), seeAll)
                            }
                            when (group) {
                                SearchGroup.SONGS -> trackList(
                                    playback, downloads, trackDownloads, playlists::add, covers, loaded.client,
                                    numbered = false, showAlbum = true, allowDownload = !loaded.offline,
                                    limit = limit, onPlay = ::finishQuery, onDetail = ::open,
                                )
                                SearchGroup.ALBUMS -> fullWidthItems(groups.albums.take(limit), key = { "album:${it.id}" }) {
                                    BrowseRow(
                                        it.name, it.tracks, subtitle = it.artist,
                                        leading = trackCover(covers, loaded.client, it.id, downloads.repository),
                                        phone = it.id.isPhoneId(), downloaded = (PinKind.ALBUM to it.id) in downloadedTiles,
                                    ) { open(DetailKind.ALBUM, it.id) }
                                }
                                SearchGroup.ARTISTS -> fullWidthItems(groups.artists.take(limit), key = { "artist:${it.id}" }) {
                                    BrowseRow(
                                        it.name, it.tracks, it.albums, phone = it.id.isPhoneId(), downloaded = (PinKind.ARTIST to it.id) in downloadedTiles,
                                    ) { open(DetailKind.ARTIST, it.id) }
                                }
                                SearchGroup.PLAYLISTS -> fullWidthItems(
                                    groups.playlists.take(limit), key = { "playlist:${it.playlist.localId}" },
                                ) {
                                    val playlist = it.playlist
                                    BrowseRow(
                                        playlist.name, it.trackCount,
                                        downloaded = (PinKind.PLAYLIST to playlist.localId) in downloadedTiles,
                                    ) { open(DetailKind.PLAYLIST, playlist.localId) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
