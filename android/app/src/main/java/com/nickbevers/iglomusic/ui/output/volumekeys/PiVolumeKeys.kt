package com.nickbevers.iglomusic.ui.output.volumekeys

import android.content.ContextWrapper
import android.view.KeyEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import com.nickbevers.iglomusic.MainActivity
import com.nickbevers.iglomusic.playback.PlaybackMode
import com.nickbevers.iglomusic.playback.remote.RemotePlaybackController.Connection

@Composable
internal fun BindPiVolumeKeys() {
    val view = LocalView.current
    val activity = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<MainActivity>().firstOrNull()
    val window = generateSequence(view.parent) { it.parent }.filterIsInstance<DialogWindowProvider>()
        .firstOrNull()?.window
    DisposableEffect(window, activity) {
        val release = if (window != null && activity != null) installPiVolumeKeys(window, activity::handlePiVolumeKey)
            else null
        onDispose { release?.invoke() }
    }
}

internal fun installPiVolumeKeys(window: Window, handle: (KeyEvent) -> Boolean): (() -> Unit)? {
    val original = window.callback ?: return null
    val callback = object : Window.Callback by original {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean =
            handle(event) || original.dispatchKeyEvent(event)
    }
    window.callback = callback
    return { if (window.callback === callback) window.callback = original }
}

internal fun shouldHandlePiVolumeKeys(mode: PlaybackMode, connection: Connection, touchExploration: Boolean): Boolean =
    mode == PlaybackMode.REMOTE && connection == Connection.Live && !touchExploration
