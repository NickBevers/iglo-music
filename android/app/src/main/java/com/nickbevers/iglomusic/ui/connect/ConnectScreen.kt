package com.nickbevers.iglomusic.ui.connect

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.library.LibraryAddress
import com.nickbevers.iglomusic.library.LibraryConnection
import com.nickbevers.iglomusic.ui.choicetile.ChoiceTile
import com.nickbevers.iglomusic.ui.connect.trustdialog.TrustDialog
import com.nickbevers.iglomusic.ui.heading.ScreenHeading
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors

@Composable
internal fun ConnectScreen(
    model: ConnectViewModel,
    onScanTvCode: (String?) -> Unit,
    onConnected: (LibraryConnection.Result.Connected) -> Unit,
) {
    val savedAddresses by model.addresses.collectAsStateWithLifecycle()
    val addresses = savedAddresses ?: return
    var home by rememberSaveable { mutableStateOf(addresses.home?.url.orEmpty()) }
    var away by rememberSaveable { mutableStateOf(addresses.away?.url.orEmpty()) }
    val usesCleartext = remember(home, away) {
        LibraryAddress.parseOrNull(home)?.isEncrypted == false ||
            LibraryAddress.parseOrNull(away)?.isEncrypted == false
    }
    var replacing by rememberSaveable { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    val hasToken by model.hasToken.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val enabled = hasToken != null && state != ConnectState.Testing &&
        state != ConnectState.Removing && state !is ConnectState.Saved && state !is ConnectState.CheckKey
    val invalid = state as? ConnectState.Invalid
    val tokenActionBorder = if (enabled) BorderStroke(1.dp, LocalIgloColors.current.outline)
    else ButtonDefaults.outlinedButtonBorder(enabled = false)

    LaunchedEffect(state) {
        val saved = state as? ConnectState.Saved ?: return@LaunchedEffect
        token = ""
        onConnected(saved.result)
    }

    (state as? ConnectState.CheckKey)?.let {
        TrustDialog(it, onTrust = model::trustKey, onCancel = model::cancelTrust)
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(IgloSpacing.pageMargin),
        verticalArrangement = Arrangement.spacedBy(IgloSpacing.md),
    ) {
        ScreenHeading(stringResource(R.string.library_connection_action))
        AddressField(home, {
            home = it
            model.clearMessage()
        }, R.string.library_home_address, enabled, invalid?.home == true)
        AddressField(away, {
            away = it
            model.clearMessage()
        }, R.string.library_away_address, enabled, invalid?.away == true)
        if (usesCleartext) {
            Text(
                stringResource(R.string.library_cleartext_notice),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hasToken == true && !replacing) {
            Text(stringResource(R.string.library_token_saved))
            OutlinedButton(
                onClick = {
                    replacing = true
                    model.clearMessage()
                },
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = enabled,
                border = tokenActionBorder,
            ) { Text(stringResource(R.string.library_token_replace)) }
            OutlinedButton(
                onClick = {
                    focus.clearFocus()
                    model.removeToken()
                },
                modifier = Modifier.heightIn(min = 48.dp),
                enabled = enabled,
                border = tokenActionBorder,
            ) { Text(stringResource(R.string.library_token_remove)) }
        } else if (hasToken != null) {
            OutlinedTextField(
                value = token,
                onValueChange = {
                    token = it
                    model.clearMessage()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                label = { Text(stringResource(R.string.library_token_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                visualTransformation = PasswordVisualTransformation(),
                isError = invalid?.token == true,
                supportingText = if (invalid?.token == true) {
                    { Text(stringResource(R.string.library_token_enter)) }
                } else null,
            )
            if (replacing && hasToken == true) {
                OutlinedButton(
                    onClick = {
                        token = ""
                        replacing = false
                        model.clearMessage()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    enabled = enabled,
                    border = tokenActionBorder,
                ) { Text(stringResource(R.string.cancel_action)) }
            }
        }
        Button(
            onClick = {
                focus.clearFocus()
                model.test(home, away, token.takeIf { it.isNotEmpty() }, replacing)
            },
            modifier = Modifier.heightIn(min = 48.dp),
            enabled = enabled,
        ) { Text(stringResource(R.string.library_test_action)) }
        ConnectMessage(state)
        Row(
            Modifier.fillMaxWidth().padding(vertical = IgloSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val divider = LocalIgloColors.current.outlineVariant
            HorizontalDivider(Modifier.weight(1f), color = divider)
            Text(
                stringResource(R.string.library_connection_or),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider(Modifier.weight(1f), color = divider)
        }
        ChoiceTile(
            icon = R.drawable.ic_scan_qr,
            label = R.string.library_scan_tv_code,
            enabled = enabled,
            onClick = {
                focus.clearFocus()
                onScanTvCode(if (away.isBlank()) "" else LibraryAddress.parseOrNull(away)?.url)
            },
        )
    }
}

@Composable
private fun AddressField(value: String, change: (String) -> Unit, label: Int, enabled: Boolean, invalid: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = change,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        isError = invalid,
        supportingText = if (invalid) {
            { Text(stringResource(R.string.library_invalid_address)) }
        } else null,
    )
}

@Composable
private fun ConnectMessage(state: ConnectState) {
    val messages = when (state) {
        ConnectState.Testing -> listOf(stringResource(R.string.library_testing))
        ConnectState.Removing -> listOf(stringResource(R.string.library_token_removing))
        ConnectState.StorageError -> listOf(stringResource(R.string.library_token_storage_error))
        is ConnectState.Failed -> listOfNotNull(
            state.result.home?.let { stringResource(R.string.library_home_failed, stringResource(it.stringRes())) },
            state.result.away?.let { stringResource(R.string.library_away_failed, stringResource(it.stringRes())) },
        )
        else -> emptyList()
    }
    if (messages.isNotEmpty()) {
        Text(
            messages.joinToString("\n"),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
