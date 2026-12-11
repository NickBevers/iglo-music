package com.nickbevers.iglomusic.remote

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.nickbevers.iglomusic.R
import com.nickbevers.iglomusic.connection.PlayerOrigin
import com.nickbevers.iglomusic.remote.help.showPlayerHelp
import com.nickbevers.iglomusic.remote.playermenu.PlayerMenu
import com.nickbevers.iglomusic.remote.playertoolbar.PlayerToolbar
import com.nickbevers.iglomusic.ui.NativeStyle
import com.nickbevers.iglomusic.ui.NativeStyle.Companion.dp
import java.io.ByteArrayInputStream

@SuppressLint("SetJavaScriptEnabled")
class RemoteView(
    context: Context,
    private val origin: PlayerOrigin,
    private var style: NativeStyle,
    private val signedOut: Boolean,
    private val changeConnection: () -> Unit,
    private val retry: () -> Unit,
    private val settings: () -> Unit,
    private val logout: () -> Unit
) : LinearLayout(context) {
    private val web = WebView(context)
    private val toolbarHost = FrameLayout(context)
    private val content = FrameLayout(context)
    private var toolbar: PlayerToolbar? = null
    private var placeholder: View? = null
    private var error: Int? = null
    private var status = if (signedOut) R.string.player_disconnected else R.string.opening_player
    private var nowPlaying = false
    private val pageChannel = RemotePageChannel(web, origin.url, ::showStatus) { showNowPlaying(it, animate = true) }

    init {
        orientation = VERTICAL
        addView(toolbarHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        content.addView(web, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyStyle(style)

        web.apply {
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                databaseEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_NO_CACHE
                @Suppress("DEPRECATION")
                saveFormData = false
                @Suppress("DEPRECATION")
                savePassword = false
                setGeolocationEnabled(false)
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                mediaPlaybackRequiresUserGesture = true
                builtInZoomControls = true
                displayZoomControls = false
                safeBrowsingEnabled = true
            }
            CookieManager.getInstance().apply {
                setAcceptCookie(false)
                setAcceptThirdPartyCookies(web, false)
            }
            WebView.setWebContentsDebuggingEnabled(false)
            setDownloadListener { _, _, _, _, _ ->
                Toast.makeText(context, R.string.download_blocked, Toast.LENGTH_SHORT).show()
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) = request.deny()
                override fun onGeolocationPermissionsShowPrompt(
                    address: String?, callback: GeolocationPermissions.Callback
                ) = callback.invoke(address, false, false)
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (origin.contains(request.url.toString())) return false
                    Toast.makeText(context, R.string.navigation_blocked, Toast.LENGTH_SHORT).show()
                    return true
                }

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (origin.contains(request.url.toString())) return null
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(),
                        ByteArrayInputStream(ByteArray(0)))
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    pageChannel.close()
                    if (url == null || !origin.contains(url)) {
                        view.stopLoading()
                        showError(R.string.navigation_blocked)
                        return
                    }
                    error = null
                    refreshPlaceholder()
                    showNowPlaying(false, animate = false)
                    showStatus(R.string.opening_player)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    if (error == null && url != null && origin.contains(url)) {
                        showStatus(R.string.player_available)
                        pageChannel.open(style.dark)
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) showError(R.string.connection_failed)
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame) showError(R.string.http_failed)
                }

                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                    handler.cancel()
                    showError(R.string.tls_failed)
                }
            }
            if (!signedOut) loadUrl(origin.url)
        }
    }

    private fun showError(message: Int) {
        pageChannel.close()
        error = message
        showNowPlaying(false, animate = false)
        showStatus(R.string.player_disconnected)
        refreshPlaceholder()
    }

    private fun showStatus(label: Int) {
        status = label
        toolbar?.showStatus(label)
    }

    // A new page or an error page starts on Library, so the mark comes back.
    private fun showNowPlaying(show: Boolean, animate: Boolean) {
        nowPlaying = show
        toolbar?.showNowPlaying(show, animate)
    }

    // The chevron asks the page to go back to Library. The page closes its
    // layers itself. Without a page to ask, it falls back to WebView history.
    private fun backToLibrary() {
        if (!pageChannel.navigateToLibrary()) back()
    }

    fun applyStyle(next: NativeStyle) {
        style = next
        setBackgroundColor(style.background)
        web.setBackgroundColor(style.background)
        toolbarHost.removeAllViews()
        val menu = PlayerMenu(context, style, origin.url.removeSuffix("/"), settings, changeConnection,
            { showPlayerHelp(context, style) }, logout.takeUnless { signedOut })
        val header = PlayerToolbar(context, style, menu, origin.host, ::backToLibrary)
        toolbar = header
        toolbarHost.addView(header)
        header.showNowPlaying(nowPlaying, animate = false)
        showStatus(status)
        refreshPlaceholder()
        pageChannel.setTheme(style.dark)
    }

    private fun refreshPlaceholder() {
        placeholder?.let(content::removeView)
        placeholder = null
        web.visibility = if (signedOut || error != null) INVISIBLE else VISIBLE
        if (web.visibility == VISIBLE) return
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(context.dp(24), context.dp(32), context.dp(24), context.dp(24))
            val title = if (signedOut) R.string.player_signed_out else R.string.error_title
            addView(style.heading(context, context.getString(title)))
            error?.let { label ->
                addView(style.text(context, context.getString(label)).apply {
                    setTextColor(style.muted)
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = context.dp(12)
                })
            }
            val action = if (signedOut) R.string.connect_action else R.string.retry_action
            addView(style.button(context, context.getString(action), retry),
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(16) })
        }
        placeholder = ScrollView(context).apply {
            addView(column)
            content.addView(this, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    fun back(): Boolean {
        if (error == null && web.canGoBack()) {
            web.goBack()
            return true
        }
        return false
    }

    fun resume() = web.onResume()
    fun pause() = web.onPause()

    fun dispose() {
        pageChannel.close()
        web.stopLoading()
        web.clearHistory()
        web.clearCache(true)
        (web.parent as? android.view.ViewGroup)?.removeView(web)
        web.destroy()
    }
}
