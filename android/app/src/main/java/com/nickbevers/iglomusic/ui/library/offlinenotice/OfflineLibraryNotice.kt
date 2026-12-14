package com.nickbevers.iglomusic.ui.library.offlinenotice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun OfflineNoticeLayout(offline: Boolean, onRetry: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        AnimatedVisibility(
            visible = offline,
            modifier = Modifier.semantics { if (!offline) hideFromAccessibility() },
            enter = fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 2 } +
                expandVertically(tween(160), expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(160)) + slideOutVertically(tween(160)) { it / 2 } +
                shrinkVertically(tween(160), shrinkTowards = Alignment.Bottom),
        ) {
            OfflineLibraryNotice(onRetry)
        }
    }
}

@Composable
private fun OfflineLibraryNotice(onRetry: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().padding(vertical = IgloSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_cloud_off), contentDescription = null, Modifier.size(20.dp), tint = muted)
        Text(
            stringResource(R.string.offline_library_notice),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = muted,
            style = MaterialTheme.typography.bodyMedium,
        )
        IconButton(onClick = onRetry, modifier = Modifier.size(48.dp)) {
            Icon(
                painterResource(R.drawable.ic_remote_retry),
                contentDescription = stringResource(R.string.offline_library_retry),
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
