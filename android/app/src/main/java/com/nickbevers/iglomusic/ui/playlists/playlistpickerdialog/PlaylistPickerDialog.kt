package com.nickbevers.iglomusic.ui.playlists.playlistpickerdialog

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.db.PlaylistSummary
import com.nickbevers.iglomusic.ui.dialog.IgloDialog
import com.nickbevers.iglomusic.ui.library.browserow.BrowseRow
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.playlistdialogerror.PlaylistDialogError

@Composable
internal fun PlaylistPickerDialog(
    playlists: List<PlaylistSummary>,
    state: PlaylistDialog,
    onChoose: (PlaylistEntity) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    IgloDialog(R.string.playlist_add_to, onDismiss, confirmLabel = R.string.cancel_action, confirmEnabled = !state.busy) {
        FilledTonalButton(
            onClick = onCreate,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.playlist_new)) }

        if (playlists.isEmpty()) {
            Text(stringResource(R.string.playlist_no_editable))
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                items(playlists, key = { it.playlist.localId }) { summary ->
                    BrowseRow(summary.playlist.name, summary.trackCount, enabled = !state.busy) {
                        onChoose(summary.playlist)
                    }
                }
            }
        }
        state.error?.let { PlaylistDialogError(it) }
    }
}
