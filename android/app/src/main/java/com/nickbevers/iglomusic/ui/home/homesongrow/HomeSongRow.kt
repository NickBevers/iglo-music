package com.nickbevers.iglomusic.ui.home.homesongrow

import com.nickbevers.iglomusic.offline.phone.isPhoneId
import com.nickbevers.iglomusic.ui.phonemark.PhoneMark
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.playback.PlaybackTrack
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.home.homeItemLabel
import com.nickbevers.iglomusic.ui.downloadedmark.DownloadedMark
import com.nickbevers.iglomusic.ui.playback.TrackPlayback
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun HomeSongRow(
    track: PlaybackTrack,
    playback: TrackPlayback,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    openMenu: () -> Unit,
    downloaded: Boolean = false,
) {
    val label = homeItemLabel(track.title, track.artist, stringResource(R.string.home_song))
    val more = stringResource(R.string.download_song_more, track.title)
    val unavailable = playback.unavailable?.let { stringResource(it) }
    val state = listOfNotNull(
        stringResource(R.string.phone_only).takeIf { track.id.isPhoneId() },
        stringResource(R.string.download_done).takeIf { downloaded }, unavailable,
    )
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp)
            .combinedClickable(
                onClick = playback.play ?: openMenu,
                onClickLabel = if (playback.play == null) more else stringResource(R.string.local_play),
                onLongClick = openMenu,
                onLongClickLabel = more,
                role = Role.Button,
            )
            .semantics {
                contentDescription = label
                if (state.isNotEmpty()) stateDescription = state.joinToString(". ")
            },
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumCover(
            covers, client, track.albumId.takeIf(String::isNotBlank), null, Modifier.width(44.dp),
            offline = offline,
            shape = RoundedCornerShape(6.dp),
        )
        Column(Modifier.weight(1f).clearAndSetSemantics {}) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                    color = if (playback.nowPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (track.id.isPhoneId()) PhoneMark(track.id) else if (downloaded) DownloadedMark()
            }
            Text(
                track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
