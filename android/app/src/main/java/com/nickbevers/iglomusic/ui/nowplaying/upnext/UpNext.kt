package com.nickbevers.iglomusic.ui.nowplaying.upnext

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.playback.playbackSwipe
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun UpNext(
    next: PlaybackTrack?,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    onOpen: () -> Unit,
) {
    val colors = LocalIgloColors.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.pageMargin, vertical = IgloSpacing.sm)
            .clip(MaterialTheme.shapes.large).background(colors.sheet)
            .playbackSwipe(horizontal = false) { down -> if (!down) onOpen() }
            .clickable(role = Role.Button, onClick = onOpen).padding(IgloSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        Box(Modifier.size(32.dp, 4.dp).clip(IgloRadii.full).background(colors.outline))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AlbumCover(covers, client, next?.albumId?.takeIf(String::isNotBlank), null, Modifier.size(40.dp), offline)
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.local_open_queue),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val label = when {
                    next == null -> stringResource(R.string.local_queue_end)
                    next.artist.isBlank() -> next.title
                    else -> stringResource(R.string.library_track_subtitle, next.title, next.artist)
                }
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
