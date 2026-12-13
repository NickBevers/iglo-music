package com.nickbevers.iglomusic.ui.playerconnect.qrscanner

import androidx.activity.compose.BackHandler
import androidx.camera.core.Camera
import androidx.camera.core.SurfaceRequest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.connection.QrPairing
import com.nickbevers.iglomusic.ui.playerconnect.qrscanner.qrviewfinder.QrViewfinder
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import kotlinx.coroutines.delay

@Composable
internal fun QrScanner(onPairing: (QrPairing) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val camera = remember(context) { QrCamera(context) }
    val currentOnPairing by rememberUpdatedState(onPairing)
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var invalidScan by remember { mutableIntStateOf(0) }
    val instruction = stringResource(R.string.remote_scan_instruction)

    DisposableEffect(camera, owner) {
        camera.start(
            owner,
            onSurfaceRequest = { surfaceRequest = it },
            onCameraBound = { boundCamera = it },
            onPairing = { currentOnPairing(it) },
            onInvalidCode = {
                error = R.string.remote_invalid_qr
                invalidScan++
            },
            onFailure = { error = R.string.remote_camera_unavailable },
        )
        onDispose { camera.stop() }
    }

    LaunchedEffect(invalidScan) {
        if (invalidScan > 0) {
            // Clear the live region before the next scan can report the same error.
            delay(2_500)
            if (error == R.string.remote_invalid_qr) error = null
        }
    }

    val cancel = {
        camera.stop()
        onCancel()
    }
    BackHandler(onBack = cancel)
    Column(
        Modifier.fillMaxSize().padding(IgloSpacing.pageMargin).semantics { paneTitle = instruction },
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.md),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                instruction,
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            IconButton(onClick = cancel, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_sheet_close), stringResource(R.string.remote_cancel_scan))
            }
        }
        surfaceRequest?.let { request ->
            QrViewfinder(
                surfaceRequest = request,
                camera = boundCamera,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
        Text(
            error?.let { stringResource(it) }.orEmpty(),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
        )
    }
}
