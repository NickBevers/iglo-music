package com.nickbevers.iglomusic.ui.itemsheet

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics

@Composable
internal fun Modifier.itemLongPress(label: String, onOpen: () -> Unit): Modifier {
    val haptics = LocalHapticFeedback.current
    val open by rememberUpdatedState(onOpen)
    return pointerInput(haptics) {
        detectTapGestures(onLongPress = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            open()
        })
    }.semantics {
        onLongClick(label) {
            open()
            true
        }
    }
}
