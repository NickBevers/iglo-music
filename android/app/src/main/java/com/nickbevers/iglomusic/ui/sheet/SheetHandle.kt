package com.nickbevers.iglomusic.ui.sheet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.ui.theme.IgloRadii

/**
 * The bar at the top of a sheet. It only shows that the sheet can be dragged: the sheet itself takes the drag.
 * The default handle could take focus and showed a tooltip, so a tap or the keyboard could select it.
 */
@Composable
internal fun SheetHandle() {
    Box(
        Modifier.padding(vertical = 22.dp).size(width = 32.dp, height = 4.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), IgloRadii.full),
    )
}
