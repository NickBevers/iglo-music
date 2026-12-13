package com.nickbevers.iglomusic.ui.home.hometile

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.home.HomeKind
import com.nickbevers.iglomusic.ui.home.HomeTile
import com.nickbevers.iglomusic.ui.home.homeItemLabel
import com.nickbevers.iglomusic.ui.home.homeplaylistcover.HomePlaylistCover
import com.nickbevers.iglomusic.ui.home.label
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun HomeTileCard(
    tile: HomeTile,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    downloaded: Boolean = false,
) {
    val kind = stringResource(tile.kind.label)
    val label = homeItemLabel(tile.title, tile.artist, kind)
    val doneLabel = stringResource(R.string.download_done)
    val more = onLongClick?.let { stringResource(R.string.download_song_more, tile.title) }
    Column(
        Modifier.width(116.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = more, role = Role.Button)
            .semantics {
                contentDescription = label
                if (downloaded) stateDescription = doneLabel
            },
    ) {
        if (tile.kind == HomeKind.PLAYLIST) {
            HomePlaylistCover(tile.playlistCoverCandidates, covers, client, offline)
        } else {
            AlbumCover(
                covers, client, tile.albumId?.takeIf(String::isNotBlank), null,
                modifier = Modifier.fillMaxWidth(),
                offline = offline,
                shape = if (tile.kind == HomeKind.ARTIST) CircleShape else RoundedCornerShape(10.dp),
            )
        }
        Column(Modifier.padding(top = 6.dp).clearAndSetSemantics {}) {
            Text(tile.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (downloaded) DownloadedMark()
                Text(
                    kind, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The check the Library rows show for a downloaded song, for Home's rows and tiles. */
@Composable
internal fun DownloadedMark() {
    Icon(
        painterResource(R.drawable.ic_download_done),
        contentDescription = null,
        modifier = Modifier.size(14.dp),
        tint = MaterialTheme.colorScheme.primary,
    )
}
