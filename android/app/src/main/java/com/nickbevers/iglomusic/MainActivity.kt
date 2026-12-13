package com.nickbevers.iglomusic

import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import com.nickbevers.iglomusic.settings.AppearancePreference
import com.nickbevers.iglomusic.ui.Appearance
import com.nickbevers.iglomusic.ui.frame.IgloFrame
import com.nickbevers.iglomusic.ui.output.volumekeys.installPiVolumeKeys
import com.nickbevers.iglomusic.ui.output.volumekeys.shouldHandlePiVolumeKeys
import com.nickbevers.iglomusic.ui.theme.IgloTheme

class MainActivity : ComponentActivity() {
    private val appearancePreference by lazy { AppearancePreference(this) }
    private var appearance by mutableStateOf(Appearance.SYSTEM)
    private var volumeNotice: Toast? = null
    private var releaseVolumeKeys: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        releaseVolumeKeys = installPiVolumeKeys(window, ::handlePiVolumeKey)
        appearance = appearancePreference.read()
        setContent {
            val dark = when (appearance) {
                Appearance.SYSTEM -> isSystemInDarkTheme()
                Appearance.LIGHT -> false
                Appearance.DARK -> true
            }
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            IgloTheme(dark = dark) {
                IgloFrame(
                    appearance = appearance,
                    onAppearanceChange = { theme ->
                        appearancePreference.write(theme)
                        appearance = theme
                    },
                )
            }
        }
    }

    internal fun handlePiVolumeKey(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> return false
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
        val app = application as IgloMusicApplication
        val touchExploration = getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
        if (!shouldHandlePiVolumeKeys(app.playbackRouter.mode.value, app.remotePlayback.connection.value, touchExploration)) {
            return false
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            val level = app.remotePlayback.stepVolume(direction)
            volumeNotice?.cancel()
            volumeNotice = Toast.makeText(this, getString(R.string.remote_volume_level, level), Toast.LENGTH_SHORT)
                .also { it.show() }
        }
        return true
    }

    override fun onPause() {
        volumeNotice?.cancel()
        volumeNotice = null
        super.onPause()
    }

    override fun onDestroy() {
        releaseVolumeKeys?.invoke()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        appearance = appearancePreference.read()
    }
}
