package com.nickbevers.iglomusic.ui.help

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.dialog.IgloDialog

@Composable
fun HelpDialog(onDismiss: () -> Unit) {
    IgloDialog(R.string.help_title, onDismiss) {
        Text(
            text = stringResource(R.string.native_help_instructions),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}
