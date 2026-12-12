package com.nickbevers.iglomusic.ui.playlists.playlistnamesheet

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.playlistnamefield.PlaylistNameField
import com.nickbevers.iglomusic.ui.sheet.IgloSheet
import com.nickbevers.iglomusic.ui.sheetactiontile.SheetActionTile

@Composable
internal fun PlaylistNameSheet(
    creating: Boolean,
    state: PlaylistDialog,
    onName: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val title = if (creating) R.string.playlist_new else R.string.playlist_rename
    IgloSheet(stringResource(title), onDismiss, dismissEnabled = !state.busy) {
        item("name") {
            val colors = MaterialTheme.colorScheme
            PlaylistNameField(
                state, onName, onSave,
                colors = OutlinedTextFieldDefaults.colors(
                    disabledTextColor = colors.onSurface,
                    disabledLabelColor = colors.onSurfaceVariant,
                ),
            )
        }
        item("confirm") {
            SheetActionTile(
                icon = if (creating) R.drawable.ic_sheet_playlist_add else R.drawable.ic_conflict_save,
                label = if (creating) R.string.playlist_create else R.string.playlist_rename,
                description = stringResource(
                    if (creating) R.string.sheet_playlist_create_description else R.string.sheet_playlist_rename_description,
                ),
                onClick = onSave,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy,
                busy = state.busy,
            )
        }
    }
}
