package com.nickbevers.iglomusic.ui.phonemark

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R

@Composable
internal fun PhoneMark() {
    Icon(painterResource(R.drawable.ic_phone_song), stringResource(R.string.phone_only),
        Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
}
