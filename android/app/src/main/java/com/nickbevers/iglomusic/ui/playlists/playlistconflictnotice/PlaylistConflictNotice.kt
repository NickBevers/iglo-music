package com.nickbevers.iglomusic.ui.playlists.playlistconflictnotice

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PlaylistConflict

@Composable
internal fun PlaylistConflictNotice(conflict: PlaylistConflict, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(conflict.notice()))
    }
}

@StringRes
internal fun PlaylistConflict.notice(): Int = when (this) {
    PlaylistConflict.BOTH_CHANGED -> R.string.playlist_conflict_both
    PlaylistConflict.DELETED_ON_SHARE -> R.string.playlist_conflict_share_deleted
    PlaylistConflict.DELETED_ON_PHONE -> R.string.playlist_conflict_phone_deleted
    PlaylistConflict.NAME_TAKEN -> R.string.playlist_conflict_name_taken
    PlaylistConflict.CANNOT_SAVE -> R.string.playlist_conflict_cannot_save
}
