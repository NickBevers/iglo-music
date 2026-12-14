package com.nickbevers.iglomusic.ui.connect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

/** A line with "or" in the middle, between a form and the other way to connect. */
@Composable
internal fun OrDivider(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(vertical = IgloSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val divider = LocalIgloColors.current.outlineVariant
        HorizontalDivider(Modifier.weight(1f), color = divider)
        Text(
            stringResource(R.string.library_connection_or),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        HorizontalDivider(Modifier.weight(1f), color = divider)
    }
}
