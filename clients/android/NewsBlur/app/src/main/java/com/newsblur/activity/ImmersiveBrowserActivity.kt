package com.newsblur.activity

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.addCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import com.newsblur.util.Log
import com.newsblur.util.UIUtils
import dagger.hilt.android.AndroidEntryPoint

/**
 * ImmersiveBrowserActivity.kt is the in-app browser used while Immersive mode is on. A Custom Tab runs inside
 * the browser app and always shows the system bars, so this screen hosts the page in a WebView that
 * NbActivity.kt can keep immersive. The page fills the whole screen with no bar of its own, and the back
 * gesture steps back through pages and then closes it.
 */
@AndroidEntryPoint
class ImmersiveBrowserActivity : NbActivity() {
    private lateinit var webView: WebView
    private val upgradedUrls = mutableSetOf<String>()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()

        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }

        webView = WebView(this)
        setContentView(webView)

        // ImmersiveBrowserActivity.kt draws the page edge to edge, under any camera cutout, and only makes room
        // for the keyboard so a field being typed in stays visible.
        ViewCompat.setOnApplyWindowInsetsListener(webView) { view, insets ->
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> { bottomMargin = keyboard.bottom }
            WindowInsetsCompat.CONSUMED
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            builtInZoomControls = true
            displayZoomControls = false
            loadWithOverviewMode = true
            useWideViewPort = true
            allowFileAccess = false
            allowContentAccess = false
        }
        webView.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val scheme = request.url.scheme?.lowercase()
                    if (scheme == "https") return false
                    if (scheme == "http") {
                        loadSecurely(request.url)
                        return true
                    }
                    // ImmersiveBrowserActivity.kt hands mail, phone, store and other app links to the app that owns them.
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    } catch (e: Exception) {
                        Log.w(this@ImmersiveBrowserActivity, "no app can open ${request.url.scheme} links")
                    }
                    return true
                }

                override fun onPageFinished(
                    view: WebView,
                    url: String?,
                ) {
                    // ImmersiveBrowserActivity.kt only needs the upgrade history to spot a redirect loop within one load.
                    upgradedUrls.clear()
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    // ImmersiveBrowserActivity.kt: the https version of a plain http page did not load, so show the original.
                    val original = request.url.buildUpon().scheme("http").build()
                    if (request.isForMainFrame && upgradedUrls.remove(original.toString())) {
                        UIUtils.openCustomTab(this@ImmersiveBrowserActivity, prefsRepo, original)
                        if (!view.canGoBack()) finish()
                    }
                }
            }
        onBackPressedDispatcher.addCallback(this) {
            if (webView.canGoBack()) webView.goBack() else finish()
        }

        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            if (uri.scheme.equals("http", ignoreCase = true)) loadSecurely(uri) else webView.loadUrl(uri.toString())
        }
    }

    /**
     * The app does not allow unencrypted traffic, so ImmersiveBrowserActivity.kt asks for the https version of
     * a plain http page. A page that sends the https version straight back to http only works unencrypted,
     * so it opens in the Custom Tab instead.
     */
    private fun loadSecurely(httpUri: Uri) {
        if (!upgradedUrls.add(httpUri.toString())) {
            UIUtils.openCustomTab(this, prefsRepo, httpUri)
            if (!webView.canGoBack()) finish()
            return
        }
        webView.loadUrl(httpUri.buildUpon().scheme("https").build().toString())
    }

    override fun handleUpdate(updateType: Int) = Unit

    override fun onSaveInstanceState(savedInstanceState: Bundle) {
        if (::webView.isInitialized) webView.saveState(savedInstanceState)
        super.onSaveInstanceState(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.onResume()
    }

    override fun onPause() {
        if (::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        /** UIUtils.java opens web links here instead of a Custom Tab while Immersive mode is on. */
        @JvmStatic
        fun start(
            context: Context,
            uri: Uri,
        ) {
            val intent = Intent(context, ImmersiveBrowserActivity::class.java).setData(uri)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
