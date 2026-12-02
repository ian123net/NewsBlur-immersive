package com.newsblur.activity

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.newsblur.R
import com.newsblur.util.Log
import com.newsblur.util.UIUtils
import dagger.hilt.android.AndroidEntryPoint

/**
 * ImmersiveBrowserActivity.kt is the in-app browser used while Immersive mode is on. A Custom Tab runs inside
 * the browser app and always shows the system bars, so this screen hosts the page in a WebView that
 * NbActivity.kt can keep immersive.
 */
@AndroidEntryPoint
class ImmersiveBrowserActivity : NbActivity() {
    private lateinit var webView: WebView
    private lateinit var bar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var progressBar: ProgressBar

    private val upgradedUrls = mutableSetOf<String>()
    private var scrollTravel = 0
    private var barToggledAt = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()

        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }

        val barColor = UIUtils.getThemedColor(this, R.attr.actionbarBackground, android.R.attr.background)
        val textColor = UIUtils.getThemedColor(this, R.attr.defaultText, android.R.attr.textColor)
        val barHeight = UIUtils.dp2px(this, 48)

        val root =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(barColor)
            }

        titleView =
            TextView(this).apply {
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                text = uri.host ?: uri.toString()
            }
        val closeButton =
            barButton(R.drawable.ic_clear, R.string.ui_bbfa773e5a63, textColor, barHeight).apply {
                setOnClickListener { finish() }
            }
        val menuButton =
            barButton(R.drawable.ic_more_vertical, R.string.story_header_options, textColor, barHeight).apply {
                setOnClickListener { showMenu(it) }
            }
        bar =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(closeButton)
                addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                addView(menuButton)
            }
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barHeight))

        progressBar =
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = ColorStateList.valueOf(textColor)
            }
        root.addView(
            progressBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UIUtils.dp2px(this, 2)),
        )

        webView = WebView(this)
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        // ImmersiveBrowserActivity.kt keeps the page clear of a camera cutout, and of the bars when they are swiped in.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime(),
                )
            view.updatePadding(left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom)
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
        webView.webChromeClient =
            object : WebChromeClient() {
                override fun onProgressChanged(
                    view: WebView,
                    newProgress: Int,
                ) {
                    progressBar.progress = newProgress
                    progressBar.visibility = if (newProgress >= 100) View.INVISIBLE else View.VISIBLE
                }

                override fun onReceivedTitle(
                    view: WebView,
                    title: String?,
                ) {
                    if (!title.isNullOrBlank()) titleView.text = title
                }
            }
        webView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY -> onPageScrolled(scrollY, scrollY - oldScrollY) }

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

    private fun barButton(
        iconRes: Int,
        descriptionRes: Int,
        tint: Int,
        size: Int,
    ): ImageButton =
        ImageButton(this).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(tint)
            contentDescription = getString(descriptionRes)
            val ripple = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
            setBackgroundResource(ripple.resourceId)
            layoutParams = LinearLayout.LayoutParams(size, size)
        }

    /**
     * Hides the bar after a steady scroll down and brings it back on a scroll up. Changing the bar resizes
     * the page, which reports scrolls of its own, so those are ignored for a moment after each change.
     */
    private fun onPageScrolled(
        scrollY: Int,
        delta: Int,
    ) {
        if (SystemClock.uptimeMillis() - barToggledAt < 300L) return
        if (scrollY <= 0) {
            setBarShown(true)
            return
        }
        scrollTravel = if (delta > 0 == scrollTravel > 0) scrollTravel + delta else delta
        val threshold = UIUtils.dp2px(this, 32)
        if (scrollTravel > threshold && webView.canScrollVertically(1)) setBarShown(false)
        if (scrollTravel < -threshold) setBarShown(true)
    }

    private fun setBarShown(shown: Boolean) {
        scrollTravel = 0
        if ((bar.visibility == View.VISIBLE) == shown) return
        bar.visibility = if (shown) View.VISIBLE else View.GONE
        barToggledAt = SystemClock.uptimeMillis()
    }

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, MENU_SHARE, 0, R.string.share_this)
            menu.add(0, MENU_OPEN_EXTERNAL, 1, R.string.short_open_in_browser)
            setOnMenuItemClickListener { item ->
                val url = webView.url ?: intent.dataString ?: return@setOnMenuItemClickListener true
                when (item.itemId) {
                    MENU_SHARE -> {
                        val send =
                            Intent(Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, url)
                                .putExtra(Intent.EXTRA_SUBJECT, titleView.text.toString())
                        startActivity(Intent.createChooser(send, getString(R.string.share_this)))
                    }
                    MENU_OPEN_EXTERNAL -> UIUtils.openSystemDefaultBrowser(this@ImmersiveBrowserActivity, Uri.parse(url))
                }
                true
            }
            show()
        }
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
        private const val MENU_SHARE = 1
        private const val MENU_OPEN_EXTERNAL = 2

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
