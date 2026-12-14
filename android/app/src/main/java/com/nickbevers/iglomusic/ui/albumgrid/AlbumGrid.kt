package com.nickbevers.iglomusic.ui.albumgrid

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloadedtitle.DownloadedTitle
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun AlbumGrid(
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    content: LazyGridScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = (maxWidth / 180.dp).toInt().coerceAtLeast(if (maxWidth < 280.dp) 1 else 2)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = state,
            contentPadding = PaddingValues(
                start = IgloSpacing.pageMargin,
                end = IgloSpacing.pageMargin,
                top = IgloSpacing.sm,
                bottom = IgloSpacing.xl,
            ),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
            content = content,
        )
    }
}

internal fun LazyGridScope.fullWidth(key: String, content: @Composable () -> Unit) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

internal fun <T> LazyGridScope.fullWidthItems(
    entries: List<T>,
    key: (T) -> String,
    content: @Composable (T) -> Unit,
) {
    items(entries, key = key, span = { GridItemSpan(maxLineSpan) }) { content(it) }
}

internal fun LazyGridScope.albums(
    albums: List<Album>,
    client: LibraryClient?,
    covers: CoverLoader,
    offline: OfflineRepository? = null,
    completePins: Set<Pair<PinKind, String>>,
    onAlbum: (String) -> Unit,
) {
    items(albums, key = { "album:${it.id}" }) { album ->
        AlbumCard(album, client, covers, offline, (PinKind.ALBUM to album.id) in completePins) { onAlbum(album.id) }
    }
}

@Composable
private fun AlbumCard(
    album: Album,
    client: LibraryClient?,
    covers: CoverLoader,
    offline: OfflineRepository?,
    downloaded: Boolean,
    onClick: () -> Unit,
) {
    val doneLabel = stringResource(R.string.download_done)
    val colors = LocalIgloColors.current
    Surface(
        onClick = onClick,
        modifier = Modifier.padding(bottom = IgloSpacing.md).semantics {
            if (downloaded) stateDescription = doneLabel
        },
        color = colors.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, colors.outline),
    ) {
        Column(
            Modifier.padding(start = IgloSpacing.sm, end = IgloSpacing.sm, top = IgloSpacing.sm, bottom = IgloSpacing.md),
            verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
        ) {
            AlbumCover(
                covers, client, album.id.takeIf { album.cover != null || offline != null }, null,
                Modifier.fillMaxWidth(), offline,
            )
            DownloadedTitle(album.name, downloaded, MaterialTheme.typography.titleMedium, maxLines = 2)
            if (album.artist.isNotBlank()) {
                Text(
                    album.artist,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
