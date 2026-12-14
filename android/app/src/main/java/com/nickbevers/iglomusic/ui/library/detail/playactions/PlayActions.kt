package com.nickbevers.iglomusic.ui.library.detail.playactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun PlayActions(
    enabled: Boolean,
    onStart: (shuffle: Boolean) -> Unit,
    download: @Composable () -> Unit = {},
    more: @Composable () -> Unit = {},
    title: String? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = IgloSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (title != null) {
            ScreenHeading(title, Modifier.weight(1f), section = true, maxLines = 2)
        }
        download()
        FilledTonalIconButton(
            onClick = { onStart(true) },
            modifier = Modifier.size(48.dp),
            enabled = enabled,
            shape = CircleShape,
        ) {
            Icon(painterResource(R.drawable.ic_playback_shuffle), stringResource(R.string.local_shuffle))
        }
        more()
        if (title == null) Spacer(Modifier.weight(1f))
        FilledIconButton(
            onClick = { onStart(false) },
            modifier = Modifier.size(if (title == null) 56.dp else 48.dp),
            enabled = enabled,
            shape = CircleShape,
        ) {
            Icon(
                painterResource(R.drawable.ic_playback_play),
                stringResource(R.string.local_play),
                Modifier.size(if (title == null) 32.dp else 24.dp),
            )
        }
    }
}
