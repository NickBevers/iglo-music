package com.nickbevers.iglomusic.ui.playlists.playlistnamefield

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.offline.playlists.PlaylistNameError
import com.nickbevers.iglomusic.ui.playlists.PlaylistDialog
import com.nickbevers.iglomusic.ui.playlists.playlistdialogerror.PlaylistDialogError

@Composable
internal fun PlaylistNameField(
    state: PlaylistDialog,
    onName: (String) -> Unit,
    onSave: () -> Unit,
    showRequestError: Boolean = true,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
) {
    val error = state.nameError?.text() ?: state.error.takeIf { showRequestError }
    OutlinedTextField(
        value = state.name,
        onValueChange = onName,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.playlist_name)) },
        singleLine = true,
        enabled = !state.busy,
        isError = error != null,
        supportingText = error?.let { message -> { PlaylistDialogError(message) } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSave() }),
        colors = colors,
    )
}

@StringRes
private fun PlaylistNameError.text(): Int = when (this) {
    PlaylistNameError.LENGTH -> R.string.playlist_name_length
    PlaylistNameError.OUTER_SPACE -> R.string.playlist_name_space
    PlaylistNameError.LEADING_DOT -> R.string.playlist_name_dot
    PlaylistNameError.SLASH -> R.string.playlist_name_slash
    PlaylistNameError.CONTROL -> R.string.playlist_name_line
}
