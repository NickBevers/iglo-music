package com.nickbevers.iglomusic.ui.downloads.downloadrow

import androidx.compose.material3.ripple
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.PinState
import com.nickbevers.iglomusic.offline.db.OfflineDatabase
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PinProgress
import com.nickbevers.iglomusic.ui.cover.CoverLoader
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel
import com.nickbevers.iglomusic.ui.downloads.downloadmenu.DownloadMenu
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.DownloadStatusLabel
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.announcement
import com.nickbevers.iglomusic.ui.downloads.downloadstatus.status
import com.nickbevers.iglomusic.ui.downloads.label
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun DownloadRow(item: PinEntity, downloads: DownloadsViewModel, covers: CoverLoader, onOpen: () -> Unit) {
    val progress = remember(downloads, item.kind, item.key) { downloads.repository.state(item.kind, item.key) }
    val state by progress.collectAsStateWithLifecycle(null)
    val status = state?.takeUnless { it == PinState.None }?.status()
    val missing = item.missingSince?.let { stringResource(R.string.download_sync_missing) }
    val announcement = listOfNotNull(missing, status?.announcement()).joinToString(". ")
    val busy by downloads.busy.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    val menuLabel = stringResource(R.string.download_menu_description, item.title)
    val canOpenMenu = (item.kind to item.key) !in busy
    val colors = LocalIgloColors.current
    val openDescription = stringResource(R.string.download_open_description, stringResource(item.kind.label), item.title)
    Surface(
        color = colors.card,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, colors.outline),
    ) {
        // The press and long press highlight covers the whole card, the dots included.
        val interactions = remember { MutableInteractionSource() }
        Row(Modifier.indication(interactions, ripple()), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f)
                    .heightIn(min = 64.dp)
                    .combinedClickable(
                        interactionSource = interactions, indication = null,
                        role = Role.Button, onClick = onOpen, onLongClickLabel = menuLabel,
                        onLongClick = if (canOpenMenu) ({ expanded = true }) else null,
                    )
                    .semantics {
                        contentDescription = openDescription
                        if (announcement.isNotEmpty()) stateDescription = announcement
                        liveRegion = LiveRegionMode.Polite
                    }
                    .padding(IgloSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(48.dp).clip(MaterialTheme.shapes.small).background(colors.raised),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(
                            when (item.kind) {
                                PinKind.ALBUM -> R.drawable.ic_download_album
                                PinKind.ARTIST -> R.drawable.ic_menu_avatar
                                PinKind.PLAYLIST -> R.drawable.ic_download_playlist
                                PinKind.SONG -> R.drawable.ic_tab_downloads
                            },
                        ),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        pinSubtitle(item),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (missing != null) {
                        Text(
                            missing,
                            modifier = Modifier.clearAndSetSemantics {},
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (status != null) DownloadStatusLabel(status)
                }
            }
            Box(Modifier.padding(end = IgloSpacing.xs)) {
                IconButton(
                    onClick = { expanded = true },
                    enabled = canOpenMenu,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_more_vert),
                        menuLabel,
                        Modifier.size(20.dp),
                    )
                }
                DownloadMenu(item, downloads, covers, null, state, expanded, { expanded = false }, R.string.download_refresh)
            }
        }
    }
}

@Composable
private fun pinSubtitle(item: PinEntity): String {
    val label = when (item.kind) {
        PinKind.ALBUM -> item.subtitle?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.download_subtitle_album)
        PinKind.ARTIST -> stringResource(R.string.download_subtitle_artist)
        PinKind.PLAYLIST -> stringResource(R.string.download_subtitle_playlist)
        PinKind.SONG -> stringResource(R.string.download_kind_song)
    }
    if (item.lastResolvedAt == null) return label

    val context = LocalContext.current
    val counts = remember(context, item.kind, item.key) {
        OfflineDatabase.open(context).pins().observeProgress(item.kind, item.key)
            .map { it.songCount() }
            .distinctUntilChanged()
    }
    val count by counts.collectAsStateWithLifecycle(null)
    return count?.let { pluralStringResource(R.plurals.download_subtitle_song_count, it, label, it) } ?: label
}

internal fun List<PinProgress>.songCount(): Int? =
    if (isEmpty()) null else count { it.trackId != null }
