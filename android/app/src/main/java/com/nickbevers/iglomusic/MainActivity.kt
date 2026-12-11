package com.nickbevers.iglomusic

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.nickbevers.iglomusic.remote.RemoteActivity
import com.nickbevers.iglomusic.settings.AppearancePreference
import com.nickbevers.iglomusic.ui.Appearance
import com.nickbevers.iglomusic.ui.frame.IgloFrame
import com.nickbevers.iglomusic.ui.theme.IgloTheme

class MainActivity : ComponentActivity() {
    private val appearancePreference by lazy { AppearancePreference(this) }
    private var appearance by mutableStateOf(Appearance.SYSTEM)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                    onPiRemote = { startActivity(Intent(this, RemoteActivity::class.java)) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        appearance = appearancePreference.read()
    }
}
