package com.nickbevers.iglomusic.ui.itemsheet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.sheet.IgloSheet
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun ItemSheet(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    downloaded: Boolean = false,
    cover: (@Composable () -> Unit)? = null,
    tiles: List<ItemAction> = emptyList(),
    actions: List<ItemAction> = emptyList(),
) {
    IgloSheet(
        title, onDismiss,
        header = {
            val downloadedLabel = if (downloaded) stringResource(R.string.download_done) else null
            val announcement = listOfNotNull(title, subtitle?.takeIf(String::isNotBlank), downloadedLabel).joinToString(". ")
            Row(
                Modifier.fillMaxWidth().padding(bottom = IgloSpacing.sm).clearAndSetSemantics {
                    heading()
                    contentDescription = announcement
                },
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (cover != null) {
                    Box(
                        Modifier.size(56.dp).clip(MaterialTheme.shapes.small).background(LocalIgloColors.current.raisedHover),
                        contentAlignment = Alignment.Center,
                    ) { cover() }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            subtitle, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (downloaded) {
                    Icon(
                        painterResource(R.drawable.ic_download_done), null,
                        Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            HorizontalDivider(color = LocalIgloColors.current.outlineVariant)
        },
        itemSpacing = 0.dp,
    ) {
        if (tiles.isNotEmpty()) item("tiles") {
            Row(
                Modifier.fillMaxWidth().padding(vertical = IgloSpacing.sm).height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
            ) {
                tiles.forEach { action -> ItemTile(action, Modifier.weight(1f), onDismiss) }
            }
        }
        items(actions, key = { it.label }) { action -> ItemActionRow(action, onDismiss) }
    }
}

@Composable
private fun ItemTile(action: ItemAction, modifier: Modifier, onDismiss: () -> Unit) {
    Column(
        modifier.heightIn(min = 88.dp).fillMaxHeight().clip(MaterialTheme.shapes.medium).background(LocalIgloColors.current.raisedHover)
            .actionClick(action, onDismiss).padding(IgloSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs, Alignment.CenterVertically),
    ) {
        ActionIcon(action)
        Text(
            stringResource(action.label), style = MaterialTheme.typography.labelLarge,
            color = actionColor(action), textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ItemActionRow(action: ItemAction, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).actionClick(action, onDismiss)
            .padding(horizontal = IgloSpacing.sm, vertical = IgloSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
    ) {
        ActionIcon(action)
        Column {
            Text(stringResource(action.label), style = MaterialTheme.typography.bodyLarge, color = actionColor(action))
            action.detail?.let {
                Text(
                    it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ActionIcon(action: ItemAction) {
    Icon(painterResource(action.icon), null, Modifier.size(24.dp), tint = actionColor(action))
}

@Composable
private fun actionColor(action: ItemAction) = when {
    action.run == null -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    action.destructive -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurface
}

private fun Modifier.actionClick(action: ItemAction, onDismiss: () -> Unit) =
    clickable(role = Role.Button, enabled = action.run != null) {
        onDismiss()
        action.run?.invoke()
    }

@Composable
internal fun itemSubtitle(artist: String?, album: String?): String? = when {
    artist.isNullOrBlank() -> album
    album.isNullOrBlank() -> artist
    else -> stringResource(R.string.library_track_subtitle, artist, album)
}
