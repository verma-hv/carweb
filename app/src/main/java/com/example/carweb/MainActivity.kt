package com.example.carweb

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Environment
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private data class BrowserTab(
        val webView: WebView,
        val isIncognito: Boolean = false,
        var isDesktopMode: Boolean = false,
        var defaultUserAgent: String = "",
        var title: String = "",
        var isLoading: Boolean = false
    )

    private data class HistoryEntry(
        val title: String,
        val url: String
    )

    private lateinit var loadingProgress: LinearProgressIndicator
    private lateinit var webContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var addressBar: EditText
    private lateinit var securityIcon: ImageView
    private lateinit var clearButton: ImageButton
    private lateinit var backButton: ImageButton
    private lateinit var forwardButton: ImageButton
    private lateinit var reloadButton: ImageButton
    private lateinit var saveBookmarkButton: ImageButton
    private lateinit var tabCountText: TextView
    private lateinit var moreButton: ImageButton

    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView

    private lateinit var browserPrefs: SharedPreferences
    private val bookmarks = mutableListOf<String>()
    private val history = mutableListOf<HistoryEntry>()
    private val tabs = mutableListOf<BrowserTab>()
    private var activeTabIndex = -1

    private var customVideoView: View? = null
    private var customVideoCallback: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }

        bindViews()
        browserPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        loadBookmarks()
        loadHistory()
        setupListeners()
        setupBackNavigation()

        val initialUrl = savedInstanceState?.getString(KEY_LAST_URL)?.takeIf { isHttpUrl(it) }
            ?: browserPrefs.getString(KEY_LAST_URL, null)?.takeIf { isHttpUrl(it) }
            ?: HOME_URL
        createTab(initialUrl, isIncognito = false)
    }

    private fun bindViews() {
        loadingProgress = findViewById(R.id.loadingProgress)
        webContainer = findViewById(R.id.webContainer)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        addressBar = findViewById(R.id.addressBar)
        securityIcon = findViewById(R.id.securityIcon)
        clearButton = findViewById(R.id.clearButton)
        backButton = findViewById(R.id.backButton)
        forwardButton = findViewById(R.id.forwardButton)
        reloadButton = findViewById(R.id.reloadButton)
        saveBookmarkButton = findViewById(R.id.saveBookmarkButton)
        tabCountText = findViewById(R.id.tabCountText)
        moreButton = findViewById(R.id.moreButton)
        findBar = findViewById(R.id.findBar)
        findInput = findViewById(R.id.findInput)
        findCount = findViewById(R.id.findCount)
    }

    private fun setupListeners() {
        val goButton: MaterialButton = findViewById(R.id.goButton)
        val homeButton: ImageButton = findViewById(R.id.homeButton)
        val tabsButton: FrameLayout = findViewById(R.id.tabsButton)
        val findPrevButton: ImageButton = findViewById(R.id.findPrevButton)
        val findNextButton: ImageButton = findViewById(R.id.findNextButton)
        val findCloseButton: ImageButton = findViewById(R.id.findCloseButton)

        addressBar.doAfterTextChanged { updateClearButtonVisibility() }
        addressBar.setOnFocusChangeListener { _, _ -> updateClearButtonVisibility() }

        clearButton.setOnClickListener {
            addressBar.text.clear()
            addressBar.requestFocus()
        }

        goButton.setOnClickListener { loadAddress() }

        addressBar.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_SEARCH
            ) {
                loadAddress()
                true
            } else {
                false
            }
        }

        backButton.setOnClickListener {
            currentWebView()?.takeIf { it.canGoBack() }?.goBack()
        }

        forwardButton.setOnClickListener {
            currentWebView()?.takeIf { it.canGoForward() }?.goForward()
        }

        reloadButton.setOnClickListener {
            val tab = currentTab() ?: return@setOnClickListener
            if (tab.isLoading) {
                tab.webView.stopLoading()
            } else {
                tab.webView.reload()
            }
        }

        homeButton.setOnClickListener { loadUrl(HOME_URL) }
        saveBookmarkButton.setOnClickListener { toggleCurrentBookmark() }
        tabsButton.setOnClickListener { showTabsDialog() }
        moreButton.setOnClickListener { showOverflowMenu() }

        findInput.doAfterTextChanged { editable ->
            val query = editable?.toString().orEmpty()
            val webView = currentWebView() ?: return@doAfterTextChanged
            if (query.isEmpty()) {
                webView.clearMatches()
                findCount.text = getString(R.string.default_find_count)
            } else {
                webView.findAllAsync(query)
            }
        }

        findInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                currentWebView()?.findNext(true)
                true
            } else {
                false
            }
        }

        findPrevButton.setOnClickListener { currentWebView()?.findNext(false) }
        findNextButton.setOnClickListener { currentWebView()?.findNext(true) }
        findCloseButton.setOnClickListener { hideFindBar() }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        customVideoView != null -> exitFullscreenVideo()
                        findBar.isVisible -> hideFindBar()
                        currentWebView()?.canGoBack() == true -> currentWebView()?.goBack()
                        tabs.size > 1 -> closeTab(activeTabIndex)
                        else -> finish()
                    }
                }
            }
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createTab(url: String, isIncognito: Boolean): BrowserTab {
        val webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        }

        val tab = BrowserTab(
            webView = webView,
            isIncognito = isIncognito,
            defaultUserAgent = webView.settings.userAgentString,
            title = getString(R.string.tab_untitled)
        )

        webView.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            if (webView == currentWebView()) {
                val current = if (numberOfMatches > 0) activeMatchOrdinal + 1 else 0
                findCount.text = getString(R.string.find_count_format, current, numberOfMatches)
            }
        }

        webView.setDownloadListener { downloadUrl, _, contentDisposition, mimetype, _ ->
            handleDownload(downloadUrl, contentDisposition, mimetype)
        }

        webView.webViewClient = createWebViewClient(tab)
        webView.webChromeClient = createWebChromeClient(tab)

        tabs.add(tab)
        switchToTab(tabs.lastIndex)
        loadUrl(url)
        return tab
    }

    private fun createWebViewClient(tab: BrowserTab): WebViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            tab.isLoading = true
            if (tab == currentTab()) {
                updateReloadButton(isLoading = true)
                if (isHttpUrl(url)) {
                    if (!addressBar.hasFocus()) {
                        addressBar.setText(url)
                    }
                    updateSecurityIcon(url, tab.isIncognito)
                }
                updateNavigationButtons()
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.isLoading = false
            val pageTitle = view.title?.takeIf { it.isNotBlank() } ?: url
            tab.title = pageTitle

            if (isHttpUrl(url) && !tab.isIncognito) {
                saveLastUrl(url)
                recordHistory(pageTitle, url)
            }

            if (tab == currentTab()) {
                updateReloadButton(isLoading = false)
                if (isHttpUrl(url)) {
                    if (!addressBar.hasFocus()) {
                        addressBar.setText(url)
                    }
                    updateSecurityIcon(url, tab.isIncognito)
                }
                updateNavigationButtons()
                updateBookmarkIcon()
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (request.isForMainFrame && tab == currentTab()) {
                Toast.makeText(
                    this@MainActivity,
                    R.string.page_load_error,
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse
        ) {
            if (request.isForMainFrame && errorResponse.statusCode >= 400 && tab == currentTab()) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.http_error_format, errorResponse.statusCode),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun createWebChromeClient(tab: BrowserTab): WebChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tab.isLoading = newProgress < 100
            if (tab == currentTab()) {
                loadingProgress.progress = newProgress
                loadingProgress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                updateReloadButton(isLoading = newProgress < 100)
            }
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!title.isNullOrBlank()) {
                tab.title = title
            }
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null) return
            if (customVideoView != null) {
                callback?.onCustomViewHidden()
                return
            }
            customVideoView = view
            customVideoCallback = callback
            fullscreenContainer.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            fullscreenContainer.visibility = View.VISIBLE
            setFullscreenSystemBars(hidden = true)
        }

        override fun onHideCustomView() {
            exitFullscreenVideo()
        }
    }

    private fun exitFullscreenVideo() {
        val videoView = customVideoView ?: return
        fullscreenContainer.removeView(videoView)
        fullscreenContainer.visibility = View.GONE
        customVideoView = null
        customVideoCallback?.onCustomViewHidden()
        customVideoCallback = null
        setFullscreenSystemBars(hidden = false)
    }

    private fun setFullscreenSystemBars(hidden: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return

        currentWebView()?.onPause()
        hideFindBar()

        activeTabIndex = index
        val tab = tabs[index]
        webContainer.removeAllViews()
        webContainer.addView(tab.webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        tab.webView.onResume()

        val url = tab.webView.url.orEmpty()
        addressBar.setText(if (isHttpUrl(url)) url else "")
        addressBar.setHint(
            if (tab.isIncognito) R.string.address_bar_incognito_hint else R.string.address_bar_hint
        )
        updateSecurityIcon(url, tab.isIncognito)
        updateReloadButton(tab.isLoading)
        loadingProgress.visibility = if (tab.isLoading) View.VISIBLE else View.GONE
        tabCountText.text = String.format(java.util.Locale.getDefault(), "%d", tabs.size)
        updateNavigationButtons()
        updateBookmarkIcon()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val removed = tabs.removeAt(index)
        if (removed.webView.parent == webContainer) {
            webContainer.removeView(removed.webView)
        }
        removed.webView.stopLoading()
        removed.webView.destroy()

        if (tabs.isEmpty()) {
            activeTabIndex = -1
            createTab(HOME_URL, isIncognito = false)
            return
        }

        val nextIndex = index.coerceAtMost(tabs.lastIndex)
        switchToTab(nextIndex)
    }

    private fun currentTab(): BrowserTab? = tabs.getOrNull(activeTabIndex)
    private fun currentWebView(): WebView? = currentTab()?.webView

    override fun onResume() {
        super.onResume()
        currentWebView()?.onResume()
    }

    override fun onPause() {
        currentWebView()?.let { webView ->
            webView.onPause()
            if (currentTab()?.isIncognito == false) {
                webView.url?.takeIf { isHttpUrl(it) }?.let { saveLastUrl(it) }
            }
        }
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (currentTab()?.isIncognito == false) {
            currentWebView()?.url?.takeIf { isHttpUrl(it) }?.let {
                outState.putString(KEY_LAST_URL, it)
            }
        }
    }

    override fun onDestroy() {
        exitFullscreenVideo()
        webContainer.removeAllViews()
        tabs.forEach { tab ->
            tab.webView.stopLoading()
            tab.webView.destroy()
        }
        tabs.clear()
        super.onDestroy()
    }

    private fun updateClearButtonVisibility() {
        val showClear = addressBar.hasFocus() && !addressBar.text.isNullOrEmpty()
        clearButton.visibility = if (showClear) View.VISIBLE else View.GONE
    }

    private fun updateSecurityIcon(url: String, isIncognito: Boolean) {
        val iconRes = when {
            isIncognito -> R.drawable.ic_incognito
            url.startsWith("https://", ignoreCase = true) -> R.drawable.ic_lock
            else -> R.drawable.ic_public
        }
        securityIcon.setImageResource(iconRes)
    }

    private fun updateReloadButton(isLoading: Boolean) {
        reloadButton.setImageResource(if (isLoading) R.drawable.ic_close else R.drawable.ic_refresh)
        reloadButton.contentDescription = getString(
            if (isLoading) R.string.cd_stop_loading else R.string.cd_reload
        )
    }

    private fun hideKeyboard(target: View = addressBar) {
        target.clearFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(target.windowToken, 0)
    }

    private fun loadAddress() {
        val input = addressBar.text.toString().trim()
        if (input.isBlank()) return

        val candidate = when {
            isHttpUrl(input) -> input
            input.startsWith("localhost", ignoreCase = true) ||
                input.matches(Regex("""\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?""")) ->
                "http://$input"

            else -> {
                val firstPart = input.substringBefore("/")
                val looksLikeDomain = firstPart.contains(".") && !input.contains(" ")
                if (looksLikeDomain) {
                    "https://$input"
                } else {
                    "https://www.google.com/search?q=${android.net.Uri.encode(input)}"
                }
            }
        }

        val uri = candidate.toUri()
        if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
            Toast.makeText(this, R.string.invalid_address_message, Toast.LENGTH_SHORT).show()
            return
        }

        hideKeyboard(addressBar)
        loadUrl(uri.toString())
    }

    private fun loadUrl(url: String) {
        val tab = currentTab() ?: return
        updateSecurityIcon(url, tab.isIncognito)
        tab.webView.loadUrl(url)
        updateNavigationButtons()
        updateBookmarkIcon()
    }

    private fun updateNavigationButtons() {
        val webView = currentWebView()
        val canBack = webView?.canGoBack() == true
        val canForward = webView?.canGoForward() == true

        backButton.isEnabled = canBack
        backButton.alpha = if (canBack) 1.0f else DISABLED_ALPHA

        forwardButton.isEnabled = canForward
        forwardButton.alpha = if (canForward) 1.0f else DISABLED_ALPHA
    }

    private fun updateBookmarkIcon() {
        val isBookmarked = currentWebView()?.url in bookmarks
        saveBookmarkButton.setImageResource(
            if (isBookmarked) R.drawable.ic_star_filled else R.drawable.ic_star_outline
        )
    }

    private fun showOverflowMenu() {
        val popup = PopupMenu(this, moreButton)
        popup.menuInflater.inflate(R.menu.browser_menu, popup.menu)
        popup.menu.findItem(R.id.menu_desktop_site)?.isChecked =
            currentTab()?.isDesktopMode == true

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menu_new_tab -> createTab(HOME_URL, isIncognito = false)
                R.id.menu_new_incognito_tab -> createTab(HOME_URL, isIncognito = true)
                R.id.menu_bookmarks -> showBookmarks()
                R.id.menu_history -> showHistory()
                R.id.menu_find_in_page -> showFindBar()
                R.id.menu_desktop_site -> toggleDesktopMode()
                R.id.menu_share -> shareCurrentUrl()
                R.id.menu_clear_data -> clearBrowsingData()
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popup.show()
    }

    private fun toggleDesktopMode() {
        val tab = currentTab() ?: return
        tab.isDesktopMode = !tab.isDesktopMode
        tab.webView.settings.userAgentString =
            if (tab.isDesktopMode) DESKTOP_USER_AGENT else tab.defaultUserAgent
        tab.webView.reload()
    }

    private fun showFindBar() {
        findBar.visibility = View.VISIBLE
        findInput.requestFocus()
        WindowCompat.getInsetsController(window, findInput).show(WindowInsetsCompat.Type.ime())
    }

    private fun hideFindBar() {
        if (findBar.isGone) return
        currentWebView()?.clearMatches()
        findInput.text.clear()
        findCount.text = getString(R.string.default_find_count)
        hideKeyboard(findInput)
        findBar.visibility = View.GONE
    }

    private fun shareCurrentUrl() {
        val url = currentWebView()?.url?.takeIf { isHttpUrl(it) }
        if (url == null) {
            Toast.makeText(this, R.string.share_nothing, Toast.LENGTH_SHORT).show()
            return
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, currentTab()?.title.orEmpty())
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.share_chooser_title)))
    }

    private fun handleDownload(url: String, contentDisposition: String?, mimetype: String?) {
        if (!isHttpUrl(url)) {
            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
        try {
            val request = DownloadManager.Request(url.toUri()).apply {
                setMimeType(mimetype)
                setTitle(fileName)
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = getSystemService(DOWNLOAD_SERVICE) as? DownloadManager
            dm?.enqueue(request)
            Toast.makeText(
                this,
                getString(R.string.download_started, fileName),
                Toast.LENGTH_SHORT
            ).show()
        } catch (_: SecurityException) {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: IllegalArgumentException) {
            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showTabsDialog() {
        val labels = tabs.mapIndexed { index, tab ->
            val prefix = buildString {
                if (index == activeTabIndex) append("• ")
                if (tab.isIncognito) append(getString(R.string.tab_incognito_prefix))
            }
            val title = tab.title.ifBlank { getString(R.string.tab_untitled) }
            val host = tab.webView.url?.toUri()?.host.orEmpty()
            if (host.isNotBlank()) "$prefix$title ($host)" else "$prefix$title"
        }.toTypedArray()

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.tabs_dialog_title, tabs.size))
            .setItems(labels) { _, which -> switchToTab(which) }
            .setPositiveButton(R.string.action_new_tab) { _, _ ->
                createTab(HOME_URL, isIncognito = false)
            }
            .setNegativeButton(R.string.action_close, null)

        if (tabs.size > 1) {
            builder.setNeutralButton(R.string.tab_close_mode) { _, _ ->
                closeTab(activeTabIndex)
            }
        }
        builder.show()
    }

    private fun clearBrowsingData() {
        tabs.forEach { tab ->
            tab.webView.clearCache(true)
            tab.webView.clearHistory()
        }
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        history.clear()
        persistHistory()
        Toast.makeText(this, R.string.data_cleared, Toast.LENGTH_SHORT).show()
    }

    private fun saveLastUrl(url: String) {
        browserPrefs.edit { putString(KEY_LAST_URL, url) }
    }

    private fun isHttpUrl(url: String): Boolean {
        return url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("http://", ignoreCase = true)
    }

    private fun loadBookmarks() {
        bookmarks.clear()
        val saved = browserPrefs.getString(KEY_BOOKMARKS, "[]") ?: "[]"
        val array = JSONArray(saved)
        for (i in 0 until array.length()) {
            val url = array.optString(i)
            if (isHttpUrl(url)) {
                bookmarks.add(url)
            }
        }
    }

    private fun persistBookmarks() {
        val array = JSONArray()
        bookmarks.forEach { array.put(it) }
        browserPrefs.edit { putString(KEY_BOOKMARKS, array.toString()) }
    }

    private fun toggleCurrentBookmark() {
        val url = currentWebView()?.url
        if (url.isNullOrBlank() || !isHttpUrl(url)) {
            Toast.makeText(this, R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
            return
        }

        if (bookmarks.remove(url)) {
            persistBookmarks()
            updateBookmarkIcon()
            Toast.makeText(this, R.string.bookmark_removed, Toast.LENGTH_SHORT).show()
            return
        }

        bookmarks.add(url)
        persistBookmarks()
        updateBookmarkIcon()
        Toast.makeText(this, R.string.bookmark_saved, Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarks() {
        if (bookmarks.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.bookmarks_dialog_title)
                .setMessage(R.string.bookmarks_empty_message)
                .setPositiveButton(R.string.action_ok, null)
                .show()
            return
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.bookmarks_dialog_title)
            .setItems(bookmarks.toTypedArray()) { _, which -> loadUrl(bookmarks[which]) }
            .setNeutralButton(R.string.action_clear_all) { _, _ ->
                bookmarks.clear()
                persistBookmarks()
                updateBookmarkIcon()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun loadHistory() {
        history.clear()
        val saved = browserPrefs.getString(KEY_HISTORY, "[]") ?: "[]"
        val array = JSONArray(saved)
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val url = obj.optString("url")
            val title = obj.optString("title").ifBlank { url }
            if (isHttpUrl(url)) {
                history.add(HistoryEntry(title = title, url = url))
            }
        }
    }

    private fun persistHistory() {
        val array = JSONArray()
        history.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("title", entry.title)
                    put("url", entry.url)
                }
            )
        }
        browserPrefs.edit { putString(KEY_HISTORY, array.toString()) }
    }

    private fun recordHistory(title: String, url: String) {
        if (history.firstOrNull()?.url == url) return
        history.add(0, HistoryEntry(title = title, url = url))
        if (history.size > MAX_HISTORY_ITEMS) {
            history.subList(MAX_HISTORY_ITEMS, history.size).clear()
        }
        persistHistory()
    }

    private fun showHistory() {
        if (history.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.history_dialog_title)
                .setMessage(R.string.history_empty_message)
                .setPositiveButton(R.string.action_ok, null)
                .show()
            return
        }

        val items = history.map { "${it.title}\n${it.url}" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.history_dialog_title)
            .setItems(items) { _, which -> loadUrl(history[which].url) }
            .setNeutralButton(R.string.action_clear_all) { _, _ ->
                history.clear()
                persistHistory()
                Toast.makeText(this, R.string.history_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private companion object {
        const val HOME_URL = "https://www.google.com"
        const val PREFS_NAME = "carweb_bookmarks"
        const val KEY_BOOKMARKS = "items"
        const val KEY_HISTORY = "history"
        const val KEY_LAST_URL = "last_url"
        const val MAX_HISTORY_ITEMS = 50
        const val DISABLED_ALPHA = 0.35f
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
