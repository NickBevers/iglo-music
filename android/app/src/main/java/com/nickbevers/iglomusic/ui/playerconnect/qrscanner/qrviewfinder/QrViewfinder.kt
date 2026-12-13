package com.nickbevers.iglomusic.ui.playerconnect.qrscanner.qrviewfinder

import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.ZoomState
import androidx.camera.viewfinder.compose.MutableCoordinateTransformer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.delay

@Composable
internal fun QrViewfinder(surfaceRequest: SurfaceRequest, camera: Camera?, modifier: Modifier = Modifier) {
    val owner = LocalLifecycleOwner.current
    val transformer = remember(surfaceRequest) { MutableCoordinateTransformer() }
    val resolution = surfaceRequest.resolution
    val bounds = IntSize(resolution.width, resolution.height)
    val pointFactory = remember(bounds) {
        SurfaceOrientedMeteringPointFactory(bounds.width.toFloat(), bounds.height.toFloat())
    }
    val zoom = camera?.cameraInfo?.zoomState
    var zoomState by remember(zoom) { mutableStateOf(zoom?.value) }
    var focus by remember(surfaceRequest, camera) { mutableStateOf<FocusFeedback?>(null) }
    val viewfinderDescription = stringResource(R.string.remote_camera_viewfinder)
    val colors = MaterialTheme.colorScheme

    DisposableEffect(zoom, owner) {
        val observer = Observer<ZoomState> { zoomState = it }
        zoom?.observe(owner, observer)
        onDispose { zoom?.removeObserver(observer) }
    }

    LaunchedEffect(focus) {
        if (focus != null) {
            delay(600)
            focus = null
        }
    }

    Box(modifier.clipToBounds()) {
        CameraXViewfinder(
            surfaceRequest = surfaceRequest,
            coordinateTransformer = transformer,
            modifier = Modifier.matchParentSize()
                .semantics { contentDescription = viewfinderDescription }
                .pointerInput(surfaceRequest, camera) {
                    if (camera == null) return@pointerInput
                    detectQrCameraGestures(
                        onZoom = { scale ->
                            zoom?.value?.let { camera.setQrZoom(it.zoomRatio * scale) }
                        },
                        onTap = { tap ->
                            val point = mapTapToMeteringPoint(
                                tap,
                                bounds,
                                transform = { with(transformer) { it.transform() } },
                                createPoint = pointFactory::createPoint,
                            )
                            if (point != null && camera.focusAt(point)) {
                                focus = FocusFeedback(tap)
                            }
                        },
                    )
                },
        )
        focus?.let { feedback ->
            Canvas(Modifier.matchParentSize()) {
                drawCircle(colors.surface, 22.dp.toPx(), feedback.position, style = Stroke(4.dp.toPx()))
                drawCircle(colors.onSurface, 22.dp.toPx(), feedback.position, style = Stroke(2.dp.toPx()))
            }
        }
        zoomState?.let { state ->
            Row(
                Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = IgloSpacing.sm)
                    .background(colors.surface, CircleShape)
                    .padding(horizontal = IgloSpacing.xs)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
            ) {
                for (chip in qrZoomChips(state.zoomRatio, state.maxZoomRatio)) {
                    val description = stringResource(R.string.remote_camera_zoom, qrZoomLabel(chip.ratio))
                    val chipStyle = if (chip.selected) {
                        Modifier.background(colors.primary, CircleShape)
                    } else {
                        Modifier.border(1.dp, colors.outline, CircleShape)
                    }
                    Box(
                        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .selectable(chip.selected, role = Role.RadioButton) { camera?.setQrZoom(chip.ratio) }
                            .semantics { contentDescription = description },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.sizeIn(minWidth = 36.dp).height(32.dp)
                                .then(chipStyle)
                                .padding(horizontal = IgloSpacing.sm),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                chip.label,
                                Modifier.clearAndSetSemantics {},
                                color = if (chip.selected) colors.onPrimary else colors.onSurface,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

private class FocusFeedback(val position: Offset)
