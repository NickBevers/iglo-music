package com.nickbevers.iglomusic.ui.search.recentsearches

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.albumgrid.fullWidth
import com.nickbevers.iglomusic.ui.albumgrid.fullWidthItems
import com.nickbevers.iglomusic.ui.heading.ScreenHeading

internal fun LazyGridScope.recentSearches(
    recents: List<String>,
    onClear: () -> Unit,
    onSelect: (String) -> Unit,
) {
    if (recents.isEmpty()) return
    fullWidth("recent-heading") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ScreenHeading(stringResource(R.string.search_recents), Modifier.weight(1f), section = true)
            val description = stringResource(R.string.search_clear_recents)
            TextButton(
                onClear,
                Modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
            ) {
                Text(stringResource(R.string.search_clear), Modifier.clearAndSetSemantics {})
            }
        }
    }
    fullWidthItems(recents, key = { "recent:$it" }) { recent ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onSelect(recent) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(recent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
