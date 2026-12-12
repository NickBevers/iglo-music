package com.nickbevers.iglomusic.ui.library.offlinenotice

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OfflineLibraryNotice(@StringRes message: Int, onRetry: () -> Unit) {
    FlowRow(
        Modifier.padding(vertical = IgloSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        Text(
            stringResource(message),
            Modifier.align(Alignment.CenterVertically).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.CenterVertically)) {
            Text(stringResource(R.string.retry_action))
        }
    }
}
