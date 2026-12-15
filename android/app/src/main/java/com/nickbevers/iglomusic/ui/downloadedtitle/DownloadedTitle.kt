package com.nickbevers.iglomusic.ui.downloadedtitle

import com.nickbevers.iglomusic.ui.phonemark.PhoneMark
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.nickbevers.iglomusic.ui.downloadedmark.DownloadedMark
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun DownloadedTitle(
    title: String,
    downloaded: Boolean,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    phone: Boolean = false,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier.weight(1f, fill = false), style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        if (phone) PhoneMark() else if (downloaded) DownloadedMark()
    }
}
