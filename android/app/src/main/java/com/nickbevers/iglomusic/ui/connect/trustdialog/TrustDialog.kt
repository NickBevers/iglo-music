package com.nickbevers.iglomusic.ui.connect.trustdialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.connect.ConnectState
import com.nickbevers.iglomusic.ui.dialog.IgloDialog
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun TrustDialog(key: ConnectState.CheckKey, onTrust: () -> Unit, onCancel: () -> Unit) {
    IgloDialog(
        title = R.string.library_fingerprint_title,
        onDismiss = onCancel,
        confirmLabel = if (key.changed) R.string.library_trust_new_key_action else R.string.library_trust_action,
        onConfirm = onTrust,
        dismissLabel = R.string.cancel_action,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
            if (key.changed) Text(stringResource(R.string.library_key_changed))
            Text(stringResource(R.string.library_fingerprint_check))
            Text(key.address.url)
            val spoken = key.fingerprint.split(' ').joinToString(", ") { group ->
                group.toList().joinToString(" ")
            }
            Text(
                key.fingerprint,
                modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}
