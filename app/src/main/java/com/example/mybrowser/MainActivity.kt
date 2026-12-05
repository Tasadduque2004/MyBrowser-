package com.example.mybrowser

import android.app.AlertDialog
import android.os.Bundle
import android.util.Patterns
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webContainer: FrameLayout
    private lateinit var etUrl: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var btnTabs: Button
    private lateinit var dbHelper: HistoryDbHelper

    private val tabs = mutableListOf<WebView>()
    private var currentTabIndex = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        dbHelper = HistoryDbHelper(this)
        webContainer = findViewById(R.id.webContainer)
        etUrl = findViewById(R.id.etUrl)
        progressBar = findViewById(R.id.progressBar)
        btnTabs = findViewById(R.id.btnTabs)

        val btnBack: Button = findViewById(R.id.btnBack)
        val btnForward: Button = findViewById(R.id.btnForward)
        val btnRefresh: Button = findViewById(R.id.btnRefresh)
        val btnNewTab: Button = findViewById(R.id.btnNewTab)
        val btnHistory: Button = findViewById(R.id.btnHistory)

        createNewTab("https://www.google.com")

        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                loadUrlOrSearch(etUrl.text.toString().trim())
                true
            } else {
                false
            }
        }

        btnBack.setOnClickListener {
            val wv = getCurrentWebView()
            if (wv != null && wv.canGoBack()) wv.goBack()
        }

        btnForward.setOnClickListener {
            val wv = getCurrentWebView()
            if (wv != null && wv.canGoForward()) wv.goForward()
        }

        btnRefresh.setOnClickListener { getCurrentWebView()?.reload() }
        btnNewTab.setOnClickListener { createNewTab("https://www.google.com") }
        btnTabs.setOnClickListener { showTabsDialog() }
        btnHistory.setOnClickListener { showHistoryDialog() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = getCurrentWebView()
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    private fun getCurrentWebView(): WebView? {
        return if (currentTabIndex in tabs.indices) tabs[currentTabIndex] else null
    }

    private fun createNewTab(url: String) {
        val webView = WebView(this)
        webView.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url.toString()
                return !(targetUrl.startsWith("http://") || targetUrl.startsWith("https://"))
            }

            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                super.onPageFinished(view, loadedUrl)
                if (!loadedUrl.isNullOrEmpty() && loadedUrl != "about:blank") {
                    if (view == getCurrentWebView()) {
                        etUrl.setText(loadedUrl)
                    }
                    if (view?.tag != loadedUrl) {
                        view?.tag = loadedUrl
                        val pageTitle = view?.title ?: loadedUrl
                        dbHelper.addHistory(pageTitle, loadedUrl)
                    }
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view == getCurrentWebView()) {
                    if (newProgress < 100) {
                        progressBar.visibility = View.VISIBLE
                        progressBar.progress = newProgress
                    } else {
                        progressBar.visibility = View.GONE
                    }
                }
            }
        }

        webContainer.addView(webView)
        tabs.add(webView)
        switchToTab(tabs.size - 1)
        webView.loadUrl(url)
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        currentTabIndex = index
        for (i in tabs.indices) {
            tabs[i].visibility = if (i == index) View.VISIBLE else View.GONE
        }
        etUrl.setText(tabs[index].url ?: "")
        btnTabs.text = "Tabs (${tabs.size})"
    }

    private fun closeTab(index: Int) {
        if (tabs.size <= 1) {
            tabs[0].loadUrl("https://www.google.com")
            return
        }
        val wv = tabs.removeAt(index)
        webContainer.removeView(wv)
        wv.destroy()

        val newIndex = if (index >= tabs.size) tabs.size - 1 else index
        switchToTab(newIndex)
    }

    private fun showTabsDialog() {
        val tabNames = tabs.mapIndexed { i, wv ->
            val title = wv.title?.ifEmpty { "New Tab" } ?: "New Tab"
            val marker = if (i == currentTabIndex) " [Active]" else ""
            "${i + 1}. $title$marker"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Open Tabs (${tabs.size})")
            .setItems(tabNames) { _, which -> switchToTab(which) }
            .setPositiveButton("+ New Tab") { _, _ -> createNewTab("https://www.google.com") }
            .setNegativeButton("Close Current") { _, _ -> closeTab(currentTabIndex) }
            .setNeutralButton("Cancel", null)
            .show()
    }

    private fun loadUrlOrSearch(input: String) {
        if (input.isEmpty()) return
        val url = if (input.startsWith("http://") || input.startsWith("https://")) {
            input
        } else if (Patterns.WEB_URL.matcher(input).matches() && !input.contains(" ")) {
            "https://$input"
        } else {
            "https://www.google.com/search?q=${input.replace(" ", "+")}"
        }
        getCurrentWebView()?.loadUrl(url)
    }

    private fun showHistoryDialog() {
        val historyList = dbHelper.getAllHistory()
        if (historyList.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Saved History")
                .setMessage("Abhi tak koi history nahi hai.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val displayItems = historyList.map { "${it.title}\n${it.url}\n(${it.time})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Permanent History (Cannot Delete)")
            .setItems(displayItems) { _, which ->
                getCurrentWebView()?.loadUrl(historyList[which].url)
            }
            .setPositiveButton("Close", null)
            .show()
    }

    override fun onDestroy() {
        for (wv in tabs) wv.destroy()
        tabs.clear()
        super.onDestroy()
    }
}