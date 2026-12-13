package com.nickbevers.iglomusic.ui.playerconnect.qrconfirmsheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.sheet.IgloSheet
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun QrConfirmSheet(
    hostPort: String,
    pin: String,
    replacesHost: String?,
    onPair: () -> Unit,
    onCancel: () -> Unit,
) {
    val action = if (replacesHost == null) R.string.remote_pair else R.string.remote_replace_pairing
    IgloSheet(
        title = stringResource(R.string.remote_confirm_qr, hostPort),
        onDismiss = onCancel,
        explanation = replacesHost?.let { stringResource(R.string.remote_replace_pairing_warning, it) },
        footer = {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm, Alignment.End),
            ) {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(onClick = onPair, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(action))
                }
            }
        },
    ) {
        item {
            Text(stringResource(R.string.remote_fingerprint), style = MaterialTheme.typography.labelLarge)
            Text(pin, fontFamily = FontFamily.Monospace)
        }
    }
}
