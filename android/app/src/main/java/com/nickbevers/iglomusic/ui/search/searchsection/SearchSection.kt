package com.nickbevers.iglomusic.ui.search.searchsection

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun SearchSection(title: String, onSeeAll: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = IgloSpacing.lg, bottom = IgloSpacing.xs).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ScreenHeading(title, Modifier.weight(1f), section = true)
        if (onSeeAll != null) {
            val description = stringResource(R.string.search_see_all_group, title)
            TextButton(
                onSeeAll,
                Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
            ) {
                Text(stringResource(R.string.search_see_all), Modifier.clearAndSetSemantics {})
            }
        }
    }
}
