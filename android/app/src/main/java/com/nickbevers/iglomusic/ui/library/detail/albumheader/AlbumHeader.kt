package com.nickbevers.iglomusic.ui.library.detail.albumheader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryClient
import com.nickbevers.iglomusic.library.model.AlbumView
import com.nickbevers.iglomusic.offline.OfflineRepository
import com.nickbevers.iglomusic.ui.cover.AlbumCover
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.library.detail.playactions.PlayActions
import com.nickbevers.iglomusic.ui.library.queuemorebutton.QueueMoreButton
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.IgloTheme

@Composable
internal fun AlbumHeader(
    album: AlbumView,
    client: LibraryClient?,
    covers: CoverLoader,
    offline: OfflineRepository?,
) {
    AlbumHeader(album) { modifier ->
        AlbumCover(
            covers,
            client,
            album.id.takeIf { album.cover != null || offline != null },
            stringResource(R.string.library_cover_description, album.name),
            modifier,
            offline,
        )
    }
}

@Composable
private fun AlbumHeader(album: AlbumView, cover: @Composable (Modifier) -> Unit) {
    val type = stringResource(R.string.library_album_type)
    val tracks = album.tracks.takeIf { it > 0 }?.let {
        pluralStringResource(R.plurals.library_album_song_count, it, it)
    }
    val duration = album.duration.takeIf { it.isFinite() && it > 0 }?.let {
        val minutes = (it / 60).toInt()
        val seconds = it.toInt().coerceAtLeast(1)
        if (minutes > 0) pluralStringResource(R.plurals.library_album_minutes, minutes, minutes)
        else pluralStringResource(R.plurals.library_album_seconds, seconds, seconds)
    }
    val meta = listOfNotNull(type, album.year.takeIf { it > 0 }?.toString(), tracks, duration)
        .joinToString(stringResource(R.string.library_album_meta_separator))

    Row(
        Modifier.fillMaxWidth().padding(bottom = IgloSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        cover(Modifier.weight(0.42f, fill = false).widthIn(max = 136.dp).fillMaxWidth())
        Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
            Text(
                album.name,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (album.artist.isNotBlank()) {
                Text(
                    album.artist,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                meta,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(widthDp = 360, fontScale = 1.3f)
@Composable
private fun NarrowAlbumPreview() {
    val album = AlbumView(
        "preview", "The Long Way Home and Other Songs for the Road", "The Midnight Quartet",
        "", 2013, emptyList(), 12, 2520.0, null, emptyList(),
    )
    IgloTheme(dark = false) {
        Surface {
            Column(Modifier.fillMaxWidth().padding(IgloSpacing.pageMargin)) {
                AlbumHeader(album) { modifier ->
                    Box(modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant))
                }
                PlayActions(
                    enabled = true,
                    onStart = {},
                    download = {
                        FilledTonalIconButton(onClick = {}, modifier = Modifier.size(48.dp), shape = CircleShape) {
                            Icon(painterResource(R.drawable.ic_tab_downloads), stringResource(R.string.download_action))
                        }
                    },
                    more = { QueueMoreButton(album.name, enabled = true, cover = {}) {} },
                )
            }
        }
    }
}
