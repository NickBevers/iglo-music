package com.nickbevers.iglomusic.ui.playerconnect

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.choicetile.ChoiceTile
import com.nickbevers.iglomusic.ui.dialog.IgloDialog
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.playerconnect.qrconfirmsheet.QrConfirmSheet
import com.nickbevers.iglomusic.ui.connect.OrDivider
import com.nickbevers.iglomusic.ui.playerconnect.qrscanner.QrScanner
import com.nickbevers.iglomusic.ui.playerconnect.playertrustdialog.PlayerTrustDialog
import com.nickbevers.iglomusic.ui.theme.IgloSpacing

@Composable
internal fun PlayerConnectScreen(
    model: PlayerConnectViewModel,
    links: PairingLinks,
    scanOnOpen: Boolean,
    onPaired: (librarySaved: Boolean) -> Unit,
) {
    val loaded by model.settings.collectAsStateWithLifecycle()
    val settings = loaded ?: return
    val state by model.state.collectAsStateWithLifecycle()
    var address by rememberSaveable { mutableStateOf(settings.origin?.url.orEmpty()) }
    var token by remember { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val pendingDelivery by links.pendingDelivery.collectAsStateWithLifecycle()
    var openScanner by rememberSaveable { mutableStateOf(scanOnOpen) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var explainCamera by rememberSaveable { mutableStateOf(false) }
    var cameraError by rememberSaveable { mutableStateOf<Int?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scanning = granted && model.state.value == PlayerConnectViewModel.State.Ready
        cameraError = if (granted) null else R.string.remote_camera_denied
    }
    val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val enabled = state == PlayerConnectViewModel.State.Ready || state is PlayerConnectViewModel.State.Error

    fun startScan() {
        focus.clearFocus()
        model.clearError()
        cameraError = null
        if (cameraGranted) scanning = true else explainCamera = true
    }

    LaunchedEffect(openScanner) {
        if (openScanner) {
            openScanner = false
            startScan()
        }
    }

    LaunchedEffect(state) {
        if (state == PlayerConnectViewModel.State.Saved || state == PlayerConnectViewModel.State.SavedWithLibrary) {
            token = ""
            onPaired(state == PlayerConnectViewModel.State.SavedWithLibrary)
        }
    }

    LaunchedEffect(pendingDelivery, state) {
        if (pendingDelivery != 0L && model.receiveLink(links)) {
            focus.clearFocus()
            scanning = false
            explainCamera = false
            cameraError = null
        }
    }

    if (scanning && cameraGranted && state == PlayerConnectViewModel.State.Ready) {
        QrScanner(onPairing = {
            scanning = false
            model.confirmQr(it)
        }, onCancel = { scanning = false })
        return
    }

    if (explainCamera) {
        IgloDialog(
            title = R.string.remote_scan_qr,
            onDismiss = { explainCamera = false },
            confirmLabel = R.string.remote_camera_allow,
            dismissLabel = android.R.string.cancel,
            onConfirm = {
                explainCamera = false
                permission.launch(Manifest.permission.CAMERA)
            },
        ) { Text(stringResource(R.string.remote_camera_reason)) }
    }

    (state as? PlayerConnectViewModel.State.ConfirmQr)?.let { pairing ->
        QrConfirmSheet(
            pairing,
            onPair = {
                if (model.state.value === pairing) links.take()
                model.pairQr(pairing)
            },
            onCancel = {
                if (model.state.value === pairing) links.take()
                model.cancelQr(pairing)
            },
        )
    }

    (state as? PlayerConnectViewModel.State.NeedsTrust)?.let { key ->
        PlayerTrustDialog(key, onTrust = {
            pin = key.pin
            model.trustKey()
        }, onCancel = model::cancelTrust)
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(IgloSpacing.pageMargin),
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.md),
    ) {
        ScreenHeading(stringResource(R.string.remote_pair_title))
        OutlinedTextField(
            address, {
                address = it
                model.clearError()
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.remote_address)) },
            placeholder = { Text(stringResource(R.string.remote_address_example)) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        OutlinedTextField(
            token, { token = it; model.clearError() },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.remote_token)) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            pin, { pin = it; model.clearError() },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.remote_fingerprint)) },
            supportingText = {
                val hint = if (address == settings.origin?.url && settings.fingerprint != null) {
                    R.string.remote_saved_fingerprint_hint
                } else R.string.remote_fingerprint_hint
                Text(stringResource(hint))
            },
            enabled = enabled,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        )
        Button(
            enabled = enabled,
            onClick = {
                focus.clearFocus()
                model.test(address, token.takeIf(String::isNotEmpty), pin)
            },
        ) { Text(stringResource(R.string.remote_test)) }
        val message = when (val result = state) {
            PlayerConnectViewModel.State.Testing -> R.string.remote_connecting
            is PlayerConnectViewModel.State.Error -> result.problem.stringRes()
            else -> null
        }
        message?.let {
            Text(
                stringResource(it),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = if (state is PlayerConnectViewModel.State.Error) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OrDivider()
        ChoiceTile(
            icon = R.drawable.ic_scan_qr,
            label = R.string.remote_scan_qr,
            enabled = enabled,
            onClick = {
                focus.clearFocus()
                startScan()
            },
        )
        cameraError?.let {
            Text(
                stringResource(it),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private fun PlayerConnectViewModel.Problem.stringRes(): Int = when (this) {
    PlayerConnectViewModel.Problem.ADDRESS -> R.string.remote_invalid_address
    PlayerConnectViewModel.Problem.PIN -> R.string.remote_invalid_pin
    PlayerConnectViewModel.Problem.PIN_MISMATCH -> R.string.remote_pin_mismatch
    PlayerConnectViewModel.Problem.TOKEN -> R.string.remote_check_token
    PlayerConnectViewModel.Problem.UNREACHABLE -> R.string.remote_unreachable
    PlayerConnectViewModel.Problem.STORAGE -> R.string.remote_save_failed
    PlayerConnectViewModel.Problem.RESPONSE -> R.string.remote_bad_response
    PlayerConnectViewModel.Problem.INVALID_QR -> R.string.remote_invalid_qr
    PlayerConnectViewModel.Problem.EXPIRED_CODE -> R.string.remote_expired_code
    PlayerConnectViewModel.Problem.TOO_MANY_TRIES -> R.string.remote_too_many_tries
    PlayerConnectViewModel.Problem.QR_UNREACHABLE -> R.string.remote_not_answering
}
