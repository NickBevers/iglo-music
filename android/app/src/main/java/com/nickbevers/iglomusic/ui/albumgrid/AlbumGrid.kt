package com.nickbevers.iglomusic.ui.albumgrid

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.Album
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.ui.albumgrid.albumcard.AlbumCard
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun AlbumGrid(
    modifier: Modifier = Modifier,
    state: LazyGridState = rememberLazyGridState(),
    columnCount: Int? = null,
    topPadding: Dp = IgloSpacing.sm,
    gridModifier: Modifier = Modifier,
    content: LazyGridScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = columnCount ?: (maxWidth / 180.dp).toInt().coerceAtLeast(if (maxWidth < 280.dp) 1 else 2)
        LazyVerticalGrid(
            modifier = gridModifier,
            columns = GridCells.Fixed(columns),
            state = state,
            contentPadding = PaddingValues(
                start = IgloSpacing.pageMargin,
                end = IgloSpacing.pageMargin,
                top = topPadding,
                bottom = IgloSpacing.sm,
            ),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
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

internal fun LazyGridScope.emptyMessage(message: Int) {
    fullWidth("empty-message") {
        Text(stringResource(message), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
