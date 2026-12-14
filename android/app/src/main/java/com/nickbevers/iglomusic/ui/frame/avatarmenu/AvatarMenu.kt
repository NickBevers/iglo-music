package com.nickbevers.iglomusic.ui.frame.avatarmenu

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun AvatarMenu(
    menuWidth: Dp,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
    onConnect: () -> Unit,
    onOutput: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_menu_avatar), stringResource(R.string.avatar_menu_action), Modifier.size(24.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(menuWidth.coerceAtLeast(48.dp)),
            shape = MaterialTheme.shapes.medium,
            containerColor = LocalIgloColors.current.sheet,
        ) {
            listOf(
                Triple(R.string.settings_action, android.R.drawable.ic_menu_preferences, onSettings),
                Triple(R.string.help_action, android.R.drawable.ic_menu_help, onHelp),
                Triple(R.string.library_connection_action, R.drawable.ic_tab_library, onConnect),
                Triple(R.string.remote_output_action, R.drawable.ic_remote_output, onOutput),
            ).forEach { (label, icon, action) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    trailingIcon = { Icon(painterResource(icon), null, Modifier.size(24.dp)) },
                    onClick = {
                        expanded = false
                        action()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}
