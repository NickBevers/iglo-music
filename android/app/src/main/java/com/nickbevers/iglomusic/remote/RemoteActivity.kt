package com.nickbevers.iglomusic.remote

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.nickbevers.iglomusic.MainActivity
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.remote.connection.ConnectionView
import com.nickbevers.iglomusic.remote.settings.showPlayerSettings
import com.nickbevers.iglomusic.settings.AppearancePreference
import com.nickbevers.iglomusic.ui.Appearance

class RemoteActivity : Activity() {
    private lateinit var root: FrameLayout
    private var remote: RemoteView? = null
    private var connection: ConnectionView? = null
    private var savedOrigin: PlayerOrigin? = null
    private var editingConnection = false
    private var signedOut = false
    private var backCallback: OnBackInvokedCallback? = null
    private var appearance = Appearance.SYSTEM
    private val appearancePreference by lazy { AppearancePreference(this) }
    // Match the old launcher's getPreferences name in both build variants.
    private val playerPreferences by lazy {
        val name = MainActivity::class.java.name.removePrefix("$packageName.")
        getSharedPreferences(name, MODE_PRIVATE)
    }
    private val style get() = appearance.style(resources.configuration)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        appearance = appearancePreference.read()
        root = FrameLayout(this).apply {
            isFocusableInTouchMode = true
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val edges = insets.getInsets(WindowInsets.Type.systemBars() or
                        WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    view.setPadding(edges.left, edges.top, edges.right, edges.bottom)
                    WindowInsets.CONSUMED
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                    @Suppress("DEPRECATION")
                    insets.consumeSystemWindowInsets()
                }
            }
        }
        setContentView(root)
        applyAppearance()
        root.requestApplyInsets()
        savedOrigin = playerPreferences.getString("player_origin", null)?.let {
            runCatching { PlayerOrigin.parse(it) }.getOrNull()
        }
        signedOut = playerPreferences.getBoolean("signed_out", false)
        if (savedOrigin == null || savedInstanceState?.getBoolean("editing_connection") == true) {
            showConnection(savedInstanceState?.getString("connection_draft"))
        } else {
            openPlayer(savedOrigin!!)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = OnBackInvokedCallback { handleBack() }.also {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
            }
        }
    }

    private fun showConnection(draft: String? = null) {
        remote?.visibility = View.GONE
        editingConnection = true
        connection?.let(root::removeView)
        connection = ConnectionView(this, style, savedOrigin, draft, ::connect,
            savedOrigin?.let { origin -> { returnToPlayer(origin) } }).also { root.addView(it) }
        root.requestFocus()
    }

    private fun returnToPlayer(origin: PlayerOrigin) {
        val current = remote
        if (current == null) {
            openPlayer(origin)
            return
        }
        connection?.let(root::removeView)
        connection = null
        editingConnection = false
        current.visibility = View.VISIBLE
    }

    private fun openPlayer(origin: PlayerOrigin) {
        remote?.dispose()
        connection = null
        editingConnection = false
        root.removeAllViews()
        remote = RemoteView(this, origin, style, signedOut, { showConnection() }, { connect(origin) },
            ::settings) {
            signedOut = true
            playerPreferences.edit().putBoolean("signed_out", true).apply()
            openPlayer(origin)
        }.also {
            root.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }

    private fun connect(origin: PlayerOrigin) {
        savedOrigin = origin
        signedOut = false
        playerPreferences.edit().putString("player_origin", origin.url).remove("signed_out").apply()
        openPlayer(origin)
    }

    private fun settings() {
        showPlayerSettings(this, { style }, appearance) { theme ->
            if (appearance != theme) {
                appearance = theme
                appearancePreference.write(theme)
                applyAppearance()
            }
        }
    }

    private fun applyAppearance() {
        val palette = style
        root.setBackgroundColor(palette.background)
        if (Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            window.statusBarColor = palette.background
            @Suppress("DEPRECATION")
            window.navigationBarColor = palette.background
        }
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 30) {
            val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (palette.dark) 0 else flags, flags)
        } else {
            val flags = if (palette.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or flags
        }
        remote?.applyStyle(palette)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyAppearance()
        if (editingConnection) showConnection(connection?.safeDraft())
    }

    private fun handleBack() {
        if (editingConnection && savedOrigin != null) returnToPlayer(savedOrigin!!)
        else if (remote?.back() != true) finish()
    }

    // Versions before Android 13 use this callback. Newer versions register predictive back above.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Used on Android versions before predictive back")
    override fun onBackPressed() = handleBack()

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("editing_connection", editingConnection)
        connection?.safeDraft()?.let { outState.putString("connection_draft", it) }
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        remote?.resume()
    }

    override fun onPause() {
        remote?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) backCallback?.let {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
        }
        remote?.dispose()
        remote = null
        super.onDestroy()
    }
}
