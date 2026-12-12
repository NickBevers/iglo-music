package com.nickbevers.iglomusic.ui.home

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.albumgrid.AlbumGrid
import com.nickbevers.iglomusic.ui.albumgrid.albums
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.browsing.LibrarySource
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.loadpanel.LoadPanel
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.flow.Flow

@Composable
internal fun HomeScreen(
    source: LibrarySource?,
    covers: CoverLoader,
    onConnect: () -> Unit,
    scrollToTop: Flow<Unit>,
    onAlbum: (String) -> Unit,
    model: HomeViewModel = viewModel(),
) {
    LaunchedEffect(model, source) { model.albums.show(source) }
    val state by model.albums.state.collectAsStateWithLifecycle()
    val scroll = rememberLazyGridState()
    LaunchedEffect(scrollToTop, scroll) { scrollToTop.collect { scroll.requestScrollToItem(0) } }
    LoadPanel(state, onConnect, model.albums::retry) { loaded ->
        AlbumGrid(state = scroll) {
            fullWidth("home-heading") {
                ScreenHeading(stringResource(R.string.home_tab), Modifier.padding(bottom = IgloSpacing.lg))
            }
            if (loaded.data.isEmpty()) {
                fullWidth("empty-albums") {
                    Text(stringResource(R.string.library_no_albums), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            albums(loaded.data, loaded.client, covers, onAlbum = onAlbum)
        }
    }
}
