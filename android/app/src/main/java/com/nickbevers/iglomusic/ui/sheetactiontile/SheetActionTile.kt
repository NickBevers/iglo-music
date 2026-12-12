package com.nickbevers.iglomusic.ui.sheetactiontile

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun SheetActionTile(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    destructive: Boolean = false,
) {
    val progress = stringResource(R.string.playlist_conflict_saving)
    val shape = MaterialTheme.shapes.large
    val colors = MaterialTheme.colorScheme
    val background = if (destructive) colors.errorContainer else colors.secondaryContainer
    val tint = if (destructive) colors.onErrorContainer else colors.onSecondaryContainer
    Column(
        modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (busy) stateDescription = progress
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
    ) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(shape)
                .background(background),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(24.dp).clearAndSetSemantics {}, color = tint, strokeWidth = 2.dp)
            } else {
                Icon(painterResource(icon), null, Modifier.size(24.dp), tint = tint)
            }
        }
        Text(
            stringResource(label),
            Modifier.padding(bottom = IgloSpacing.xs).clearAndSetSemantics {},
            color = if (destructive) colors.error else colors.onSurface,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}
