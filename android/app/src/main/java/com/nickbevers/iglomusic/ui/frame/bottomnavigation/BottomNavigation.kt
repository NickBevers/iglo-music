package com.nickbevers.iglomusic.ui.frame.bottomnavigation

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.ui.frame.Tab
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun BottomNavigation(current: Tab, onTabSelected: (Tab) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    NavigationBar(containerColor = LocalIgloColors.current.sheet) {
        Tab.entries.forEach { tab ->
            NavigationBarItem(
                selected = current == tab,
                onClick = { onTabSelected(tab) },
                icon = {
                    Icon(painterResource(tab.icon), contentDescription = null, modifier = Modifier.size(24.dp))
                },
                label = { Text(stringResource(tab.label)) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = scheme.onPrimary,
                    selectedTextColor = scheme.onSurface,
                    indicatorColor = scheme.primary,
                    unselectedIconColor = scheme.onSurfaceVariant,
                    unselectedTextColor = scheme.onSurfaceVariant,
                ),
            )
        }
    }
}
