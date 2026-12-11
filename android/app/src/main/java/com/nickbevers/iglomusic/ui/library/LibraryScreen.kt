package com.nickbevers.iglomusic.ui.library

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Artist
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.albums
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.browsing.LibraryLoad
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.library.browsechips.BrowseChips
import com.nickbevers.iglomusic.ui.library.browserow.BrowseRow
import com.nickbevers.iglomusic.ui.library.detail.DetailKind
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.loadpanel.LoadStatus
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors
import kotlinx.coroutines.flow.Flow

@Composable
internal fun LibraryScreen(
    source: LibrarySource?,
    covers: CoverLoader,
    onConnect: () -> Unit,
    scrollToTop: Flow<Unit>,
    model: LibraryViewModel = viewModel(),
    onDetail: (DetailKind, String) -> Unit,
) {
    LaunchedEffect(model, source) { model.show(source) }
    val category by model.category.collectAsStateWithLifecycle()
    val query by model.query.collectAsStateWithLifecycle()
    val categoryScroll = LibraryCategory.entries.map { entry ->
        key(entry.name) { rememberLazyGridState() }
    }
    val searchQuery = query.trim()
    val searchScroll = key(searchQuery) { rememberLazyGridState() }
    val focus = LocalFocusManager.current
    val openAlbum: (String) -> Unit = { onDetail(DetailKind.ALBUM, it) }

    val results = if (searchQuery.isNotEmpty()) {
        model.search.gridContent(onConnect) { loaded ->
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
                albums(albums, loaded.client, covers, openAlbum)
            }
            if (tracks.isNotEmpty()) {
                sectionHeading("search-tracks", R.string.library_tracks)
                trackList(tracks)
            }
        }
    } else {
        when (category) {
            LibraryCategory.ARTISTS -> model.artists.gridContent(onConnect) {
                if (it.data.isEmpty()) emptyMessage(R.string.library_no_artists)
                artistRows(it.data, onDetail)
            }
            LibraryCategory.ALBUMS -> model.albums.gridContent(onConnect) {
                if (it.data.isEmpty()) emptyMessage(R.string.library_no_albums)
                albums(it.data, it.client, covers, openAlbum)
            }
            LibraryCategory.GENRES -> model.genres.gridContent(onConnect) {
                if (it.data.isEmpty()) emptyMessage(R.string.library_no_genres)
                fullWidthItems(it.data, key = { genre -> "genre:${genre.id}" }) { genre ->
                    BrowseRow(genre.name, genre.tracks, genre.albums) {
                        onDetail(DetailKind.GENRE, genre.id)
                    }
                }
            }
            LibraryCategory.PLAYLISTS -> model.playlists.gridContent(onConnect) {
                if (it.data.isEmpty()) emptyMessage(R.string.library_no_playlists)
                fullWidthItems(it.data, key = { playlist -> "playlist:${playlist.name}" }) { playlist ->
                    BrowseRow(playlist.name, playlist.count) {
                        onDetail(DetailKind.PLAYLIST, playlist.name)
                    }
                }
            }
        }
    }

    val resultsScroll = if (searchQuery.isNotEmpty()) searchScroll else categoryScroll[category.ordinal]
    val scroll = if (searchQuery.isNotEmpty() || results.loaded) resultsScroll else rememberLazyGridState()
    LaunchedEffect(scrollToTop, scroll, resultsScroll) {
        scrollToTop.collect {
            scroll.requestScrollToItem(0)
            if (scroll != resultsScroll) resultsScroll.requestScrollToItem(0)
        }
    }
    AlbumGrid(Modifier.imePadding(), state = scroll) {
        fullWidth("library-heading") {
            ScreenHeading(stringResource(R.string.library_tab))
        }
        if (source != null) {
            fullWidth("library-search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { model.setQuery(it.take(200)) },
                    modifier = Modifier.fillMaxWidth().padding(top = IgloSpacing.sm),
                    label = { Text(stringResource(R.string.library_search)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_library_search), contentDescription = null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    shape = IgloRadii.full,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = LocalIgloColors.current.card,
                        unfocusedContainerColor = LocalIgloColors.current.card,
                    ),
                )
            }
            fullWidth("library-categories") { BrowseChips(category, model::select) }
        }
        results.items(this)
    }
}

private class LibraryGridContent(
    val loaded: Boolean,
    val items: LazyGridScope.() -> Unit,
)

@Composable
private fun <T> LibraryLoad<T>.gridContent(
    onConnect: () -> Unit,
    content: LazyGridScope.(LibraryState.Loaded<T>) -> Unit,
): LibraryGridContent {
    val result by state.collectAsStateWithLifecycle()
    return when (val current = result) {
        is LibraryState.Loaded -> LibraryGridContent(loaded = true) { content(current) }
        else -> LibraryGridContent(loaded = false) {
            fullWidth("library-status") { LoadStatus(current, onConnect, ::retry) }
        }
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
