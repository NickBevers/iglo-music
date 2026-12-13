package com.nickbevers.iglomusic.ui.settings.clearhistorysetting

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.history.ListeningHistory
import com.nickbevers.iglomusic.ui.confirmationsheet.ConfirmationSheet
import com.nickbevers.iglomusic.ui.confirmationsheet.rememberConfirmationSheetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ClearHistorySetting(history: ListeningHistory) {
    val confirmation = rememberConfirmationSheetState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    TextButton(onClick = {
        failed = false
        confirmation.open()
    }) {
        Text(stringResource(R.string.clear_history))
    }
    if (confirmation.visible) {
        ConfirmationSheet(
            title = R.string.clear_history,
            message = stringResource(R.string.clear_history_message),
            label = R.string.clear_history,
            description = stringResource(R.string.clear_history_description),
            onDismiss = confirmation::dismiss,
            onConfirm = {
                busy = true
                failed = false
                scope.launch {
                    try {
                        history.clear()
                        confirmation.dismiss()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        busy = false
                    }
                }
            },
            busy = busy,
            error = if (failed) {
                { Text(stringResource(R.string.clear_history_error), color = MaterialTheme.colorScheme.error) }
            } else null,
        )
    }
}
