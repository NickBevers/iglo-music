package com.nickbevers.iglomusic.ui.loadpanel

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.browsing.LibraryState
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun <T> LoadPanel(
    state: LibraryState<T>,
    onConnect: () -> Unit,
    onRetry: () -> Unit,
    loaded: @Composable (LibraryState.Loaded<T>) -> Unit,
) {
    if (state is LibraryState.Loaded) {
        loaded(state)
    } else {
        LoadStatus(
            state,
            onConnect,
            onRetry,
            Modifier.verticalScroll(rememberScrollState()).padding(IgloSpacing.pageMargin),
        )
    }
}

@Composable
internal fun LoadStatus(
    state: LibraryState<*>,
    onConnect: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    announceLoading: Boolean = true,
) {
    when (state) {
        is LibraryState.Loaded -> Unit
        LibraryState.ReadingDownloads -> Unit
        LibraryState.Loading -> LoadMessage(R.string.library_loading, modifier, announce = announceLoading)
        LibraryState.NeedsConnection -> LoadMessage(
            R.string.library_needs_connection, modifier, R.string.library_connection_action, onConnect,
        )
        is LibraryState.Error -> when (state.message) {
            R.string.library_wrong_token ->
                LoadMessage(state.message, modifier, R.string.library_token_change_action, onConnect)
            R.string.library_key_changed, R.string.library_trust_required ->
                LoadMessage(state.message, modifier, R.string.library_connection_action, onConnect)
            else -> LoadMessage(state.message, modifier, R.string.retry_action, onRetry)
        }
    }
}

@Composable
private fun LoadMessage(
    message: Int,
    modifier: Modifier,
    action: Int? = null,
    onAction: (() -> Unit)? = null,
    announce: Boolean = true,
) {
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        Text(
            stringResource(message),
            if (announce) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (action != null && onAction != null) {
            Button(onAction, Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(action))
            }
        }
    }
}
