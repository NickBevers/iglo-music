package com.nickbevers.iglomusic.ui.library.browserow

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.downloadedtitle.DownloadedTitle
import com.nickbevers.iglomusic.ui.library.artistrow.ArtistRow
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun BrowseRow(
    title: String,
    tracks: Int,
    albums: Int? = null,
    enabled: Boolean = true,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    downloaded: Boolean = false,
    phone: Boolean = false,
    onClick: () -> Unit,
) {
    if (albums != null) {
        ArtistRow(title, tracks, albums, downloaded = downloaded, enabled = enabled, phone = phone, onClick = onClick)
        return
    }
    val doneLabel = stringResource(R.string.download_done)
    val colors = LocalIgloColors.current
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(bottom = IgloSpacing.sm).semantics {
            if (downloaded) stateDescription = doneLabel
        },
        shape = MaterialTheme.shapes.medium,
        color = colors.card,
        contentColor = scheme.onSurface,
        border = BorderStroke(1.dp, colors.outline),
    ) {
        Row(
            // With a cover, the row matches the song rows: a 48 dp cover and less padding.
            if (leading == null) {
                Modifier.heightIn(min = 64.dp).padding(horizontal = IgloSpacing.lg, vertical = IgloSpacing.sm)
            } else {
                Modifier.heightIn(min = 56.dp).padding(horizontal = IgloSpacing.md, vertical = IgloSpacing.xs)
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (leading == null) IgloSpacing.md else IgloSpacing.sm),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f)) {
                DownloadedTitle(title, downloaded, MaterialTheme.typography.titleMedium, phone = phone)
                val details = listOfNotNull(
                    subtitle?.takeIf(String::isNotBlank),
                    pluralStringResource(R.plurals.library_track_count, tracks, tracks),
                )
                Text(
                    details.joinToString(" · "),
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                painterResource(R.drawable.ic_library_forward),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
