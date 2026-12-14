package com.nickbevers.iglomusic.ui.output.outputchoicerow

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun OutputChoiceRow(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (selected) colors.onPrimaryContainer else colors.onSecondaryContainer
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(MaterialTheme.shapes.medium)
            .background(if (selected) colors.primaryContainer else colors.secondaryContainer)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = IgloSpacing.lg, vertical = IgloSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint)
        Text(stringResource(label), Modifier.weight(1f), color = tint, style = MaterialTheme.typography.bodyLarge)
        if (selected) {
            Icon(painterResource(R.drawable.ic_conflict_save), null, Modifier.size(20.dp), tint)
        }
    }
}
