package com.nickbevers.iglomusic.ui.library.trackrow

import com.nickbevers.iglomusic.ui.phonemark.PhoneMark
import androidx.compose.material3.ripple
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.itemsheet.itemLongPress
import com.nickbevers.iglomusic.ui.itemsheet.itemSubtitle
import com.nickbevers.iglomusic.ui.playback.TrackPlayback
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun TrackRow(
    title: String,
    artist: String?,
    album: String?,
    duration: Double?,
    downloaded: Boolean,
    phone: String? = null,
    number: Int? = null,
    first: Boolean = true,
    last: Boolean = true,
    playback: TrackPlayback,
    statusDescription: String? = null,
    status: (@Composable () -> Unit)? = null,
    onOpenMenu: (() -> Unit)? = null,
    accessibilityActions: List<CustomAccessibilityAction> = emptyList(),
    cover: (@Composable () -> Unit)? = null,
    menu: @Composable () -> Unit,
) {
    val top = if (first) IgloRadii.md else 0.dp
    val bottom = if (last) IgloRadii.md else 0.dp
    val colors = LocalIgloColors.current
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.card),
    ) {
        if (!first) HorizontalDivider(color = colors.outlineVariant)
        // The press, long press and focus highlight covers the whole row, the dots included.
        val interactions = remember { MutableInteractionSource() }
        Row(
            Modifier.fillMaxWidth().indication(interactions, ripple()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val play = playback.play
            val menuLabel = stringResource(R.string.download_song_more, title)
            val open = when {
                play != null && onOpenMenu != null -> Modifier.combinedClickable(
                    interactionSource = interactions, indication = null,
                    role = Role.Button, onClick = play, onLongClick = onOpenMenu, onLongClickLabel = menuLabel,
                )
                play != null -> Modifier.clickable(
                    interactionSource = interactions, indication = null, role = Role.Button, onClick = play,
                )
                onOpenMenu != null -> Modifier.itemLongPress(menuLabel, onOpenMenu)
                else -> Modifier
            }
            val unavailable = playback.unavailable?.let { stringResource(it) }
            val nowPlaying = stringResource(R.string.local_now_playing)
            Row(
                Modifier.weight(1f).then(open).semantics(mergeDescendants = true) {
                    if (unavailable != null) {
                        contentDescription = listOfNotNull(title, artist, album, unavailable)
                            .filter(String::isNotBlank).joinToString(". ")
                    }
                    if (onOpenMenu != null || accessibilityActions.isNotEmpty()) {
                        val menuAction = onOpenMenu?.let {
                            CustomAccessibilityAction(menuLabel) {
                                it()
                                true
                            }
                        }
                        customActions = accessibilityActions + listOfNotNull(menuAction)
                    }
                    val state = listOfNotNull(nowPlaying.takeIf { playback.nowPlaying }, statusDescription)
                    if (state.isNotEmpty()) stateDescription = state.joinToString(". ")
                }.alpha(if (unavailable == null) 1f else 0.72f)
                    .heightIn(min = 48.dp).padding(IgloSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (number != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            number.toString(),
                            Modifier.widthIn(min = 16.dp),
                            color = scheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                        )
                        cover?.invoke()
                    }
                } else {
                    cover?.invoke()
                }
                Column(Modifier.weight(1f)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            title,
                            color = scheme.onSurface,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (playback.nowPlaying) {
                            Icon(
                                painterResource(R.drawable.ic_playback_playing),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = scheme.primary,
                            )
                        }
                        if (phone != null) PhoneMark(phone) else if (downloaded) {
                            Icon(
                                painterResource(R.drawable.ic_download_done),
                                if (statusDescription == null) stringResource(R.string.download_done) else null,
                                Modifier.size(16.dp),
                                tint = scheme.primary,
                            )
                        }
                    }
                    val subtitle = itemSubtitle(artist, album)
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            color = scheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    status?.invoke()
                }
                if (duration != null) {
                    val seconds = duration.toLong().coerceAtLeast(0)
                    Text(
                        stringResource(R.string.library_duration, seconds / 60, seconds % 60),
                        color = scheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onOpenMenu != null) {
                IconButton(onClick = onOpenMenu, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.ic_more_vert), menuLabel, Modifier.size(20.dp))
                }
            }
            menu()
        }
    }
}
