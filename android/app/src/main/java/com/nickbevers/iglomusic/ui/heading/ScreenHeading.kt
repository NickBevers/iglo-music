package com.nickbevers.iglomusic.ui.heading

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow

@Composable
internal fun ScreenHeading(
    title: String,
    modifier: Modifier = Modifier,
    section: Boolean = false,
    maxLines: Int = 3,
) {
    Text(
        title,
        modifier.semantics { heading() },
        style = if (section) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}
