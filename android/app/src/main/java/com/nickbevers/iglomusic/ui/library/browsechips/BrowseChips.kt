package com.nickbevers.iglomusic.ui.library.browsechips

import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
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
        val scroll = rememberScrollState()
        val fade = 24.dp
        Row(
            Modifier.weight(1f)
                // Fade the chips out at the right edge while more of them wait there, so the row reads
                // as scrolling instead of cut off. The check runs in the draw phase, not on every scroll.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (scroll.canScrollForward) {
                        val width = fade.toPx()
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(Color.Black, Color.Transparent),
                                startX = size.width - width,
                                endX = size.width,
                            ),
                            topLeft = Offset(size.width - width, 0f),
                            size = Size(width, size.height),
                            blendMode = BlendMode.DstIn,
                        )
                    }
                }
                .selectableGroup().horizontalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
        ) {
            LibraryCategory.entries.forEach { category ->
                val active = category == selected
                // Keep the selected chip in view. A trailing icon narrows the row, so the last chip
                // would otherwise sit under the fade. maxValue changes once that icon is laid out.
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
        trailing?.invoke()
    }
}
