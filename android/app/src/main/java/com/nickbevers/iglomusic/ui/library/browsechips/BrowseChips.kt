package com.nickbevers.iglomusic.ui.library.browsechips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = LocalIgloColors.current
    val scheme = MaterialTheme.colorScheme
    // The trailing control stays put while the chips scroll under it.
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).selectableGroup().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
        ) {
            LibraryCategory.entries.forEach { category ->
                val active = category == selected
                Box(
                    Modifier.heightIn(min = 48.dp).selectable(active, role = Role.Tab) { onSelect(category) },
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
        trailing?.invoke()
    }
}
