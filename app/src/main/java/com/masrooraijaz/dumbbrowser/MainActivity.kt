package com.masrooraijaz.dumbbrowser

import android.Manifest
import android.app.DownloadManager
import android.net.Uri
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.MimeTypeMap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import android.webkit.ValueCallback
import android.webkit.URLUtil
import android.widget.EditText
import android.widget.Toast
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var addressBar: EditText
    private lateinit var webView: WebView
    private lateinit var blockedMessage: TextView
    private var pendingDownload: PendingDownload? = null
    private lateinit var requestWriteStoragePermissionLauncher: ActivityResultLauncher<String>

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

    private data class PendingDownload(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimetype: String?,
        val fileName: String,
    )

    private companion object {
        private val likelyDownloadExtensions = setOf(
            // Documents / archives
            "pdf", "zip", "rar", "7z", "tar", "gz", "bz2",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv",
            // Media / binaries
            "mp3", "wav", "ogg", "mp4", "mkv", "avi", "mov",
            "apk",
            // Images
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "tiff", "svg",
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        addressBar = findViewById(R.id.address_bar)
        webView = findViewById(R.id.web_view)
        blockedMessage = findViewById(R.id.blocked_message)

        requestWriteStoragePermissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                val pending = pendingDownload
                pendingDownload = null

                if (granted && pending != null) {
                    enqueueDownload(pending)
                } else if (!granted) {
                    Toast.makeText(
                        this,
                        "Storage permission denied; download canceled.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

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

        // Support "download links to save to device" via Android's DownloadManager.
        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val guessedFileName = sanitizeFileName(guessFileName(url, contentDisposition, mimetype))
            if (shouldIgnoreGoogleAuthCookieDownload(url, guessedFileName)) {
                // Google auth uses an internal Cookie.bin artifact; downloading it breaks sign-in flow.
                return@setDownloadListener
            }

            startDownload(
                url = url,
                userAgent = userAgent,
                contentDisposition = contentDisposition,
                mimetype = mimetype,
                fileNameOverride = guessedFileName
            )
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

        val nonNullUri = uri ?: return true

        if (isBlockedHost(nonNullUri.host)) {
            showBlocked()
            return true
        }

        // If this looks like a direct file URL, download it instead of trying to render it in WebView.
        if (isLikelyDownloadUri(nonNullUri)) {
            startDownload(url = url)
            return true
        }

        // Allowed: update address bar and hide blocker.
        hideBlocked()
        addressBar.setText(url)
        return false
    }

    private fun isLikelyDownloadUri(uri: Uri): Boolean {
        // Heuristic: direct file extensions and common "download" query flags.
        val query = uri.encodedQuery ?: return false
        if (query.contains("download=", ignoreCase = true) || query.contains("dl=", ignoreCase = true)) return true

        val path = uri.path.orEmpty()
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext.isNotBlank() && likelyDownloadExtensions.contains(ext)
    }

    private fun startDownload(
        url: String,
        userAgent: String? = null,
        contentDisposition: String? = null,
        mimetype: String? = null,
        fileNameOverride: String? = null,
    ) {
        if (url.isEmpty()) return
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return

        // Only download http/https.
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return

        if (isBlockedHost(uri.host)) {
            showBlocked()
            return
        }

        val fileName = fileNameOverride ?: sanitizeFileName(guessFileName(url, contentDisposition, mimetype))
        if (fileName.isBlank()) return

        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        val hasPermission =
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED

        if (needsPermission && !hasPermission) {
            pendingDownload = PendingDownload(
                url = url,
                userAgent = userAgent,
                contentDisposition = contentDisposition,
                mimetype = mimetype,
                fileName = fileName
            )
            requestWriteStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }

        enqueueDownload(
            PendingDownload(
                url = url,
                userAgent = userAgent,
                contentDisposition = contentDisposition,
                mimetype = mimetype,
                fileName = fileName
            )
        )
    }

    private fun guessFileName(url: String, contentDisposition: String?, mimetype: String?): String {
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimetype)
        return if (guessed.isNotBlank()) guessed else (uriSafeLastPathSegment(url) ?: "download")
    }

    private fun uriSafeLastPathSegment(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        return uri.lastPathSegment?.takeIf { it.isNotBlank() }
    }

    private fun sanitizeFileName(name: String): String {
        // Avoid directory traversal and path separators.
        return name.replace(Regex("[\\\\/]+"), "_")
    }

    private fun enqueueDownload(pending: PendingDownload) {
        val uri = Uri.parse(pending.url)
        val fileName = pending.fileName

        val request = DownloadManager.Request(uri).apply {
            // Set MIME type when possible; DownloadManager is fine even if null/blank.
            val mime = pending.mimetype?.takeIf { it.isNotBlank() }
                ?: MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase(Locale.ROOT))
            if (!mime.isNullOrBlank()) setMimeType(mime)

            setTitle(fileName)
            setDescription(uri.toString())

            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverRoaming(true)
            setAllowedOverMetered(true)
            setAllowedNetworkTypes(
                DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE
            )

            // Save to system Downloads folder.
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)

            // Best-effort: preserve cookies if the server requires them.
            val cookie = runCatching { CookieManager.getInstance().getCookie(pending.url) }.getOrNull()
            if (!cookie.isNullOrBlank()) {
                addRequestHeader("Cookie", cookie)
            }

            // Best-effort: preserve UA.
            if (!pending.userAgent.isNullOrBlank()) {
                addRequestHeader("User-Agent", pending.userAgent)
            }
        }

        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.enqueue(request)

        Toast.makeText(this, "Downloading $fileName", Toast.LENGTH_SHORT).show()
    }

    private fun shouldIgnoreGoogleAuthCookieDownload(url: String, fileName: String): Boolean {
        if (!fileName.equals("cookie.bin", ignoreCase = true)) return false

        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false

        return host == "accounts.google.com" || host.endsWith(".accounts.google.com")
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