package com.nickbevers.iglomusic.ui.verticaldrag

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

@Stable
internal class VerticalDragState(
    initialAnchor: Float,
    private val anchors: List<Float>,
    private val scope: CoroutineScope,
) {
    var position by mutableFloatStateOf(initialAnchor)
        private set
    var settledAnchor by mutableFloatStateOf(initialAnchor)
        private set
    var moving by mutableStateOf(false)
        private set
    var settling by mutableStateOf(false)
        private set

    private var animation: Job? = null

    fun dragBy(delta: Float): Float {
        val next = (position + delta).coerceIn(anchors.first(), anchors.last())
        val consumed = next - position
        if (consumed != 0f) {
            interrupt()
            moving = true
            position = next
        }
        return consumed
    }

    fun interrupt() {
        animation?.cancel()
        settling = false
    }

    fun snapTo(anchor: Float) {
        interrupt()
        position = anchor
        settledAnchor = anchor
        moving = false
    }

    fun release(velocity: Float, flingThreshold: Float, onSettled: (Float) -> Unit) {
        animateTo(settleAnchor(anchors, position, velocity, flingThreshold), velocity, onSettled)
    }

    fun animateTo(anchor: Float, velocity: Float = 0f, onSettled: (Float) -> Unit = {}) {
        interrupt()
        if (position == anchor) {
            snapTo(anchor)
            onSettled(anchor)
            return
        }
        moving = true
        settling = true
        animation = scope.launch {
            animate(
                initialValue = position,
                targetValue = anchor,
                initialVelocity = velocity,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                    visibilityThreshold = 0.0005f,
                ),
            ) { value, _ ->
                position = value.coerceIn(anchors.first(), anchors.last())
            }
            position = anchor
            settledAnchor = anchor
            moving = false
            settling = false
            onSettled(anchor)
        }
    }
}

internal fun settleAnchor(
    anchors: List<Float>,
    position: Float,
    velocity: Float,
    flingThreshold: Float,
): Float = when {
    velocity >= flingThreshold -> anchors.firstOrNull { it > position } ?: anchors.last()
    velocity <= -flingThreshold -> anchors.lastOrNull { it < position } ?: anchors.first()
    else -> anchors.minBy { abs(it - position) }
}

@Composable
internal fun rememberVerticalDragState(initialAnchor: Float, anchors: List<Float>): VerticalDragState {
    val scope = rememberCoroutineScope()
    return remember(anchors, scope) { VerticalDragState(initialAnchor, anchors, scope) }
}

@Composable
internal fun Modifier.verticalSurfaceDrag(
    state: VerticalDragState,
    travelPx: Float,
    onSettled: (Float) -> Unit,
): Modifier {
    val flingThreshold = verticalFlingThreshold(travelPx)
    return draggable(
        rememberDraggableState { delta -> state.dragBy(delta / travelPx) },
        Orientation.Vertical,
        startDragImmediately = state.settling,
        onDragStarted = { state.interrupt() },
        onDragStopped = { velocity -> state.release(velocity / travelPx, flingThreshold, onSettled) },
    )
}

@Composable
internal fun verticalFlingThreshold(travelPx: Float): Float =
    with(LocalDensity.current) { 400.dp.toPx() } / travelPx

@Composable
internal fun Modifier.dragOnPull(
    state: VerticalDragState,
    travelPx: Float,
    onSettled: (Float) -> Unit,
): Modifier {
    val settled by rememberUpdatedState(onSettled)
    val flingThreshold = verticalFlingThreshold(travelPx)
    val connection = remember(state, travelPx, flingThreshold) {
        object : NestedScrollConnection {
            private var pulling = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || !pulling || available.y >= 0f) return Offset.Zero
                return drag(available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                val used = drag(available.y)
                pulling = pulling || used.y != 0f
                return used
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!pulling) return Velocity.Zero
                pulling = false
                if (state.position == 0f && available.y <= 0f) {
                    state.snapTo(0f)
                    settled(0f)
                    return Velocity.Zero
                }
                state.release(available.y / travelPx, flingThreshold, settled)
                return Velocity(0f, available.y)
            }

            private fun drag(delta: Float): Offset =
                Offset(0f, state.dragBy(delta / travelPx) * travelPx)
        }
    }
    return nestedScroll(connection)
}
