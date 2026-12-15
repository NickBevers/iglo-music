package com.nickbevers.iglomusic.ui.output

import android.content.res.Resources
import com.nickbevers.iglomusic.ui.sheet.SheetHandle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.playback.Handoff
import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.playback.remote.RemotePlaybackController.Connection
import com.nickbevers.iglomusic.ui.choicetile.ChoiceTile
import com.nickbevers.iglomusic.ui.output.outputchoicerow.OutputChoiceRow
import com.nickbevers.iglomusic.ui.output.volumekeys.BindPiVolumeKeys
import com.nickbevers.iglomusic.ui.sheetactionrow.SheetActionRow
import com.nickbevers.iglomusic.ui.theme.IgloSpacing
import com.nickbevers.iglomusic.ui.theme.LocalIgloColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OutputSheet(model: OutputViewModel, state: OutputViewModel.Sheet) {
    val mode by model.mode.collectAsStateWithLifecycle()
    val hasPairing by model.hasPairing.collectAsStateWithLifecycle(initialValue = false)
    val busy by rememberUpdatedState(state.busy)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = {
        it != SheetValue.Hidden || !busy
    })
    val target = state.offer
    val title = when (target) {
        PlaybackMode.LOCAL -> R.string.remote_continue_phone
        PlaybackMode.REMOTE -> R.string.remote_continue_pi
        null -> R.string.remote_output_action
    }
    ModalBottomSheet(
        onDismissRequest = model::close,
        sheetState = sheet,
        containerColor = LocalIgloColors.current.sheet,
        dragHandle = { SheetHandle() },
    ) {
        BindPiVolumeKeys()
        val resources = LocalResources.current
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = IgloSpacing.xl, end = IgloSpacing.xl, bottom = IgloSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(IgloSpacing.md),
        ) {
            item("heading") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(IgloSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(IgloSpacing.xs)) {
                        Text(
                            stringResource(title), Modifier.semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        if (target != null) {
                            Text(
                                stringResource(R.string.remote_handoff_order),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(onClick = model::close, enabled = !state.busy, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_sheet_close), stringResource(R.string.remote_close))
                    }
                }
            }
            item("choices") {
                if (target != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(IgloSpacing.md)) {
                        ChoiceTile(
                            R.drawable.ic_remote_move, R.string.remote_move_queue, model::move,
                            Modifier.weight(1f), enabled = !state.busy,
                        )
                        ChoiceTile(
                            R.drawable.ic_conflict_share, R.string.remote_keep_queues, model::keepBoth,
                            Modifier.weight(1f), enabled = !state.busy,
                        )
                    }
                } else {
                    Column(
                        Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm),
                    ) {
                        OutputChoiceRow(
                            R.drawable.ic_conflict_phone, R.string.remote_phone,
                            selected = mode == PlaybackMode.LOCAL, enabled = !state.busy,
                        ) { model.choose(PlaybackMode.LOCAL) }
                        OutputChoiceRow(
                            R.drawable.ic_remote_output, R.string.remote_pi,
                            selected = mode == PlaybackMode.REMOTE, enabled = !state.busy,
                        ) { model.choose(PlaybackMode.REMOTE) }
                    }
                }
            }
            if (state.busy) item("busy") {
                Text(
                    stringResource(if (target == null) R.string.remote_connecting else R.string.remote_moving),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            state.error?.let { error ->
                item("error") {
                    Text(
                        error.notice(resources), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (target != null && error.problem != Handoff.Problem.NOTHING_PLAYABLE &&
                    error.problem != Handoff.Problem.PI_QUEUE
                ) {
                    item("retry") {
                        ChoiceTile(
                            R.drawable.ic_remote_retry, R.string.remote_retry,
                            if (error.problem == Handoff.Problem.PI_TOKEN) model::retryPairing else model::move,
                            Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            if (target == null && mode == PlaybackMode.REMOTE) item("pi") { PiControls(model, state.busy) }
            if (hasPairing) item("pair_again") {
                val label = stringResource(R.string.remote_pair_again)
                SheetActionRow(
                    icon = R.drawable.ic_scan_qr,
                    label = label,
                    description = label,
                    onClick = model::pairAgain,
                    enabled = !state.busy,
                )
            }
        }
    }
}

@Composable
private fun PiControls(model: OutputViewModel, busy: Boolean) {
    val connection by model.connection.collectAsStateWithLifecycle()
    val volume by model.volume.collectAsStateWithLifecycle()
    var level by remember { mutableFloatStateOf(volume.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(volume) { if (!dragging) level = volume.toFloat() }
    val status = when (connection) {
        Connection.Connecting -> R.string.remote_connecting
        Connection.Live -> R.string.remote_live
        Connection.Unauthorized -> R.string.remote_check_token
        Connection.Stale, Connection.Unreachable -> R.string.remote_not_answering
    }
    Column(verticalArrangement = Arrangement.spacedBy(IgloSpacing.sm)) {
        Text(
            stringResource(status),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.remote_volume_level, level.roundToInt()))
        val volumeLabel = stringResource(R.string.remote_volume)
        Slider(
            value = level,
            onValueChange = {
                dragging = true
                level = it
                model.setVolume(it.roundToInt())
            },
            onValueChangeFinished = { dragging = false },
            modifier = Modifier.semantics { contentDescription = volumeLabel },
            valueRange = 0f..100f,
            enabled = connection == Connection.Live && !busy,
        )
        if (connection != Connection.Live && connection != Connection.Connecting) {
            ChoiceTile(R.drawable.ic_remote_retry, R.string.remote_retry, model::retry, Modifier.fillMaxWidth(), enabled = !busy)
        }
    }
}

internal fun Handoff.Result.notice(resources: Resources): String = buildList {
    val message = when (problem) {
        Handoff.Problem.PI_UNREACHABLE -> R.string.remote_unreachable
        Handoff.Problem.PI_TOKEN -> R.string.remote_check_token
        Handoff.Problem.PI_QUEUE -> R.string.remote_pi_queue_error
        Handoff.Problem.NOTHING_PLAYABLE -> R.string.remote_nothing_playable.takeUnless { skippedPhone }
        Handoff.Problem.AVAILABILITY_TIMEOUT -> R.string.remote_availability_timeout
        Handoff.Problem.PHONE -> R.string.remote_phone_error
        Handoff.Problem.TRANSFER -> R.string.remote_transfer_error
        null -> null
    }
    if (message != null) add(resources.getString(message))
    if (startedFromBeginning) add(resources.getString(R.string.remote_restarted))
    if (sourceLeftPaused) add(resources.getString(R.string.remote_source_left_paused))
    if (skippedPhone) {
        add(resources.getString(R.string.phone_pi))
    } else if (skipped.isNotEmpty()) {
        val titles = skipped.take(5).joinToString(", ")
        val remaining = skipped.size - 5
        val list = if (remaining > 0) {
            resources.getQuantityString(R.plurals.remote_skipped_more, remaining, titles, remaining)
        } else titles
        add(resources.getString(R.string.remote_skipped, list))
    }
}.joinToString("\n")
