package com.nickbevers.iglomusic.ui.nowplaying.seekbar

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.ui.playback.PlaybackUiState
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackSeekBar(state: PlaybackUiState, onSeek: (Long) -> Unit) {
    var drag by remember(state.track, state.canSeek) { mutableStateOf<Float?>(null) }
    val position = drag?.let { (it * state.durationMs).roundToLong() } ?: state.positionMs
    val elapsed = playbackTime(position)
    val remaining = playbackTime(state.durationMs - position)
    val label = stringResource(R.string.local_seek)
    val elapsedLabel = stringResource(R.string.local_time_elapsed, elapsed)
    val remainingLabel = stringResource(R.string.local_time_remaining, remaining)
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val colors = SliderDefaults.colors(
        thumbColor = scheme.primary,
        activeTrackColor = scheme.primary,
        inactiveTrackColor = scheme.outline,
    )

    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = drag ?: state.progress,
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { onSeek((it * state.durationMs).roundToLong()) }
                drag = null
            },
            enabled = state.canSeek,
            colors = colors,
            interactionSource = interaction,
            // A round dot on a thin track, with no gap cut around the thumb.
            // The Material 3 default draws a tall bar with a gap, which is
            // hard to read as a playback position.
            thumb = {
                SliderDefaults.Thumb(
                    interactionSource = interaction,
                    colors = colors,
                    enabled = state.canSeek,
                    thumbSize = DpSize(16.dp, 16.dp),
                )
            },
            track = { sliderState ->
                SliderDefaults.Track(
                    sliderState = sliderState,
                    modifier = Modifier.height(4.dp),
                    enabled = state.canSeek,
                    colors = colors,
                    drawStopIndicator = null,
                    thumbTrackGapSize = 0.dp,
                    trackInsideCornerSize = 0.dp,
                )
            },
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = elapsedLabel
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                elapsed,
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clearAndSetSemantics { contentDescription = elapsedLabel },
            )
            Text(
                stringResource(R.string.local_time_remaining_display, remaining),
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clearAndSetSemantics { contentDescription = remainingLabel },
            )
        }
    }
}

@Composable
private fun playbackTime(milliseconds: Long): String {
    val seconds = milliseconds / 1000
    return if (seconds < 3600) {
        stringResource(R.string.local_time_minutes, seconds / 60, seconds % 60)
    } else {
        stringResource(R.string.local_time_hours, seconds / 3600, seconds / 60 % 60, seconds % 60)
    }
}
