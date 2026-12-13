package com.nickbevers.iglomusic.ui.playerconnect.qrscanner.qrviewfinder

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlin.math.abs

internal suspend fun PointerInputScope.detectQrCameraGestures(
    onZoom: (Float) -> Unit,
    onTap: (Offset) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    down.consume()
    var canTap = currentEvent.changes.count { it.pressed } == 1
    var pendingZoom = 1f
    var pastZoomSlop = false
    do {
        val event = awaitPointerEvent()
        if (event.changes.any { it.isConsumed }) break
        if (event.changes.count { it.pressed || it.previousPressed } > 1) {
            canTap = false
            pendingZoom *= event.calculateZoom()
            val span = event.calculateCentroidSize(useCurrent = false)
            if (pastZoomSlop || abs(1f - pendingZoom) * span > viewConfiguration.touchSlop) {
                pastZoomSlop = true
                if (pendingZoom != 1f) onZoom(pendingZoom)
                pendingZoom = 1f
                event.changes.forEach { it.consume() }
            }
        } else if (canTap) {
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            val distance = (change.position - down.position).getDistance()
            canTap = distance <= viewConfiguration.touchSlop
            if (canTap && !change.pressed) {
                change.consume()
                if (change.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                    onTap(change.position)
                }
            }
        }
    } while (event.changes.any { it.pressed })
}
