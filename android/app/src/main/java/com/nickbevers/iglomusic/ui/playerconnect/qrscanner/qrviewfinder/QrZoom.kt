package com.nickbevers.iglomusic.ui.playerconnect.qrscanner.qrviewfinder

import androidx.camera.core.Camera
import java.util.Locale

internal fun clampQrZoom(ratio: Float, min: Float, max: Float): Float = ratio.coerceIn(min, max)

internal fun Camera.setQrZoom(ratio: Float) {
    val state = cameraInfo.zoomState.value ?: return
    val clamped = clampQrZoom(ratio, state.minZoomRatio, state.maxZoomRatio)
    if (clamped != state.zoomRatio) cameraControl.setZoomRatio(clamped)
}

private val QR_ZOOM_PRESETS = listOf(1f, 2f, 3f)

internal data class QrZoomChip(val ratio: Float, val label: String, val selected: Boolean)

internal fun qrZoomChips(ratio: Float, max: Float): List<QrZoomChip> {
    val presets = QR_ZOOM_PRESETS.filter { it <= max }.ifEmpty { listOf(1f) }
    val selected = presets.minBy { kotlin.math.abs(it - ratio) }
    return presets.map { preset ->
        QrZoomChip(preset, qrZoomLabel(if (preset == selected) ratio else preset), preset == selected)
    }
}

internal fun qrZoomLabel(ratio: Float): String =
    String.format(Locale.ROOT, "%.1f", ratio).removeSuffix(".0") + "x"
