package com.nickbevers.iglomusic.ui.library.searchfield

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun LibrarySearchField(
    query: TextFieldValue,
    searchSongs: Boolean,
    onQueryChange: (TextFieldValue) -> Unit,
) {
    val focus = LocalFocusManager.current
    val hint = stringResource(if (searchSongs) R.string.library_search_songs else R.string.library_search)
    val modifier = Modifier.fillMaxWidth().padding(top = IgloSpacing.sm)
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = if (searchSongs) modifier.semantics { contentDescription = hint } else modifier,
        label = if (searchSongs) null else ({ Text(hint) }),
        placeholder = if (searchSongs) ({ Text(hint) }) else null,
        leadingIcon = { Icon(painterResource(R.drawable.ic_library_search), contentDescription = null) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = IgloRadii.full,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = LocalIgloColors.current.card,
            unfocusedContainerColor = LocalIgloColors.current.card,
        ),
    )
}
