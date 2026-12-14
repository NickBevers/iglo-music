package com.nickbevers.iglomusic.ui.playlists.playlistpickersheet

import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PlaylistEntity
import com.nickbevers.iglomusic.offline.db.PlaylistSummary
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.playlistdialogerror.PlaylistDialogError
import com.nickbevers.iglomusic.ui.sheet.IgloSheet
import com.nickbevers.iglomusic.ui.sheetactionrow.SheetActionRow

@Composable
internal fun PlaylistPickerSheet(
    playlists: List<PlaylistSummary>,
    state: PlaylistDialog,
    completePins: Set<Pair<PinKind, String>>,
    onChoose: (PlaylistEntity) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    IgloSheet(
        stringResource(R.string.playlist_add_to), onDismiss,
        dismissEnabled = !state.busy,
        footer = state.error?.let { error -> { PlaylistDialogError(error) } },
    ) {
        item("new") {
            SheetActionRow(
                R.drawable.ic_sheet_playlist_add,
                stringResource(R.string.playlist_new),
                stringResource(R.string.sheet_playlist_create_description),
                onClick = onCreate,
                enabled = !state.busy,
            )
        }
        if (playlists.isEmpty()) {
            item("empty") { Text(stringResource(R.string.playlist_no_editable)) }
        }
        items(playlists, key = { "playlist:${it.playlist.localId}" }) { (playlist, trackCount) ->
            SheetActionRow(
                R.drawable.ic_sheet_playlist_list,
                playlist.name,
                stringResource(R.string.sheet_playlist_pick_description, playlist.name),
                onClick = { onChoose(playlist) },
                enabled = !state.busy,
                details = pluralStringResource(R.plurals.library_track_count, trackCount, trackCount),
                downloaded = (PinKind.PLAYLIST to playlist.localId) in completePins,
            )
        }
    }
}
