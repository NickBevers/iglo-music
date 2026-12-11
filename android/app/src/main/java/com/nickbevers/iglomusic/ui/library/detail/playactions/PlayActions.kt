package com.nickbevers.iglomusic.ui.library.detail.playactions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.playback.PlaybackList
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun PlayActions(playback: PlaybackList, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
        Button(onClick = { playback.start(shuffle = false) }, enabled = playback.canStart) {
            Text(stringResource(R.string.local_play))
        }
        OutlinedButton(
            onClick = { playback.start(shuffle = true) },
            enabled = playback.canStart,
            border = if (playback.canStart) BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                else ButtonDefaults.outlinedButtonBorder(enabled = false),
        ) {
            Text(stringResource(R.string.local_shuffle))
        }
    }
}
