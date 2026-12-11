package com.nickbevers.iglomusic.ui.downloads.downloadmenu

import androidx.annotation.StringRes
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.ui.dialog.IgloDialog
import com.nickbevers.iglomusic.ui.downloads.DownloadsViewModel

@Composable
internal fun DownloadMenu(
    item: PinEntity,
    downloads: DownloadsViewModel,
    expanded: Boolean,
    onDismiss: () -> Unit,
    @StringRes refreshLabel: Int? = null,
) {
    var confirming by rememberSaveable(item.kind, item.key) { mutableStateOf(false) }
    val removeDescription = stringResource(R.string.download_remove_description, item.title)
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (refreshLabel != null) {
            val description = stringResource(
                if (refreshLabel == R.string.retry_action) R.string.download_retry_description
                else R.string.download_refresh_description,
                item.title,
            )
            DropdownMenuItem(
                text = { Text(stringResource(refreshLabel)) },
                modifier = Modifier.semantics { contentDescription = description },
                onClick = {
                    onDismiss()
                    downloads.refresh(item)
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.download_remove)) },
            modifier = Modifier.semantics { contentDescription = removeDescription },
            onClick = {
                onDismiss()
                confirming = true
            },
        )
    }

    if (confirming) {
        IgloDialog(
            title = R.string.download_remove,
            onDismiss = { confirming = false },
            confirmLabel = R.string.download_remove,
            confirmDescription = removeDescription,
            onConfirm = {
                confirming = false
                downloads.remove(item)
            },
            dismissLabel = R.string.cancel_action,
        ) {
            Text(stringResource(R.string.download_remove_message, item.title))
        }
    }
}
