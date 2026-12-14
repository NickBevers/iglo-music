package com.nickbevers.iglomusic.ui.library.browsechips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.ui.library.LibraryCategory
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun BrowseChips(
    selected: LibraryCategory,
    onSelect: (LibraryCategory) -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalIgloColors.current
    val scheme = MaterialTheme.colorScheme
    // The chips scroll to the screen edge, like YouTube Music: the margin sits inside the scroll
    // area, so chips slide off the edge instead of stopping at a margin. A trailing control (sort,
    // new playlist) stays in view at the end, and the chips slide up to it.
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val scroll = rememberScrollState()
        Row(
            Modifier.weight(1f).selectableGroup().horizontalScroll(scroll).padding(
                start = IgloSpacing.pageMargin,
                end = if (trailing == null) IgloSpacing.pageMargin else IgloSpacing.sm,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
        ) {
            LibraryCategory.entries.forEach { category ->
                val active = category == selected
                // Keep the selected chip in view. A trailing control narrows the row, so the last chip
                // could otherwise sit out of view. maxValue changes once that control is laid out.
                val inView = remember { BringIntoViewRequester() }
                if (active) LaunchedEffect(scroll.maxValue) { inView.bringIntoView() }
                Box(
                    Modifier.heightIn(min = 48.dp).bringIntoViewRequester(inView)
                        .selectable(active, role = Role.Tab) { onSelect(category) },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = IgloRadii.full,
                        color = if (active) scheme.primary else colors.card,
                        contentColor = if (active) scheme.onPrimary else scheme.onSurfaceVariant,
                        border = if (active) null else BorderStroke(1.dp, colors.outline),
                    ) {
                        Box(
                            Modifier.heightIn(min = 32.dp).padding(horizontal = IgloSpacing.md),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(stringResource(category.label), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
        if (trailing != null) Box(Modifier.padding(end = IgloSpacing.xs)) { trailing() }
    }
}
