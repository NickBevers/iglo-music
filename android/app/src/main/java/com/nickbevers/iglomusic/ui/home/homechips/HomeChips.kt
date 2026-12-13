package com.nickbevers.iglomusic.ui.home.homechips

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun HomeChips(downloaded: Boolean, offline: Boolean, onSelect: (Boolean) -> Unit) {
    val all = stringResource(R.string.home_all)
    val reason = stringResource(R.string.home_all_offline_reason)
    val size = Modifier.minimumInteractiveComponentSize().height(36.dp)
    val shape = RoundedCornerShape(10.dp)
    val colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = MaterialTheme.colorScheme.primary,
        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
    )
    Row(
        Modifier.padding(horizontal = IgloSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        if (offline) {
            Box(Modifier.clearAndSetSemantics {
                contentDescription = all
                stateDescription = reason
                disabled()
            }) {
                FilterChip(
                    selected = false, onClick = {}, label = { Text(all) },
                    enabled = false, modifier = size, shape = shape, colors = colors,
                )
            }
        } else {
            FilterChip(
                selected = !downloaded, onClick = { onSelect(false) },
                label = { Text(all) }, modifier = size, shape = shape, colors = colors,
            )
        }
        FilterChip(
            selected = downloaded,
            onClick = { if (!offline) onSelect(true) },
            label = { Text(stringResource(R.string.download_done)) },
            modifier = size,
            shape = shape,
            colors = colors,
        )
    }
}
