package com.nickbevers.iglomusic.ui.frame.bottomnavigation

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.ShortNavigationBarItemDefaults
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
    // The short bar is 64 dp, against 80 dp for the standard one. Nick found the
    // standard bar too tall for three tabs.
    ShortNavigationBar(containerColor = LocalIgloColors.current.sheet) {
        Tab.entries.forEach { tab ->
            ShortNavigationBarItem(
                selected = current == tab,
                onClick = { onTabSelected(tab) },
                icon = {
                    Icon(painterResource(tab.icon), contentDescription = null, modifier = Modifier.size(24.dp))
                },
                label = { Text(stringResource(tab.label)) },
                colors = ShortNavigationBarItemDefaults.colors(
                    selectedIconColor = scheme.onPrimary,
                    selectedTextColor = scheme.onSurface,
                    selectedIndicatorColor = scheme.primary,
                    unselectedIconColor = scheme.onSurfaceVariant,
                    unselectedTextColor = scheme.onSurfaceVariant,
                ),
            )
        }
    }
}
