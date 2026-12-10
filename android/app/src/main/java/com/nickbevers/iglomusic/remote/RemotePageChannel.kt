package com.nickbevers.iglomusic.remote

import android.net.Uri
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebView
import com.nickbevers.iglomusic.R

/**
 * The message port between the shell and the phone page.
 *
 * Page to shell: "connecting", "connected", "reconnecting", "disconnected",
 * "sign-in", "view:library" and "view:now-playing".
 * Shell to page: "dark", "light" and "navigate:library".
 * Both sides ignore messages they do not know.
 */
internal class RemotePageChannel(
    private val view: WebView,
    private val origin: String,
    private val status: (Int) -> Unit,
    private val nowPlaying: (Boolean) -> Unit
) {
    private var port: WebMessagePort? = null

    fun open(dark: Boolean) {
        close()
        val (local, page) = view.createWebMessageChannel()
        port = local
        local.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(sender: WebMessagePort, message: WebMessage) {
                if (port !== sender) return
                when (message.data) {
                    "view:library" -> nowPlaying(false)
                    "view:now-playing" -> nowPlaying(true)
                    else -> statusLabel(message.data)?.let(status)
                }
            }
        })
        view.postWebMessage(WebMessage("iglo-music-app", arrayOf(page)), Uri.parse(origin))
        setTheme(dark)
    }

    private fun statusLabel(data: String?): Int? = when (data) {
        "connecting" -> R.string.opening_player
        "connected" -> R.string.player_connected
        "reconnecting" -> R.string.player_reconnecting
        "disconnected" -> R.string.player_disconnected
        "sign-in" -> R.string.player_sign_in_needed
        else -> null
    }

    fun setTheme(dark: Boolean) {
        port?.postMessage(WebMessage(if (dark) "dark" else "light"))
    }

    /** Asks the page to close Now Playing and any drawer. False when no page listens. */
    fun navigateToLibrary(): Boolean {
        val open = port ?: return false
        open.postMessage(WebMessage("navigate:library"))
        return true
    }

    fun close() {
        port?.close()
        port = null
    }
}
