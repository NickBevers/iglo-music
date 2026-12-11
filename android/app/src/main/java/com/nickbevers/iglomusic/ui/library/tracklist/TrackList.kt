package com.nickbevers.iglomusic.ui.library.tracklist

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.model.Track
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

internal fun LazyGridScope.trackList(tracks: List<Track>) {
    if (tracks.isEmpty()) {
        fullWidth("empty-tracks") {
            Text(stringResource(R.string.library_no_tracks), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    itemsIndexed(
        tracks,
        key = { index, _ -> "track:$index" },
        span = { _, _ -> GridItemSpan(maxLineSpan) },
    ) { index, track ->
        TrackRow(track, number = index + 1, first = index == 0, last = index == tracks.lastIndex)
    }
}

@Composable
private fun TrackRow(track: Track, number: Int, first: Boolean, last: Boolean) {
    val top = if (first) IgloRadii.md else 0.dp
    val bottom = if (last) IgloRadii.md else 0.dp
    val colors = LocalIgloColors.current
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.card)
            .semantics(mergeDescendants = true) {},
    ) {
        if (!first) HorizontalDivider(color = colors.outlineVariant)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .padding(horizontal = IgloSpacing.md, vertical = IgloSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                number.toString(),
                Modifier.widthIn(min = 20.dp),
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
            Column(Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        track.title,
                        Modifier.weight(1f),
                        color = scheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val seconds = track.duration.toLong().coerceAtLeast(0)
                    Text(
                        stringResource(R.string.library_duration, seconds / 60, seconds % 60),
                        Modifier.widthIn(max = 112.dp),
                        color = scheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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
}
