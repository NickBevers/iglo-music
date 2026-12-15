package com.nickbevers.iglomusic.ui.library.browsechips

import com.nickbevers.iglomusic.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    phoneOnly: Boolean = false,
    togglePhone: () -> Unit = {},
) {
    val colors = LocalIgloColors.current
    val scheme = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    Row(
        modifier.fillMaxWidth().selectableGroup().horizontalScroll(scroll).padding(horizontal = IgloSpacing.pageMargin),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
    ) {
        androidx.compose.material3.FilterChip(
            selected = phoneOnly, onClick = togglePhone,
            label = { Text(stringResource(R.string.phone_only)) }, shape = IgloRadii.full,
        )
        LibraryCategory.entries.forEach { category ->
            val active = category == selected
            val inView = remember { BringIntoViewRequester() }
            val interactions = remember { MutableInteractionSource() }
            val foreground = if (active) scheme.onPrimary else scheme.onSurfaceVariant
            if (active) LaunchedEffect(scroll.maxValue) { inView.bringIntoView() }
            Box(
                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).bringIntoViewRequester(inView)
                    .selectable(
                        selected = active, interactionSource = interactions, indication = null,
                        role = Role.Tab, onClick = { onSelect(category) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = IgloRadii.full,
                    color = if (active) scheme.primary else colors.card,
                    contentColor = foreground,
                    border = if (active) null else BorderStroke(1.dp, colors.outline),
                ) {
                    Box(
                        Modifier.heightIn(min = 32.dp).clip(IgloRadii.full)
                            .indication(interactions, ripple(color = foreground)).padding(horizontal = IgloSpacing.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(category.label), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}
