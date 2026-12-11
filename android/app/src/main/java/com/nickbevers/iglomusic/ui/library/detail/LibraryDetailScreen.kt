package com.nickbevers.iglomusic.ui.library.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.albums
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.library.emptyMessage
import com.nickbevers.iglomusic.ui.library.tracklist.trackList
import com.nickbevers.iglomusic.ui.loadpanel.LoadPanel
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun LibraryDetailScreen(
    kind: DetailKind,
    id: String,
    source: LibrarySource?,
    covers: CoverLoader,
    onConnect: () -> Unit,
    onAlbum: (String) -> Unit,
) {
    val model = viewModel { LibraryDetailViewModel(kind) }
    LaunchedEffect(model, source, id) { model.detail.show(source, id) }
    val state by model.detail.state.collectAsStateWithLifecycle()
    LoadPanel(state, onConnect, model.detail::retry) { loaded ->
        AlbumGrid {
            when (val page = loaded.data) {
                is LibraryDetail.Albums -> {
                    fullWidth("detail-heading") {
                        ScreenHeading(page.title, Modifier.padding(bottom = IgloSpacing.lg))
                    }
                    if (page.albums.isEmpty()) emptyMessage(R.string.library_no_albums)
                    albums(page.albums, loaded.client, covers, onAlbum)
                }
                is LibraryDetail.AlbumPage -> {
                    fullWidth("album-heading") { AlbumHeader(page.album, loaded.client, covers) }
                    trackList(page.album.trackList)
                }
                is LibraryDetail.PlaylistPage -> {
                    val playlist = page.playlist
                    fullWidth("playlist-heading") {
                        ScreenHeading(playlist.name, Modifier.padding(bottom = IgloSpacing.md))
                    }
                    if (playlist.missing > 0) {
                        fullWidth("playlist-missing") {
                            Text(
                                pluralStringResource(R.plurals.library_missing_tracks, playlist.missing, playlist.missing),
                                Modifier.padding(bottom = IgloSpacing.md),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    trackList(playlist.tracks)
                }
            }
        }
    }
}

@Composable
private fun AlbumHeader(album: AlbumView, client: LibraryClient, covers: CoverLoader) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = IgloSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumCover(
            covers,
            client,
            album.id.takeIf { album.cover != null },
            stringResource(R.string.library_cover_description, album.name),
            Modifier.weight(0.42f, fill = false).widthIn(max = 180.dp).fillMaxWidth(),
        )
        Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
            ScreenHeading(album.name)
            Text(
                album.artist,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (album.year > 0) {
                Text(
                    album.year.toString(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
