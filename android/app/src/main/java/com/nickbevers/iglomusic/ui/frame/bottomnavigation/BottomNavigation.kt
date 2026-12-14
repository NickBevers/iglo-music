package com.nickbevers.iglomusic.ui.frame.bottomnavigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.ui.frame.Tab
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

private val pillSpring = spring<Float>(stiffness = Spring.StiffnessMedium)
private val colorSpring = spring<Color>(stiffness = Spring.StiffnessMedium)

// Material's short bar is 64 dp with fixed inner padding, and its labels clip when it is made
// shorter. Nick found 64 dp too tall for three tabs, so this bar draws its own 56 dp row.
@Composable
internal fun BottomNavigation(current: Tab, onTabSelected: (Tab) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(LocalIgloColors.current.sheet)
            .navigationBarsPadding()
            .height(56.dp)
            .selectableGroup(),
    ) {
        Tab.entries.forEach { tab ->
            BottomTab(tab, selected = current == tab, Modifier.weight(1f)) { onTabSelected(tab) }
        }
    }
}

@Composable
private fun BottomTab(tab: Tab, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pillProgress by animateFloatAsState(
        if (selected) 1f else 0f,
        animationSpec = pillSpring,
    )
    val iconTint by animateColorAsState(
        if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
        animationSpec = colorSpring,
    )
    val labelColor by animateColorAsState(
        if (selected) scheme.onSurface else scheme.onSurfaceVariant,
        animationSpec = colorSpring,
    )
    Column(
        modifier
            .fillMaxHeight()
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier
                .width(52.dp)
                .height(28.dp)
                .clip(CircleShape)
                // Center the ripple since press coordinates belong to the whole tab.
                .indication(interactionSource, ripple(bounded = false)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        val progress = pillProgress
                        scaleX = 0.5f + 0.5f * progress
                        alpha = progress
                    }
                    .background(scheme.primary, CircleShape),
            )
            Icon(
                painterResource(tab.icon),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            stringResource(tab.label),
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            maxLines = 1,
        )
    }
}
