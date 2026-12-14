package com.nickbevers.iglomusic.ui.browsing.refreshablelibrary

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.nickbevers.iglomusic.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RefreshableLibrary(
    isRefreshing: Boolean,
    onRefresh: () -> Boolean,
    enabled: Boolean = true,
    content: @Composable (Modifier) -> Unit,
) {
    if (!enabled) {
        Box(Modifier.fillMaxSize()) { content(Modifier) }
        return
    }
    val state = rememberPullToRefreshState()
    val label = stringResource(R.string.library_refresh)
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = { onRefresh() },
        modifier = Modifier.fillMaxSize(),
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                color = MaterialTheme.colorScheme.primary,
            )
        },
    ) {
        content(Modifier.semantics {
            customActions = listOf(CustomAccessibilityAction(label, onRefresh))
        })
    }
}
