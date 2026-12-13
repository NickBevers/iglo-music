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
import com.nickbevers.iglomusic.ui.playerconnect.PlayerConnectViewModel
import com.nickbevers.iglomusic.ui.sheet.IgloSheet
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun QrConfirmSheet(
    pairing: PlayerConnectViewModel.State.ConfirmQr,
    onPair: () -> Unit,
    onCancel: () -> Unit,
) {
    val library = pairing.library
    val action = when {
        pairing.replacesHost != null || library?.replacesHome != null -> R.string.remote_replace_pairing
        library == null -> R.string.remote_pair_continue
        else -> R.string.remote_pair
    }
    IgloSheet(
        title = stringResource(R.string.remote_confirm_qr, pairing.hostPort),
        onDismiss = onCancel,
        explanation = pairing.replacesHost?.let { stringResource(R.string.remote_replace_pairing_warning, it) },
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
            Text(pairing.pin, fontFamily = FontFamily.Monospace)
        }
        if (library != null) {
            item {
                Text(stringResource(R.string.remote_pair_library, library.address.url.removeSuffix("/")))
                Text(stringResource(R.string.library_fingerprint_title), style = MaterialTheme.typography.labelLarge)
                Text(
                    "${library.fingerprint.take(9)} … ${library.fingerprint.takeLast(9)}",
                    fontFamily = FontFamily.Monospace,
                )
                library.replacesHome?.let {
                    Text(stringResource(R.string.remote_replace_library_warning, it.url.removeSuffix("/")))
                }
                if (pairing.storageError) {
                    Text(stringResource(R.string.remote_library_save_failed), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
