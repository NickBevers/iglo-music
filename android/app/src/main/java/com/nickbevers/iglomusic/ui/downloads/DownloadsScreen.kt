package com.nickbevers.iglomusic.ui.downloads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
fun DownloadsScreen() {
    Column(
        modifier = Modifier.padding(IgloSpacing.pageMargin),
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        ScreenHeading(stringResource(R.string.downloads_tab))
        Text(
            text = stringResource(R.string.downloads_later),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
