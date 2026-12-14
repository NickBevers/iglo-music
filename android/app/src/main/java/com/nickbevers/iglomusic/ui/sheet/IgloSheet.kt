package com.nickbevers.iglomusic.ui.sheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IgloSheet(
    title: String,
    onDismiss: () -> Unit,
    explanation: String? = null,
    dismissEnabled: Boolean = true,
    footer: (@Composable () -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
    itemSpacing: Dp = IgloSpacing.md,
    content: LazyListScope.() -> Unit,
) {
    val canDismiss by rememberUpdatedState(dismissEnabled)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss },
    )
    ModalBottomSheet(
        onDismissRequest = { if (canDismiss) onDismiss() },
        sheetState = sheet,
        containerColor = LocalIgloColors.current.sheet,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = { SheetHandle() },
    ) {
        IgloSheetContent(
            title = title,
            onDismiss = onDismiss,
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            explanation = explanation,
            dismissEnabled = dismissEnabled,
            footer = footer,
            header = header,
            itemSpacing = itemSpacing,
            content = content,
        )
    }
}

@Composable
private fun IgloSheetContent(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier,
    explanation: String?,
    dismissEnabled: Boolean,
    footer: (@Composable () -> Unit)?,
    header: (@Composable () -> Unit)?,
    itemSpacing: Dp,
    content: LazyListScope.() -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    var focusClose by remember(title) { mutableStateOf(true) }
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(start = IgloSpacing.xl, end = IgloSpacing.xl, bottom = IgloSpacing.xs),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        item("heading") {
            if (header != null) {
                header()
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
                        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                        if (explanation != null) {
                            Text(
                                explanation,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        enabled = dismissEnabled,
                        modifier = Modifier.size(48.dp).focusRequester(closeFocus),
                    ) {
                        Icon(painterResource(R.drawable.ic_sheet_close), stringResource(R.string.playlist_sheet_close))
                    }
                }
                LaunchedEffect(dismissEnabled) {
                    if (dismissEnabled && focusClose) {
                        closeFocus.requestFocus()
                        focusClose = false
                    }
                }
            }
        }
        content()
    }
    if (footer != null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = IgloSpacing.xl).padding(bottom = IgloSpacing.xs)) {
            footer()
        }
    }
}
