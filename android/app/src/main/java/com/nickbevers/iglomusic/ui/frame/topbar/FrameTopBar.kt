package com.nickbevers.iglomusic.ui.frame.topbar

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.frame.avatarmenu.AvatarMenu
import com.nickbevers.iglomusic.ui.theme.IgloRadii
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FrameTopBar(
    @StringRes title: Int,
    onSearch: (() -> Unit)?,
    leadingActions: @Composable () -> Unit,
    showBack: Boolean,
    showMenu: Boolean,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
    onConnect: () -> Unit,
    onOutput: () -> Unit,
) {
    val colors = LocalIgloColors.current
    // The app bar already adds 4 dp at each edge.
    val edgeInset = IgloSpacing.pageMargin - 4.dp
    val insets = TopAppBarDefaults.windowInsets
    val insetsPadding = insets.asPaddingValues()
    val direction = LocalLayoutDirection.current
    BoxWithConstraints {
        val menuWidth = maxWidth - IgloSpacing.pageMargin * 2 -
            insetsPadding.calculateStartPadding(direction) - insetsPadding.calculateEndPadding(direction)
        TopAppBar(
            title = {
                Text(
                    stringResource(title), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                if (showBack) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_frame_back), stringResource(R.string.go_back))
                    }
                } else {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.CenterStart) {
                        Box(
                            Modifier.size(36.dp).background(colors.markTile, RoundedCornerShape(IgloRadii.normal)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(R.drawable.ic_iglo_mark), contentDescription = null, tint = colors.mark)
                        }
                    }
                }
            },
            actions = {
                leadingActions()
                if (onSearch != null) {
                    IconButton(onClick = onSearch, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_library_search), stringResource(R.string.search_action))
                    }
                }
                if (showMenu) AvatarMenu(menuWidth, onSettings, onHelp, onConnect, onOutput)
            },
            windowInsets = insets.add(WindowInsets(left = edgeInset, right = edgeInset)),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
    }
}
