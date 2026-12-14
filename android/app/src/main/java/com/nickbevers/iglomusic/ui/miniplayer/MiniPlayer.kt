package com.nickbevers.iglomusic.ui.miniplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.playback.PlaybackController
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.output.outputbutton.OutputButton
import com.nickbevers.iglomusic.ui.playback.PlaybackUiState
import com.nickbevers.iglomusic.ui.playbackbutton.PlaybackButton
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.verticaldrag.VerticalDragState
import com.nickbevers.iglomusic.ui.verticaldrag.verticalSurfaceDrag

@Composable
internal fun MiniPlayer(
    state: PlaybackUiState,
    controller: PlaybackController,
    covers: CoverLoader,
    client: LibraryClient?,
    offline: OfflineRepository,
    remote: Boolean,
    onOutput: () -> Unit,
    player: VerticalDragState,
    travelPx: Float,
    onPlayerSettled: (Float) -> Unit,
    onOpen: () -> Unit,
) {
    val track = state.track
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.md, vertical = IgloSpacing.xs),
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(IgloRadii.md),
    ) {
        Column(Modifier.verticalSurfaceDrag(player, travelPx, onPlayerSettled)) {
            // The line keeps its height but stays empty until playback has moved. A grey bar at
            // 0:00 looked like a broken layout.
            Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                if (track == null || state.progress <= 0f) return@Canvas
                drawRect(scheme.outline)
                val width = size.width * state.progress
                val left = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
                drawRect(scheme.primary, topLeft = Offset(left, 0f), size = Size(width, size.height))
            }
            Row(
                Modifier.padding(horizontal = IgloSpacing.xs, vertical = IgloSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clickable(
                        onClickLabel = stringResource(R.string.local_open_player),
                        role = Role.Button,
                        onClick = onOpen,
                    ).padding(horizontal = IgloSpacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AlbumCover(covers, client, track?.albumId?.takeIf(String::isNotBlank), null, Modifier.size(44.dp), offline)
                    Column {
                        Text(
                            track?.title ?: stringResource(if (remote) R.string.remote_empty else R.string.local_no_selected_track),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!track?.artist.isNullOrBlank()) {
                            Text(
                                track.artist,
                                color = scheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                PlaybackButton(
                    if (state.showPause) R.drawable.ic_playback_pause else R.drawable.ic_playback_play,
                    stringResource(if (state.showPause) R.string.local_pause else R.string.local_play),
                    controller::playPause,
                    enabled = state.canToggle,
                    filled = true,
                )
                PlaybackButton(
                    R.drawable.ic_playback_next,
                    stringResource(R.string.local_next),
                    controller::next,
                    enabled = state.canNext,
                )
                OutputButton(remote, onOutput)
            }
        }
    }
}
