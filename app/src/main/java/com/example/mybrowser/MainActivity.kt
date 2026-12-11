package com.example.mybrowser

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.util.Base64
import android.util.LruCache
import android.util.Patterns
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.FileProvider
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    data class AccentPreset(val name: String, val startHex: String, val endHex: String)
    data class EnginePreset(val name: String, val searchUrl: String)
    data class SuggestionItem(val text: String, val url: String, val isHistory: Boolean)
    data class NewsItem(val title: String, val url: String, val source: String, val img: String)

    companion object {
        private const val HOME_URL = "https://mybrowser.local/"
        private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val AD_HOSTS = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "adnxs.com", "pubmatic.com", "taboola.com", "outbrain.com", "criteo.com", "moatads.com",
            "scorecardresearch.com", "quantserve.com", "amazon-adsystem.com", "adsrvr.org",
            "rubiconproject.com", "openx.net", "casalemedia.com", "advertising.com", "bidswitch.net",
            "sharethrough.com", "smartadserver.com", "media.net", "popads.net", "popcash.net",
            "propellerads.com", "adsterra.com", "mgid.com", "revcontent.com", "mc.yandex.ru",
            "admob.com", "applovin.com", "vungle.com", "inmobi.com", "chartboost.com",
            "hotjar.com", "mixpanel.com", "appsflyer.com", "adjust.com", "ads.yahoo.com"
        )
        private val ACCENTS = listOf(
            AccentPreset("Indigo", "#6366F1", "#06B6D4"),
            AccentPreset("Emerald", "#10B981", "#06B6D4"),
            AccentPreset("Sunset", "#F43F5E", "#F59E0B"),
            AccentPreset("Violet", "#8B5CF6", "#EC4899"),
            AccentPreset("Cobalt", "#2563EB", "#38BDF8")
        )
        private val ENGINES = listOf(
            EnginePreset("Google", "https://www.google.com/search?q="),
            EnginePreset("DuckDuckGo", "https://duckduckgo.com/?q="),
            EnginePreset("Bing", "https://www.bing.com/search?q="),
            EnginePreset("Brave", "https://search.brave.com/search?q=")
        )
    }

    private lateinit var rootLayout: LinearLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var llTopBar: LinearLayout
    private lateinit var btnTopHome: TextView
    private lateinit var tvTopDomain: TextView
    private lateinit var tvTopShield: TextView
    private lateinit var llUrlPill: LinearLayout
    private lateinit var ivSecurity: ImageView
    private lateinit var etUrl: EditText
    private lateinit var btnClearUrl: ImageButton
    private lateinit var btnQr: ImageButton
    private lateinit var btnVoice: ImageButton
    private lateinit var btnRefresh: ImageButton
    private lateinit var llFindBar: LinearLayout
    private lateinit var etFindQuery: EditText
    private lateinit var tvFindCount: TextView
    private lateinit var btnFindPrev: TextView
    private lateinit var btnFindNext: TextView
    private lateinit var btnFindClose: ImageButton
    private lateinit var progressBar: ProgressBar
    private lateinit var webContainer: FrameLayout
    private lateinit var lvSuggestions: ListView
    private lateinit var btnScrollTop: TextView
    private lateinit var llBottomOuter: LinearLayout
    private lateinit var llBottomDock: LinearLayout
    private lateinit var btnBack: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var ivNewTab: ImageView
    private lateinit var tvTabCount: TextView
    private lateinit var btnHistory: ImageButton
    private lateinit var btnMenu: ImageButton
    private lateinit var dbHelper: HistoryDbHelper
    private lateinit var auth: FirebaseAuth
    private lateinit var firestore: FirebaseFirestore

    private val tabs = mutableListOf<WebView>()
    private val closedTabs = mutableListOf<String>()
    private val loadingTabs = mutableSetOf<WebView>()
    private var currentTabIndex = -1
    private var isDarkMode = false
    private var isDesktopMode = false
    private var isAdBlockEnabled = true
    private var isDiscoverEnabled = true
    private var textZoomPercent = 100
    private var accentIdx = 0
    private var engineIdx = 0
    private var newsCategory = "top"
    private val blockedAdsCount = AtomicInteger(0)
    private val cachedNews = mutableListOf<NewsItem>()
    private var lastNewsFetchMs = 0L
    private var lastNewsCat = ""
    private var lastPdfUrl = ""
    private var lastPdfMs = 0L

    private val suggestExecutor = Executors.newSingleThreadExecutor()
    private val suggestionItems = mutableListOf<SuggestionItem>()
    private lateinit var suggestionAdapter: BaseAdapter
    private var latestSuggestQuery = ""
    private var suppressSuggestChange = false

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingChooserParams: WebChromeClient.FileChooserParams? = null
    private var cameraPhotoUri: Uri? = null
    private var cameraPhotoFile: File? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var popupWebView: WebView? = null
    private val defaultMobileUa: String by lazy { WebSettings.getDefaultUserAgent(this).replace("; wv)", ")").replace("Version/4.0 ", "") }

    private val badgeGradients = arrayOf(
        "#6366F1" to "#06B6D4", "#EC4899" to "#8B5CF6", "#10B981" to "#0EA5E9",
        "#F59E0B" to "#EF4444", "#3B82F6" to "#6366F1", "#14B8A6" to "#10B981"
    )

    private val qrLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim()
        if (!raw.isNullOrEmpty()) { lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl); loadUrlOrSearch(raw) }
    }
    private val cameraPermForQr = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchQrScanner() else Toast.makeText(this, "QR scan ke liye Camera permission zaroori hai", Toast.LENGTH_SHORT).show()
    }
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) { lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl); loadUrlOrSearch(spoken) }
        }
    }
    private val fileChooserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = filePathCallback; filePathCallback = null
        val camUri = cameraPhotoUri; val camFile = cameraPhotoFile
        cameraPhotoUri = null; cameraPhotoFile = null
        if (callback == null) return@registerForActivityResult
        if (result.resultCode != Activity.RESULT_OK) { camFile?.delete(); callback.onReceiveValue(null); return@registerForActivityResult }
        val data = result.data; val uris = mutableListOf<Uri>(); val clip = data?.clipData
        if (clip != null) { for (i in 0 until clip.itemCount) clip.getItemAt(i)?.uri?.let { uris.add(it) } }
        else if (data?.data != null) uris.add(data.data!!)
        else if (camUri != null && camFile != null && camFile.exists() && camFile.length() > 0) uris.add(camUri)
        if (uris.isEmpty() || (data?.data != null || clip != null)) { if (camUri != null && !uris.contains(camUri)) camFile?.delete() }
        callback.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
    }
    private val cameraPermForChooser = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        val params = pendingChooserParams; pendingChooserParams = null; launchFileAndCameraChooser(params)
    }
    private val cameraPermForWebRtc = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val req = pendingWebPermissionRequest; pendingWebPermissionRequest = null
        if (req != null) { if (granted) req.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else req.deny() }
    }

    inner class BlobBridge {
        @JavascriptInterface fun saveBase64File(dataUrl: String, mimeType: String, fileName: String) { saveDataUrlToDownloads(dataUrl, mimeType, fileName) }
        @JavascriptInterface fun onBlobError() { runOnUiThread { Toast.makeText(this@MainActivity, "Download failed", Toast.LENGTH_SHORT).show() } }
    }

    inner class HomeBridge {
        @JavascriptInterface fun toggleDiscover() {
            runOnUiThread {
                val cur = getCurrentWebView() ?: return@runOnUiThread
                if (cur.url?.startsWith(HOME_URL) != true) return@runOnUiThread
                isDiscoverEnabled = !isDiscoverEnabled
                getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("discover_enabled", isDiscoverEnabled).apply()
                loadHomePage(cur)
                Toast.makeText(this@MainActivity, if (isDiscoverEnabled) "📰 Discover News ON" else "Discover Hidden", Toast.LENGTH_SHORT).show()
            }
        }
        @JavascriptInterface fun loadCategory(cat: String) {
            runOnUiThread {
                val cur = getCurrentWebView() ?: return@runOnUiThread
                if (cur.url?.startsWith(HOME_URL) != true) return@runOnUiThread
                newsCategory = cat
                fetchDiscoverNews(cur, force = true)
            }
        }
        @JavascriptInterface fun openNotes() {
            runOnUiThread {
                if (getCurrentWebView()?.url?.startsWith(HOME_URL) == true) showNotesDialog()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE)
        isDarkMode = prefs.getBoolean("dark_mode_v2", false)
        isAdBlockEnabled = prefs.getBoolean("ad_block", true)
        isDiscoverEnabled = prefs.getBoolean("discover_enabled", true)
        textZoomPercent = prefs.getInt("text_zoom", 100)
        accentIdx = prefs.getInt("accent_idx", 0).coerceIn(ACCENTS.indices)
        engineIdx = prefs.getInt("engine_idx", 0).coerceIn(ENGINES.indices)
        AppCompatDelegate.setDefaultNightMode(if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        dbHelper = HistoryDbHelper(this); auth = FirebaseAuth.getInstance(); firestore = FirebaseFirestore.getInstance()
        rootLayout = findViewById(R.id.rootLayout); fullscreenContainer = findViewById(R.id.fullscreenContainer)
        llTopBar = findViewById(R.id.llTopBar); btnTopHome = findViewById(R.id.btnTopHome)
        tvTopDomain = findViewById(R.id.tvTopDomain); tvTopShield = findViewById(R.id.tvTopShield)
        llUrlPill = findViewById(R.id.llUrlPill); ivSecurity = findViewById(R.id.ivSecurity)
        etUrl = findViewById(R.id.etUrl); btnClearUrl = findViewById(R.id.btnClearUrl)
        btnQr = findViewById(R.id.btnQr); btnVoice = findViewById(R.id.btnVoice)
        btnRefresh = findViewById(R.id.btnRefresh); llFindBar = findViewById(R.id.llFindBar)
        etFindQuery = findViewById(R.id.etFindQuery); tvFindCount = findViewById(R.id.tvFindCount)
        btnFindPrev = findViewById(R.id.btnFindPrev); btnFindNext = findViewById(R.id.btnFindNext)
        btnFindClose = findViewById(R.id.btnFindClose); progressBar = findViewById(R.id.progressBar)
        webContainer = findViewById(R.id.webContainer); lvSuggestions = findViewById(R.id.lvSuggestions)
        btnScrollTop = findViewById(R.id.btnScrollTop)
        llBottomOuter = findViewById(R.id.llBottomOuter); llBottomDock = findViewById(R.id.llBottomDock)
        btnBack = findViewById(R.id.btnBack); btnForward = findViewById(R.id.btnForward)
        ivNewTab = findViewById(R.id.ivNewTab); tvTabCount = findViewById(R.id.tvTabCount)
        btnHistory = findViewById(R.id.btnHistory); btnMenu = findViewById(R.id.btnMenu)

        val btnNewTab: FrameLayout = findViewById(R.id.btnNewTab); val btnTabs: FrameLayout = findViewById(R.id.btnTabs)
        setupSuggestionsList(); setupSwipeTabGesture()
        isDesktopMode = savedInstanceState?.getBoolean("saved_desktop", false) ?: false
        applyTheme()

        val incomingUrl = extractIncomingUrl(intent)
        val savedUrls = savedInstanceState?.getStringArrayList("saved_tabs")
        val sessionUrls = dbHelper.getSessionTabs()
        if (!savedUrls.isNullOrEmpty()) {
            for (u in savedUrls) createNewTab(u)
            val idx = savedInstanceState.getInt("saved_tab_index", 0)
            if (idx in tabs.indices) switchToTab(idx)
            if (incomingUrl != null) createNewTab(incomingUrl)
        } else if (incomingUrl != null) {
            createNewTab(incomingUrl)
        } else if (sessionUrls.isNotEmpty()) {
            for (u in sessionUrls.take(6)) createNewTab(u)
            val lastIdx = prefs.getInt("last_tab_idx", 0).coerceIn(tabs.indices)
            switchToTab(lastIdx)
        } else {
            createNewTab(HOME_URL)
        }

        val isGuest = prefs.getBoolean("guest_mode", false)
        if (auth.currentUser == null && !isGuest) showAuthDialog()
        else { if (auth.currentUser != null) syncFromCloud(); checkForAppUpdate(false) }


        btnScrollTop.setOnClickListener { animateTap(it); getCurrentWebView()?.scrollTo(0, 0); btnScrollTop.visibility = View.GONE }

        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                lvSuggestions.visibility = View.GONE; loadUrlOrSearch(etUrl.text.toString().trim()); hideKeyboard(etUrl); true
            } else false
        }
        etUrl.setOnFocusChangeListener { _, hasFocus ->
            val currentUrl = getCurrentWebView()?.url ?: ""
            suppressSuggestChange = true
            if (hasFocus) {
                val display = getEditUrlText(currentUrl); etUrl.setText(display); if (display.isNotEmpty()) etUrl.selectAll()
                updateUrlBarButtons(true, etUrl.text.isNotEmpty()); suppressSuggestChange = false; updateSuggestions("")
            } else {
                updateUrlBarButtons(false, false); etUrl.setText(getDisplayUrl(currentUrl)); suppressSuggestChange = false; lvSuggestions.visibility = View.GONE
            }
        }
        etUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressSuggestChange) return
                val q = s?.toString()?.trim() ?: ""
                updateUrlBarButtons(etUrl.hasFocus(), q.isNotEmpty()); if (etUrl.hasFocus()) updateSuggestions(q)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        btnClearUrl.setOnClickListener { etUrl.setText(""); etUrl.requestFocus(); updateSuggestions("") }
        btnQr.setOnClickListener { animateTap(it); if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchQrScanner() else cameraPermForQr.launch(Manifest.permission.CAMERA) }
        btnVoice.setOnClickListener {
            animateTap(it)
            try { voiceLauncher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply { putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM); putExtra(RecognizerIntent.EXTRA_PROMPT, "Bol kar search karein...") }) }
            catch (_: Exception) { Toast.makeText(this, "Voice search unavailable", Toast.LENGTH_SHORT).show() }
        }
        etFindQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString() ?: ""
                if (q.isEmpty()) { getCurrentWebView()?.clearMatches(); tvFindCount.text = "0/0" } else getCurrentWebView()?.findAllAsync(q)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        btnFindNext.setOnClickListener { getCurrentWebView()?.findNext(true) }
        btnFindPrev.setOnClickListener { getCurrentWebView()?.findNext(false) }
        btnFindClose.setOnClickListener { getCurrentWebView()?.clearMatches(); etFindQuery.setText(""); llFindBar.visibility = View.GONE; hideKeyboard(etFindQuery) }
        btnBack.setOnClickListener { animateTap(it); getCurrentWebView()?.let { wv -> if (wv.canGoBack()) wv.goBack() } }
        btnForward.setOnClickListener { animateTap(it); getCurrentWebView()?.let { wv -> if (wv.canGoForward()) wv.goForward() } }
        btnRefresh.setOnClickListener {
            animateTap(it); val wv = getCurrentWebView() ?: return@setOnClickListener
            if (wv in loadingTabs) { wv.stopLoading(); loadingTabs.remove(wv); updateNavButtons() }
            else if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv) else wv.reload()
        }
        btnNewTab.setOnClickListener { animateTap(ivNewTab); createNewTab(HOME_URL) }
        btnTabs.setOnClickListener { animateTap(tvTabCount); showTabsDialog() }
        btnHistory.setOnClickListener { animateTap(it); showHistoryDialog() }
        btnMenu.setOnClickListener { animateTap(it); showQuickMenuDialog() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (lvSuggestions.visibility == View.VISIBLE) { lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl); return }
                if (popupWebView != null) { if (popupWebView!!.canGoBack()) popupWebView!!.goBack() else closePopupWebView(); return }
                if (customView != null) { hideCustomVideoView(); return }
                if (llFindBar.visibility == View.VISIBLE) { btnFindClose.performClick(); return }
                val wv = getCurrentWebView(); if (wv != null && wv.canGoBack()) wv.goBack() else finish()
            }
        })
    }
    private fun updateUrlBarButtons(hasFocus: Boolean, hasText: Boolean) {
        val showClear = hasFocus && hasText
        btnClearUrl.visibility = if (showClear) View.VISIBLE else View.GONE
        btnQr.visibility = if (showClear) View.GONE else View.VISIBLE
        btnVoice.visibility = if (showClear) View.GONE else View.VISIBLE
    }
    private fun launchQrScanner() {
        qrLauncher.launch(ScanOptions().apply { setDesiredBarcodeFormats(ScanOptions.QR_CODE); setPrompt("QR Code ko box ke andar rakhein"); setBeepEnabled(true); setOrientationLocked(false) })
    }
    private fun accStart() = ACCENTS[accentIdx].startHex
    private fun accEnd() = ACCENTS[accentIdx].endHex
    private fun animateTap(v: View) { v.animate().scaleX(0.86f).scaleY(0.86f).setDuration(75).withEndAction { v.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start() }
    private fun animateDialogEntry(v: View) { v.alpha = 0f; v.translationY = dp(18f); v.animate().alpha(1f).translationY(0f).setDuration(200).start() }

    private fun setupSwipeTabGesture() {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null || tabs.size <= 1) return false
                val diffX = e2.x - e1.x; val diffY = e2.y - e1.y
                if (abs(diffX) > 120 && abs(diffX) > abs(diffY) * 1.5 && abs(velocityX) > 200) {
                    if (diffX < 0 && currentTabIndex + 1 < tabs.size) { switchToTab(currentTabIndex + 1); Toast.makeText(this@MainActivity, "Tab ${currentTabIndex + 1}/${tabs.size}", Toast.LENGTH_SHORT).show(); return true }
                    else if (diffX > 0 && currentTabIndex - 1 >= 0) { switchToTab(currentTabIndex - 1); Toast.makeText(this@MainActivity, "Tab ${currentTabIndex + 1}/${tabs.size}", Toast.LENGTH_SHORT).show(); return true }
                }
                return false
            }
        })
        val tl = View.OnTouchListener { _, event -> detector.onTouchEvent(event) }
        llUrlPill.setOnTouchListener(tl); etUrl.setOnTouchListener(tl)
    }

    private fun isAdHost(uri: Uri?): Boolean {
        val host = uri?.host?.lowercase() ?: return false
        for (ad in AD_HOSTS) if (host == ad || host.endsWith(".$ad")) return true
        return false
    }

    private fun setupSuggestionsList() {
        suggestionAdapter = object : BaseAdapter() {
            override fun getCount() = suggestionItems.size; override fun getItem(p: Int) = suggestionItems[p]; override fun getItemId(p: Int) = p.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_suggestion, parent, false)
                val tvIcon: TextView = view.findViewById(R.id.tvSugIcon); val tvTitle: TextView = view.findViewById(R.id.tvSugTitle)
                val tvSub: TextView = view.findViewById(R.id.tvSugSub); val btnFill: TextView = view.findViewById(R.id.btnSugFill)
                val item = suggestionItems[position]
                tvIcon.text = if (item.isHistory) "🕒" else "🔍"; tvTitle.text = item.text; tvTitle.setTextColor(Color.parseColor(cTextPrimary()))
                if (item.isHistory && item.url.isNotEmpty()) { tvSub.visibility = View.VISIBLE; tvSub.text = item.url; tvSub.setTextColor(Color.parseColor(accStart())) }
                else tvSub.visibility = View.GONE
                btnFill.setTextColor(Color.parseColor(cTextSecondary()))
                btnFill.setOnClickListener { etUrl.setText(item.text); etUrl.setSelection(item.text.length) }
                view.setOnClickListener {
                    lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl)
                    if (item.isHistory && item.url.isNotEmpty()) getCurrentWebView()?.loadUrl(item.url) else loadUrlOrSearch(item.text)
                }
                return view
            }
        }
        lvSuggestions.adapter = suggestionAdapter
    }

    private fun showSuggestionItems(items: List<SuggestionItem>) {
        suggestionItems.clear(); suggestionItems.addAll(items); suggestionAdapter.notifyDataSetChanged()
        lvSuggestions.visibility = if (etUrl.hasFocus() && suggestionItems.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateSuggestions(query: String) {
        latestSuggestQuery = query
        val historyMatches = dbHelper.getAllHistory().filter { query.isEmpty() || it.title.contains(query, true) || it.url.contains(query, true) }
            .distinctBy { it.url }.take(if (query.isEmpty()) 6 else 3)
            .map { SuggestionItem(extractGoogleQuery(it.url) ?: it.title.ifBlank { it.url }, it.url, true) }
        showSuggestionItems(historyMatches)
        if (query.length < 2) return
        suggestExecutor.execute {
            val liveList = mutableListOf<SuggestionItem>()
            try {
                val conn = URL("https://suggestqueries.google.com/complete/search?client=firefox&q=${URLEncoder.encode(query, "UTF-8")}").openConnection() as HttpURLConnection
                conn.connectTimeout = 2500; conn.readTimeout = 2500; conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                val body = conn.inputStream.bufferedReader().use { it.readText() }; conn.disconnect()
                val arr = JSONArray(body).optJSONArray(1)
                if (arr != null) for (i in 0 until minOf(arr.length(), 6)) arr.optString(i, "").trim().takeIf { it.isNotEmpty() }?.let { liveList.add(SuggestionItem(it, "", false)) }
            } catch (_: Exception) {}
            runOnUiThread { if (etUrl.hasFocus() && latestSuggestQuery == query) showSuggestionItems((historyMatches + liveList).distinctBy { it.text.lowercase() }.take(8)) }
        }
    }

    private fun extractGoogleQuery(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        return try {
            val uri = Uri.parse(url); val host = uri.host ?: ""
            if ((host.contains("google.") || host.contains("bing.") || host.contains("brave.")) && uri.path?.contains("/search") == true) uri.getQueryParameter("q")?.takeIf { it.isNotBlank() }
            else if (host.contains("duckduckgo.com")) uri.getQueryParameter("q")?.takeIf { it.isNotBlank() }
            else null
        } catch (_: Exception) { null }
    }

    private fun getDisplayUrl(url: String?): String {
        if (url.isNullOrEmpty() || url.startsWith(HOME_URL) || url == "about:blank") return ""
        extractGoogleQuery(url)?.let { return it }
        return try { val host = Uri.parse(url).host; if (!host.isNullOrBlank()) host.removePrefix("www.") else url } catch (_: Exception) { url }
    }

    private fun getEditUrlText(url: String?) = if (url.isNullOrEmpty() || url.startsWith(HOME_URL) || url == "about:blank") "" else extractGoogleQuery(url) ?: url
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); extractIncomingUrl(intent)?.let { createNewTab(it) } }
    private fun extractIncomingUrl(intent: Intent?): String? {
        if (intent?.action == Intent.ACTION_VIEW && intent.data != null) {
            val u = intent.data.toString(); if (u.startsWith("http://") || u.startsWith("https://")) return u
        }
        return null
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val urls = ArrayList<String>(); for (wv in tabs) urls.add(wv.url ?: HOME_URL)
        outState.putStringArrayList("saved_tabs", urls); outState.putInt("saved_tab_index", currentTabIndex); outState.putBoolean("saved_desktop", isDesktopMode)
    }

    private fun hideCustomVideoView() {
        val view = customView ?: return
        fullscreenContainer.removeView(view); fullscreenContainer.visibility = View.GONE; rootLayout.visibility = View.VISIBLE
        customViewCallback?.onCustomViewHidden(); customView = null; customViewCallback = null
    }

    private fun resolveAcceptMime(acceptTypes: Array<String>?): Array<String> {
        if (acceptTypes == null || acceptTypes.isEmpty()) return arrayOf("*/*")
        val mimes = linkedSetOf<String>()
        for (raw in acceptTypes) for (part in raw.split(",")) {
            val p = part.trim().lowercase(); if (p.isEmpty()) continue
            when {
                p.contains("/") -> mimes.add(p)
                p in listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp") -> mimes.add("image/*")
                p in listOf(".mp4", ".mkv", ".mov", ".webm", ".avi", ".3gp") -> mimes.add("video/*")
                p in listOf(".mp3", ".wav", ".aac", ".ogg", ".m4a") -> mimes.add("audio/*")
                p == ".pdf" -> mimes.add("application/pdf")
                else -> mimes.add("*/*")
            }
        }
        return if (mimes.isEmpty()) arrayOf("*/*") else mimes.toTypedArray()
    }

    private fun launchFileAndCameraChooser(params: WebChromeClient.FileChooserParams?) {
        val mimes = resolveAcceptMime(params?.acceptTypes)
        val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = if (mimes.size == 1) mimes[0] else "*/*"
            if (mimes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimes)
            if (params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        val extraIntents = mutableListOf<Intent>()
        if (mimes.any { it == "*/*" || it.startsWith("image/") } && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            try {
                val photoFile = File(cacheDir, "cam_${System.currentTimeMillis()}.jpg")
                val photoUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
                cameraPhotoFile = photoFile; cameraPhotoUri = photoUri
                extraIntents.add(Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                    addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } catch (_: Exception) { cameraPhotoFile = null; cameraPhotoUri = null }
        }
        val chooser = Intent.createChooser(contentIntent, "Camera ya Gallery/Files chunein")
        if (extraIntents.isNotEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toTypedArray())
        try { fileChooserLauncher.launch(chooser) } catch (_: Exception) { filePathCallback?.onReceiveValue(null); filePathCallback = null }
    }

    private fun ensureLegacyStoragePermission(): Boolean {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 101); return false
        }
        return true
    }

    private fun startSystemDownload(url: String, userAgent: String?, mimeType: String?, fileName: String) {
        if (!ensureLegacyStoragePermission()) { Toast.makeText(this, "Allow Storage permission and tap Download again", Toast.LENGTH_SHORT).show(); return }
        try {
            val cleanName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotEmpty() }?.let { addRequestHeader("Cookie", it) }
                if (!userAgent.isNullOrEmpty()) addRequestHeader("User-Agent", userAgent)
                setTitle(cleanName); setDescription("Downloading via Tasadduque's Browser")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, cleanName)
            }
            val dmId = (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            dbHelper.addDownload(cleanName, url, mimeType ?: "*/*", "", dmId)
            Toast.makeText(this, "⬇️ Downloading $cleanName...", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) { Toast.makeText(this, "Download error: ${e.localizedMessage}", Toast.LENGTH_SHORT).show() }
    }

    private fun saveDataUrlToDownloads(dataUrl: String, fallbackMime: String, rawFileName: String) {
        if (!ensureLegacyStoragePermission()) { runOnUiThread { Toast.makeText(this, "Allow Storage permission and try again", Toast.LENGTH_SHORT).show() }; return }
        try {
            val commaIdx = dataUrl.indexOf(','); if (commaIdx < 0) return
            val header = dataUrl.substring(0, commaIdx); val payload = dataUrl.substring(commaIdx + 1)
            var actualMime = fallbackMime
            if (header.contains(":") && header.contains(";")) header.substringAfter(":").substringBefore(";").takeIf { it.contains("/") }?.let { actualMime = it }
            val bytes = Base64.decode(payload, Base64.DEFAULT)
            var finalName = rawFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            if (finalName.endsWith(".bin", true) || !finalName.contains(".")) finalName = finalName.substringBeforeLast(".") + "." + (MimeTypeMap.getSingleton().getExtensionFromMimeType(actualMime) ?: "bin")
            if (finalName.startsWith("download", true)) finalName = "${finalName.substringBeforeLast(".")}_${System.currentTimeMillis() / 1000}.${finalName.substringAfterLast(".", "bin")}"
            var savedUriStr = ""
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, finalName); put(MediaStore.Downloads.MIME_TYPE, actualMime); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                })
                if (uri != null) { contentResolver.openOutputStream(uri)?.use { it.write(bytes) }; savedUriStr = uri.toString() }
            } else {
                @Suppress("DEPRECATION") val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs(); FileOutputStream(File(dir, finalName)).use { it.write(bytes) }
            }
            dbHelper.addDownload(finalName, "Local Edit", actualMime, savedUriStr, -1L)
            runOnUiThread { Toast.makeText(this, "✅ Saved to Downloads: $finalName", Toast.LENGTH_LONG).show() }
        } catch (e: Exception) { runOnUiThread { Toast.makeText(this, "Save failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show() } }
    }

    private fun saveCachedPdfToDownloads(cacheFile: File, rawFileName: String) {
        if (!cacheFile.exists() || !ensureLegacyStoragePermission()) { Toast.makeText(this, "PDF load hone dein ya Storage permission allow karein", Toast.LENGTH_SHORT).show(); return }
        try {
            val finalName = rawFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").let { if (it.endsWith(".pdf", true)) it else "$it.pdf" }
            var savedUri = ""
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, finalName); put(MediaStore.Downloads.MIME_TYPE, "application/pdf"); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                })
                if (uri != null) { contentResolver.openOutputStream(uri)?.use { out -> cacheFile.inputStream().use { it.copyTo(out) } }; savedUri = uri.toString() }
            } else {
                @Suppress("DEPRECATION") val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs(); FileOutputStream(File(dir, finalName)).use { out -> cacheFile.inputStream().use { it.copyTo(out) } }
            }
            dbHelper.addDownload(finalName, "PDF Viewer", "application/pdf", savedUri, -1L)
            Toast.makeText(this, "✅ Saved to Downloads: $finalName", Toast.LENGTH_LONG).show()
        } catch (e: Exception) { Toast.makeText(this, "Save failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show() }
    }

    private fun openInlinePdf(pdfUrl: String, userAgent: String?, fileName: String) {
        val now = System.currentTimeMillis(); if (pdfUrl == lastPdfUrl && now - lastPdfMs < 2500) return
        lastPdfUrl = pdfUrl; lastPdfMs = now
        val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_pdf_viewer)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.window?.statusBarColor = Color.parseColor(cBgMain())

        val root: LinearLayout = dialog.findViewById(R.id.pdfRoot); val tvTitle: TextView = dialog.findViewById(R.id.tvPdfTitle)
        val tvPages: TextView = dialog.findViewById(R.id.tvPdfPages); val btnSave: TextView = dialog.findViewById(R.id.btnPdfSave)
        val btnClose: ImageButton = dialog.findViewById(R.id.btnPdfClose); val pbPdf: ProgressBar = dialog.findViewById(R.id.pbPdf)
        val lvPages: ListView = dialog.findViewById(R.id.lvPdfPages)
        root.setBackgroundColor(Color.parseColor(cBgMain())); tvTitle.text = fileName; tvTitle.setTextColor(Color.parseColor(cTextPrimary()))
        tvPages.setTextColor(Color.parseColor(cTextSecondary())); btnSave.background = gradientBg(accStart(), accEnd(), 12f)
        btnClose.background = roundedBg(cPillMuted(), 17f); btnClose.setColorFilter(Color.parseColor(cTextSecondary()))

        val cachePdf = File(cacheDir, "inline_${System.currentTimeMillis()}.pdf")
        var downloaded = false; var pfd: ParcelFileDescriptor? = null; var renderer: PdfRenderer? = null
        val pdfLock = Any(); val pageExec = Executors.newSingleThreadExecutor(); val bmpCache = LruCache<Int, Bitmap>(5)
        btnSave.setOnClickListener { if (downloaded) saveCachedPdfToDownloads(cachePdf, fileName) else Toast.makeText(this, "PDF abhi load ho raha hai...", Toast.LENGTH_SHORT).show() }
        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            pageExec.shutdownNow()
            synchronized(pdfLock) { try { renderer?.close() } catch (_: Exception) {}; try { pfd?.close() } catch (_: Exception) {}; renderer = null; pfd = null; bmpCache.evictAll(); cachePdf.delete() }
        }
        dialog.show()

        Thread {
            try {
                var curUrl = pdfUrl; var conn: HttpURLConnection; var hops = 0
                while (true) {
                    conn = URL(curUrl).openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = false; conn.connectTimeout = 12000; conn.readTimeout = 20000
                    CookieManager.getInstance().getCookie(curUrl)?.takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("Cookie", it) }
                    conn.setRequestProperty("User-Agent", userAgent ?: defaultMobileUa)
                    val code = conn.responseCode
                    if (code in listOf(301, 302, 303, 307, 308) && hops < 6) {
                        val loc = conn.getHeaderField("Location") ?: break; conn.disconnect(); curUrl = URL(URL(curUrl), loc).toString(); hops++
                    } else break
                }
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                conn.inputStream.use { inp -> FileOutputStream(cachePdf).use { out -> inp.copyTo(out) } }; conn.disconnect()
                val hdr = ByteArray(4); cachePdf.inputStream().use { it.read(hdr) }; if (String(hdr) != "%PDF") throw Exception("Not PDF")
                downloaded = true
                val fd = ParcelFileDescriptor.open(cachePdf, ParcelFileDescriptor.MODE_READ_ONLY); val r = PdfRenderer(fd)
                pfd = fd; renderer = r; val total = r.pageCount
                val screenW = (resources.displayMetrics.widthPixels - dp(20f).toInt()).coerceAtLeast(320); val renderW = screenW.coerceAtMost(1080)
                val pageHeights = IntArray(total)
                for (i in 0 until total) { val pg = r.openPage(i); pageHeights[i] = (screenW.toFloat() * pg.height / pg.width.coerceAtLeast(1)).toInt().coerceAtLeast(200); pg.close() }
                runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    pbPdf.visibility = View.GONE; tvPages.text = "$total Page(s) • Scroll to read"
                    lvPages.adapter = object : BaseAdapter() {
                        override fun getCount() = total; override fun getItem(p: Int) = p; override fun getItemId(p: Int) = p.toLong()
                        override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                            val iv = (cv as? ImageView) ?: ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE) }
                            iv.layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pageHeights[pos]); iv.tag = pos
                            val cached = bmpCache.get(pos)
                            if (cached != null && !cached.isRecycled) iv.setImageBitmap(cached)
                            else {
                                iv.setImageBitmap(null)
                                pageExec.execute {
                                    var bmp: Bitmap? = null
                                    synchronized(pdfLock) {
                                        val rr = renderer ?: return@synchronized; if (!dialog.isShowing || pos >= rr.pageCount) return@synchronized
                                        val pg = rr.openPage(pos); val h = (renderW.toFloat() * pg.height / pg.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                                        val b = Bitmap.createBitmap(renderW, h, Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE)
                                        pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); pg.close(); bmpCache.put(pos, b); bmp = b
                                    }
                                    if (bmp != null) runOnUiThread { if (iv.tag == pos && dialog.isShowing) iv.setImageBitmap(bmp) }
                                }
                            }
                            return iv
                        }
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { if (dialog.isShowing) { dialog.dismiss(); Toast.makeText(this@MainActivity, "PDF open nahi ho saka, download try karein", Toast.LENGTH_SHORT).show(); startSystemDownload(pdfUrl, userAgent, "application/pdf", fileName) } }
            }
        }.start()
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun roundedBg(fillHex: String, radiusDp: Float, strokeHex: String? = null, strokeDp: Float = 1f) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; cornerRadius = dp(radiusDp); setColor(Color.parseColor(fillHex))
        if (strokeHex != null) setStroke(dp(strokeDp).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
    }
    private fun gradientBg(startHex: String, endHex: String, radiusDp: Float, strokeHex: String? = null, strokeDp: Float = 0f) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
    ).apply { cornerRadius = dp(radiusDp); if (strokeHex != null && strokeDp > 0f) setStroke(dp(strokeDp).toInt().coerceAtLeast(1), Color.parseColor(strokeHex)) }

    private fun cBgMain() = if (isDarkMode) "#0B0F19" else "#F1F5F9"
    private fun cSurface() = if (isDarkMode) "#151B2B" else "#FFFFFF"
    private fun cCard() = if (isDarkMode) "#1C2438" else "#FFFFFF"
    private fun cCardStroke() = if (isDarkMode) "#2A354F" else "#E2E8F0"
    private fun cTextPrimary() = if (isDarkMode) "#F8FAFC" else "#0F172A"
    private fun cTextSecondary() = if (isDarkMode) "#94A3B8" else "#64748B"
    private fun cPillMuted() = if (isDarkMode) "#252F47" else "#E2E8F0"

    private fun applyTheme() {
        val bgColor = Color.parseColor(cBgMain()); val textColor = Color.parseColor(cTextPrimary())
        val secColor = Color.parseColor(cTextSecondary()); val mutedIconColor = Color.parseColor(if (isDarkMode) "#E2E8F0" else "#334155")
        window.statusBarColor = bgColor; window.navigationBarColor = bgColor
        @Suppress("DEPRECATION") window.decorView.systemUiVisibility = if (isDarkMode) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        rootLayout.setBackgroundColor(bgColor); llTopBar.setBackgroundColor(bgColor); llBottomOuter.setBackgroundColor(bgColor)
        tvTopDomain.setTextColor(textColor)
        tvTopShield.background = roundedBg(if (isAdBlockEnabled) "#10B981" else cPillMuted(), 13f)
        tvTopShield.setTextColor(if (isAdBlockEnabled) Color.WHITE else textColor)
        tvTopShield.text = "🛡️ ${blockedAdsCount.get()}"
        llUrlPill.background = roundedBg(cSurface(), 24f, cCardStroke(), 1.2f); lvSuggestions.background = roundedBg(cSurface(), 18f, cCardStroke(), 1.2f)
        llFindBar.background = roundedBg(cSurface(), 0f, cCardStroke(), 1f); etFindQuery.setTextColor(textColor); etFindQuery.setHintTextColor(secColor); tvFindCount.setTextColor(secColor)
        btnFindPrev.setTextColor(textColor); btnFindNext.setTextColor(textColor); btnFindClose.setColorFilter(secColor)
        llBottomDock.background = roundedBg(cSurface(), 28f, cCardStroke(), 1.2f); ivNewTab.background = gradientBg(accStart(), accEnd(), 19f)
        btnScrollTop.background = gradientBg(accStart(), accEnd(), 18f)
        tvTabCount.background = roundedBg(cSurface(), 6f, accStart(), 1.8f); tvTabCount.setTextColor(Color.parseColor(accStart()))
        etUrl.setTextColor(textColor); etUrl.setHintTextColor(secColor); btnQr.setColorFilter(Color.parseColor(accStart())); btnVoice.setColorFilter(Color.parseColor(accStart()))
        btnBack.setColorFilter(mutedIconColor); btnForward.setColorFilter(mutedIconColor); btnRefresh.setColorFilter(mutedIconColor)
        btnClearUrl.setColorFilter(secColor); btnHistory.setColorFilter(mutedIconColor); btnMenu.setColorFilter(mutedIconColor); ivNewTab.setColorFilter(Color.WHITE)
        val clip = ClipDrawable(gradientBg(accStart(), accEnd(), 2f), Gravity.START, ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf(ColorDrawable(Color.TRANSPARENT), clip)); ld.setId(0, android.R.id.background); ld.setId(1, android.R.id.progress)
        progressBar.progressDrawable = ld
        for (wv in tabs) { applyWebViewDarkAndDesktop(wv); if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv) }
    }

    private fun applyWebViewDarkAndDesktop(wv: WebView) {
        val settings = wv.settings; wv.setBackgroundColor(Color.parseColor(cBgMain()))
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
        settings.userAgentString = if (isDesktopMode) DESKTOP_UA else defaultMobileUa; settings.useWideViewPort = true; settings.loadWithOverviewMode = true; settings.textZoom = textZoomPercent
        wv.setInitialScale(if (isDesktopMode) 50 else 0)
    }

    private fun toDesktopOrMobileUrl(url: String, toDesktop: Boolean) = if (!toDesktop) url else url
        .replace("://m.youtube.com", "://www.youtube.com").replace("://m.facebook.com", "://www.facebook.com")
        .replace("://mobile.twitter.com", "://x.com").replace(".m.wikipedia.org", ".wikipedia.org")
    private fun getAvatarGradient(key: String) = badgeGradients[abs(key.hashCode()) % badgeGradients.size]
    private fun hideKeyboard(target: EditText) {
        target.clearFocus(); getCurrentWebView()?.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(target.windowToken, 0)
    }
    private fun getCurrentWebView(): WebView? = if (currentTabIndex in tabs.indices) tabs[currentTabIndex] else null
    private fun updateNavButtons() {
        val wv = getCurrentWebView(); btnBack.alpha = if (wv?.canGoBack() == true) 1.0f else 0.3f; btnForward.alpha = if (wv?.canGoForward() == true) 1.0f else 0.3f
        val cur = wv?.url ?: ""
        tvTopDomain.text = if (cur.startsWith(HOME_URL) || cur.isEmpty()) "Tasadduque's Browser" else (getDisplayUrl(cur).ifBlank { cur })
        tvTopShield.text = "🛡️ ${blockedAdsCount.get()}"
        ivSecurity.setImageResource(if (cur.startsWith("https://") && !cur.startsWith(HOME_URL)) R.drawable.ic_lock else R.drawable.ic_globe)
        btnRefresh.setImageResource(if (wv != null && wv in loadingTabs) R.drawable.ic_close else R.drawable.ic_refresh)
    }
    private fun saveHistoryAndCloud(title: String, url: String) {
        val t = dbHelper.addHistory(title, url); val uid = auth.currentUser?.uid ?: return
        firestore.collection("users").document(uid).collection("history").add(hashMapOf("title" to title, "url" to url, "time" to t, "timestamp" to System.currentTimeMillis()))
    }
    private fun toggleBookmarkForCurrentPage(): Boolean {
        val wv = getCurrentWebView() ?: return false; val url = wv.url ?: ""
        if (url.isEmpty() || url.startsWith(HOME_URL) || url == "about:blank") { Toast.makeText(this, "Pehle koi website kholein", Toast.LENGTH_SHORT).show(); return false }
        val uid = auth.currentUser?.uid
        if (dbHelper.isBookmarked(url)) {
            dbHelper.removeBookmark(url)
            if (uid != null) firestore.collection("users").document(uid).collection("bookmarks").whereEqualTo("url", url).get().addOnSuccessListener { s -> for (d in s.documents) d.reference.delete() }
            Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show(); return false
        } else {
            val title = extractGoogleQuery(url) ?: (wv.title?.ifBlank { getDisplayUrl(url) } ?: url); dbHelper.addBookmark(title, url)
            if (uid != null) firestore.collection("users").document(uid).collection("bookmarks").add(hashMapOf("title" to title, "url" to url, "timestamp" to System.currentTimeMillis()))
            Toast.makeText(this, "⭐ Saved to Bookmarks!", Toast.LENGTH_SHORT).show(); return true
        }
    }
    private fun syncFromCloud(onDone: (() -> Unit)? = null) {
        val uid = auth.currentUser?.uid ?: run { onDone?.invoke(); return }
        firestore.collection("users").document(uid).collection("history").orderBy("timestamp", Query.Direction.DESCENDING).limit(300).get()
            .addOnSuccessListener { snap ->
                for (doc in snap.documents.reversed()) { val t = doc.getString("title") ?: ""; val u = doc.getString("url") ?: ""; val tm = doc.getString("time") ?: ""; if (u.isNotBlank()) dbHelper.addHistoryIfMissing(t, u, tm) }
                firestore.collection("users").document(uid).collection("bookmarks").orderBy("timestamp", Query.Direction.ASCENDING).limit(100).get()
                    .addOnSuccessListener { bmSnap ->
                        for (doc in bmSnap.documents) { val t = doc.getString("title") ?: ""; val u = doc.getString("url") ?: ""; if (u.isNotBlank()) dbHelper.addBookmark(t, u) }
                        for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
                        onDone?.invoke()
                    }.addOnFailureListener { onDone?.invoke() }
            }.addOnFailureListener { onDone?.invoke() }
    }
    private fun escapeHtml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun buildNewsJson(): String {
        val arr = JSONArray()
        synchronized(cachedNews) { for (n in cachedNews) arr.put(JSONObject().apply { put("title", n.title); put("url", n.url); put("source", n.source); put("img", n.img) }) }
        return arr.toString()
    }

    private fun parseRssFeed(feedUrl: String, defaultSource: String): List<NewsItem> {
        val list = mutableListOf<NewsItem>()
        try {
            val conn = URL(feedUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 6000; conn.readTimeout = 6000; conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            val xml = conn.inputStream.bufferedReader().use { it.readText() }; conn.disconnect()
            val parser = XmlPullParserFactory.newInstance().newPullParser(); parser.setInput(StringReader(xml))
            var ev = parser.eventType; var inItem = false; var title = ""; var link = ""; var img = ""; var src = defaultSource
            val imgRx = Regex("""src=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
            while (ev != XmlPullParser.END_DOCUMENT && list.size < 10) {
                val tag = parser.name?.lowercase() ?: ""
                if (ev == XmlPullParser.START_TAG) {
                    if (tag == "item") { inItem = true; title = ""; link = ""; img = ""; src = defaultSource }
                    else if (inItem && tag == "title") title = parser.nextText()
                    else if (inItem && tag == "link") link = parser.nextText()
                    else if (inItem && tag == "source") src = parser.nextText().ifBlank { defaultSource }
                    else if (inItem && (tag == "enclosure" || tag.endsWith("thumbnail") || tag.endsWith("content"))) {
                        val u = parser.getAttributeValue(null, "url") ?: ""; if (u.startsWith("http") && img.isBlank()) img = u
                    } else if (inItem && tag == "description") {
                        val desc = parser.nextText(); if (img.isBlank()) img = imgRx.find(desc)?.groupValues?.get(1) ?: ""
                    }
                } else if (ev == XmlPullParser.END_TAG && tag == "item" && inItem) {
                    inItem = false; val cleanImg = img.replace("http://", "https://").trim()
                    if (title.isNotBlank() && link.startsWith("http") && cleanImg.startsWith("http")) list.add(NewsItem(title.trim(), link, src, cleanImg))
                }
                ev = parser.next()
            }
        } catch (_: Exception) {}
        return list
    }

    private fun fetchDiscoverNews(targetWv: WebView?, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && cachedNews.isNotEmpty() && lastNewsCat == newsCategory && now - lastNewsFetchMs < 15 * 60 * 1000) return
        val cat = newsCategory
        Thread {
            val (feedUrl, defSrc) = when (cat) {
                "tech" -> "https://timesofindia.indiatimes.com/rssfeeds/66949542.cms" to "TOI Tech"
                "sports" -> "https://timesofindia.indiatimes.com/rssfeeds/4719148.cms" to "TOI Sports"
                "business" -> "https://timesofindia.indiatimes.com/rssfeeds/1898055.cms" to "TOI Business"
                else -> "https://timesofindia.indiatimes.com/rssfeedstopstories.cms" to "Times of India"
            }
            var list = parseRssFeed(feedUrl, defSrc)
            if (list.isEmpty()) list = parseRssFeed("https://feeds.bbci.co.uk/news/world/rss.xml", "BBC News")
            if (list.isNotEmpty()) {
                synchronized(cachedNews) { cachedNews.clear(); cachedNews.addAll(list); lastNewsFetchMs = System.currentTimeMillis(); lastNewsCat = cat }
                runOnUiThread { if (targetWv != null && targetWv.url?.startsWith(HOME_URL) == true && isDiscoverEnabled) targetWv.evaluateJavascript("if(window.renderNews) renderNews(${buildNewsJson()});", null) }
            }
        }.start()
    }

    private fun buildHomeHtml(): String {
        val skySvg = if (isDarkMode) {
            "url(\"data:image/svg+xml;utf8,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 800 600' preserveAspectRatio='xMidYMid slice'><defs><linearGradient id='s' x1='0' y1='0' x2='0' y2='1'><stop offset='0%' stop-color='%230B1026'/><stop offset='55%' stop-color='%231E1B4B'/><stop offset='100%' stop-color='%23312E81'/></linearGradient></defs><rect width='800' height='600' fill='url(%23s)'/><circle cx='640' cy='120' r='85' fill='%2338BDF8' opacity='0.18'/><circle cx='160' cy='150' r='120' fill='%23818CF8' opacity='0.15'/><path d='M0 440 L180 300 L360 410 L550 265 L800 420 L800 600 L0 600 Z' fill='%231E293B' opacity='0.72'/><path d='M0 495 L230 375 L440 470 L670 345 L800 460 L800 600 L0 600 Z' fill='%230F172A' opacity='0.94'/></svg>\")"
        } else {
            "url(\"data:image/svg+xml;utf8,<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 800 600' preserveAspectRatio='xMidYMid slice'><defs><linearGradient id='s' x1='0' y1='0' x2='0' y2='1'><stop offset='0%' stop-color='%237DD3FC'/><stop offset='50%' stop-color='%23C7D2FE'/><stop offset='100%' stop-color='%23FBCFE8'/></linearGradient></defs><rect width='800' height='600' fill='url(%23s)'/><circle cx='630' cy='125' r='68' fill='%23FEF08A' opacity='0.75'/><path d='M0 435 L175 295 L355 405 L560 260 L800 415 L800 600 L0 600 Z' fill='%236366F1' opacity='0.28'/><path d='M0 495 L230 370 L445 470 L670 340 L800 455 L800 600 L0 600 Z' fill='%234338CA' opacity='0.38'/></svg>\")"
        }
        val text = if (isDarkMode) "#F8FAFC" else "#0F172A"
        val heroSub = if (isDarkMode) "rgba(248,250,252,0.78)" else "rgba(15,23,42,0.72)"
        val glass = if (isDarkMode) "rgba(15,23,42,0.64)" else "rgba(255,255,255,0.76)"
        val border = if (isDarkMode) "rgba(255,255,255,0.16)" else "rgba(255,255,255,0.65)"
        val a1 = accStart(); val a2 = accEnd(); val bms = dbHelper.getAllBookmarks().take(6)

        fun makeCircle(name: String, url: String): String {
            val host = try { Uri.parse(url).host ?: "google.com" } catch (_: Exception) { "google.com" }
            val fav = "https://www.google.com/s2/favicons?domain=${escapeHtml(host)}&sz=64"
            val g = getAvatarGradient(url); val ltr = escapeHtml(name.firstOrNull()?.uppercaseChar()?.toString() ?: "W")
            return """<a class="ctile" href="${escapeHtml(url)}"><div class="cico"><img class="fav" src="$fav" onerror="this.style.display='none';this.nextElementSibling.style.display='flex'" /><div class="fb" style="display:none;background:linear-gradient(135deg,${g.first},${g.second})">$ltr</div></div><span class="clbl">${escapeHtml(name)}</span></a>"""
        }

        val topHtml = dbHelper.getTopSites(8).joinToString("") { makeCircle(it.name, it.url) }
        val bmSection = if (bms.isNotEmpty()) """<div class="sec-row"><span class="sec-title">⭐ Bookmarks</span></div><div class="rail" style="margin-bottom:18px;">${bms.joinToString("") { makeCircle(it.title, it.url) }}</div>""" else ""
        fun catChip(id: String, label: String) = """<button class="chip${if (newsCategory == id) " active" else ""}" onclick="selCat('$id', this)">$label</button>"""
        val discSection = if (isDiscoverEnabled) {
            """<div class="sec-row"><span class="sec-title">📰 Discover Feed</span><button class="tog-btn" onclick="AndroidHomeBridge.toggleDiscover()">Hide ✕</button></div><div class="chips">${catChip("top","🔥 Top")}${catChip("tech","💻 Tech")}${catChip("sports","🏏 Sports")}${catChip("business","💼 Business")}</div><div id="newsFeed" class="news-list"><div class="news-loading">Fetching latest photo stories...</div></div>"""
        } else """<div class="disc-off"><span>📰 Discover News is off</span><button class="tog-btn" onclick="AndroidHomeBridge.toggleDiscover()">Turn On</button></div>"""
        val initialNews = if (isDiscoverEnabled) buildNewsJson() else "[]"

        return """
            <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
            <style>
              * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; }
              body { margin: 0; padding: 16px 14px 30px; min-height: 100vh; color: $text; background: $skySvg center/cover fixed no-repeat; }
              .main { width: 100%; max-width: 480px; margin: 0 auto; }
              .sky-head { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 18px; }
              .clk-big { font-size: 34px; font-weight: 900; letter-spacing: -1px; line-height: 1; }
              .greet { font-size: 13.5px; font-weight: 700; color: $heroSub; margin-top: 4px; }
              .pill-col { display: flex; flex-direction: column; gap: 6px; align-items: flex-end; }
              .gl-pill { background: $glass; backdrop-filter: blur(14px); -webkit-backdrop-filter: blur(14px); border: 1px solid $border; color: $text; padding: 5px 11px; border-radius: 99px; font-size: 11px; font-weight: 700; }
              .search-box { width: 100%; display: flex; align-items: center; background: $glass; backdrop-filter: blur(18px); -webkit-backdrop-filter: blur(18px); border: 1.5px solid $border; border-radius: 28px; padding: 6px 6px 6px 16px; box-shadow: 0 12px 28px rgba(0,0,0,0.12); margin-bottom: 22px; }
              .search-box input { flex: 1; border: none; outline: none; background: transparent; color: $text; font-size: 14.5px; min-width: 0; }
              .search-box input::placeholder { color: $heroSub; }
              .search-box button { border: none; border-radius: 22px; background: linear-gradient(135deg, $a1, $a2); color: #fff; font-weight: 800; padding: 9px 17px; font-size: 12.5px; }
              .sec-row { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
              .sec-title { font-size: 11.5px; font-weight: 800; color: $heroSub; text-transform: uppercase; letter-spacing: 0.7px; }
              .tog-btn { border: 1px solid $border; background: $glass; color: $text; font-size: 11px; font-weight: 700; padding: 4px 11px; border-radius: 99px; }
              .rail { display: flex; gap: 12px; overflow-x: auto; padding-bottom: 6px; margin-bottom: 20px; scrollbar-width: none; }
              .rail::-webkit-scrollbar { display: none; }
              .ctile { flex: 0 0 64px; text-align: center; text-decoration: none; color: $text; display: flex; flex-direction: column; align-items: center; }
              .ctile:active { transform: scale(0.92); }
              .cico { width: 50px; height: 50px; border-radius: 25px; background: $glass; backdrop-filter: blur(14px); -webkit-backdrop-filter: blur(14px); border: 1px solid $border; display: flex; align-items: center; justify-content: center; margin-bottom: 6px; box-shadow: 0 6px 16px rgba(0,0,0,0.1); overflow: hidden; }
              .fav { width: 26px; height: 26px; border-radius: 8px; object-fit: contain; }
              .fb { width: 50px; height: 50px; align-items: center; justify-content: center; color: #fff; font-weight: 800; font-size: 18px; }
              .clbl { font-size: 11px; font-weight: 700; max-width: 64px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
              .chips { display: flex; gap: 7px; overflow-x: auto; margin-bottom: 12px; scrollbar-width: none; }
              .chip { border: 1px solid $border; background: $glass; backdrop-filter: blur(12px); color: $text; padding: 6px 12px; border-radius: 99px; font-size: 11.5px; font-weight: 700; white-space: nowrap; }
              .chip.active { background: linear-gradient(135deg, $a1, $a2); color: #fff; border-color: transparent; }
              .news-list { display: flex; flex-direction: column; gap: 11px; }
              .hero-news { position: relative; border-radius: 20px; overflow: hidden; height: 192px; display: block; text-decoration: none; border: 1px solid $border; box-shadow: 0 10px 28px rgba(0,0,0,0.18); }
              .hero-news img { width: 100%; height: 100%; object-fit: cover; display: block; }
              .hero-ov { position: absolute; inset: 0; background: linear-gradient(to top, rgba(0,0,0,0.88) 12%, rgba(0,0,0,0.12) 65%, transparent); display: flex; flex-direction: column; justify-content: flex-end; padding: 14px; }
              .hero-h { color: #fff; font-size: 15px; font-weight: 800; line-height: 1.35; }
              .news-card { background: $glass; backdrop-filter: blur(14px); border: 1px solid $border; border-radius: 18px; padding: 11px; text-decoration: none; color: $text; display: flex; gap: 12px; align-items: center; }
              .news-txt { flex: 1; min-width: 0; }
              .news-thumb { width: 92px; height: 72px; border-radius: 12px; object-fit: cover; flex-shrink: 0; }
              .news-src { display: inline-block; font-size: 10px; font-weight: 800; color: #fff; background: linear-gradient(135deg, $a1, $a2); padding: 2px 8px; border-radius: 99px; margin-bottom: 5px; }
              .news-h { font-size: 13px; font-weight: 700; line-height: 1.35; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
              .news-loading { text-align: center; padding: 20px; font-size: 12.5px; color: $heroSub; background: $glass; border: 1px solid $border; border-radius: 16px; }
              .disc-off { display: flex; align-items: center; justify-content: space-between; background: $glass; border: 1px solid $border; border-radius: 16px; padding: 11px 14px; font-size: 12px; color: $heroSub; }
            </style></head><body>
              <div class="main">
                <div class="sky-head">
                  <div><div id="clkBig" class="clk-big">--:--</div><div id="greet" class="greet">Tasadduque's Browser</div></div>
                  <div class="pill-col">
                    <div class="gl-pill">🛡️ ${blockedAdsCount.get()} Blocked</div>
                    <button class="gl-pill" onclick="AndroidHomeBridge.openNotes()">📝 Notes</button>
                  </div>
                </div>
                <form class="search-box" onsubmit="goSearch(event)"><input id="q" type="text" placeholder="Search ${ENGINES[engineIdx].name} or type URL..." autocomplete="off"><button type="submit">Go</button></form>
                <div class="sec-row"><span class="sec-title">⚡ Top Sites</span></div>
                <div class="rail">$topHtml</div>
                $bmSection
                $discSection
              </div>
              <script>
                function updClk(){ var d=new Date(),h=d.getHours(),g=h<12?'Good Morning':(h<17?'Good Afternoon':'Good Evening'); document.getElementById('clkBig').innerText=d.toLocaleTimeString([],{hour:'2-digit',minute:'2-digit'}); document.getElementById('greet').innerText=g+' • '+d.toLocaleDateString([],{weekday:'short',day:'numeric',month:'short'}); }
                updClk(); setInterval(updClk, 15000);
                function goSearch(e){ e.preventDefault(); var v=document.getElementById('q').value.trim(); if(!v)return; if(v.indexOf(' ')===-1&&(v.indexOf('http://')===0||v.indexOf('https://')===0))window.location.href=v; else if(v.indexOf(' ')===-1&&v.indexOf('.')>0)window.location.href='https://'+v; else window.location.href='${ENGINES[engineIdx].searchUrl}'+encodeURIComponent(v); }
                function selCat(c, el){ document.querySelectorAll('.chip').forEach(function(x){x.classList.remove('active');}); el.classList.add('active'); var box=document.getElementById('newsFeed'); if(box) box.innerHTML='<div class="news-loading">Loading '+c+' stories...</div>'; AndroidHomeBridge.loadCategory(c); }
                function esc(t){ var d=document.createElement('div'); d.textContent=t; return d.innerHTML; }
                window.renderNews = function(arr){
                  var box = document.getElementById('newsFeed'); if(!box) return;
                  if(!arr || arr.length === 0){ box.innerHTML = '<div class="news-loading">Could not load news right now.</div>'; return; }
                  box.innerHTML = arr.map(function(n, idx){
                    var u = n.url.replace(/"/g,'&quot;'), im = n.img.replace(/"/g,'&quot;');
                    if(idx === 0) return '<a class="hero-news" href="'+u+'"><img src="'+im+'" onerror="this.style.display=\'none\'" /><div class="hero-ov"><span class="news-src">🔥 '+esc(n.source)+'</span><div class="hero-h">'+esc(n.title)+'</div></div></a>';
                    return '<a class="news-card" href="'+u+'"><div class="news-txt"><span class="news-src">'+esc(n.source)+'</span><div class="news-h">'+esc(n.title)+'</div></div><img class="news-thumb" src="'+im+'" onerror="this.style.display=\'none\'" /></a>';
                  }).join('');
                };
                var initN = $initialNews; if(initN && initN.length > 0) window.renderNews(initN);
              </script>
            </body></html>
        """.trimIndent()
    }
    private fun loadHomePage(webView: WebView) {
        webView.loadDataWithBaseURL(HOME_URL, buildHomeHtml(), "text/html", "UTF-8", HOME_URL)
        if (isDiscoverEnabled) fetchDiscoverNews(webView)
    }

    private fun showLongPressDialog(linkUrl: String?, imgUrl: String?) {
        val target = linkUrl ?: imgUrl ?: return
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_context)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        val root: LinearLayout = dialog.findViewById(R.id.ctxDialogRoot); val tvType: TextView = dialog.findViewById(R.id.tvCtxType)
        val tvTarget: TextView = dialog.findViewById(R.id.tvCtxTarget); val btnOpen: TextView = dialog.findViewById(R.id.btnCtxOpenTab)
        val btnDlImg: TextView = dialog.findViewById(R.id.btnCtxDownloadImg); val btnCopy: TextView = dialog.findViewById(R.id.btnCtxCopy); val btnShare: TextView = dialog.findViewById(R.id.btnCtxShare)
        root.background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f); tvType.setTextColor(Color.parseColor(cTextPrimary())); tvTarget.setTextColor(Color.parseColor(cTextSecondary()))
        tvType.text = when { !imgUrl.isNullOrEmpty() && !linkUrl.isNullOrEmpty() -> "Image & Link"; !imgUrl.isNullOrEmpty() -> "Image Options"; else -> "Link Options" }
        tvTarget.text = target
        val tc = Color.parseColor(cTextPrimary()); val rb = { roundedBg(cCard(), 14f, cCardStroke(), 1f) }
        btnOpen.background = gradientBg(accStart(), accEnd(), 14f); btnOpen.setTextColor(Color.WHITE)
        btnDlImg.background = rb(); btnDlImg.setTextColor(tc); btnCopy.background = rb(); btnCopy.setTextColor(tc); btnShare.background = rb(); btnShare.setTextColor(tc)
        btnDlImg.visibility = if (!imgUrl.isNullOrEmpty()) View.VISIBLE else View.GONE; animateDialogEntry(root)
        btnOpen.setOnClickListener { createNewTab(target); dialog.dismiss() }
        btnDlImg.setOnClickListener { val img = imgUrl ?: return@setOnClickListener; if (img.startsWith("data:")) saveDataUrlToDownloads(img, "image/jpeg", "image_${System.currentTimeMillis() / 1000}.jpg") else startSystemDownload(img, null, "image/jpeg", URLUtil.guessFileName(img, null, "image/jpeg")); dialog.dismiss() }
        btnCopy.setOnClickListener { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Link", target)); Toast.makeText(this, "Copied!", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        btnShare.setOnClickListener { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, target) }, "Share via")); dialog.dismiss() }
        dialog.show()
    }

    private fun createNewTab(url: String) {
        val webView = WebView(this)
        webView.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        val settings = webView.settings
        settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.databaseEnabled = true; settings.mediaPlaybackRequiresUserGesture = false
        settings.loadWithOverviewMode = true; settings.useWideViewPort = true; settings.builtInZoomControls = true; settings.displayZoomControls = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE; settings.setSupportMultipleWindows(true); settings.javaScriptCanOpenWindowsAutomatically = true
        settings.allowFileAccess = false; settings.allowContentAccess = true
        @Suppress("DEPRECATION") settings.allowFileAccessFromFileURLs = false; @Suppress("DEPRECATION") settings.allowUniversalAccessFromFileURLs = false
        @Suppress("DEPRECATION") settings.setGeolocationEnabled(false); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) settings.safeBrowsingEnabled = true

        applyWebViewDarkAndDesktop(webView)
        CookieManager.getInstance().setAcceptCookie(true); CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.addJavascriptInterface(BlobBridge(), "AndroidBlobBridge"); webView.addJavascriptInterface(HomeBridge(), "AndroidHomeBridge")

        webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (webView == getCurrentWebView()) btnScrollTop.visibility = if (scrollY > 450) View.VISIBLE else View.GONE
        }
        webView.setOnLongClickListener {
            val res = webView.hitTestResult; val type = res.type; val extra = res.extra
            if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE || type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                val h = Handler(Looper.getMainLooper()) { msg ->
                    val linkU = msg.data.getString("url"); val imgU = msg.data.getString("src") ?: extra
                    val fl = linkU ?: if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) extra else null
                    val fi = if (type == WebView.HitTestResult.IMAGE_TYPE || type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) imgU else null
                    if (!fl.isNullOrEmpty() || !fi.isNullOrEmpty()) showLongPressDialog(fl, fi)
                    true
                }
                webView.requestFocusNodeHref(h.obtainMessage()); return@setOnLongClickListener true
            }
            false
        }
        webView.setDownloadListener { dlUrl, userAgent, contentDisposition, mimeType, _ ->
            val fileName = URLUtil.guessFileName(dlUrl, contentDisposition, mimeType)
            when {
                dlUrl.startsWith("blob:") -> {
                    val safeName = fileName.replace("'", ""); val safeMime = (mimeType ?: "application/octet-stream").replace("'", "")
                    webView.evaluateJavascript("(function(){fetch('$dlUrl').then(function(r){return r.blob();}).then(function(b){var rd=new FileReader();rd.onloadend=function(){AndroidBlobBridge.saveBase64File(rd.result,'$safeMime','$safeName');};rd.readAsDataURL(b);}).catch(function(){AndroidBlobBridge.onBlobError();});})();", null)
                }
                dlUrl.startsWith("data:") -> saveDataUrlToDownloads(dlUrl, mimeType ?: "application/octet-stream", fileName)
                dlUrl.startsWith("http://") || dlUrl.startsWith("https://") -> if (mimeType?.contains("pdf", true) == true || fileName.endsWith(".pdf", true)) openInlinePdf(dlUrl, userAgent, fileName) else startSystemDownload(dlUrl, userAgent, mimeType, fileName)
            }
        }
        webView.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            if (webView == getCurrentWebView()) tvFindCount.text = "${if (numberOfMatches > 0) activeMatchOrdinal + 1 else 0}/$numberOfMatches"
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (isAdBlockEnabled && isAdHost(request?.url)) { blockedAdsCount.incrementAndGet(); return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) }
                return super.shouldInterceptRequest(view, request)
            }
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url.toString()
                if (targetUrl.startsWith(HOME_URL)) { view?.let { loadHomePage(it) }; return true }
                if (targetUrl.lowercase().substringBefore("?").substringBefore("#").endsWith(".pdf")) { openInlinePdf(targetUrl, null, URLUtil.guessFileName(targetUrl, null, "application/pdf")); return true }
                if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) return false
                if (targetUrl.startsWith("intent://")) {
                    return try {
                        val intent = Intent.parseUri(targetUrl, Intent.URI_INTENT_SCHEME)
                        try { startActivity(intent) } catch (_: Exception) {
                            val fb = intent.getStringExtra("browser_fallback_url")
                            if (!fb.isNullOrEmpty()) view?.loadUrl(fb) else Toast.makeText(this@MainActivity, "No app found", Toast.LENGTH_SHORT).show()
                        }; true
                    } catch (_: Exception) { true }
                }
                return try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))); true }
                catch (_: Exception) { Toast.makeText(this@MainActivity, "App not found for this link", Toast.LENGTH_SHORT).show(); true }
            }
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { super.onPageStarted(view, url, favicon); if (view != null) loadingTabs.add(view); if (view == getCurrentWebView()) updateNavButtons() }
            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                super.onPageFinished(view, loadedUrl); if (view != null) loadingTabs.remove(view)
                if (!loadedUrl.isNullOrEmpty() && loadedUrl != "about:blank") {
                    CookieManager.getInstance().flush()
                    if (isDesktopMode && !loadedUrl.startsWith(HOME_URL)) view?.evaluateJavascript("(function(){var m=document.querySelector('meta[name=\"viewport\"]');if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}m.setAttribute('content','width=1280, initial-scale=0.35');})();", null)
                    if (view == getCurrentWebView()) {
                        if (!etUrl.hasFocus()) { suppressSuggestChange = true; etUrl.setText(getDisplayUrl(loadedUrl)); suppressSuggestChange = false }
                        updateNavButtons()
                    }
                    if (!loadedUrl.startsWith(HOME_URL)) {
                        view?.evaluateJavascript("document.contentType") { ct -> if (ct?.contains("pdf", true) == true) openInlinePdf(loadedUrl, null, URLUtil.guessFileName(loadedUrl, null, "application/pdf")) }
                        if (view?.tag != loadedUrl) { view?.tag = loadedUrl; saveHistoryAndCloud(extractGoogleQuery(loadedUrl) ?: (view?.title?.ifBlank { loadedUrl } ?: loadedUrl), loadedUrl) }
                    }
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) { if (view == getCurrentWebView()) { if (newProgress < 100) { progressBar.visibility = View.VISIBLE; progressBar.progress = newProgress } else progressBar.visibility = View.GONE } }
            override fun onShowFileChooser(webView: WebView?, callback: ValueCallback<Array<Uri>>?, fileChooserParams: FileChooserParams?): Boolean {
                filePathCallback?.onReceiveValue(null); filePathCallback = callback
                val wantsImage = resolveAcceptMime(fileChooserParams?.acceptTypes).any { it == "*/*" || it.startsWith("image/") }
                if (wantsImage && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { pendingChooserParams = fileChooserParams; cameraPermForChooser.launch(Manifest.permission.CAMERA) }
                else launchFileAndCameraChooser(fileChooserParams)
                return true
            }
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    if (!request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) { request.deny(); return@runOnUiThread }
                    AlertDialog.Builder(this@MainActivity).setTitle("Camera Permission").setMessage("Kya aap is website ko apna Live Camera use karne dena chahte hain?")
                        .setPositiveButton("Allow") { _, _ -> if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else { pendingWebPermissionRequest = request; cameraPermForWebRtc.launch(Manifest.permission.CAMERA) } }
                        .setNegativeButton("Deny") { _, _ -> request.deny() }.setOnCancelListener { request.deny() }.show()
                }
            }
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) { callback?.onCustomViewHidden(); return }
                customView = view; customViewCallback = callback; rootLayout.visibility = View.GONE; fullscreenContainer.addView(view); fullscreenContainer.visibility = View.VISIBLE
            }
            override fun onHideCustomView() { hideCustomVideoView() }
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                closePopupWebView()
                val pop = WebView(this@MainActivity); pop.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                val s = pop.settings; s.javaScriptEnabled = true; s.domStorageEnabled = true; s.databaseEnabled = true; s.useWideViewPort = true; s.loadWithOverviewMode = true; s.setSupportMultipleWindows(true); s.javaScriptCanOpenWindowsAutomatically = true; s.userAgentString = if (isDesktopMode) DESKTOP_UA else defaultMobileUa
                CookieManager.getInstance().setAcceptCookie(true); CookieManager.getInstance().setAcceptThirdPartyCookies(pop, true)
                pop.setDownloadListener { dlUrl, ua, cd, mime, _ -> val fn = URLUtil.guessFileName(dlUrl, cd, mime); closePopupWebView(); if (mime?.contains("pdf", true) == true || fn.endsWith(".pdf", true)) openInlinePdf(dlUrl, ua, fn) else if (dlUrl.startsWith("http")) startSystemDownload(dlUrl, ua, mime, fn) }
                pop.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                        val u = req?.url.toString(); if (u.lowercase().substringBefore("?").substringBefore("#").endsWith(".pdf")) { closePopupWebView(); openInlinePdf(u, null, URLUtil.guessFileName(u, null, "application/pdf")); return true }
                        if (u.startsWith("http://") || u.startsWith("https://")) return false
                        return try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))); true } catch (_: Exception) { true }
                    }
                    override fun onPageFinished(v: WebView?, u: String?) { super.onPageFinished(v, u); CookieManager.getInstance().flush(); if (!u.isNullOrEmpty()) v?.evaluateJavascript("document.contentType") { ct -> if (ct?.contains("pdf", true) == true) { closePopupWebView(); openInlinePdf(u, null, URLUtil.guessFileName(u, null, "application/pdf")) } } }
                }
                pop.webChromeClient = object : WebChromeClient() { override fun onCloseWindow(window: WebView?) { closePopupWebView() } }
                webContainer.addView(pop); popupWebView = pop; (resultMsg?.obj as? WebView.WebViewTransport)?.webView = pop; resultMsg?.sendToTarget(); return true
            }
        }
        webContainer.addView(webView); tabs.add(webView); switchToTab(tabs.size - 1)
        if (url.startsWith(HOME_URL)) loadHomePage(webView) else webView.loadUrl(toDesktopOrMobileUrl(url, isDesktopMode))
    }

    private fun switchToTab(index: Int) {
        closePopupWebView(); if (index !in tabs.indices) return; currentTabIndex = index
        for (i in tabs.indices) tabs[i].visibility = if (i == index) View.VISIBLE else View.GONE
        etUrl.clearFocus(); suppressSuggestChange = true; etUrl.setText(getDisplayUrl(tabs[index].url)); suppressSuggestChange = false
        tvTabCount.text = "${tabs.size}"; btnScrollTop.visibility = if (tabs[index].scrollY > 450) View.VISIBLE else View.GONE
        updateNavButtons()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val u = tabs[index].url ?: ""
        if (u.isNotEmpty() && !u.startsWith(HOME_URL) && u != "about:blank") {
            closedTabs.add(u); if (closedTabs.size > 15) closedTabs.removeAt(0)
        }
        if (tabs.size <= 1) { loadHomePage(tabs[0]); switchToTab(0); return }
        val wv = tabs.removeAt(index); loadingTabs.remove(wv); webContainer.removeView(wv); wv.destroy()
        switchToTab(if (index >= tabs.size) tabs.size - 1 else index)
    }

    private fun closePopupWebView() { val pop = popupWebView ?: return; webContainer.removeView(pop); pop.destroy(); popupWebView = null }
    private fun showNotesDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_notes)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        val root: LinearLayout = dialog.findViewById(R.id.notesDialogRoot); val tvH: TextView = dialog.findViewById(R.id.tvNotesHeader)
        val btnClose: ImageButton = dialog.findViewById(R.id.btnCloseNotes); val et: EditText = dialog.findViewById(R.id.etNotesInput); val btnSave: TextView = dialog.findViewById(R.id.btnSaveNotes)
        root.background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f); tvH.setTextColor(Color.parseColor(cTextPrimary()))
        btnClose.background = roundedBg(cPillMuted(), 16f); btnClose.setColorFilter(Color.parseColor(cTextSecondary()))
        et.background = roundedBg(cCard(), 16f, cCardStroke(), 1f); et.setTextColor(Color.parseColor(cTextPrimary())); et.setHintTextColor(Color.parseColor(cTextSecondary()))
        et.setText(dbHelper.getNote()); btnSave.background = gradientBg(accStart(), accEnd(), 14f); animateDialogEntry(root)
        btnSave.setOnClickListener { dbHelper.saveNote(et.text.toString()); Toast.makeText(this, "📝 Note Saved!", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        btnClose.setOnClickListener { dialog.dismiss() }; dialog.show()
    }

    private fun openDownloadedFile(dl: DownloadItem) {
        try {
            var targetUri: Uri? = if (dl.localUri.isNotEmpty()) Uri.parse(dl.localUri) else null
            if (targetUri == null && dl.dmId > 0L) targetUri = (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).getUriForDownloadedFile(dl.dmId)
            if (targetUri != null) startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply { setDataAndType(targetUri, dl.mimeType.ifBlank { "*/*" }); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Open with"))
            else startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (_: Exception) {
            try { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
            catch (_: Exception) { Toast.makeText(this, "File phone ke Downloads folder mein hai", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun showDownloadsDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_downloads)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), (resources.displayMetrics.heightPixels * 0.78).toInt())
        val root: LinearLayout = dialog.findViewById(R.id.dlDialogRoot); val tvHeader: TextView = dialog.findViewById(R.id.tvDlHeader)
        val btnClose: ImageButton = dialog.findViewById(R.id.btnCloseDl); val tvEmpty: TextView = dialog.findViewById(R.id.tvEmptyDl); val lvDownloads: ListView = dialog.findViewById(R.id.lvDownloads)
        root.background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f); tvHeader.setTextColor(Color.parseColor(cTextPrimary()))
        btnClose.background = roundedBg(cPillMuted(), 17f); btnClose.setColorFilter(Color.parseColor(cTextSecondary())); tvEmpty.setTextColor(Color.parseColor(cTextSecondary()))
        animateDialogEntry(root)
        val list = dbHelper.getAllDownloads().toMutableList()
        fun refreshEmpty() { tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE; lvDownloads.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE; tvHeader.text = "Downloads (${list.size})" }
        lvDownloads.adapter = object : BaseAdapter() {
            override fun getCount() = list.size; override fun getItem(p: Int) = list[p]; override fun getItemId(p: Int) = p.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_download, parent, false)
                val cardRoot: LinearLayout = view.findViewById(R.id.dlCardRoot); val tvAvatar: TextView = view.findViewById(R.id.tvDlAvatar)
                val tvName: TextView = view.findViewById(R.id.tvDlName); val tvMeta: TextView = view.findViewById(R.id.tvDlMeta)
                val btnOpen: TextView = view.findViewById(R.id.btnOpenDl); val btnDel: ImageButton = view.findViewById(R.id.btnDeleteDl)
                val dl = list[position]; val g = getAvatarGradient(dl.fileName)
                cardRoot.background = roundedBg(cCard(), 16f, cCardStroke(), 1f); tvAvatar.background = gradientBg(g.first, g.second, 18f)
                tvName.text = dl.fileName; tvName.setTextColor(Color.parseColor(cTextPrimary())); tvMeta.text = dl.time; tvMeta.setTextColor(Color.parseColor(cTextSecondary()))
                btnOpen.background = gradientBg(accStart(), accEnd(), 12f); btnDel.background = roundedBg(cPillMuted(), 15f); btnDel.setColorFilter(Color.parseColor(cTextSecondary()))
                view.setOnClickListener { openDownloadedFile(dl) }; btnOpen.setOnClickListener { openDownloadedFile(dl) }
                btnDel.setOnClickListener { dbHelper.removeDownload(dl.id); list.removeAt(position); notifyDataSetChanged(); refreshEmpty() }
                return view
            }
        }
        refreshEmpty(); btnClose.setOnClickListener { dialog.dismiss() }; dialog.show()
    }

    private fun savePageAsPdf() {
        val wv = getCurrentWebView() ?: return; val curUrl = wv.url ?: ""
        if (curUrl.isEmpty() || curUrl.startsWith(HOME_URL)) { Toast.makeText(this, "PDF save karne ke liye pehle koi page kholein", Toast.LENGTH_SHORT).show(); return }
        val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
        val title = (wv.title ?: "Tasadduque_Page").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val jobName = "${title}_${System.currentTimeMillis() / 1000}"
        pm.print(jobName, wv.createPrintDocumentAdapter(jobName), PrintAttributes.Builder().build())
    }

    private fun openReaderMode() {
        val wv = getCurrentWebView() ?: return; val curUrl = wv.url ?: ""
        if (curUrl.isEmpty() || curUrl.startsWith(HOME_URL)) { Toast.makeText(this, "Reader Mode ke liye pehle koi article kholein", Toast.LENGTH_SHORT).show(); return }
        val js = "(function(){var r=document.querySelector('article')||document.querySelector('main')||document.body;var b=r.querySelectorAll('h1,h2,h3,p,li');var o=[];for(var i=0;i<b.length;i++){var el=b[i];if(el.closest('nav,header,footer,aside'))continue;var t=(el.innerText||'').trim();if(t.length>20||el.tagName.indexOf('H')===0)o.push(t);}if(o.length===0)o.push((document.body.innerText||'').trim().slice(0,8000));return JSON.stringify({title:document.title||'',text:o.join('\\n\\n')});})();"
        wv.evaluateJavascript(js) { raw ->
            try {
                val jsonStr = JSONTokener(raw).nextValue() as? String ?: return@evaluateJavascript
                val obj = JSONObject(jsonStr)
                showReaderDialog(obj.optString("title", "Reader Mode").ifBlank { "Reader Mode" }, obj.optString("text", "").ifBlank { "Is page par readable text nahi mila." })
            } catch (_: Exception) { Toast.makeText(this, "Reader Mode is page par load nahi ho saka", Toast.LENGTH_SHORT).show() }
        }
    }

    private fun showReaderDialog(title: String, body: String) {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_reader)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.96).toInt(), (resources.displayMetrics.heightPixels * 0.90).toInt())
        val root: LinearLayout = dialog.findViewById(R.id.readerRoot); val tvBadge: TextView = dialog.findViewById(R.id.tvReaderBadge)
        val btnLight: TextView = dialog.findViewById(R.id.btnReaderLight); val btnSepia: TextView = dialog.findViewById(R.id.btnReaderSepia)
        val btnDark: TextView = dialog.findViewById(R.id.btnReaderDark); val btnFm: TextView = dialog.findViewById(R.id.btnReaderFontMinus)
        val btnFp: TextView = dialog.findViewById(R.id.btnReaderFontPlus); val btnClose: ImageButton = dialog.findViewById(R.id.btnReaderClose)
        val tvHeading: TextView = dialog.findViewById(R.id.tvReaderHeading); val tvBody: TextView = dialog.findViewById(R.id.tvReaderBody)
        tvHeading.text = title; tvBody.text = body; var rMode = if (isDarkMode) 2 else 1; var fSize = 16f
        fun applyReaderStyle() {
            val bgHex = when (rMode) { 0 -> "#FFFFFF"; 1 -> "#F4ECD8"; else -> "#0B0F19" }
            val fgHex = when (rMode) { 0 -> "#0F172A"; 1 -> "#3B2F2F"; else -> "#E2E8F0" }
            val btnBg = when (rMode) { 0 -> "#E2E8F0"; 1 -> "#E5D8B8"; else -> "#1E293B" }
            root.background = roundedBg(bgHex, 22f, cCardStroke(), 1f); tvBadge.setTextColor(Color.parseColor(fgHex))
            tvHeading.setTextColor(Color.parseColor(fgHex)); tvBody.setTextColor(Color.parseColor(fgHex)); tvBody.textSize = fSize
            btnLight.background = roundedBg("#FFFFFF", 15f, if (rMode == 0) accStart() else "#CBD5E1", if (rMode == 0) 2f else 1f)
            btnSepia.background = roundedBg("#F4ECD8", 15f, if (rMode == 1) accStart() else "#D6C5A1", if (rMode == 1) 2f else 1f)
            btnDark.background = roundedBg("#0F172A", 15f, if (rMode == 2) accStart() else "#334155", if (rMode == 2) 2f else 1f)
            btnFm.background = roundedBg(btnBg, 10f); btnFm.setTextColor(Color.parseColor(fgHex)); btnFp.background = roundedBg(btnBg, 10f); btnFp.setTextColor(Color.parseColor(fgHex))
            btnClose.background = roundedBg(btnBg, 16f); btnClose.setColorFilter(Color.parseColor(fgHex))
        }
        applyReaderStyle(); animateDialogEntry(root)
        btnLight.setOnClickListener { rMode = 0; applyReaderStyle() }; btnSepia.setOnClickListener { rMode = 1; applyReaderStyle() }; btnDark.setOnClickListener { rMode = 2; applyReaderStyle() }
        btnFm.setOnClickListener { fSize = (fSize - 2f).coerceAtLeast(13f); applyReaderStyle() }; btnFp.setOnClickListener { fSize = (fSize + 2f).coerceAtMost(26f); applyReaderStyle() }
        btnClose.setOnClickListener { dialog.dismiss() }; dialog.show()
    }

    private fun showTabsDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_tabs)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        val root: LinearLayout = dialog.findViewById(R.id.tabsDialogRoot); val tvHeader: TextView = dialog.findViewById(R.id.tvTabsHeader)
        val btnReopen: TextView = dialog.findViewById(R.id.btnDialogReopen); val btnNewTab: TextView = dialog.findViewById(R.id.btnDialogNewTab); val lvTabs: ListView = dialog.findViewById(R.id.lvTabs)
        root.background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f); tvHeader.setTextColor(Color.parseColor(cTextPrimary()))
        btnNewTab.background = gradientBg(accStart(), accEnd(), 20f); tvHeader.text = "Tabs (${tabs.size})"
        btnReopen.background = roundedBg(cPillMuted(), 18f); btnReopen.setTextColor(Color.parseColor(cTextPrimary()))
        btnReopen.visibility = if (closedTabs.isNotEmpty()) View.VISIBLE else View.GONE
        animateDialogEntry(root)
        lvTabs.adapter = object : BaseAdapter() {
            override fun getCount() = tabs.size; override fun getItem(p: Int) = tabs[p]; override fun getItemId(p: Int) = p.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_tab, parent, false)
                val cardRoot: LinearLayout = view.findViewById(R.id.tabCardRoot); val tvAvatar: TextView = view.findViewById(R.id.tvTabAvatar)
                val tvTitle: TextView = view.findViewById(R.id.tvTabTitle); val tvUrl: TextView = view.findViewById(R.id.tvTabUrl)
                val tvBadge: TextView = view.findViewById(R.id.tvActiveBadge); val btnClose: ImageButton = view.findViewById(R.id.btnCloseTab)
                val wv = tabs[position]; val rawUrl = wv.url ?: HOME_URL; val isHome = rawUrl.startsWith(HOME_URL)
                val titleText = if (isHome) "Tasadduque's Browser" else (extractGoogleQuery(rawUrl) ?: wv.title?.ifBlank { getDisplayUrl(rawUrl) } ?: "New Tab")
                val domainText = if (isHome) "Home Page" else getDisplayUrl(rawUrl).ifBlank { rawUrl }; val g = getAvatarGradient(domainText)
                tvTitle.text = titleText; tvUrl.text = domainText; tvAvatar.text = titleText.firstOrNull()?.uppercaseChar()?.toString() ?: "T"; tvAvatar.background = gradientBg(g.first, g.second, 19f)
                val isActive = position == currentTabIndex
                cardRoot.background = if (isActive) roundedBg(if (isDarkMode) "#1E2642" else "#EEF2FF", 16f, accStart(), 2f) else roundedBg(cCard(), 16f, cCardStroke(), 1f)
                tvTitle.setTextColor(Color.parseColor(cTextPrimary())); tvUrl.setTextColor(Color.parseColor(cTextSecondary()))
                tvBadge.visibility = if (isActive) View.VISIBLE else View.GONE; tvBadge.background = gradientBg(accStart(), accEnd(), 10f); tvBadge.setTextColor(Color.WHITE)
                btnClose.background = roundedBg(cPillMuted(), 16f); btnClose.setColorFilter(Color.parseColor(cTextSecondary()))
                view.setOnClickListener { switchToTab(position); dialog.dismiss() }
                btnClose.setOnClickListener { closeTab(position); tvHeader.text = "Tabs (${tabs.size})"; btnReopen.visibility = if (closedTabs.isNotEmpty()) View.VISIBLE else View.GONE; notifyDataSetChanged() }
                return view
            }
        }
        btnReopen.setOnClickListener { if (closedTabs.isNotEmpty()) { createNewTab(closedTabs.removeAt(closedTabs.lastIndex)); dialog.dismiss() } }
        btnNewTab.setOnClickListener { createNewTab(HOME_URL); dialog.dismiss() }; dialog.show()
    }

    private fun showBookmarksDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_bookmarks)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), (resources.displayMetrics.heightPixels * 0.78).toInt())
        val root: LinearLayout = dialog.findViewById(R.id.bmDialogRoot); val tvHeader: TextView = dialog.findViewById(R.id.tvBmHeader)
        val btnClose: ImageButton = dialog.findViewById(R.id.btnCloseBm); val tvEmpty: TextView = dialog.findViewById(R.id.tvEmptyBm); val lvBookmarks: ListView = dialog.findViewById(R.id.lvBookmarks)
        root.background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f); tvHeader.setTextColor(Color.parseColor(cTextPrimary()))
        btnClose.background = roundedBg(cPillMuted(), 17f); btnClose.setColorFilter(Color.parseColor(cTextSecondary())); tvEmpty.setTextColor(Color.parseColor(cTextSecondary())); animateDialogEntry(root)
        val list = dbHelper.getAllBookmarks().toMutableList()
        fun refreshEmpty() { tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE; lvBookmarks.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE; tvHeader.text = "Saved Bookmarks (${list.size})" }
        lvBookmarks.adapter = object : BaseAdapter() {
            override fun getCount() = list.size; override fun getItem(p: Int) = list[p]; override fun getItemId(p: Int) = p.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_bookmark, parent, false)
                val cardRoot: LinearLayout = view.findViewById(R.id.bmCardRoot); val tvAvatar: TextView = view.findViewById(R.id.tvBmAvatar)
                val tvTitle: TextView = view.findViewById(R.id.tvBmTitle); val tvUrl: TextView = view.findViewById(R.id.tvBmUrl); val btnDel: ImageButton = view.findViewById(R.id.btnDeleteBm)
                val bm = list[position]; val g = getAvatarGradient(bm.url)
                cardRoot.background = roundedBg(cCard(), 16f, cCardStroke(), 1f); tvAvatar.text = bm.title.firstOrNull()?.uppercaseChar()?.toString() ?: "B"; tvAvatar.background = gradientBg(g.first, g.second, 18f)
                tvTitle.text = bm.title; tvTitle.setTextColor(Color.parseColor(cTextPrimary())); tvUrl.text = bm.url; tvUrl.setTextColor(Color.parseColor(accStart()))
                btnDel.background = roundedBg(cPillMuted(), 16f); btnDel.setColorFilter(Color.parseColor(cTextSecondary()))
                view.setOnClickListener { getCurrentWebView()?.loadUrl(bm.url); dialog.dismiss() }
                btnDel.setOnClickListener { dbHelper.removeBookmark(bm.url); auth.currentUser?.uid?.let { uid -> firestore.collection("users").document(uid).collection("bookmarks").whereEqualTo("url", bm.url).get().addOnSuccessListener { s -> for (d in s.documents) d.reference.delete() } }; list.removeAt(position); notifyDataSetChanged(); refreshEmpty(); for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv) }
                return view
            }
        }
        refreshEmpty(); btnClose.setOnClickListener { dialog.dismiss() }; dialog.show()
    }

    private fun showHistoryDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_history)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), (resources.displayMetrics.heightPixels * 0.84).toInt())
        val root: LinearLayout = dialog.findViewById(R.id.historyDialogRoot); val tvTitle: TextView = dialog.findViewById(R.id.tvHistoryTitle)
        val tvSub: TextView = dialog.findViewById(R.id.tvHistorySubtitle); val btnClose: ImageButton = dialog.findViewById(R.id.btnCloseHistory)
        val etSearch: EditText = dialog.findViewById(R.id.etHistorySearch); val tvEmpty: TextView = dialog.findViewById(R.id.tvEmptyHistory); val lvHistory: ListView = dialog.findViewById(R.id.lvHistory)
        root.background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f); tvTitle.setTextColor(Color.parseColor(cTextPrimary())); tvSub.setTextColor(Color.parseColor(cTextSecondary()))
        btnClose.background = roundedBg(cPillMuted(), 17f); btnClose.setColorFilter(Color.parseColor(cTextSecondary()))
        etSearch.background = roundedBg(cCard(), 14f, cCardStroke(), 1f); etSearch.setTextColor(Color.parseColor(cTextPrimary())); etSearch.setHintTextColor(Color.parseColor(cTextSecondary()))
        tvEmpty.setTextColor(Color.parseColor(cTextSecondary())); animateDialogEntry(root)
        val emailLabel = auth.currentUser?.email ?: "Local"; tvSub.text = "Syncing with $emailLabel..."
        var allHistory = dbHelper.getAllHistory(); val filteredHistory = allHistory.toMutableList()
        fun refreshEmptyState() { tvEmpty.visibility = if (filteredHistory.isEmpty()) View.VISIBLE else View.GONE; lvHistory.visibility = if (filteredHistory.isEmpty()) View.GONE else View.VISIBLE }
        val adapter = object : BaseAdapter() {
            override fun getCount() = filteredHistory.size; override fun getItem(p: Int) = filteredHistory[p]; override fun getItemId(p: Int) = p.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_history, parent, false)
                val cardRoot: LinearLayout = view.findViewById(R.id.histCardRoot); val tvAvatar: TextView = view.findViewById(R.id.tvHistAvatar)
                val tvItemTitle: TextView = view.findViewById(R.id.tvHistTitle); val tvUrl: TextView = view.findViewById(R.id.tvHistUrl); val tvTime: TextView = view.findViewById(R.id.tvHistTime)
                val btnOpen: TextView = view.findViewById(R.id.btnOpenHist); val btnOpenNewTab: TextView = view.findViewById(R.id.btnOpenHistNewTab)
                val item = filteredHistory[position]; val titleText = item.title.ifBlank { getDisplayUrl(item.url).ifBlank { item.url } }; val domain = getDisplayUrl(item.url).ifBlank { item.url }; val g = getAvatarGradient(domain)
                cardRoot.background = roundedBg(cCard(), 16f, cCardStroke(), 1f); tvAvatar.text = titleText.firstOrNull()?.uppercaseChar()?.toString() ?: "W"; tvAvatar.background = gradientBg(g.first, g.second, 18f)
                tvItemTitle.text = titleText; tvItemTitle.setTextColor(Color.parseColor(cTextPrimary())); tvUrl.text = item.url; tvUrl.setTextColor(Color.parseColor(accStart()))
                tvTime.text = item.time; tvTime.setTextColor(Color.parseColor(cTextSecondary()))
                btnOpenNewTab.background = roundedBg(cPillMuted(), 14f); btnOpenNewTab.setTextColor(Color.parseColor(cTextPrimary())); btnOpen.background = gradientBg(accStart(), accEnd(), 14f)
                val openInCurrent: (View) -> Unit = { getCurrentWebView()?.loadUrl(item.url); dialog.dismiss() }
                view.setOnClickListener(openInCurrent); btnOpen.setOnClickListener(openInCurrent); btnOpenNewTab.setOnClickListener { createNewTab(item.url); dialog.dismiss() }
                return view
            }
        }
        lvHistory.adapter = adapter; refreshEmptyState()
        fun applyFilter(q: String) { filteredHistory.clear(); if (q.isEmpty()) filteredHistory.addAll(allHistory) else filteredHistory.addAll(allHistory.filter { it.title.contains(q, true) || it.url.contains(q, true) }); adapter.notifyDataSetChanged(); refreshEmptyState() }
        etSearch.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}; override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { applyFilter(s?.toString()?.trim() ?: "") }; override fun afterTextChanged(s: Editable?) {} })
        syncFromCloud { if (dialog.isShowing) { allHistory = dbHelper.getAllHistory(); applyFilter(etSearch.text?.toString()?.trim() ?: ""); tvSub.text = "Synced: $emailLabel • Cannot delete" } }
        btnClose.setOnClickListener { dialog.dismiss() }; dialog.show()
    }

    private fun showQuickMenuDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_menu)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        val root: LinearLayout = dialog.findViewById(R.id.menuDialogRoot); val tvTitle: TextView = dialog.findViewById(R.id.tvMenuTitle); val btnCheckUpdate: TextView = dialog.findViewById(R.id.btnMenuCheckUpdate)
        val llAccountCard: LinearLayout = dialog.findViewById(R.id.llMenuAccountCard); val tvAccountEmail: TextView = dialog.findViewById(R.id.tvMenuAccountEmail)
        val btnSync: TextView = dialog.findViewById(R.id.btnMenuSync); val btnSwitchAccount: TextView = dialog.findViewById(R.id.btnMenuSwitchAccount)
        val btnTileHome: LinearLayout = dialog.findViewById(R.id.btnTileHome); val tvTileHome: TextView = dialog.findViewById(R.id.tvTileHome)
        val btnTileBookmark: LinearLayout = dialog.findViewById(R.id.btnTileBookmark); val tvTileBookmarkIcon: TextView = dialog.findViewById(R.id.tvTileBookmarkIcon); val tvTileBookmark: TextView = dialog.findViewById(R.id.tvTileBookmark)
        val btnTileCopy: LinearLayout = dialog.findViewById(R.id.btnTileCopy); val tvTileCopy: TextView = dialog.findViewById(R.id.tvTileCopy)
        val btnTileShare: LinearLayout = dialog.findViewById(R.id.btnTileShare); val tvTileShare: TextView = dialog.findViewById(R.id.tvTileShare)
        val llAccentRow: LinearLayout = dialog.findViewById(R.id.llAccentRow); val tvAccentLabel: TextView = dialog.findViewById(R.id.tvAccentLabel)
        val dots = listOf<View>(dialog.findViewById(R.id.dotAccent0), dialog.findViewById(R.id.dotAccent1), dialog.findViewById(R.id.dotAccent2), dialog.findViewById(R.id.dotAccent3), dialog.findViewById(R.id.dotAccent4))
        val btnDownloads: LinearLayout = dialog.findViewById(R.id.btnMenuDownloads); val tvDownloadsLabel: TextView = dialog.findViewById(R.id.tvMenuDownloadsLabel); val tvDownloadsCount: TextView = dialog.findViewById(R.id.tvMenuDownloadsCount)
        val btnBookmarksList: LinearLayout = dialog.findViewById(R.id.btnMenuBookmarksList); val tvBookmarksLabel: TextView = dialog.findViewById(R.id.tvMenuBookmarksLabel); val tvBookmarksCount: TextView = dialog.findViewById(R.id.tvMenuBookmarksCount)
        val btnReader: LinearLayout = dialog.findViewById(R.id.btnMenuReader); val tvReaderLabel: TextView = dialog.findViewById(R.id.tvMenuReaderLabel)
        val btnPdf: LinearLayout = dialog.findViewById(R.id.btnMenuPdf); val tvPdfLabel: TextView = dialog.findViewById(R.id.tvMenuPdfLabel)
        val btnFind: LinearLayout = dialog.findViewById(R.id.btnMenuFind); val tvFindLabel: TextView = dialog.findViewById(R.id.tvMenuFindLabel)
        val btnNotes: LinearLayout = dialog.findViewById(R.id.btnMenuNotes); val tvNotesLabel: TextView = dialog.findViewById(R.id.tvMenuNotesLabel)
        val btnClearCache: LinearLayout = dialog.findViewById(R.id.btnMenuClearCache); val tvClearCacheLabel: TextView = dialog.findViewById(R.id.tvMenuClearCacheLabel)
        val btnEngine: LinearLayout = dialog.findViewById(R.id.btnMenuSearchEngine); val tvEngineLabel: TextView = dialog.findViewById(R.id.tvMenuEngineLabel); val tvEngineValue: TextView = dialog.findViewById(R.id.tvMenuEngineValue)
        val btnAdBlock: LinearLayout = dialog.findViewById(R.id.btnMenuAdBlock); val tvAdBlockLabel: TextView = dialog.findViewById(R.id.tvMenuAdBlockLabel); val tvAdBlockBadge: TextView = dialog.findViewById(R.id.tvMenuAdBlockBadge)
        val btnTheme: LinearLayout = dialog.findViewById(R.id.btnMenuTheme); val tvThemeIcon: TextView = dialog.findViewById(R.id.tvMenuThemeIcon); val tvThemeLabel: TextView = dialog.findViewById(R.id.tvMenuThemeLabel); val tvThemeBadge: TextView = dialog.findViewById(R.id.tvMenuThemeBadge)
        val btnDesktop: LinearLayout = dialog.findViewById(R.id.btnMenuDesktop); val tvDesktopLabel: TextView = dialog.findViewById(R.id.tvMenuDesktopLabel); val tvDesktopBadge: TextView = dialog.findViewById(R.id.tvMenuDesktopBadge)
        val llZoomRow: LinearLayout = dialog.findViewById(R.id.llMenuZoomRow); val tvZoomLabel: TextView = dialog.findViewById(R.id.tvMenuZoomLabel)
        val btnZoomMinus: TextView = dialog.findViewById(R.id.btnZoomMinus); val tvZoomValue: TextView = dialog.findViewById(R.id.tvZoomValue); val btnZoomPlus: TextView = dialog.findViewById(R.id.btnZoomPlus)
        animateDialogEntry(root)

        fun styleMenu() {
            root.background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f); tvTitle.setTextColor(Color.parseColor(cTextPrimary()))
            tvTitle.text = "Controls (v" + (packageManager.getPackageInfo(packageName, 0).versionName ?: "5.0") + ")"
            val rowBg = { roundedBg(cCard(), 14f, cCardStroke(), 1f) }
            llAccountCard.background = rowBg(); btnTileHome.background = rowBg(); btnTileBookmark.background = rowBg(); btnTileCopy.background = rowBg(); btnTileShare.background = rowBg()
            llAccentRow.background = rowBg(); btnDownloads.background = rowBg(); btnBookmarksList.background = rowBg(); btnReader.background = rowBg(); btnPdf.background = rowBg(); btnFind.background = rowBg()
            btnNotes.background = rowBg(); btnClearCache.background = rowBg(); btnEngine.background = rowBg(); btnAdBlock.background = rowBg(); btnTheme.background = rowBg(); btnDesktop.background = rowBg(); llZoomRow.background = rowBg()
            val tc = Color.parseColor(cTextPrimary())
            btnCheckUpdate.background = roundedBg(cPillMuted(), 12f); btnCheckUpdate.setTextColor(tc)
            tvAccountEmail.setTextColor(tc); tvAccountEmail.text = "👤 ${auth.currentUser?.email ?: "Guest (Local Mode)"}"
            btnSync.background = gradientBg(accStart(), accEnd(), 12f); btnSwitchAccount.background = roundedBg(cPillMuted(), 12f); btnSwitchAccount.setTextColor(tc)
            btnSwitchAccount.text = if (auth.currentUser == null) "Sign In" else "Switch"
            val curUrl = getCurrentWebView()?.url ?: ""
            val savedBm = curUrl.isNotEmpty() && !curUrl.startsWith(HOME_URL) && dbHelper.isBookmarked(curUrl)
            tvTileBookmarkIcon.text = if (savedBm) "🌟" else "⭐"; tvTileBookmark.text = if (savedBm) "Saved" else "Save"
            tvTileHome.setTextColor(tc); tvTileBookmark.setTextColor(tc); tvTileCopy.setTextColor(tc); tvTileShare.setTextColor(tc); tvAccentLabel.setTextColor(tc)
            for (i in dots.indices) dots[i].background = gradientBg(ACCENTS[i].startHex, ACCENTS[i].endHex, 12f, if (i == accentIdx) cTextPrimary() else null, if (i == accentIdx) 2.5f else 0f)
            tvDownloadsLabel.setTextColor(tc); tvDownloadsCount.text = "${dbHelper.getAllDownloads().size}"; tvDownloadsCount.background = roundedBg(cPillMuted(), 10f); tvDownloadsCount.setTextColor(tc)
            tvBookmarksLabel.setTextColor(tc); tvBookmarksCount.text = "${dbHelper.getAllBookmarks().size}"; tvBookmarksCount.background = roundedBg(cPillMuted(), 10f); tvBookmarksCount.setTextColor(tc)
            tvReaderLabel.setTextColor(tc); tvPdfLabel.setTextColor(tc); tvFindLabel.setTextColor(tc); tvNotesLabel.setTextColor(tc); tvClearCacheLabel.setTextColor(tc)
            tvEngineLabel.setTextColor(tc); tvEngineValue.text = ENGINES[engineIdx].name; tvEngineValue.background = gradientBg(accStart(), accEnd(), 12f)
            tvAdBlockLabel.setTextColor(tc); tvAdBlockLabel.text = "Ad Blocker (${blockedAdsCount.get()} blocked)"
            tvAdBlockBadge.text = if (isAdBlockEnabled) "ON" else "OFF"; tvAdBlockBadge.background = roundedBg(if (isAdBlockEnabled) "#10B981" else cPillMuted(), 12f); tvAdBlockBadge.setTextColor(if (isAdBlockEnabled) Color.WHITE else tc)
            tvThemeLabel.setTextColor(tc); tvDesktopLabel.setTextColor(tc); tvZoomLabel.setTextColor(tc); tvZoomValue.setTextColor(tc)
            btnZoomMinus.background = roundedBg(cPillMuted(), 10f); btnZoomMinus.setTextColor(tc); btnZoomPlus.background = roundedBg(cPillMuted(), 10f); btnZoomPlus.setTextColor(tc); tvZoomValue.text = "$textZoomPercent%"
            tvThemeIcon.text = if (isDarkMode) "🌙" else "☀️"; tvThemeBadge.text = if (isDarkMode) "ON" else "OFF"
            tvThemeBadge.background = if (isDarkMode) gradientBg(accStart(), accEnd(), 12f) else roundedBg(cPillMuted(), 12f); tvThemeBadge.setTextColor(if (isDarkMode) Color.WHITE else tc)
            tvDesktopBadge.text = if (isDesktopMode) "ON" else "OFF"; tvDesktopBadge.background = if (isDesktopMode) gradientBg(accStart(), accEnd(), 12f) else roundedBg(cPillMuted(), 12f); tvDesktopBadge.setTextColor(if (isDesktopMode) Color.WHITE else tc)
        }
        styleMenu()
        for (i in dots.indices) dots[i].setOnClickListener { accentIdx = i; getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("accent_idx", i).apply(); applyTheme(); styleMenu(); Toast.makeText(this, "Theme: ${ACCENTS[i].name}", Toast.LENGTH_SHORT).show() }
        btnCheckUpdate.setOnClickListener { Toast.makeText(this, "Checking for updates...", Toast.LENGTH_SHORT).show(); checkForAppUpdate(true) }
        btnSync.setOnClickListener { Toast.makeText(this, "Syncing cloud...", Toast.LENGTH_SHORT).show(); syncFromCloud { Toast.makeText(this, "Synced!", Toast.LENGTH_SHORT).show(); if (dialog.isShowing) styleMenu() } }
        btnSwitchAccount.setOnClickListener { auth.signOut(); dialog.dismiss(); showAuthDialog() }
        btnTileHome.setOnClickListener { getCurrentWebView()?.let { loadHomePage(it) }; dialog.dismiss() }
        btnTileBookmark.setOnClickListener { toggleBookmarkForCurrentPage(); for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv); styleMenu() }
        btnDownloads.setOnClickListener { dialog.dismiss(); showDownloadsDialog() }
        btnBookmarksList.setOnClickListener { dialog.dismiss(); showBookmarksDialog() }
        btnReader.setOnClickListener { dialog.dismiss(); openReaderMode() }
        btnPdf.setOnClickListener { dialog.dismiss(); savePageAsPdf() }
        btnNotes.setOnClickListener { dialog.dismiss(); showNotesDialog() }
        btnClearCache.setOnClickListener { getCurrentWebView()?.clearCache(true); Toast.makeText(this, "🧹 Cache cleared (History safe!)", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        btnEngine.setOnClickListener { engineIdx = (engineIdx + 1) % ENGINES.size; getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("engine_idx", engineIdx).apply(); styleMenu(); Toast.makeText(this, "Search Engine: ${ENGINES[engineIdx].name}", Toast.LENGTH_SHORT).show() }
        btnAdBlock.setOnClickListener { isAdBlockEnabled = !isAdBlockEnabled; getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("ad_block", isAdBlockEnabled).apply(); applyTheme(); styleMenu(); getCurrentWebView()?.let { if (it.url?.startsWith(HOME_URL) == false) it.reload() }; Toast.makeText(this, if (isAdBlockEnabled) "🚫 Ad Blocker ON" else "Ad Blocker OFF", Toast.LENGTH_SHORT).show() }
        btnTileCopy.setOnClickListener { val u = getCurrentWebView()?.url ?: ""; if (u.isNotEmpty() && !u.startsWith(HOME_URL)) { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("URL", u)); Toast.makeText(this, "Link copied!", Toast.LENGTH_SHORT).show() } else Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        btnTileShare.setOnClickListener { val u = getCurrentWebView()?.url ?: ""; if (u.isNotEmpty() && !u.startsWith(HOME_URL)) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, u) }, "Share link via")) else Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        btnTheme.setOnClickListener { isDarkMode = !isDarkMode; getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("dark_mode_v2", isDarkMode).apply(); dialog.dismiss(); AppCompatDelegate.setDefaultNightMode(if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO); Toast.makeText(this, if (isDarkMode) "🌙 Dark Mode ON" else "☀️ Light Mode ON", Toast.LENGTH_SHORT).show() }
        btnDesktop.setOnClickListener { isDesktopMode = !isDesktopMode; for (wv in tabs) applyWebViewDarkAndDesktop(wv); val cur = getCurrentWebView(); val cu = cur?.url ?: ""; if (cur != null && cu.isNotEmpty() && !cu.startsWith(HOME_URL)) { val tg = toDesktopOrMobileUrl(cu, isDesktopMode); if (tg != cu) cur.loadUrl(tg) else cur.reload() }; Toast.makeText(this, if (isDesktopMode) "💻 Desktop Site ON" else "📱 Mobile Site ON", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        btnFind.setOnClickListener { dialog.dismiss(); llFindBar.visibility = View.VISIBLE; etFindQuery.requestFocus(); (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(etFindQuery, InputMethodManager.SHOW_IMPLICIT) }
        fun updateZoom(d: Int) { textZoomPercent = (textZoomPercent + d).coerceIn(70, 160); getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("text_zoom", textZoomPercent).apply(); for (wv in tabs) wv.settings.textZoom = textZoomPercent; tvZoomValue.text = "$textZoomPercent%" }
        btnZoomMinus.setOnClickListener { updateZoom(-10) }; btnZoomPlus.setOnClickListener { updateZoom(10) }
        dialog.show()
    }

    private fun showAuthDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE); dialog.setContentView(R.layout.dialog_auth)
        dialog.setCancelable(false); dialog.setCanceledOnTouchOutside(false); dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.setOnKeyListener { _, kc, ev -> if (kc == KeyEvent.KEYCODE_BACK && ev.action == KeyEvent.ACTION_UP) { finish(); true } else false }
        val root: LinearLayout = dialog.findViewById(R.id.authDialogRoot); val tvOrb: TextView = dialog.findViewById(R.id.tvAuthOrb)
        val tvTitle: TextView = dialog.findViewById(R.id.tvAuthTitle); val tvSub: TextView = dialog.findViewById(R.id.tvAuthSubtitle)
        val llTabs: LinearLayout = dialog.findViewById(R.id.llAuthTabs); val tabSignIn: TextView = dialog.findViewById(R.id.tabAuthSignIn); val tabSignUp: TextView = dialog.findViewById(R.id.tabAuthSignUp)
        val llEmailBox: LinearLayout = dialog.findViewById(R.id.llEmailBox); val etEmail: EditText = dialog.findViewById(R.id.etAuthEmail)
        val llPassBox: LinearLayout = dialog.findViewById(R.id.llPassBox); val etPassword: EditText = dialog.findViewById(R.id.etAuthPassword); val btnTogglePass: ImageButton = dialog.findViewById(R.id.btnTogglePass)
        val llConfirmBox: LinearLayout = dialog.findViewById(R.id.llConfirmPassBox); val etConfirm: EditText = dialog.findViewById(R.id.etAuthConfirmPassword); val btnToggleConfirm: ImageButton = dialog.findViewById(R.id.btnToggleConfirmPass)
        val tvError: TextView = dialog.findViewById(R.id.tvAuthError); val pbAuth: ProgressBar = dialog.findViewById(R.id.pbAuth)
        val btnSubmit: TextView = dialog.findViewById(R.id.btnAuthSubmit); val tvForgot: TextView = dialog.findViewById(R.id.tvAuthForgot); val btnGuest: TextView = dialog.findViewById(R.id.btnAuthGuest)
        var isSignUp = false; var showPass = false; var showConfirm = false
        root.background = roundedBg(cBgMain(), 26f, cCardStroke(), 1.2f); tvOrb.background = gradientBg(accStart(), accEnd(), 18f)
        tvTitle.setTextColor(Color.parseColor(cTextPrimary())); tvSub.setTextColor(Color.parseColor(cTextSecondary())); llTabs.background = roundedBg(cPillMuted(), 16f)
        llEmailBox.background = roundedBg(cCard(), 14f, cCardStroke(), 1f); llPassBox.background = roundedBg(cCard(), 14f, cCardStroke(), 1f); llConfirmBox.background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
        etEmail.setTextColor(Color.parseColor(cTextPrimary())); etEmail.setHintTextColor(Color.parseColor(cTextSecondary()))
        etPassword.setTextColor(Color.parseColor(cTextPrimary())); etPassword.setHintTextColor(Color.parseColor(cTextSecondary()))
        etConfirm.setTextColor(Color.parseColor(cTextPrimary())); etConfirm.setHintTextColor(Color.parseColor(cTextSecondary()))
        btnTogglePass.setColorFilter(Color.parseColor(cTextSecondary())); btnToggleConfirm.setColorFilter(Color.parseColor(cTextSecondary()))
        btnSubmit.background = gradientBg(accStart(), accEnd(), 15f); tvForgot.setTextColor(Color.parseColor(accStart())); btnGuest.setTextColor(Color.parseColor(cTextSecondary())); animateDialogEntry(root)
        fun updateMode() {
            tvError.visibility = View.GONE
            if (isSignUp) { tabSignUp.background = gradientBg(accStart(), accEnd(), 13f); tabSignUp.setTextColor(Color.WHITE); tabSignIn.background = null; tabSignIn.setTextColor(Color.parseColor(cTextSecondary())); llConfirmBox.visibility = View.VISIBLE; tvForgot.visibility = View.GONE; tvSub.text = "Naya account banayein aur apni history cloud par safe rakhein"; btnSubmit.text = "Create Account  →" }
            else { tabSignIn.background = gradientBg(accStart(), accEnd(), 13f); tabSignIn.setTextColor(Color.WHITE); tabSignUp.background = null; tabSignUp.setTextColor(Color.parseColor(cTextSecondary())); llConfirmBox.visibility = View.GONE; tvForgot.visibility = View.VISIBLE; tvSub.text = "Welcome back! Sign in to sync history & bookmarks"; btnSubmit.text = "Sign In  →" }
        }
        updateMode(); tabSignIn.setOnClickListener { isSignUp = false; updateMode() }; tabSignUp.setOnClickListener { isSignUp = true; updateMode() }
        fun toggleVis(et: EditText, btn: ImageButton, sh: Boolean) { val s = et.selectionEnd; et.transformationMethod = if (sh) HideReturnsTransformationMethod.getInstance() else PasswordTransformationMethod.getInstance(); if (s >= 0) et.setSelection(s); btn.setImageResource(if (sh) R.drawable.ic_eye_off else R.drawable.ic_eye); btn.setColorFilter(Color.parseColor(if (sh) accStart() else cTextSecondary())) }
        btnTogglePass.setOnClickListener { showPass = !showPass; toggleVis(etPassword, btnTogglePass, showPass) }
        btnToggleConfirm.setOnClickListener { showConfirm = !showConfirm; toggleVis(etConfirm, btnToggleConfirm, showConfirm) }
        fun setBusy(b: Boolean) { pbAuth.visibility = if (b) View.VISIBLE else View.GONE; btnSubmit.isEnabled = !b }
        fun onAuthSuccess(uid: String) { val p = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE); val lu = p.getString("last_uid", "") ?: ""; if (lu.isNotEmpty() && lu != uid) dbHelper.clearLocalCache(); p.edit().putString("last_uid", uid).putBoolean("guest_mode", false).apply(); syncFromCloud { setBusy(false); dialog.dismiss(); Toast.makeText(this, "Synced with ${auth.currentUser?.email}", Toast.LENGTH_SHORT).show() } }
        btnSubmit.setOnClickListener {
            val em = etEmail.text.toString().trim(); val pw = etPassword.text.toString()
            if (!Patterns.EMAIL_ADDRESS.matcher(em).matches()) { tvError.text = "Sahi email address likhein"; tvError.visibility = View.VISIBLE; return@setOnClickListener }
            if (pw.length < 6) { tvError.text = "Password kam se kam 6 characters ka hona chahiye"; tvError.visibility = View.VISIBLE; return@setOnClickListener }
            if (isSignUp && pw != etConfirm.text.toString()) { tvError.text = "Dono passwords same nahi hain!"; tvError.visibility = View.VISIBLE; return@setOnClickListener }
            tvError.visibility = View.GONE; setBusy(true)
            (if (isSignUp) auth.createUserWithEmailAndPassword(em, pw) else auth.signInWithEmailAndPassword(em, pw)).addOnSuccessListener { onAuthSuccess(it.user?.uid ?: "") }.addOnFailureListener { setBusy(false); tvError.text = it.localizedMessage ?: "Auth failed"; tvError.visibility = View.VISIBLE }
        }
        btnGuest.setOnClickListener { getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("guest_mode", true).apply(); dialog.dismiss(); Toast.makeText(this, "Guest Local Mode ON", Toast.LENGTH_SHORT).show() }
        tvForgot.setOnClickListener { val em = etEmail.text.toString().trim(); if (em.isEmpty()) { tvError.text = "Pehle apna email upar likhein"; tvError.visibility = View.VISIBLE; return@setOnClickListener }; auth.sendPasswordResetEmail(em).addOnSuccessListener { Toast.makeText(this, "Reset link sent to $em", Toast.LENGTH_LONG).show() }.addOnFailureListener { tvError.text = it.localizedMessage ?: "Reset failed"; tvError.visibility = View.VISIBLE } }
        dialog.show()
    }

    private fun isNewerVersion(remote: String, current: String): Boolean {
        val rp = remote.trimStart('v', 'V').split(".").map { it.toIntOrNull() ?: 0 }; val cp = current.trimStart('v', 'V').split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(rp.size, cp.size)) { val r = rp.getOrElse(i) { 0 }; val c = cp.getOrElse(i) { 0 }; if (r > c) return true; if (r < c) return false }
        return false
    }

    private fun checkForAppUpdate(manual: Boolean = false) {
        Thread {
            try {
                var tag = ""
                val conn = URL("https://github.com/Tasadduque2004/MyBrowser-/releases/latest").openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false; conn.requestMethod = "HEAD"; conn.connectTimeout = 5000; conn.readTimeout = 5000; conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                val loc = conn.getHeaderField("Location") ?: ""; conn.disconnect()
                if (loc.contains("/tag/")) tag = loc.substringAfterLast("/tag/").trim()
                val curVer = packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
                if (tag.isNotEmpty() && isNewerVersion(tag, curVer)) {
                    val dlUrl = "https://tasadduque2004.github.io/MyBrowser-/Tasadduques-Browser.apk"
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) AlertDialog.Builder(this@MainActivity).setTitle("🚀 Naya Update Available ($tag)")
                            .setMessage("Tasadduque's Browser ka naya version ($tag) aa gaya hai (aapke paas v$curVer hai). Kya aap update download karna chahte hain?")
                            .setPositiveButton("Update Now") { _, _ -> startSystemDownload(dlUrl, null, "application/vnd.android.package-archive", "Tasadduques-Browser-$tag.apk") }
                            .setNegativeButton("Later", null).show()
                    }
                } else if (manual) runOnUiThread { Toast.makeText(this@MainActivity, "✅ Aap latest version (v$curVer) chala rahe hain!", Toast.LENGTH_SHORT).show() }
            } catch (_: Exception) { if (manual) runOnUiThread { Toast.makeText(this@MainActivity, "Update check nahi ho saka", Toast.LENGTH_SHORT).show() } }
        }.start()
    }

    private fun loadUrlOrSearch(input: String) {
        if (input.isEmpty()) return
        val url = if (input.startsWith("http://") || input.startsWith("https://")) input
        else if (Patterns.WEB_URL.matcher(input).matches() && !input.contains(" ")) "https://$input"
        else ENGINES[engineIdx].searchUrl + URLEncoder.encode(input, "UTF-8")
        getCurrentWebView()?.loadUrl(toDesktopOrMobileUrl(url, isDesktopMode))
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        dbHelper.saveSessionTabs(tabs.map { it.url ?: HOME_URL })
        getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("last_tab_idx", currentTabIndex).apply()
    }
    override fun onDestroy() { closePopupWebView(); suggestExecutor.shutdownNow(); for (wv in tabs) wv.destroy(); tabs.clear(); super.onDestroy() }
}