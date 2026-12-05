package com.example.mybrowser

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.Patterns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var webContainer: FrameLayout
    private lateinit var etUrl: EditText
    private lateinit var ivSecurity: ImageView
    private lateinit var btnClearUrl: ImageButton
    private lateinit var progressBar: ProgressBar
    private lateinit var btnBack: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var tvTabCount: TextView
    private lateinit var dbHelper: HistoryDbHelper

    private val tabs = mutableListOf<WebView>()
    private var currentTabIndex = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        dbHelper = HistoryDbHelper(this)
        webContainer = findViewById(R.id.webContainer)
        etUrl = findViewById(R.id.etUrl)
        ivSecurity = findViewById(R.id.ivSecurity)
        btnClearUrl = findViewById(R.id.btnClearUrl)
        progressBar = findViewById(R.id.progressBar)
        btnBack = findViewById(R.id.btnBack)
        btnForward = findViewById(R.id.btnForward)
        tvTabCount = findViewById(R.id.tvTabCount)

        val btnRefresh: ImageButton = findViewById(R.id.btnRefresh)
        val btnNewTab: ImageButton = findViewById(R.id.btnNewTab)
        val btnTabs: FrameLayout = findViewById(R.id.btnTabs)
        val btnHistory: ImageButton = findViewById(R.id.btnHistory)

        createNewTab("https://www.google.com")

        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                loadUrlOrSearch(etUrl.text.toString().trim())
                hideKeyboardAndClearFocus()
                true
            } else {
                false
            }
        }

        etUrl.setOnFocusChangeListener { _, hasFocus ->
            btnClearUrl.visibility = if (hasFocus && etUrl.text.isNotEmpty()) View.VISIBLE else View.GONE
        }

        etUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                btnClearUrl.visibility = if (etUrl.hasFocus() && !s.isNullOrEmpty()) View.VISIBLE else View.GONE
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnClearUrl.setOnClickListener {
            etUrl.setText("")
            etUrl.requestFocus()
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

    private fun hideKeyboardAndClearFocus() {
        etUrl.clearFocus()
        getCurrentWebView()?.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etUrl.windowToken, 0)
    }

    private fun getCurrentWebView(): WebView? {
        return if (currentTabIndex in tabs.indices) tabs[currentTabIndex] else null
    }

    private fun updateNavButtons() {
        val wv = getCurrentWebView()
        btnBack.alpha = if (wv?.canGoBack() == true) 1.0f else 0.3f
        btnForward.alpha = if (wv?.canGoForward() == true) 1.0f else 0.3f
        val currentUrl = wv?.url ?: ""
        ivSecurity.setImageResource(
            if (currentUrl.startsWith("https://")) R.drawable.ic_lock else R.drawable.ic_globe
        )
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
                        if (!etUrl.hasFocus()) etUrl.setText(loadedUrl)
                        updateNavButtons()
                    }
                    if (view?.tag != loadedUrl) {
                        view?.tag = loadedUrl
                        val pageTitle = view?.title?.ifBlank { loadedUrl } ?: loadedUrl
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
        tvTabCount.text = "${tabs.size}"
        updateNavButtons()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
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
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_tabs)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val tvHeader: TextView = dialog.findViewById(R.id.tvTabsHeader)
        val btnNewTab: TextView = dialog.findViewById(R.id.btnDialogNewTab)
        val lvTabs: ListView = dialog.findViewById(R.id.lvTabs)

        tvHeader.text = "Open Tabs (${tabs.size})"

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = tabs.size
            override fun getItem(position: Int): WebView = tabs[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@MainActivity)
                    .inflate(R.layout.item_tab, parent, false)

                val root: LinearLayout = view.findViewById(R.id.tabCardRoot)
                val tvTitle: TextView = view.findViewById(R.id.tvTabTitle)
                val tvUrl: TextView = view.findViewById(R.id.tvTabUrl)
                val tvBadge: TextView = view.findViewById(R.id.tvActiveBadge)
                val btnClose: ImageButton = view.findViewById(R.id.btnCloseTab)

                val wv = tabs[position]
                tvTitle.text = wv.title?.ifBlank { "New Tab" } ?: "New Tab"
                tvUrl.text = wv.url ?: "about:blank"

                val isActive = position == currentTabIndex
                root.setBackgroundResource(if (isActive) R.drawable.bg_card_active else R.drawable.bg_card)
                tvBadge.visibility = if (isActive) View.VISIBLE else View.GONE

                view.setOnClickListener {
                    switchToTab(position)
                    dialog.dismiss()
                }

                btnClose.setOnClickListener {
                    closeTab(position)
                    tvHeader.text = "Open Tabs (${tabs.size})"
                    notifyDataSetChanged()
                }

                return view
            }
        }

        lvTabs.adapter = adapter

        btnNewTab.setOnClickListener {
            createNewTab("https://www.google.com")
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showHistoryDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_history)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94).toInt(),
            (resources.displayMetrics.heightPixels * 0.82).toInt()
        )

        val btnClose: ImageButton = dialog.findViewById(R.id.btnCloseHistory)
        val etSearch: EditText = dialog.findViewById(R.id.etHistorySearch)
        val tvEmpty: TextView = dialog.findViewById(R.id.tvEmptyHistory)
        val lvHistory: ListView = dialog.findViewById(R.id.lvHistory)

        val allHistory = dbHelper.getAllHistory()
        val filteredHistory = allHistory.toMutableList()

        fun refreshEmptyState() {
            tvEmpty.visibility = if (filteredHistory.isEmpty()) View.VISIBLE else View.GONE
            lvHistory.visibility = if (filteredHistory.isEmpty()) View.GONE else View.VISIBLE
        }

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = filteredHistory.size
            override fun getItem(position: Int): HistoryItem = filteredHistory[position]
            override fun getItemId(position: Int): Long = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@MainActivity)
                    .inflate(R.layout.item_history, parent, false)

                val tvTitle: TextView = view.findViewById(R.id.tvHistTitle)
                val tvUrl: TextView = view.findViewById(R.id.tvHistUrl)
                val tvTime: TextView = view.findViewById(R.id.tvHistTime)
                val btnOpen: TextView = view.findViewById(R.id.btnOpenHist)
                val btnOpenNewTab: TextView = view.findViewById(R.id.btnOpenHistNewTab)

                val item = filteredHistory[position]
                tvTitle.text = item.title.ifBlank { item.url }
                tvUrl.text = item.url
                tvTime.text = item.time

                val openInCurrent: (View) -> Unit = {
                    getCurrentWebView()?.loadUrl(item.url)
                    dialog.dismiss()
                }

                view.setOnClickListener(openInCurrent)
                btnOpen.setOnClickListener(openInCurrent)
                btnOpenNewTab.setOnClickListener {
                    createNewTab(item.url)
                    dialog.dismiss()
                }

                return view
            }
        }

        lvHistory.adapter = adapter
        refreshEmptyState()

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim() ?: ""
                filteredHistory.clear()
                if (q.isEmpty()) {
                    filteredHistory.addAll(allHistory)
                } else {
                    filteredHistory.addAll(allHistory.filter {
                        it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true)
                    })
                }
                adapter.notifyDataSetChanged()
                refreshEmptyState()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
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

    override fun onDestroy() {
        for (wv in tabs) wv.destroy()
        tabs.clear()
        super.onDestroy()
    }
}