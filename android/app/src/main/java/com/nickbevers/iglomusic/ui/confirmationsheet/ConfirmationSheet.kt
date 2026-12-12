package com.nickbevers.iglomusic.ui.confirmationsheet

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.sheet.IgloSheet
import com.nickbevers.iglomusic.ui.sheetactiontile.SheetActionTile

@Composable
internal fun ConfirmationSheet(
    @StringRes title: Int,
    message: String,
    @StringRes label: Int,
    description: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    busy: Boolean = false,
    error: (@Composable () -> Unit)? = null,
) {
    IgloSheet(stringResource(title), onDismiss, explanation = message, dismissEnabled = !busy) {
        item("confirm") {
            SheetActionTile(
                R.drawable.ic_sheet_delete, label, description, onConfirm,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy, busy = busy, destructive = true,
            )
        }
        if (error != null) item("error") { error() }
    }
}
