package com.nickbevers.iglomusic.ui.frame.avatarmenu

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun AvatarMenu(
    onSettings: () -> Unit,
    onHelp: () -> Unit,
    onConnect: () -> Unit,
    onOutput: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = LocalIgloColors.current
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(48.dp).border(1.dp, colors.outline, CircleShape),
            colors = IconButtonDefaults.iconButtonColors(containerColor = colors.card),
        ) {
            Icon(painterResource(R.drawable.ic_menu_avatar), stringResource(R.string.avatar_menu_action))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.medium,
            containerColor = colors.sheet,
        ) {
            listOf(
                R.string.settings_action to onSettings,
                R.string.help_action to onHelp,
                R.string.library_connection_action to onConnect,
                R.string.remote_output_action to onOutput,
            ).forEach { (label, action) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        expanded = false
                        action()
                    },
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                )
            }
        }
    }
}
