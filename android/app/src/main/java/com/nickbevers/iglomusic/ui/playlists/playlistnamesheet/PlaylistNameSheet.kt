package com.nickbevers.iglomusic.ui.playlists.playlistnamesheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.playlistnamefield.PlaylistNameField
import com.nickbevers.iglomusic.ui.sheet.IgloSheet

@Composable
internal fun PlaylistNameSheet(
    creating: Boolean,
    state: PlaylistDialog,
    onName: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val title = if (creating) R.string.playlist_new else R.string.playlist_rename
    val enabled = state.canSaveName(creating)
    IgloSheet(stringResource(title), onDismiss, dismissEnabled = !state.busy) {
        item("name") {
            val colors = MaterialTheme.colorScheme
            PlaylistNameField(
                state, onName, onSave = { if (enabled) onSave() },
                colors = OutlinedTextFieldDefaults.colors(
                    disabledTextColor = colors.onSurface,
                    disabledLabelColor = colors.onSurfaceVariant,
                ),
            )
        }
        item("confirm") {
            val description = stringResource(
                if (creating) R.string.sheet_playlist_create_description else R.string.sheet_playlist_rename_description,
            )
            val saving = stringResource(R.string.playlist_conflict_saving)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = onSave,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                        contentDescription = description
                        if (state.busy) stateDescription = saving
                    },
                ) {
                    val label = stringResource(if (creating) R.string.playlist_create else R.string.playlist_rename)
                    Text(if (state.busy) saving else label, Modifier.clearAndSetSemantics {})
                }
            }
        }
    }
}

internal fun PlaylistDialog.canSaveName(creating: Boolean): Boolean =
    !busy && (!creating || name.isNotBlank())
