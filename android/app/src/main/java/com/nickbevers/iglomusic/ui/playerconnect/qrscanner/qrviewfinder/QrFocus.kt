package com.nickbevers.iglomusic.ui.playerconnect.qrscanner.qrviewfinder

import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.MeteringPoint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import java.util.concurrent.TimeUnit

internal fun <T> mapTapToMeteringPoint(
    tap: Offset,
    surfaceSize: IntSize,
    transform: (Offset) -> Offset,
    createPoint: (Float, Float) -> T,
): T? {
    val point = transform(tap)
    if (point.x !in 0f..surfaceSize.width.toFloat() || point.y !in 0f..surfaceSize.height.toFloat()) {
        return null
    }
    return createPoint(point.x, point.y)
}

internal fun Camera.focusAt(point: MeteringPoint): Boolean {
    // Exposure metering alone can be supported on a fixed focus camera.
    val focusOnly = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build()
    if (!cameraInfo.isFocusMeteringSupported(focusOnly)) return false
    val action = FocusMeteringAction.Builder(point)
        .setAutoCancelDuration(5, TimeUnit.SECONDS)
        .build()
    cameraControl.startFocusAndMetering(action)
    return true
}
