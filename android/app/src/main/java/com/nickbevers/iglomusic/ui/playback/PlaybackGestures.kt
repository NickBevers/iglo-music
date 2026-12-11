package com.nickbevers.iglomusic.ui.playback

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.playbackSwipe(
    horizontal: Boolean,
    onSwipe: (positive: Boolean) -> Unit,
): Modifier {
    val action by rememberUpdatedState(onSwipe)
    return pointerInput(horizontal) {
        var distance = 0f
        val threshold = 48.dp.toPx()
        val end = {
            if (distance >= threshold) action(true)
            if (distance <= -threshold) action(false)
        }
        if (horizontal) {
            detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = end) { _, delta ->
                distance += delta
            }
        } else {
            detectVerticalDragGestures(onDragStart = { distance = 0f }, onDragEnd = end) { _, delta ->
                distance += delta
            }
        }
    }
}
