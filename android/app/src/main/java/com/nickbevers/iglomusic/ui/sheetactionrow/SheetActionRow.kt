package com.nickbevers.iglomusic.ui.sheetactionrow

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.downloadedtitle.DownloadedTitle
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun SheetActionRow(
    @DrawableRes icon: Int,
    label: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    details: String? = null,
    downloaded: Boolean = false,
) {
    val doneLabel = stringResource(R.string.download_done)
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (downloaded) stateDescription = doneLabel
            }
            .padding(horizontal = IgloSpacing.sm, vertical = IgloSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.lg),
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            if (downloaded) {
                DownloadedTitle(label, true, MaterialTheme.typography.bodyLarge, Modifier.clearAndSetSemantics {})
            } else {
                Text(label, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyLarge)
            }
            if (details != null) {
                Text(details, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
