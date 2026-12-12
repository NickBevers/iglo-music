package com.nickbevers.iglomusic.ui.playlists.playlistconflictsheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PlaylistConflict
import com.nickbevers.iglomusic.offline.db.PlaylistEntryEntity
import com.nickbevers.iglomusic.offline.db.StoredPlaylist
import com.nickbevers.iglomusic.ui.playlists.PlaylistChoice
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.playlistchoicetile.PlaylistChoiceTile
import com.nickbevers.iglomusic.ui.playlists.playlistdialogerror.PlaylistDialogError
import com.nickbevers.iglomusic.ui.playlists.playlistnamefield.PlaylistNameField
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistConflictSheet(
    copy: StoredPlaylist,
    state: PlaylistDialog,
    onDismiss: () -> Unit,
    onResolve: (Boolean) -> Unit,
    onName: (String) -> Unit,
    onSave: () -> Unit,
) {
    val conflict = copy.playlist.conflict ?: return
    val explanation = when (conflict) {
        PlaylistConflict.BOTH_CHANGED -> R.string.playlist_conflict_both_body
        PlaylistConflict.DELETED_ON_PHONE -> R.string.playlist_conflict_phone_body
        PlaylistConflict.DELETED_ON_SHARE -> R.string.playlist_conflict_share_body
        PlaylistConflict.CANNOT_SAVE -> R.string.playlist_conflict_cannot_save
        PlaylistConflict.NAME_TAKEN -> R.string.playlist_conflict_name_body
    }
    val busy by rememberUpdatedState(state.busy)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = {
        it != SheetValue.Hidden || !busy
    })
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = LocalIgloColors.current.sheet) {
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = IgloSpacing.xl, end = IgloSpacing.xl, bottom = IgloSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        ) {
            item("heading") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
                        Text(
                            copy.playlist.name,
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            stringResource(explanation),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    IconButton(onClick = onDismiss, enabled = !state.busy, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_sheet_close), stringResource(R.string.playlist_sheet_close))
                    }
                }
            }
            if (conflict == PlaylistConflict.NAME_TAKEN) {
                item("name") { PlaylistNameField(state, onName, onSave, showRequestError = false) }
                item("choices") {
                    PlaylistChoiceTile(
                        R.drawable.ic_conflict_save, R.string.playlist_save_name, R.string.playlist_save_name,
                        enabled = !state.busy, busy = state.choice == PlaylistChoice.SAVE_NAME, onClick = onSave,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                item("choices") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md)) {
                        PlaylistChoiceTile(
                            R.drawable.ic_conflict_phone, R.string.playlist_keep_phone, R.string.playlist_keep_phone_label,
                            enabled = !state.busy, busy = state.choice == PlaylistChoice.PHONE,
                            onClick = { onResolve(true) }, modifier = Modifier.weight(1f),
                        )
                        PlaylistChoiceTile(
                            R.drawable.ic_conflict_share, R.string.playlist_keep_share, R.string.playlist_keep_share_label,
                            enabled = !state.busy, busy = state.choice == PlaylistChoice.SHARE,
                            onClick = { onResolve(false) }, modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            state.error?.let { error -> item("error") { PlaylistDialogError(error) } }
            if (conflict != PlaylistConflict.NAME_TAKEN) {
                copyTracks("phone", R.string.playlist_phone_copy, copy.entries, copy.playlist.deleted)
                copyTracks(
                    "share", R.string.playlist_share_copy, copy.remoteEntries,
                    deleted = conflict == PlaylistConflict.DELETED_ON_SHARE,
                    missing = copy.remote == null && conflict != PlaylistConflict.DELETED_ON_SHARE,
                )
            }
        }
    }
}

private fun LazyListScope.copyTracks(
    side: String,
    title: Int,
    entries: List<PlaylistEntryEntity>,
    deleted: Boolean,
    missing: Boolean = false,
) {
    item("$side-heading") {
        Text(
            stringResource(title), Modifier.padding(top = IgloSpacing.sm).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
    }
    val message = when {
        deleted -> R.string.playlist_copy_deleted
        missing -> R.string.playlist_share_copy_unavailable
        entries.isEmpty() -> R.string.library_no_tracks
        else -> null
    }
    if (message != null) {
        item("$side-message") { Text(stringResource(message), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    items(entries, key = { "$side:${it.entryId}" }) { entry ->
        Column(Modifier.fillMaxWidth()) {
            Text(entry.title, style = MaterialTheme.typography.bodyMedium)
            if (entry.artist.isNotBlank()) {
                Text(entry.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (entry.unavailable) {
                Text(
                    stringResource(R.string.playlist_not_in_library),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
