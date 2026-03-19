package com.masrooraijaz.dumbbrowser

import android.net.Uri
import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import android.webkit.ValueCallback
import android.widget.EditText
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var addressBar: EditText
    private lateinit var webView: WebView
    private lateinit var blockedMessage: TextView

    private val blockedDomains = listOf(
        "instagram.com",
        "facebook.com",
        "fb.com",
        "reddit.com",
        "x.com",
        "twitter.com",
        "tiktok.com",
        "snapchat.com",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        addressBar = findViewById(R.id.address_bar)
        webView = findViewById(R.id.web_view)
        blockedMessage = findViewById(R.id.blocked_message)

        setupWebView()
        setupAddressBar()

        // Start with a blank page; stay distraction-free.
        webView.loadUrl("about:blank")
        blockedMessage.visibility = View.GONE
        webView.visibility = View.VISIBLE

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    private fun setupAddressBar() {
        // Selecting the full URL makes editing one-tap fast.
        addressBar.setOnClickListener {
            addressBar.selectAll()
        }

        addressBar.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                // Defer to ensure the IME / focus handling completed.
                addressBar.post { addressBar.selectAll() }
            }
        }

        addressBar.setOnEditorActionListener { _, actionId, event ->
            val enterPressed =
                event?.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_ENTER
            val goPressed =
                actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
            if (goPressed || enterPressed) {
                loadFromAddressBar()
                hideKeyboardAndClearFocus()
                true
            } else {
                false
            }
        }
    }

    private fun hideKeyboardAndClearFocus() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(addressBar.windowToken, 0)
        addressBar.clearFocus()
    }

    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true

            // Block local file access.
            allowFileAccess = false
            allowContentAccess = false

            // Keep UI unobtrusive.
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)

            // Avoid downgrade attacks via HTTP subresources.
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        try {
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false)
        } catch (_: Throwable) {
            // Best-effort; older devices may behave differently.
        }

        // Prevent file picker / local file access attempts from distracting users.
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: WebChromeClient.FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                return handleUrlRequest(url)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return handleUrlRequest(url.orEmpty())
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // Clear the blocker only when the finished URL is allowed.
                val host = url?.let { Uri.parse(it).host }
                if (isBlockedHost(host)) {
                    showBlocked()
                } else {
                    hideBlocked()
                }
            }
        }
    }

    private fun loadFromAddressBar() {
        val raw = addressBar.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return

        val normalized = buildNavigationUrl(raw)

        if (isBlockedHost(Uri.parse(normalized).host)) {
            showBlocked()
            return
        }

        hideBlocked()
        addressBar.setText(normalized)
        webView.loadUrl(normalized)
    }

    private fun buildNavigationUrl(input: String): String {
        val trimmed = input.trim()
        val lower = trimmed.lowercase(Locale.ROOT)

        // Keep explicit URLs as-is.
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return trimmed
        }

        // Treat "search string" as Google query when it doesn't look like a URL/domain.
        val looksLikeUrlOrDomain = looksLikeUrlOrDomain(trimmed)
        val containsWhitespace = trimmed.any { it.isWhitespace() }
        if (containsWhitespace || !looksLikeUrlOrDomain) {
            val query = trimmed.replace(Regex("\\s+"), " ").trim()
            return "https://www.google.com/search?q=${Uri.encode(query)}"
        }

        // Otherwise, prepend https:// for domain-style inputs.
        return "https://$trimmed"
    }

    private fun looksLikeUrlOrDomain(input: String): Boolean {
        val lower = input.lowercase(Locale.ROOT)

        // Common domain shortcuts.
        if (lower.startsWith("www.")) return true
        if (lower == "localhost" || lower.startsWith("localhost/")) return true

        // If it contains path/query separators or a dot, treat it as a URL-ish input.
        if (input.contains('/')) return true
        if (input.contains('?') || input.contains('&')) return true
        if (input.contains('.')) return true

        return false
    }

    private fun handleUrlRequest(url: String): Boolean {
        if (url.isEmpty()) return false

        // Prevent external app launches (mailto:, tel:, etc) by only allowing http/https.
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            // Ignore non-web links.
            return true
        }

        if (isBlockedHost(uri?.host)) {
            showBlocked()
            return true
        }

        // Allowed: update address bar and hide blocker.
        hideBlocked()
        addressBar.setText(url)
        return false
    }

    private fun isBlockedHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.ROOT) ?: return false
        for (blocked in blockedDomains) {
            // Strict hostname check + subdomain block.
            if (h == blocked || h.endsWith("." + blocked)) {
                return true
            }
        }
        return false
    }

    private fun showBlocked() {
        webView.stopLoading()
        blockedMessage.visibility = View.VISIBLE
        webView.visibility = View.INVISIBLE
    }

    private fun hideBlocked() {
        if (blockedMessage.visibility == View.VISIBLE) {
            blockedMessage.visibility = View.GONE
            webView.visibility = View.VISIBLE
        }
    }

}