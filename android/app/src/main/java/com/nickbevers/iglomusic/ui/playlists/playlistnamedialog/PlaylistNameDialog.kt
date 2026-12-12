package com.nickbevers.iglomusic.ui.playlists.playlistnamedialog

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.dialog.IgloDialog
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.PlaylistNameAction
import com.nickbevers.iglomusic.ui.playlists.playlistnamefield.PlaylistNameField

@Composable
internal fun PlaylistNameDialog(
    action: PlaylistNameAction,
    state: PlaylistDialog,
    onName: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val title = when (action) {
        is PlaylistNameAction.Create -> R.string.playlist_new
        is PlaylistNameAction.Rename -> R.string.playlist_rename
        is PlaylistNameAction.Resolve -> R.string.playlist_choose_name
    }
    IgloDialog(
        title, onDismiss,
        confirmLabel = if (action is PlaylistNameAction.Create) R.string.playlist_create else R.string.playlist_save,
        onConfirm = onSave,
        dismissLabel = R.string.cancel_action.takeUnless { state.busy },
        confirmEnabled = !state.busy,
    ) {
        if (action is PlaylistNameAction.Resolve) {
            Text(stringResource(R.string.playlist_conflict_name_body))
        }
        PlaylistNameField(state, onName, onSave)
    }
}
