package com.nickbevers.iglomusic.ui.playbackbutton

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun PlaybackButton(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    filled: Boolean = false,
    size: Dp = 48.dp,
) {
    val graphic: @Composable () -> Unit = {
        Icon(painterResource(icon), description, Modifier.size(if (size > 48.dp) 32.dp else 24.dp))
    }
    if (filled) {
        FilledIconButton(onClick, Modifier.size(size), enabled = enabled, content = graphic)
    } else {
        IconButton(onClick, Modifier.size(size), enabled = enabled, content = graphic)
    }
}
