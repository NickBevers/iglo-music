package com.nickbevers.iglomusic.ui.hiddenlayer

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility

/**
 * Hides a layer that sits under another one, like the app under Now Playing or Now Playing under the open
 * queue. TalkBack skips it. Tab, arrow keys and the D-pad never land in it: focus that would enter it goes
 * to [showing], the layer on top. Focus that was inside when it became hidden moves there too.
 */
internal fun Modifier.hiddenLayer(hidden: Boolean, showing: FocusRequester): Modifier = composed {
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(hidden, hasFocus) {
        if (hidden && hasFocus) showing.requestFocus()
    }
    (if (hidden) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier)
        .focusProperties { if (hidden) onEnter = { showing.requestFocus() } }
        .onFocusChanged { hasFocus = it.hasFocus }
        .focusGroup()
}
