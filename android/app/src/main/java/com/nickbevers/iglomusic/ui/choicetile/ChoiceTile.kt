package com.nickbevers.iglomusic.ui.choicetile

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun ChoiceTile(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checked: Boolean? = null,
) {
    val shape = MaterialTheme.shapes.large
    val colors = MaterialTheme.colorScheme
    val tint = if (checked == true) colors.onPrimaryContainer else colors.onSecondaryContainer
    val action = if (checked == null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier.selectable(selected = checked, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    }
    Column(
        modifier.clip(shape).then(action).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
    ) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 76.dp).clip(shape)
                .background(if (checked == true) colors.primaryContainer else colors.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint)
            if (checked == true) {
                Icon(
                    painterResource(R.drawable.ic_conflict_save), null,
                    Modifier.align(Alignment.TopEnd).padding(IgloSpacing.xs).size(20.dp), tint,
                )
            }
        }
        Text(
            stringResource(label), Modifier.padding(bottom = IgloSpacing.xs),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
        )
    }
}
