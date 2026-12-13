package com.nickbevers.iglomusic.ui.search.searchbar

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun SearchBar(
    query: String,
    firstOpen: Boolean,
    onOpened: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onBack: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(firstOpen) {
        if (firstOpen) {
            withFrameNanos { }
            focus.requestFocus()
            keyboard?.show()
            onOpened()
        }
    }
    val label = stringResource(R.string.search_action)
    Row(
        Modifier.fillMaxWidth().padding(end = IgloSpacing.pageMargin, bottom = IgloSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = {
            keyboard?.hide()
            onBack()
        }, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_frame_back), stringResource(R.string.go_back))
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = label },
            placeholder = { Text(stringResource(R.string.library_search)) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = {
                        onQueryChange("")
                        focus.requestFocus()
                        keyboard?.show()
                    }, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_sheet_close), stringResource(R.string.search_clear_query))
                    }
                }
            } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            shape = IgloRadii.full,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = LocalIgloColors.current.card,
                unfocusedContainerColor = LocalIgloColors.current.card,
            ),
        )
    }
}
