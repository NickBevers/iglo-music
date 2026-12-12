package com.nickbevers.iglomusic.ui.output.outputbutton

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.playbackbutton.PlaybackButton

@Composable
internal fun OutputButton(remote: Boolean, onClick: () -> Unit) {
    PlaybackButton(
        R.drawable.ic_remote_output,
        stringResource(if (remote) R.string.remote_output_pi_action else R.string.remote_output_action),
        onClick,
        filled = remote,
    )
}
