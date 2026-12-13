package com.nickbevers.iglomusic.ui.home.homesectionheading

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.home.HomeSection
import com.nickbevers.iglomusic.ui.home.label
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun HomeSectionHeading(section: HomeSection, canPlay: Boolean = true, onPlayAll: (() -> Unit)? = null) {
    val title = stringResource(section.label)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f).semantics { heading() },
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
        )
        if (onPlayAll != null) {
            val label = stringResource(R.string.home_play_all_section, title)
            OutlinedButton(
                onClick = onPlayAll,
                enabled = canPlay,
                modifier = Modifier.minimumInteractiveComponentSize().height(36.dp)
                    .semantics { contentDescription = label },
                contentPadding = PaddingValues(horizontal = IgloSpacing.sm),
            ) {
                Text(
                    stringResource(R.string.home_play_all), Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}
