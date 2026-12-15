package com.nickbevers.iglomusic.ui.library.artistrow

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloadedtitle.DownloadedTitle
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

private val avatarSize = 56.dp

@Composable
internal fun ArtistRow(
    title: String,
    tracks: Int,
    albums: Int,
    albumId: String? = null,
    client: LibraryClient? = null,
    covers: CoverLoader? = null,
    offline: OfflineRepository? = null,
    downloaded: Boolean,
    enabled: Boolean = true,
    showDivider: Boolean = false,
    phone: Boolean = false,
    onClick: () -> Unit,
) {
    val doneLabel = stringResource(R.string.download_done)
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { if (downloaded) stateDescription = doneLabel }
                .padding(vertical = IgloSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumCover(covers, client, albumId, null, Modifier.width(avatarSize), offline, CircleShape)
            Column(Modifier.weight(1f)) {
                DownloadedTitle(title, downloaded, MaterialTheme.typography.titleMedium, phone = phone)
                Text(
                    stringResource(
                        R.string.library_track_subtitle,
                        pluralStringResource(R.plurals.library_track_count, tracks, tracks),
                        pluralStringResource(R.plurals.library_album_count, albums, albums),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = avatarSize + IgloSpacing.md),
                // A hairline in the soft divider colour, like the song rows. The full outline colour is
                // for card borders and read too strong between rows.
                thickness = 0.5.dp,
                color = LocalIgloColors.current.outlineVariant,
            )
        }
    }
}
