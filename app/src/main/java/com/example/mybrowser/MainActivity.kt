package com.example.mybrowser

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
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
import android.text.Selection
import android.text.TextWatcher
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.util.AttributeSet
import android.util.Base64
import android.util.LruCache
import android.util.Patterns
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.animation.ValueAnimator
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.journeyapps.barcodescanner.ScanContract
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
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
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

class SmartSwipeRefreshLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : SwipeRefreshLayout(context, attrs) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var declined = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = ev.x; startY = ev.y; declined = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (declined) return false
                val dx = kotlin.math.abs(ev.x - startX)
                val dy = ev.y - startY
                if (dx > touchSlop && dx > kotlin.math.abs(dy) * 0.75f) {
                    declined = true
                    return false
                }
                if (dy < -touchSlop) {
                    declined = true
                    return false
                }
                if (dy < touchSlop * 1.4f) return false
            }
        }
        return super.onInterceptTouchEvent(ev)
    }
}

class VideoSwipeContainer(
    context: Context,
    private val onVerticalDragStart: (isLeft: Boolean) -> Unit,
    private val onVerticalDrag: (isLeft: Boolean, deltaRatio: Float) -> Unit,
    private val onVerticalDragEnd: () -> Unit
) : FrameLayout(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f; private var downY = 0f
    private var dragging = false; private var isLeft = true

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; dragging = false; isLeft = ev.x < width / 2f }
            MotionEvent.ACTION_MOVE -> {
                val dx = kotlin.math.abs(ev.x - downX); val dy = kotlin.math.abs(ev.y - downY)
                if (dy > touchSlop * 1.4f && dy > dx * 1.5f) {
                    dragging = true; onVerticalDragStart(isLeft); return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging && height > 0) onVerticalDrag(isLeft, (downY - event.y) / height)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { dragging = false; onVerticalDragEnd() }
        }
        return dragging || super.onTouchEvent(event)
    }
}

class MainActivity : AppCompatActivity() {

    data class AccentPreset(val name: String, val startHex: String, val endHex: String)
    data class EnginePreset(val name: String, val searchUrl: String)
    data class SuggestionItem(val text: String, val url: String, val isHistory: Boolean, val isCalc: Boolean = false)
    data class NewsItem(val title: String, val url: String, val source: String, val img: String, val pubMs: Long = 0L)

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
            AccentPreset("Vermilion", "#E8502A", "#F97316"),
            AccentPreset("Obsidian", "#18181B", "#52525B"),
            AccentPreset("Forest", "#15803D", "#10B981"),
            AccentPreset("Cobalt", "#1D4ED8", "#3B82F6"),
            AccentPreset("Amber", "#B45309", "#F59E0B"),
            AccentPreset("Royal", "#6D28D9", "#A855F7"),
            AccentPreset("Crimson", "#BE123C", "#F43F5E"),
            AccentPreset("Teal", "#0F766E", "#14B8A6")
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
    private lateinit var llUrlPill: LinearLayout
    private lateinit var ivSecurity: ImageView
    private lateinit var etUrl: EditText
    private lateinit var btnClearUrl: ImageButton
    private lateinit var btnQr: ImageButton
    private lateinit var btnVoice: ImageButton
    private lateinit var swipeRefresh: SmartSwipeRefreshLayout
    private lateinit var webAreaFrame: FrameLayout
    private lateinit var warmTintOverlay: View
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
    private val tabPreviews = mutableMapOf<WebView, Bitmap>()
    private val tabBlockedHosts = mutableMapOf<WebView, MutableSet<String>>()
    private var videoSpeed = 1.0f
    private var isWarmTint = false
    private data class ExternalOrigin(val initialHost: String, val callingPkg: String?)
    private val externalAppTabs = mutableMapOf<WebView, ExternalOrigin>()
    private var currentTabIndex = -1
    private var isDarkMode = false
    private var themeMode = 0
    private var homeWall = 0
    private var customAccHex = ""
    private var barsVisible = true
    private var lastBarToggleMs = 0L
    private var scrollDownAcc = 0
    private var scrollUpAcc = 0
    private var isWebViewTouching = false
    private var pendingBarShow: Boolean? = null
    private var ignoreScrollUntilMs = 0L
    private var isLiteMode = false
    private var isAppLockEnabled = false
    private var isAppUnlocked = false
    private var isBiometricPromptShowing = false
    private var lastClipPrompted = ""
    private var clipBannerView: LinearLayout? = null
    private var lockOverlayView: FrameLayout? = null
    private var isDesktopMode = false
    private var isAdBlockEnabled = true
    private var isCookieBlockEnabled = true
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
    private var lastBackAt = 0L

    private val suggestExecutor = Executors.newSingleThreadExecutor()
    private val suggestionItems = mutableListOf<SuggestionItem>()
    private lateinit var suggestionAdapter: BaseAdapter
    private var latestSuggestQuery = ""
    private var suppressSuggestChange = false

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingChooserParams: WebChromeClient.FileChooserParams? = null
    private var cameraPhotoUri: Uri? = null
    private var cameraPhotoFile: File? = null
    private var smartPhotoUri: Uri? = null
    private var smartPhotoFile: File? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var preFullscreenOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var popupWebView: WebView? = null
    private val defaultMobileUa: String by lazy { WebSettings.getDefaultUserAgent(this).replace("; wv)", ")").replace("Version/4.0 ", "") }

    private val badgeGradients = arrayOf(
        "#E8502A" to "#F97316", "#18181B" to "#52525B", "#15803D" to "#10B981",
        "#1D4ED8" to "#3B82F6", "#B45309" to "#F59E0B", "#0F766E" to "#14B8A6"
    )

    private val qrLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim()
        if (!raw.isNullOrEmpty()) handleScannedCode(raw)
    }
    private val qrPhotoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) analyzeImageSmartLens(uri)
    }
    private val smartCameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = smartPhotoUri; val f = smartPhotoFile
        smartPhotoUri = null; smartPhotoFile = null
        if (ok && u != null && f != null && f.exists() && f.length() > 0) analyzeImageSmartLens(u, f)
        else f?.delete()
    }
    private val cameraPermForLens = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchSmartCameraPhoto() else Toast.makeText(this, "Camera permission is required", Toast.LENGTH_SHORT).show()
    }
    private val cameraPermForQr = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchQrScanner() else Toast.makeText(this, "Camera permission is required for QR scan", Toast.LENGTH_SHORT).show()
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
    private var pendingInstallApk: File? = null
    private val installPermLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val f = pendingInstallApk; pendingInstallApk = null
        if (f != null && f.exists()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) installApkFile(f)
            else Toast.makeText(this, "Allow 'Install unknown apps' to install update", Toast.LENGTH_SHORT).show()
        }
    }
    private val wallPhotoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
            val maxDim = maxOf(opts.outWidth, opts.outHeight).coerceAtLeast(1)
            val decOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = (maxDim / 1080).coerceAtLeast(1) }
            val bmp = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, decOpts) }
            if (bmp != null) {
                FileOutputStream(File(filesDir, "home_wall.jpg")).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                bmp.recycle()
                homeWall = 6
                getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("home_wall", 6).apply()
                for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
                Toast.makeText(this, "Custom wallpaper applied!", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Could not load photo", Toast.LENGTH_SHORT).show()
        }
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
                Toast.makeText(this@MainActivity, if (isDiscoverEnabled) "Discover News ON" else "Discover Hidden", Toast.LENGTH_SHORT).show()
            }
        }
        @JavascriptInterface fun loadCategory(cat: String) {
            runOnUiThread { val cur = getCurrentWebView() ?: return@runOnUiThread; if (cur.url?.startsWith(HOME_URL) != true) return@runOnUiThread; newsCategory = cat; fetchDiscoverNews(cur, force = true) }
        }
        @JavascriptInterface fun openNotes() { runOnUiThread { if (getCurrentWebView()?.url?.startsWith(HOME_URL) == true) showNotesDialog() } }
        @JavascriptInterface fun editQuickAccess() { runOnUiThread { if (getCurrentWebView()?.url?.startsWith(HOME_URL) == true) showManageQuickAccessDialog() } }
        @JavascriptInterface fun searchHistory(query: String): String {
            val arr = JSONArray()
            for (it in findHistorySuggestions(query, 6)) arr.put(JSONObject().put("t", it.text).put("u", it.url))
            return arr.toString()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE)
        isDarkMode = prefs.getBoolean("dark_mode_v2", false)
        themeMode = prefs.getInt("theme_mode", if (isDarkMode) 1 else 0).coerceIn(0, 2)
        isDarkMode = themeMode > 0
        homeWall = prefs.getInt("home_wall", 0).coerceIn(0, 6)
        customAccHex = prefs.getString("custom_acc_hex", "") ?: ""
        isLiteMode = prefs.getBoolean("lite_mode", false)
        isWarmTint = prefs.getBoolean("warm_tint", false)
        isAppLockEnabled = prefs.getBoolean("app_lock", false)
        isAdBlockEnabled = prefs.getBoolean("ad_block", true)
        isCookieBlockEnabled = prefs.getBoolean("cookie_block", true)
        isDiscoverEnabled = prefs.getBoolean("discover_enabled", true)
        textZoomPercent = prefs.getInt("text_zoom", 100)
        accentIdx = prefs.getInt("accent_idx", 0).coerceIn(ACCENTS.indices)
        engineIdx = prefs.getInt("engine_idx", 0).coerceIn(ENGINES.indices)
        AppCompatDelegate.setDefaultNightMode(if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        dbHelper = HistoryDbHelper(this); auth = FirebaseAuth.getInstance(); firestore = FirebaseFirestore.getInstance()
        rootLayout = findViewById(R.id.rootLayout); fullscreenContainer = findViewById(R.id.fullscreenContainer)
        llTopBar = findViewById(R.id.llTopBar); llUrlPill = findViewById(R.id.llUrlPill)
        ivSecurity = findViewById(R.id.ivSecurity); etUrl = findViewById(R.id.etUrl)
        ivSecurity.setOnClickListener { animateTap(it); showSiteInfoDialog() }
        btnClearUrl = findViewById(R.id.btnClearUrl); btnQr = findViewById(R.id.btnQr)
        btnVoice = findViewById(R.id.btnVoice)
        llFindBar = findViewById(R.id.llFindBar); etFindQuery = findViewById(R.id.etFindQuery)
        tvFindCount = findViewById(R.id.tvFindCount); btnFindPrev = findViewById(R.id.btnFindPrev)
        btnFindNext = findViewById(R.id.btnFindNext); btnFindClose = findViewById(R.id.btnFindClose)
        progressBar = findViewById(R.id.progressBar); webAreaFrame = findViewById(R.id.webAreaFrame); swipeRefresh = findViewById(R.id.swipeRefresh); warmTintOverlay = findViewById(R.id.warmTintOverlay); webContainer = findViewById(R.id.webContainer)
        lvSuggestions = findViewById(R.id.lvSuggestions); btnScrollTop = findViewById(R.id.btnScrollTop)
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
            if (incomingUrl != null) markExternalTab(createNewTab(incomingUrl), incomingUrl, intent)
        } else if (incomingUrl != null) {
            markExternalTab(createNewTab(incomingUrl), incomingUrl, intent)
        } else if (sessionUrls.isNotEmpty()) {
            for (u in sessionUrls.take(6)) createNewTab(u)
            switchToTab(prefs.getInt("last_tab_idx", 0).coerceIn(tabs.indices))
        } else createNewTab(HOME_URL)

        val isGuest = prefs.getBoolean("guest_mode", false)
        if (auth.currentUser == null && !isGuest) showAuthDialog()
        else { if (auth.currentUser != null) syncFromCloud(); checkForAppUpdate(false) }
        if (isAppLockEnabled && !isAppUnlocked) promptAppUnlock()

        btnScrollTop.setOnClickListener { animateTap(it); setBarsVisible(true, force = true); getCurrentWebView()?.scrollTo(0, 0); setScrollTopVisible(false) }
        etUrl.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                lvSuggestions.visibility = View.GONE; loadUrlOrSearch(etUrl.text.toString().trim()); hideKeyboard(etUrl); true
            } else false
        }
        etUrl.setOnFocusChangeListener { _, hasFocus ->
            llUrlPill.background = roundedBg(cSurface(), 24f, if (hasFocus) accVisible() else cCardStroke(), if (hasFocus) 1.8f else 1.2f)
            val currentUrl = getCurrentWebView()?.url ?: ""
            suppressSuggestChange = true
            if (hasFocus) {
                val display = getEditUrlText(currentUrl); etUrl.setText(display); if (display.isNotEmpty()) etUrl.selectAll()
                updateUrlBarButtons(true, etUrl.text.isNotEmpty()); suppressSuggestChange = false; updateSuggestions("")
            } else {
                updateUrlBarButtons(false, false); etUrl.setText(getDisplayUrl(currentUrl)); suppressSuggestChange = false; lvSuggestions.visibility = View.GONE
            }
        }
        var urlForwardTyping = false
        etUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressSuggestChange) return
                urlForwardTyping = count > before
                val q = s?.toString()?.trim() ?: ""
                updateUrlBarButtons(etUrl.hasFocus(), q.isNotEmpty()); if (etUrl.hasFocus()) updateSuggestions(q)
            }
            override fun afterTextChanged(s: Editable?) {
                if (suppressSuggestChange || s == null || !etUrl.hasFocus() || !urlForwardTyping) return
                urlForwardTyping = false
                val typed = s.toString()
                if (Selection.getSelectionStart(s) != typed.length || Selection.getSelectionEnd(s) != typed.length) return
                val completed = findInlineSuggestion(typed) ?: return
                suppressSuggestChange = true
                BaseInputConnection.removeComposingSpans(s)
                s.append(completed.substring(typed.length))
                Selection.setSelection(s, typed.length, s.length)
                suppressSuggestChange = false
            }
        })
        btnClearUrl.setOnClickListener { etUrl.setText(""); etUrl.requestFocus(); updateSuggestions("") }
        btnQr.setOnClickListener { animateTap(it); showQrOptionsDialog() }
        btnVoice.setOnClickListener {
            animateTap(it)
            try { voiceLauncher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply { putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM); putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to search...") }) }
            catch (_: Exception) { Toast.makeText(this, "Voice search unavailable", Toast.LENGTH_SHORT).show() }
        }
        etFindQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { val q = s?.toString() ?: ""; if (q.isEmpty()) { getCurrentWebView()?.clearMatches(); tvFindCount.text = "0/0" } else getCurrentWebView()?.findAllAsync(q) }
            override fun afterTextChanged(s: Editable?) {}
        })
        btnFindNext.setOnClickListener { getCurrentWebView()?.findNext(true) }
        btnFindPrev.setOnClickListener { getCurrentWebView()?.findNext(false) }
        btnFindClose.setOnClickListener { getCurrentWebView()?.clearMatches(); etFindQuery.setText(""); llFindBar.animate().cancel(); llFindBar.alpha = 1f; llFindBar.visibility = View.GONE; hideKeyboard(etFindQuery) }

        btnBack.setOnClickListener {
            animateTap(it)
            val wv = getCurrentWebView() ?: return@setOnClickListener
            val cur = wv.url ?: ""
            if (cur.startsWith(HOME_URL)) return@setOnClickListener
            if (wv.canGoBack()) {
                val bf = wv.copyBackForwardList()
                val prev = if (bf.currentIndex > 0) bf.getItemAtIndex(bf.currentIndex - 1)?.url ?: "" else ""
                if (prev.startsWith(HOME_URL)) loadHomePage(wv) else wv.goBack()
            } else {
                loadHomePage(wv)
            }
        }
        btnForward.setOnClickListener { animateTap(it); getCurrentWebView()?.let { wv -> if (wv.canGoForward()) wv.goForward() } }
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            val wv = getCurrentWebView()
            customView != null || popupWebView != null || etUrl.hasFocus() || (wv != null && wv.canScrollVertically(-1))
        }
        swipeRefresh.setOnRefreshListener {
            val wv = getCurrentWebView()
            if (wv == null) { swipeRefresh.isRefreshing = false; return@setOnRefreshListener }
            if (wv.url?.startsWith(HOME_URL) == true) {
                loadHomePage(wv)
                swipeRefresh.postDelayed({ swipeRefresh.isRefreshing = false }, 550)
            } else {
                wv.reload()
                swipeRefresh.postDelayed({ swipeRefresh.isRefreshing = false }, 5000)
            }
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
                val wv = getCurrentWebView()
                if (wv != null) {
                    val cur = wv.url ?: ""
                    if (!cur.startsWith(HOME_URL)) {
                        if (wv.canGoBack()) {
                            val bf = wv.copyBackForwardList()
                            val prev = if (bf.currentIndex > 0) bf.getItemAtIndex(bf.currentIndex - 1)?.url ?: "" else ""
                            if (prev.startsWith(HOME_URL)) { loadHomePage(wv); return }
                            wv.goBack(); return
                        }
                        loadHomePage(wv); return
                    }
                    if (tabs.size > 1) { closeTab(currentTabIndex); return }
                }
            val now = System.currentTimeMillis()
                if (now - lastBackAt < 2000) finish()
                else { lastBackAt = now; Toast.makeText(this@MainActivity, "Press Back again to exit", Toast.LENGTH_SHORT).show() }
            }
        })
    }
    private fun updateUrlBarButtons(hasFocus: Boolean, hasText: Boolean) {
        val showClear = hasFocus && hasText
        btnClearUrl.visibility = if (showClear) View.VISIBLE else View.GONE
        btnQr.visibility = if (showClear) View.GONE else View.VISIBLE
        btnVoice.visibility = if (showClear) View.GONE else View.VISIBLE
    }
    private fun handleScannedCode(raw: String) {
        lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl)
        val low = raw.lowercase()
        if (low.startsWith("http://") || low.startsWith("https://")) {
            loadUrlOrSearch(raw); return
        }
        if (low.startsWith("upi://") || low.startsWith("tel:") || low.startsWith("mailto:") || low.startsWith("geo:") || low.startsWith("intent://")) {
            handleExternalSchemeOrIntent(getCurrentWebView(), raw); return
        }
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(16f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val isWifi = raw.startsWith("WIFI:", true)
        var titleTxt = "Scanned Result"
        var bodyTxt = raw
        var copyVal = raw
        if (isWifi) {
            titleTxt = "Wi-Fi Network Found"
            val ssid = Regex("S:([^;]*)").find(raw)?.groupValues?.getOrNull(1) ?: ""
            val pass = Regex("P:([^;]*)").find(raw)?.groupValues?.getOrNull(1) ?: ""
            bodyTxt = "Network: $ssid" + if (pass.isNotEmpty()) "\nPassword: $pass" else "\n(Open Network)"
            copyVal = if (pass.isNotEmpty()) pass else ssid
        }
        root.addView(TextView(this).apply {
            text = titleTxt; textSize = 17f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
        })
        root.addView(TextView(this).apply {
            text = bodyTxt; textSize = 13.5f; setTextIsSelectable(true)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cCard(), 12f, cCardStroke(), 1f)
            setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnCopy = TextView(this).apply {
            text = if (isWifi) "Copy Password" else "Copy"; textSize = 13f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 12f)
            setPadding(0, dp(10f).toInt(), 0, dp(10f).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f).toInt() }
            setOnClickListener {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Scanned", copyVal))
                Toast.makeText(this@MainActivity, "Copied!", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        row.addView(btnCopy)
        if (!isWifi) {
            val btnSearch = TextView(this).apply {
                text = "Search Web"; textSize = 13f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 12f)
                setPadding(0, dp(10f).toInt(), 0, dp(10f).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6f).toInt() }
                setOnClickListener { dialog.dismiss(); loadUrlOrSearch(raw) }
            }
            row.addView(btnSearch)
        }
        root.addView(row)
        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showQrOptionsDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(16f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        }
        hdr.addView(TextView(this).apply {
            text = "Smart Camera & Scanner"; textSize = 17f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdr.addView(TextView(this).apply {
            text = "✕"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 14f)
            layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), dp(28f).toInt())
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(hdr)

        fun addOpt(title: String, sub: String, primary: Boolean, onTap: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f).toInt(), dp(12f).toInt(), dp(14f).toInt(), dp(12f).toInt())
                background = if (primary) gradientBg(accStart(), accEnd(), 15f) else roundedBg(cCard(), 15f, cCardStroke(), 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
            }
            row.addView(TextView(this).apply {
                text = title; textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(if (primary) Color.WHITE else Color.parseColor(cTextPrimary()))
            })
            row.addView(TextView(this).apply {
                text = sub; textSize = 11.5f
                setTextColor(if (primary) Color.parseColor("#E2E8F0") else Color.parseColor(cTextSecondary()))
            })
            row.setOnClickListener { dialog.dismiss(); onTap() }
            root.addView(row)
        }

        addOpt("Smart Camera (Photo → Everything)", "Capture any object, book, text, QR or barcode", true) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchSmartCameraPhoto()
            else cameraPermForLens.launch(Manifest.permission.CAMERA)
        }
        addOpt("Analyze Gallery Photo", "Detect objects, extract text, or scan QR from photo", false) {
            qrPhotoLauncher.launch("image/*")
        }
        addOpt("Live QR, Barcode & UPI Scanner", "Fast instant scan for QR, product barcodes & UPI", false) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchQrScanner()
            else cameraPermForQr.launch(Manifest.permission.CAMERA)
        }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun launchSmartCameraPhoto() {
        try {
            val file = File(cacheDir, "lens_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            smartPhotoFile = file; smartPhotoUri = uri
            smartCameraLauncher.launch(uri)
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open camera", Toast.LENGTH_SHORT).show()
        }
    }

    private fun analyzeImageSmartLens(uri: Uri, tempFile: File? = null) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f).toInt(), dp(16f).toInt(), dp(16f).toInt(), dp(16f).toInt())
            background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f)
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        hdr.addView(TextView(this).apply {
            text = "Smart Lens"; textSize = 17f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdr.addView(TextView(this).apply {
            text = "✕"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 14f)
            layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), dp(28f).toInt())
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(hdr)

        val previewFrame = FrameLayout(this).apply {
            background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150f).toInt()).apply { bottomMargin = dp(10f).toInt() }
        }
        val ivPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        previewFrame.addView(ivPreview); root.addView(previewFrame)

        val pb = ProgressBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), dp(28f).toInt()).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(6f).toInt() }
        }
        val tvStatus = TextView(this).apply {
            text = "Scanning objects, text & codes..."; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
        }
        root.addView(pb); root.addView(tvStatus)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.40).toInt())
        }
        val resultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(resultsBox); root.addView(scroll)

        dialog.setOnDismissListener { tempFile?.delete() }
        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()

        var barcodeResult: String? = null
        var ocrText = ""
        val objectLabels = mutableListOf<String>()
        var remaining = 3

        fun renderIfDone() {
            remaining--
            if (remaining > 0 || !dialog.isShowing) return
            pb.visibility = View.GONE; tvStatus.visibility = View.GONE
            tempFile?.delete()
            resultsBox.removeAllViews()

            val code = barcodeResult
            if (!code.isNullOrEmpty()) {
                val cCardView = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
                    background = roundedBg(cCard(), 14f, accStart(), 1.4f)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
                }
                cCardView.addView(TextView(this).apply {
                    text = "QR / BARCODE DETECTED"; textSize = 10f; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(accVisible()))
                })
                cCardView.addView(TextView(this).apply {
                    text = code; textSize = 13f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(Color.parseColor(cTextPrimary()))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3f).toInt(); bottomMargin = dp(8f).toInt() }
                })
                cCardView.addView(TextView(this).apply {
                    text = "Open / Use Code"; textSize = 12.5f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 10f)
                    setPadding(0, dp(8f).toInt(), 0, dp(8f).toInt())
                    setOnClickListener { dialog.dismiss(); handleScannedCode(code) }
                })
                resultsBox.addView(cCardView)
            }

            if (objectLabels.isNotEmpty()) {
                resultsBox.addView(TextView(this).apply {
                    text = "DETECTED OBJECTS (TAP TO SEARCH)"; textSize = 10.5f; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(cTextSecondary()))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f).toInt() }
                })
                for (pair in objectLabels.chunked(2)) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f).toInt() }
                    }
                    pair.forEachIndexed { i, lbl ->
                        row.addView(TextView(this).apply {
                            text = "🔍  $lbl"; textSize = 12.5f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cCard(), 12f, cCardStroke(), 1f)
                            setPadding(dp(8f).toInt(), dp(9f).toInt(), dp(8f).toInt(), dp(9f).toInt())
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (i == 0 && pair.size > 1) marginEnd = dp(6f).toInt()
                            }
                            setOnClickListener {
                                dialog.dismiss(); lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl)
                                loadUrlOrSearch(lbl)
                            }
                        })
                    }
                    resultsBox.addView(row)
                }
            }

            if (ocrText.isNotEmpty()) {
                resultsBox.addView(TextView(this).apply {
                    text = "EXTRACTED TEXT"; textSize = 10.5f; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(cTextSecondary()))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f).toInt(); bottomMargin = dp(6f).toInt() }
                })
                resultsBox.addView(TextView(this).apply {
                    text = ocrText; textSize = 12.5f; setTextIsSelectable(true)
                    setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cCard(), 12f, cCardStroke(), 1f)
                    setPadding(dp(11f).toInt(), dp(9f).toInt(), dp(11f).toInt(), dp(9f).toInt())
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
                })
                val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actRow.addView(TextView(this).apply {
                    text = "Copy"; textSize = 12f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 10f)
                    setPadding(0, dp(9f).toInt(), 0, dp(9f).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5f).toInt() }
                    setOnClickListener {
                        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Extracted Text", ocrText))
                        Toast.makeText(this@MainActivity, "Text copied!", Toast.LENGTH_SHORT).show()
                    }
                })
                actRow.addView(TextView(this).apply {
                    text = "Translate"; textSize = 12f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 10f)
                    setPadding(0, dp(9f).toInt(), 0, dp(9f).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5f).toInt() }
                    setOnClickListener {
                        dialog.dismiss(); lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl)
                        loadUrlOrSearch("https://translate.google.com/?sl=auto&tl=hi&text=${URLEncoder.encode(ocrText.take(400), "UTF-8")}")
                    }
                })
                actRow.addView(TextView(this).apply {
                    text = "Search Web"; textSize = 12f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 10f)
                    setPadding(0, dp(9f).toInt(), 0, dp(9f).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f)
                    setOnClickListener {
                        dialog.dismiss(); lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl)
                        loadUrlOrSearch(ocrText.replace("\n", " ").take(120))
                    }
                })
                resultsBox.addView(actRow)
            }

            if (code.isNullOrEmpty() && objectLabels.isEmpty() && ocrText.isEmpty()) {
                resultsBox.addView(TextView(this).apply {
                    text = "Nothing clear detected in this photo. Try a closer or brighter shot."; textSize = 13f; gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(cTextSecondary())); setPadding(dp(10f).toInt(), dp(18f).toInt(), dp(10f).toInt(), dp(18f).toInt())
                })
            }
        }

        // Task 1: Preview Bitmap + ZXing Barcode/QR
        Thread {
            var thumb: Bitmap? = null
            try {
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
                val maxDim = maxOf(opts.outWidth, opts.outHeight).coerceAtLeast(1)
                val decOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = (maxDim / 1200).coerceAtLeast(1) }
                val bmp = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, decOpts) }
                if (bmp != null) {
                    val w = bmp.width; val h = bmp.height
                    val pixels = IntArray(w * h); bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                    thumb = bmp
                    val source = RGBLuminanceSource(w, h, pixels)
                    val hints = mapOf(DecodeHintType.TRY_HARDER to true)
                    val reader = MultiFormatReader()
                    barcodeResult = try {
                        reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text?.trim()
                    } catch (_: Exception) {
                        reader.reset()
                        try { reader.decode(BinaryBitmap(GlobalHistogramBinarizer(source)), hints).text?.trim() } catch (_: Exception) { null }
                    }
                }
            } catch (_: Exception) {}
            runOnUiThread {
                if (thumb != null && dialog.isShowing) ivPreview.setImageBitmap(thumb)
                renderIfDone()
            }
        }.start()

        // ML Kit InputImage (handles camera EXIF rotation automatically)
        val mlImage = try { InputImage.fromFilePath(this, uri) } catch (_: Exception) { null }
        if (mlImage == null) {
            renderIfDone(); renderIfDone()
            return
        }

        // Task 2: Object / Image Labeling
        val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
        labeler.process(mlImage)
            .addOnSuccessListener { labels ->
                labels.filter { it.confidence >= 0.58f }.take(6).forEach { objectLabels.add(it.text) }
            }
            .addOnCompleteListener { labeler.close(); renderIfDone() }

        // Task 3: OCR Text Recognition
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(mlImage)
            .addOnSuccessListener { res -> ocrText = res.text.trim() }
            .addOnCompleteListener { recognizer.close(); renderIfDone() }
    }

    private fun launchQrScanner() {
        qrLauncher.launch(ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES)
            setPrompt("Point at any QR or Barcode (Vol+ Flash)")
            setBeepEnabled(true)
            setOrientationLocked(false)
        })
    }

    private fun isColorTooDark(hex: String): Boolean {
        return try {
            val c = Color.parseColor(hex)
            (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) < 95.0
        } catch (_: Exception) { false }
    }
    private fun accVisible(): String {
        val a = accStart()
        return if (isDarkMode && isColorTooDark(a)) "#E4E4E7" else a
    }
    private fun accStart() = if (customAccHex.matches(Regex("^#[0-9A-Fa-f]{6}$"))) customAccHex else ACCENTS[accentIdx].startHex
    private fun accEnd() = if (customAccHex.matches(Regex("^#[0-9A-Fa-f]{6}$"))) customAccHex else ACCENTS[accentIdx].endHex
    private fun animateTap(v: View) { v.animate().scaleX(0.86f).scaleY(0.86f).setDuration(75).withEndAction { v.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start() }
    private fun animateDialogEntry(v: View) {
        v.animate().cancel()
        v.alpha = 0f; v.translationY = dp(20f); v.scaleX = 0.96f; v.scaleY = 0.96f
        v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
    }
    private fun animateSheetEntry(v: View) {
        v.animate().cancel()
        v.alpha = 0f; v.translationY = dp(130f); v.scaleX = 0.96f; v.scaleY = 0.96f
        v.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(250).setInterpolator(OvershootInterpolator(0.55f)).start()
    }
    private var scrollTopShown = false
    private fun setScrollTopVisible(show: Boolean, instant: Boolean = false) {
        if (instant) {
            scrollTopShown = show; btnScrollTop.animate().cancel()
            btnScrollTop.alpha = if (show) 1f else 0f; btnScrollTop.scaleX = 1f; btnScrollTop.scaleY = 1f
            btnScrollTop.visibility = if (show) View.VISIBLE else View.GONE
            return
        }
        if (scrollTopShown == show) return
        scrollTopShown = show; btnScrollTop.animate().cancel()
        if (show) {
            btnScrollTop.alpha = 0f; btnScrollTop.scaleX = 0.72f; btnScrollTop.scaleY = 0.72f; btnScrollTop.visibility = View.VISIBLE
            btnScrollTop.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(DecelerateInterpolator()).start()
        } else {
            btnScrollTop.animate().alpha(0f).scaleX(0.72f).scaleY(0.72f).setDuration(140).withEndAction { if (!scrollTopShown) btnScrollTop.visibility = View.GONE }.start()
        }
    }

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
                                tvIcon.text = when { item.isCalc -> "🧮"; item.isHistory -> "🕒"; else -> "🔍" }
                tvTitle.text = item.text; tvTitle.setTextColor(Color.parseColor(if (item.isCalc) accVisible() else cTextPrimary()))
                when {
                    item.isCalc -> { tvSub.visibility = View.VISIBLE; tvSub.text = "Instant Calculator • Tap to copy answer"; tvSub.setTextColor(Color.parseColor(cTextSecondary())) }
                    item.isHistory && item.url.isNotEmpty() && extractGoogleQuery(item.url) == null -> { tvSub.visibility = View.VISIBLE; tvSub.text = item.url; tvSub.setTextColor(Color.parseColor(accStart())) }
                    else -> tvSub.visibility = View.GONE
                }
                btnFill.visibility = if (item.isCalc) View.GONE else View.VISIBLE
                btnFill.setTextColor(Color.parseColor(cTextSecondary()))
                btnFill.setOnClickListener { etUrl.setText(item.text); etUrl.setSelection(item.text.length) }
                view.setOnClickListener {
                    lvSuggestions.visibility = View.GONE; hideKeyboard(etUrl)
                    if (item.isCalc) {
                        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Answer", item.url))
                        Toast.makeText(this@MainActivity, "Copied ${item.url}", Toast.LENGTH_SHORT).show()
                    } else if (item.isHistory && item.url.isNotEmpty()) getCurrentWebView()?.loadUrl(item.url) else loadUrlOrSearch(item.text)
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

    private fun findInlineSuggestion(typed: String): String? {
        val q = typed.trimStart()
        if (q.length < 2) return null
        val ql = q.lowercase()
        for (h in dbHelper.getAllHistory()) {
            val query = extractGoogleQuery(h.url)?.trim()
            val host = try { Uri.parse(h.url).host?.removePrefix("www.")?.trim() } catch (_: Exception) { null }
            val title = h.title.trim()
            for (cand in listOfNotNull(query, host, title)) {
                if (cand.length > q.length && cand.lowercase().startsWith(ql)) return q + cand.substring(q.length)
            }
        }
        return null
    }

    private fun isBadTitle(t: String): Boolean {
        val tl = t.trim().lowercase()
        return tl.isEmpty() || tl == "mybrowser.local" || tl == "about:blank" ||
            tl.contains("web page not available") || tl.contains("webpage not available") ||
            tl.contains("page not reachable") || tl.contains("you're offline")
    }

    private fun findHistorySuggestions(query: String, limit: Int): List<SuggestionItem> {
        val q = query.trim().lowercase()
        val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val all = dbHelper.getAllHistory().mapNotNull { h ->
            val uLow = h.url.lowercase()
            if (uLow.startsWith(HOME_URL) || uLow.startsWith("https://mybrowser.local") || uLow == "about:blank") return@mapNotNull null
            val sq = extractGoogleQuery(h.url)?.trim()
            val cleanTitle = if (!isBadTitle(h.title)) h.title.trim() else getDisplayUrl(h.url).ifBlank { h.url }
            val label = (sq ?: cleanTitle).trim()
            if (label.isEmpty() || isBadTitle(label)) null
            else Triple(label, h.url, "${label.lowercase()} ${cleanTitle.lowercase()} ${h.url.lowercase()}")
        }.distinctBy { (lbl, url, _) ->
            if (extractGoogleQuery(url) != null) "q:${lbl.lowercase()}"
            else "u:${url.lowercase().trimEnd('/')}"
        }
        if (tokens.isEmpty()) return all.take(limit).map { SuggestionItem(it.first, it.second, true) }
        return all.filter { (_, _, hay) -> tokens.all { hay.contains(it) } }
            .sortedWith(compareBy<Triple<String, String, String>>(
                { !it.first.lowercase().startsWith(q) },
                { !it.first.lowercase().contains(q) }
            ))
            .take(limit)
            .map { SuggestionItem(it.first, it.second, true) }
    }

    private fun updateSuggestions(query: String) {
        latestSuggestQuery = query
        val calcItem = evalQuickMath(query)?.let { SuggestionItem("= $it", it, isHistory = false, isCalc = true) }
        val historyMatches = findHistorySuggestions(query, if (query.isEmpty()) 6 else 5)
        val initialList = if (calcItem != null) listOf(calcItem) + historyMatches else historyMatches
        showSuggestionItems(initialList)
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
            runOnUiThread { if (etUrl.hasFocus() && latestSuggestQuery == query) showSuggestionItems((initialList + liveList).distinctBy { it.text.lowercase() }.take(8)) }
        }
    }

        private fun evalQuickMath(raw: String): String? {
        val s = raw.trim().replace("×", "*").replace("÷", "/").replace(" ", "")
        if (s.length < 3 || !s.any { it == '+' || it == '-' || it == '*' || it == '/' }) return null
        if (!s.all { it.isDigit() || it in "+-*/()." }) return null
        return try {
            var pos = 0
            fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'
            fun parseExpr(): Double {
                fun parseTerm(): Double {
                    fun parseFactor(): Double {
                        var sign = 1.0
                        if (peek() == '+') pos++ else if (peek() == '-') { sign = -1.0; pos++ }
                        if (peek() == '(') {
                            pos++
                            val v = parseExpr()
                            if (peek() != ')') throw IllegalArgumentException()
                            pos++
                            return sign * v
                        }
                        val start = pos
                        while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
                        if (start == pos) throw IllegalArgumentException()
                        return sign * s.substring(start, pos).toDouble()
                    }
                    var v = parseFactor()
                    while (peek() == '*' || peek() == '/') {
                        val op = peek(); pos++
                        val r = parseFactor()
                        v = if (op == '*') v * r else { if (r == 0.0) throw ArithmeticException(); v / r }
                    }
                    return v
                }
                var v = parseTerm()
                while (peek() == '+' || peek() == '-') {
                    val op = peek(); pos++
                    val r = parseTerm()
                    v = if (op == '+') v + r else v - r
                }
                return v
            }
            val res = parseExpr()
            if (pos != s.length || res.isNaN() || res.isInfinite()) return null
            if (abs(res - res.toLong()) < 1e-9 && abs(res) < 1e15) res.toLong().toString()
            else String.format(java.util.Locale.US, "%.6f", res).trimEnd('0').trimEnd('.')
        } catch (_: Exception) { null }
    }

    private fun cleanTrackingUrl(rawUrl: String): String {
        if (!rawUrl.startsWith("http://", true) && !rawUrl.startsWith("https://", true)) return rawUrl
        return try {
            val uri = Uri.parse(rawUrl)
            val names = uri.queryParameterNames
            if (names.isEmpty()) return rawUrl
            val trackKeys = setOf("fbclid", "gclid", "dclid", "msclkid", "igsh", "igshid", "si", "mc_cid", "mc_eid", "yclid", "_hsenc", "_hsmi", "ref_src", "ref_url", "spm", "sca_esv", "ved", "ei")
            val kept = names.filter { k ->
                val kl = k.lowercase()
                !kl.startsWith("utm_") && kl !in trackKeys
            }
            if (kept.size == names.size) return rawUrl
            val b = uri.buildUpon().clearQuery()
            for (k in kept) for (v in uri.getQueryParameters(k)) b.appendQueryParameter(k, v)
            b.build().toString()
        } catch (_: Exception) { rawUrl }
    }

    private fun injectCookieBlocker(wv: WebView?) {
        if (!isCookieBlockEnabled || wv == null || wv.url?.startsWith(HOME_URL) == true) return
        val js = "(function(){try{var sels=['#onetrust-banner-sdk','#CybotCookiebotDialog','.cc-window','.qc-cmp2-container','#truste-consent-track','[id*=\"cookie-banner\" i]','[id*=\"cookie-consent\" i]','[class*=\"cookie-banner\" i]','[class*=\"cookie-consent\" i]','[aria-label*=\"cookie\" i]'];var hidden=0;function sweep(){sels.forEach(function(s){document.querySelectorAll(s).forEach(function(el){var t=(el.innerText||'').toLowerCase();if(t.indexOf('password')!==-1||t.indexOf('otp')!==-1||el.offsetHeight>window.innerHeight*0.75)return;el.style.setProperty('display','none','important');hidden++;});});document.querySelectorAll('div,section,aside').forEach(function(el){if(el.offsetHeight<40||el.offsetHeight>window.innerHeight*0.55)return;var st=getComputedStyle(el);if(st.position!=='fixed'&&st.position!=='sticky')return;var t=(el.innerText||'').toLowerCase();if(t.length<900&&t.indexOf('cookie')!==-1&&(t.indexOf('accept')!==-1||t.indexOf('consent')!==-1||t.indexOf('agree')!==-1)&&t.indexOf('password')===-1){el.style.setProperty('display','none','important');hidden++;}});if(hidden>0){if(getComputedStyle(document.body).overflow==='hidden')document.body.style.overflow='auto';if(getComputedStyle(document.documentElement).overflow==='hidden')document.documentElement.style.overflow='auto';}}sweep();setTimeout(sweep,900);}catch(e){}})();"
        wv.evaluateJavascript(js, null)
    }

    private fun showSiteInfoDialog() {
        val wv = getCurrentWebView() ?: return
        val curUrl = wv.url ?: HOME_URL
        val isHome = curUrl.startsWith(HOME_URL) || curUrl == "about:blank"
        val isHttps = curUrl.startsWith("https://") && !isHome
        val host = try { Uri.parse(curUrl).host ?: curUrl } catch (_: Exception) { curUrl }
        val blockedSet = synchronized(tabBlockedHosts) { tabBlockedHosts[wv]?.toList() ?: emptyList() }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(16f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        }
        hdr.addView(TextView(this).apply {
            text = if (isHome) "Tasadduque's Browser" else host.removePrefix("www.")
            textSize = 16.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdr.addView(TextView(this).apply {
            text = "✕"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 14f)
            layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), dp(28f).toInt())
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(hdr)

        val secCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(13f).toInt(), dp(11f).toInt(), dp(13f).toInt(), dp(11f).toInt())
            background = roundedBg(cCard(), 15f, if (isHttps) "#10B981" else cCardStroke(), 1.1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        secCard.addView(TextView(this).apply {
            text = when { isHome -> "🏠  Local Browser Start Page"; isHttps -> "🔒  Connection is Secure (HTTPS)"; else -> "⚠  Not Secure (HTTP)" }
            textSize = 13.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(when { isHome -> accVisible(); isHttps -> "#10B981"; else -> "#EF4444" }))
        })
        secCard.addView(TextView(this).apply {
            text = if (isHome) "Local offline-ready start screen" else cleanTrackingUrl(curUrl)
            textSize = 11f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(cTextSecondary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3f).toInt() }
        })
        root.addView(secCard)

        val trkCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(13f).toInt(), dp(11f).toInt(), dp(13f).toInt(), dp(11f).toInt())
            background = roundedBg(cCard(), 15f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        trkCard.addView(TextView(this).apply {
            text = "🛡  Trackers & Ads Blocked Here: ${blockedSet.size}"
            textSize = 13f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary()))
        })
        trkCard.addView(TextView(this).apply {
            text = if (blockedSet.isEmpty()) "No trackers blocked on this page." else blockedSet.take(6).joinToString(", ") + if (blockedSet.size > 6) " +${blockedSet.size - 6} more" else ""
            textSize = 11.5f; setTextColor(Color.parseColor(cTextSecondary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f).toInt() }
        })
        root.addView(trkCard)

        val ckRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13f).toInt(), dp(10f).toInt(), dp(13f).toInt(), dp(10f).toInt())
            background = roundedBg(cCard(), 15f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        ckRow.addView(TextView(this).apply {
            text = "🍪  Auto-Hide Cookie Popups"; textSize = 13f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        ckRow.addView(makeSliderSwitch(isCookieBlockEnabled))
        ckRow.setOnClickListener {
            isCookieBlockEnabled = !isCookieBlockEnabled
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("cookie_block", isCookieBlockEnabled).apply()
            dialog.dismiss()
            if (isCookieBlockEnabled && !isHome) injectCookieBlocker(wv)
            Toast.makeText(this, if (isCookieBlockEnabled) "Cookie Blocker ON" else "Cookie Blocker OFF", Toast.LENGTH_SHORT).show()
        }
        root.addView(ckRow)

        if (!isHome) {
            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(TextView(this).apply {
                text = "Copy Clean Link"; textSize = 12.5f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 12f)
                setPadding(0, dp(10f).toInt(), 0, dp(10f).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f).toInt() }
                setOnClickListener {
                    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Clean URL", cleanTrackingUrl(curUrl)))
                    Toast.makeText(this@MainActivity, "Clean link copied!", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            })
            btnRow.addView(TextView(this).apply {
                text = "Clear Cookies"; textSize = 12.5f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 12f)
                setPadding(0, dp(10f).toInt(), 0, dp(10f).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6f).toInt() }
                setOnClickListener {
                    CookieManager.getInstance().removeAllCookies { _ ->
                        CookieManager.getInstance().flush()
                        runOnUiThread { wv.reload(); Toast.makeText(this@MainActivity, "Cookies cleared & reloaded", Toast.LENGTH_SHORT).show() }
                    }
                    dialog.dismiss()
                }
            })
            root.addView(btnRow)
        }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun extractGoogleQuery(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        return try {
            val uri = Uri.parse(url); val host = (uri.host ?: "").lowercase()
            val q = when {
                host.contains("google.") || host.contains("bing.") || host.contains("brave.") || host.contains("duckduckgo.") || host.contains("ecosia.") || host.contains("startpage.") -> {
                    uri.getQueryParameter("q")?.takeIf { it.isNotBlank() }
                        ?: uri.fragment?.split("&")?.firstOrNull { it.startsWith("q=") }?.substringAfter("q=")?.let { URLDecoder.decode(it, "UTF-8") }?.takeIf { it.isNotBlank() }
                }
                host.contains("yahoo.") -> uri.getQueryParameter("p")?.takeIf { it.isNotBlank() }
                else -> null
            }
            q
        } catch (_: Exception) { null }
    }

    private fun getDisplayUrl(url: String?): String {
        if (url.isNullOrEmpty() || url.startsWith(HOME_URL) || url == "about:blank") return ""
        extractGoogleQuery(url)?.let { return it }
        return try { val host = Uri.parse(url).host; if (!host.isNullOrBlank()) host.removePrefix("www.") else url } catch (_: Exception) { url }
    }

    private fun getEditUrlText(url: String?) = if (url.isNullOrEmpty() || url.startsWith(HOME_URL) || url == "about:blank") "" else extractGoogleQuery(url) ?: url
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); extractIncomingUrl(intent)?.let { u -> markExternalTab(createNewTab(u), u, intent) } }
    private fun resolveCallingPackage(intent: Intent?): String? {
        val extra = intent?.getStringExtra("com.android.browser.application_id")
        if (!extra.isNullOrBlank() && extra != packageName) return extra
        val ref = referrer
        if (ref?.scheme == "android-app" && !ref.host.isNullOrBlank() && ref.host != packageName) return ref.host
        return null
    }
    private fun markExternalTab(wv: WebView, url: String, intent: Intent?) {
        val host = Uri.parse(url).host?.lowercase() ?: ""
        externalAppTabs[wv] = ExternalOrigin(host, resolveCallingPackage(intent))
    }
    private fun finishExternalAuthTab(wv: WebView?) {
        if (wv == null || externalAppTabs.remove(wv) == null) return
        val idx = tabs.indexOf(wv)
        if (idx >= 0) {
            if (tabs.size > 1) closeTab(idx)
            else { wv.stopLoading(); loadHomePage(wv); switchToTab(0) }
        }
    }
    private fun isLoginStepUrl(url: String): Boolean {
        val low = url.lowercase()
        val path = Uri.parse(url).path?.lowercase() ?: ""
        return path.contains("/signin") || path.contains("/login") || path.contains("/oauth2/authorize") || path.contains("/authorize") || path.contains("/saml") || path.contains("/mfa") || path.contains("/verify") || path.contains("/challenge") || low.contains("/ap/signin")
    }
    private fun hasAuthCallbackParams(url: String): Boolean {
        val u = Uri.parse(url)
        val q = (u.query ?: "").lowercase()
        val f = (u.fragment ?: "").lowercase()
        val p = (u.path ?: "").lowercase()
        return q.contains("code=") || q.contains("id_token=") || q.contains("access_token=") || q.contains("state=") || q.contains("auth_code=") ||
            f.contains("code=") || f.contains("id_token=") || f.contains("access_token=") || p.contains("/callback") || p.contains("/oauth/callback")
    }
    private fun tryLaunchExternalHttps(url: String, origin: ExternalOrigin, isRedirect: Boolean, hasGesture: Boolean): Boolean {
        val uri = Uri.parse(url)
        val targetHost = uri.host?.lowercase() ?: ""
        val sameHost = targetHost == origin.initialHost
        val looksCallback = hasAuthCallbackParams(url) || (!sameHost && !isLoginStepUrl(url))
        if (!isRedirect && hasGesture && !looksCallback) return false
        if (sameHost && !hasAuthCallbackParams(url)) return false

        val pkg = origin.callingPkg
        if (!pkg.isNullOrBlank()) {
            val pkgIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE); setPackage(pkg); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (packageManager.resolveActivity(pkgIntent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                return try { startActivity(pkgIntent); true } catch (_: Exception) { false }
            }
        }
        if (!looksCallback && isLoginStepUrl(url)) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val extIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
            }
            return try { startActivity(extIntent); true } catch (_: ActivityNotFoundException) { false } catch (_: Exception) { false }
        } else {
            val probe = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
            val browserProbe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
            val browserPkgs = packageManager.queryIntentActivities(browserProbe, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }.toSet()
            val target = packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY).firstOrNull { it.activityInfo.packageName != packageName && it.activityInfo.packageName !in browserPkgs } ?: return false
            val extIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE); setPackage(target.activityInfo.packageName); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try { startActivity(extIntent); true } catch (_: Exception) { false }
        }
    }
    private fun handleExternalSchemeOrIntent(view: WebView?, targetUrl: String): Boolean {
        if (targetUrl.startsWith("intent://")) {
            return try {
                val intent = Intent.parseUri(targetUrl, Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE); component = null; selector = null; addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try { startActivity(intent); finishExternalAuthTab(view) } catch (_: Exception) {
                    val fb = intent.getStringExtra("browser_fallback_url")
                    if (!fb.isNullOrEmpty()) view?.loadUrl(fb) else Toast.makeText(this@MainActivity, "No app found", Toast.LENGTH_SHORT).show()
                }; true
            } catch (_: Exception) { true }
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent); finishExternalAuthTab(view); true
        } catch (_: Exception) { Toast.makeText(this@MainActivity, "No app found for this link", Toast.LENGTH_SHORT).show(); true }
    }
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

    private fun updateSystemBarsMode() {
        val ic = WindowCompat.getInsetsController(window, window.decorView)
        ic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = if (customView != null || isLand)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
            window.attributes = lp
        }
        if (customView != null) {
            ic.hide(WindowInsetsCompat.Type.systemBars())
        } else if (isLand) {
            ic.hide(WindowInsetsCompat.Type.statusBars())
            ic.show(WindowInsetsCompat.Type.navigationBars())
            llTopBar.setPadding(dp(12f).toInt(), dp(2f).toInt(), dp(12f).toInt(), dp(2f).toInt())
            llBottomOuter.setPadding(dp(12f).toInt(), dp(2f).toInt(), dp(12f).toInt(), dp(3f).toInt())
        } else {
            ic.show(WindowInsetsCompat.Type.systemBars())
            ic.isAppearanceLightStatusBars = !isDarkMode
            ic.isAppearanceLightNavigationBars = !isDarkMode
            llTopBar.setPadding(dp(12f).toInt(), dp(6f).toInt(), dp(12f).toInt(), dp(5f).toInt())
            llBottomOuter.setPadding(dp(12f).toInt(), dp(4f).toInt(), dp(12f).toInt(), dp(6f).toInt())
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateSystemBarsMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && (customView != null || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)) {
            updateSystemBarsMode()
        }
    }

    private fun hideCustomVideoView() {
        val view = customView ?: return
        fullscreenContainer.removeAllViews(); fullscreenContainer.visibility = View.GONE; rootLayout.visibility = View.VISIBLE
        customViewCallback?.onCustomViewHidden(); customView = null; customViewCallback = null
        requestedOrientation = preFullscreenOrientation
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        updateSystemBarsMode()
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
        val chooser = Intent.createChooser(contentIntent, "Select Camera or Gallery/Files")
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
            Toast.makeText(this, "Downloading $cleanName...", Toast.LENGTH_SHORT).show()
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
            runOnUiThread { Toast.makeText(this, "Saved to Downloads: $finalName", Toast.LENGTH_LONG).show() }
        } catch (e: Exception) { runOnUiThread { Toast.makeText(this, "Save failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show() } }
    }

    private fun saveCachedPdfToDownloads(cacheFile: File, rawFileName: String) {
        if (!cacheFile.exists() || !ensureLegacyStoragePermission()) { Toast.makeText(this, "Wait for PDF to load or allow Storage permission", Toast.LENGTH_SHORT).show(); return }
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
            Toast.makeText(this, "Saved to Downloads: $finalName", Toast.LENGTH_LONG).show()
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
        val pdfLock = Any(); val pageExec = Executors.newSingleThreadExecutor(); val bmpCache = LruCache<Int, Bitmap>(4)
        btnSave.setOnClickListener { if (downloaded) saveCachedPdfToDownloads(cachePdf, fileName) else Toast.makeText(this, "PDF is loading...", Toast.LENGTH_SHORT).show() }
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
                val screenW = (resources.displayMetrics.widthPixels - dp(20f).toInt()).coerceAtLeast(320); val renderW = (screenW * 1.5f).toInt().coerceIn(900, 1600)
                val pageHeights = IntArray(total)
                for (i in 0 until total) { val pg = r.openPage(i); pageHeights[i] = (screenW.toFloat() * pg.height / pg.width.coerceAtLeast(1)).toInt().coerceAtLeast(200); pg.close() }
                runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    pbPdf.visibility = View.GONE; tvPages.text = "$total Page(s) • Scroll to read"
                    lvPages.pivotX = 0f; lvPages.pivotY = 0f
                    var pdfZoom = 1f; var panX = 0f; var panY = 0f
                    var lastTouchX = 0f; var lastTouchY = 0f; var activePointerId = MotionEvent.INVALID_POINTER_ID
                    var isPinching = false
                    val scroller = OverScroller(this@MainActivity)
                    var lastFlingX = 0; var lastFlingY = 0
                    var zoomAnim: ValueAnimator? = null

                    fun applyTransform() {
                        val w = lvPages.width.toFloat(); val h = lvPages.height.toFloat()
                        val minX = -(w * (pdfZoom - 1f)).coerceAtLeast(0f)
                        val minY = -(h * (pdfZoom - 1f)).coerceAtLeast(0f)
                        panX = panX.coerceIn(minX, 0f); panY = panY.coerceIn(minY, 0f)
                        lvPages.scaleX = pdfZoom; lvPages.scaleY = pdfZoom
                        lvPages.translationX = panX; lvPages.translationY = panY
                    }

                    fun panAndScroll(dx: Float, dy: Float) {
                        val w = lvPages.width.toFloat(); val h = lvPages.height.toFloat()
                        val minX = -(w * (pdfZoom - 1f)).coerceAtLeast(0f)
                        val minY = -(h * (pdfZoom - 1f)).coerceAtLeast(0f)
                        panX = (panX + dx).coerceIn(minX, 0f)
                        val rawY = panY + dy
                        val clampedY = rawY.coerceIn(minY, 0f)
                        panY = clampedY
                        val overflowY = rawY - clampedY
                        if (abs(overflowY) >= 1f) lvPages.scrollListBy((-overflowY / pdfZoom).toInt())
                        lvPages.translationX = panX; lvPages.translationY = panY
                    }

                    val flingStep = object : Runnable {
                        override fun run() {
                            if (!dialog.isShowing || pdfZoom <= 1.02f || !scroller.computeScrollOffset()) return
                            val dx = (scroller.currX - lastFlingX).toFloat()
                            val dy = (scroller.currY - lastFlingY).toFloat()
                            lastFlingX = scroller.currX; lastFlingY = scroller.currY
                            panAndScroll(dx, dy)
                            lvPages.postOnAnimation(this)
                        }
                    }

                    fun animateZoomTo(targetZoom: Float, targetPanX: Float, targetPanY: Float) {
                        zoomAnim?.cancel()
                        val startZ = pdfZoom; val startX = panX; val startY = panY
                        val w = lvPages.width.toFloat(); val h = lvPages.height.toFloat()
                        val minX = -(w * (targetZoom - 1f)).coerceAtLeast(0f)
                        val minY = -(h * (targetZoom - 1f)).coerceAtLeast(0f)
                        val endX = targetPanX.coerceIn(minX, 0f); val endY = targetPanY.coerceIn(minY, 0f)
                        zoomAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                            duration = 210
                            interpolator = DecelerateInterpolator()
                            addUpdateListener { va ->
                                if (!dialog.isShowing) { va.cancel(); return@addUpdateListener }
                                val f = va.animatedFraction
                                pdfZoom = startZ + (targetZoom - startZ) * f
                                panX = startX + (endX - startX) * f
                                panY = startY + (endY - startY) * f
                                applyTransform()
                            }
                            start()
                        }
                    }

                    val scaleDetector = ScaleGestureDetector(this@MainActivity, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                            isPinching = true; zoomAnim?.cancel(); scroller.forceFinished(true); return true
                        }
                        override fun onScale(detector: ScaleGestureDetector): Boolean {
                            val oldZoom = pdfZoom
                            val newZoom = (oldZoom * detector.scaleFactor).coerceIn(1f, 4f)
                            if (newZoom != oldZoom) {
                                val fx = detector.focusX; val fy = detector.focusY
                                val cx = (fx - panX) / oldZoom; val cy = (fy - panY) / oldZoom
                                pdfZoom = newZoom
                                panX = fx - cx * newZoom; panY = fy - cy * newZoom
                                applyTransform()
                            }
                            return true
                        }
                        override fun onScaleEnd(detector: ScaleGestureDetector) {
                            isPinching = false
                            if (pdfZoom < 1.05f) { pdfZoom = 1f; panX = 0f; panY = 0f; applyTransform() }
                        }
                    })

                    val gestureDetector = GestureDetector(this@MainActivity, object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDoubleTap(e: MotionEvent): Boolean {
                            scroller.forceFinished(true)
                            if (pdfZoom > 1.15f) animateZoomTo(1f, 0f, 0f)
                            else {
                                val target = 2.2f
                                val cx = (e.x - panX) / pdfZoom; val cy = (e.y - panY) / pdfZoom
                                animateZoomTo(target, e.x - cx * target, e.y - cy * target)
                            }
                            return true
                        }
                        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                            if (pdfZoom <= 1.02f || isPinching) return false
                            scroller.forceFinished(true)
                            lastFlingX = 0; lastFlingY = 0
                            scroller.fling(0, 0, velocityX.toInt(), velocityY.toInt(), -50000, 50000, -50000, 50000)
                            lvPages.postOnAnimation(flingStep)
                            return true
                        }
                    })

                    lvPages.setOnTouchListener { _, event ->
                        val ev = MotionEvent.obtain(event)
                        ev.transform(lvPages.matrix)
                        scaleDetector.onTouchEvent(ev)
                        gestureDetector.onTouchEvent(ev)
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN -> { zoomAnim?.cancel(); scroller.forceFinished(true); activePointerId = ev.getPointerId(0); lastTouchX = ev.x; lastTouchY = ev.y }
                            MotionEvent.ACTION_POINTER_DOWN -> { val i = ev.actionIndex; activePointerId = ev.getPointerId(i); lastTouchX = ev.getX(i); lastTouchY = ev.getY(i) }
                            MotionEvent.ACTION_MOVE -> {
                                if (!isPinching && pdfZoom > 1.02f && ev.pointerCount == 1) {
                                    val i = ev.findPointerIndex(activePointerId).let { if (it < 0) 0 else it }
                                    val x = ev.getX(i); val y = ev.getY(i)
                                    panAndScroll(x - lastTouchX, y - lastTouchY)
                                    lastTouchX = x; lastTouchY = y
                                }
                            }
                            MotionEvent.ACTION_POINTER_UP -> {
                                val pIdx = ev.actionIndex
                                if (ev.getPointerId(pIdx) == activePointerId) {
                                    val nIdx = if (pIdx == 0) 1 else 0
                                    if (nIdx < ev.pointerCount) { activePointerId = ev.getPointerId(nIdx); lastTouchX = ev.getX(nIdx); lastTouchY = ev.getY(nIdx) }
                                }
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { activePointerId = MotionEvent.INVALID_POINTER_ID }
                        }
                        val consume = isPinching || ev.pointerCount > 1 || pdfZoom > 1.02f
                        ev.recycle()
                        consume
                    }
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
                runOnUiThread { if (dialog.isShowing) { dialog.dismiss(); Toast.makeText(this@MainActivity, "Could not preview PDF, downloading file...", Toast.LENGTH_SHORT).show(); startSystemDownload(pdfUrl, userAgent, "application/pdf", fileName) } }
            }
        }.start()
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun roundedBg(fillHex: String, radiusDp: Float, strokeHex: String? = null, strokeDp: Float = 1f) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; cornerRadius = dp(radiusDp); setColor(Color.parseColor(fillHex))
        if (strokeHex != null) setStroke(dp(strokeDp).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
    }
    private fun topSheetBg(fillHex: String, topRadiusDp: Float, strokeHex: String? = null, strokeDp: Float = 1f) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        val r = dp(topRadiusDp)
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        setColor(Color.parseColor(fillHex))
        if (strokeHex != null) setStroke(dp(strokeDp).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
    }
    private fun gradientBg(startHex: String, endHex: String, radiusDp: Float, strokeHex: String? = null, strokeDp: Float = 0f) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
    ).apply { cornerRadius = dp(radiusDp); if (strokeHex != null && strokeDp > 0f) setStroke(dp(strokeDp).toInt().coerceAtLeast(1), Color.parseColor(strokeHex)) }

    private fun cBgMain() = when (themeMode) { 2 -> "#000000"; 1 -> "#0D0D0F"; else -> "#F6F5F0" }
    private fun cSurface() = when (themeMode) { 2 -> "#0D0D10"; 1 -> "#17171A"; else -> "#FFFFFF" }
    private fun cCard() = when (themeMode) { 2 -> "#141418"; 1 -> "#1E1E22"; else -> "#FFFFFF" }
    private fun cCardStroke() = when (themeMode) { 2 -> "#2E2E36"; 1 -> "#34343D"; else -> "#E5E2DC" }
    private fun cTextPrimary() = if (isDarkMode) "#F8FAFC" else "#141413"
    private fun cTextSecondary() = if (isDarkMode) "#B4B2AA" else "#6B6963"
    private fun cPillMuted() = when (themeMode) { 2 -> "#24242C"; 1 -> "#2D2D35"; else -> "#EAE7E0" }

    private fun applyTheme() {
        val bgColor = Color.parseColor(cBgMain()); val textColor = Color.parseColor(cTextPrimary())
        val secColor = Color.parseColor(cTextSecondary()); val mutedIconColor = Color.parseColor(if (isDarkMode) "#E2E8F0" else "#334155")
        window.statusBarColor = bgColor; window.navigationBarColor = bgColor
        updateSystemBarsMode()
        rootLayout.setBackgroundColor(bgColor); llTopBar.setBackgroundColor(bgColor); llBottomOuter.setBackgroundColor(bgColor)
        llUrlPill.elevation = dp(4f); llBottomDock.elevation = dp(12f); llUrlPill.background = roundedBg(cSurface(), 24f, if (etUrl.hasFocus()) accVisible() else cCardStroke(), if (etUrl.hasFocus()) 1.8f else 1.2f); lvSuggestions.background = roundedBg(cSurface(), 18f, cCardStroke(), 1.2f)
        llFindBar.background = roundedBg(cSurface(), 0f, cCardStroke(), 1f); etFindQuery.setTextColor(textColor); etFindQuery.setHintTextColor(secColor); tvFindCount.setTextColor(secColor)
        btnFindPrev.setTextColor(textColor); btnFindNext.setTextColor(textColor); btnFindClose.setColorFilter(textColor)
        llBottomDock.background = roundedBg(cSurface(), 26f, cCardStroke(), 1.2f); ivNewTab.background = gradientBg(accStart(), accEnd(), 14f)
        btnScrollTop.background = gradientBg(accStart(), accEnd(), 18f)
        tvTabCount.background = roundedBg(cSurface(), 6f, accVisible(), 1.8f); tvTabCount.setTextColor(Color.parseColor(accVisible()))
        etUrl.setTextColor(textColor); etUrl.setHintTextColor(secColor); btnQr.setColorFilter(Color.parseColor(accVisible())); btnVoice.setColorFilter(Color.parseColor(accVisible()))
        btnBack.setColorFilter(mutedIconColor); btnForward.setColorFilter(mutedIconColor)
        btnClearUrl.setColorFilter(textColor); btnHistory.setColorFilter(mutedIconColor); btnMenu.setColorFilter(mutedIconColor); ivNewTab.setColorFilter(Color.WHITE)
        val clip = ClipDrawable(gradientBg(accStart(), accEnd(), 2f), Gravity.START, ClipDrawable.HORIZONTAL)
        val ld = LayerDrawable(arrayOf(ColorDrawable(Color.TRANSPARENT), clip)); ld.setId(0, android.R.id.background); ld.setId(1, android.R.id.progress)
        progressBar.progressDrawable = ld
        swipeRefresh.setColorSchemeColors(Color.parseColor(accStart()), Color.parseColor(accEnd()))
        swipeRefresh.setProgressBackgroundColorSchemeColor(Color.parseColor(cSurface()))
        warmTintOverlay.visibility = if (isWarmTint) View.VISIBLE else View.GONE
        updateNavButtons(); for (wv in tabs) { applyWebViewDarkAndDesktop(wv); if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv) }
    }

    private fun applyWebViewDarkAndDesktop(wv: WebView) {
        val settings = wv.settings
        val isHome = wv.url.isNullOrEmpty() || wv.url?.startsWith(HOME_URL) == true
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
        wv.setBackgroundColor(if (isHome) Color.parseColor(cBgMain()) else Color.WHITE)
        settings.userAgentString = if (isDesktopMode) DESKTOP_UA else defaultMobileUa; settings.useWideViewPort = true; settings.loadWithOverviewMode = true; settings.textZoom = textZoomPercent; settings.loadsImagesAutomatically = !isLiteMode; settings.blockNetworkImage = isLiteMode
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
        val isHttps = cur.startsWith("https://") && !cur.startsWith(HOME_URL)
        ivSecurity.setImageResource(if (isHttps) R.drawable.ic_lock else R.drawable.ic_globe)
        ivSecurity.setColorFilter(Color.parseColor(if (isHttps) "#10B981" else cTextSecondary()))
    }

    private fun captureTabPreview(wv: WebView?) {
        if (wv == null || wv.width <= 0 || wv.height <= 0) return
        try {
            val scale = 0.32f
            val bw = (wv.width * scale).toInt().coerceIn(120, 420)
            val bh = (wv.height * scale).toInt().coerceIn(160, 640)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            canvas.scale(bw.toFloat() / wv.width, bh.toFloat() / wv.height)
            canvas.translate(-wv.scrollX.toFloat(), -wv.scrollY.toFloat())
            wv.draw(canvas)
            tabPreviews.put(wv, bmp)?.let { old -> if (!old.isRecycled) old.recycle() }
        } catch (_: Exception) {}
    }

    private fun applyVideoSpeed(wv: WebView?, speed: Float) {
        if (wv == null || wv.url?.startsWith(HOME_URL) == true) return
        val js = "(function(){var s=$speed;window._tbVidSpd=s;function go(){document.querySelectorAll('video,audio').forEach(function(m){try{m.playbackRate=s;}catch(e){}});}go();if(!window._tbSpdInit){window._tbSpdInit=true;document.addEventListener('play',go,true);document.addEventListener('loadedmetadata',go,true);}})();"
        wv.evaluateJavascript(js, null)
    }
    private fun setBarsVisible(show: Boolean, force: Boolean = false) {
        pendingBarShow = null
        if (!force && barsVisible == show) return
        val now = System.currentTimeMillis()
        if (!force && now - lastBarToggleMs < 500) return
        barsVisible = show; lastBarToggleMs = now
        scrollDownAcc = 0; scrollUpAcc = 0
        ignoreScrollUntilMs = now + 400L
        val vis = if (show) View.VISIBLE else View.GONE
        if (llTopBar.visibility != vis) llTopBar.visibility = vis
        if (llBottomOuter.visibility != vis) llBottomOuter.visibility = vis
    }
    private fun saveHistoryAndCloud(title: String, url: String) {
        val t = dbHelper.addHistory(title, url); val uid = auth.currentUser?.uid ?: return
        firestore.collection("users").document(uid).collection("history").add(hashMapOf("title" to title, "url" to url, "time" to t, "timestamp" to System.currentTimeMillis()))
    }
    private fun toggleBookmarkForCurrentPage(): Boolean {
        val wv = getCurrentWebView() ?: return false; val url = wv.url ?: ""
        if (url.isEmpty() || url.startsWith(HOME_URL) || url == "about:blank") { Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show(); return false }
        val uid = auth.currentUser?.uid
        if (dbHelper.isBookmarked(url)) {
            dbHelper.removeBookmark(url)
            if (uid != null) firestore.collection("users").document(uid).collection("bookmarks").whereEqualTo("url", url).get().addOnSuccessListener { s -> for (d in s.documents) d.reference.delete() }
            Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show(); return false
        } else {
            val title = extractGoogleQuery(url) ?: (wv.title?.ifBlank { getDisplayUrl(url) } ?: url); dbHelper.addBookmark(title, url)
            if (uid != null) firestore.collection("users").document(uid).collection("bookmarks").add(hashMapOf("title" to title, "url" to url, "timestamp" to System.currentTimeMillis()))
            Toast.makeText(this, "Saved to Bookmarks!", Toast.LENGTH_SHORT).show(); return true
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

    private fun parseRssDateMs(raw: String): Long {
        val s = raw.trim(); if (s.isEmpty()) return 0L
        val fmts = arrayOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss z", "dd MMM yyyy HH:mm:ss Z", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ssXXX")
        for (f in fmts) {
            try {
                val sdf = java.text.SimpleDateFormat(f, java.util.Locale.US)
                sdf.parse(s)?.let { return it.time }
            } catch (_: Exception) {}
        }
        return 0L
    }

    private fun parseRssFeed(feedUrl: String, defaultSource: String, maxItems: Int = 6): List<NewsItem> {
        val list = mutableListOf<NewsItem>()
        val cutoff = System.currentTimeMillis() - 48L * 3600L * 1000L
        try {
            val conn = URL(feedUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 5000; conn.readTimeout = 5000; conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            val xml = conn.inputStream.bufferedReader().use { it.readText() }; conn.disconnect()
            val parser = XmlPullParserFactory.newInstance().newPullParser(); parser.setInput(StringReader(xml))
            var ev = parser.eventType; var inItem = false; var title = ""; var link = ""; var img = ""; var src = defaultSource; var pubRaw = ""
            val imgRx = Regex("""src=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
            while (ev != XmlPullParser.END_DOCUMENT && list.size < 18) {
                val tag = parser.name?.lowercase() ?: ""
                if (ev == XmlPullParser.START_TAG) {
                    if (tag == "item") { inItem = true; title = ""; link = ""; img = ""; src = defaultSource; pubRaw = "" }
                    else if (inItem && tag == "title") title = parser.nextText()
                    else if (inItem && tag == "link") link = parser.nextText()
                    else if (inItem && tag == "source") src = parser.nextText().ifBlank { defaultSource }
                    else if (inItem && (tag == "pubdate" || tag == "updated" || tag == "date")) pubRaw = parser.nextText()
                    else if (inItem && (tag == "fullimage" || tag == "storyimage")) {
                        val u = parser.nextText().trim(); if (u.startsWith("http") && img.isBlank()) img = u
                    } else if (inItem && (tag == "enclosure" || tag.endsWith("thumbnail") || tag.endsWith("content"))) {
                        val u = parser.getAttributeValue(null, "url") ?: ""; if (u.startsWith("http") && img.isBlank()) img = u
                    } else if (inItem && (tag == "description" || tag.endsWith("encoded"))) {
                        val desc = parser.nextText(); if (img.isBlank()) img = imgRx.find(desc)?.groupValues?.get(1) ?: ""
                    }
                } else if (ev == XmlPullParser.END_TAG && tag == "item" && inItem) {
                    inItem = false
                    val pubMs = parseRssDateMs(pubRaw)
                    if (pubMs > 0L && pubMs < cutoff) { ev = parser.next(); continue }
                    val cleanTitle = title.replace(Regex("<[^>]*>"), "").trim()
                    val cleanImg = img.replace("http://", "https://").trim()
                    if (cleanTitle.isNotBlank() && link.startsWith("http") && cleanImg.startsWith("http") && !cleanImg.contains("1x1") && !cleanImg.contains("pixel")) {
                        list.add(NewsItem(cleanTitle, link.trim(), src, cleanImg, pubMs))
                    }
                }
                ev = parser.next()
            }
        } catch (_: Exception) {}
        return list.sortedByDescending { it.pubMs }.take(maxItems)
    }

    private fun fetchDiscoverNews(targetWv: WebView?, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && cachedNews.isNotEmpty() && lastNewsCat == newsCategory && now - lastNewsFetchMs < 5 * 60 * 1000) return
        val cat = newsCategory
        Thread {
            val feeds = when (cat) {
                "tech" -> listOf(
                    "https://timesofindia.indiatimes.com/rssfeeds/66949542.cms" to "TOI Tech",
                    "https://feeds.feedburner.com/gadgets360-latest" to "Gadgets 360",
                    "https://indianexpress.com/section/technology/feed/" to "Indian Express",
                    "https://www.thehindu.com/sci-tech/technology/feeder/default.rss" to "The Hindu",
                    "https://www.hindustantimes.com/feeds/rss/technology/rssfeed.xml" to "HT Tech",
                    "https://feeds.bbci.co.uk/news/technology/rss.xml" to "BBC Tech"
                )
                "sports" -> listOf(
                    "https://timesofindia.indiatimes.com/rssfeeds/4719148.cms" to "TOI Sports",
                    "https://feeds.feedburner.com/ndtvsports-latest" to "NDTV Sports",
                    "https://www.hindustantimes.com/feeds/rss/cricket/rssfeed.xml" to "HT Cricket",
                    "https://indianexpress.com/section/sports/feed/" to "Indian Express",
                    "https://www.thehindu.com/sport/feeder/default.rss" to "The Hindu",
                    "https://feeds.bbci.co.uk/sport/rss.xml" to "BBC Sport"
                )
                "business" -> listOf(
                    "https://timesofindia.indiatimes.com/rssfeeds/1898055.cms" to "TOI Business",
                    "https://www.livemint.com/rss/markets" to "LiveMint",
                    "https://feeds.feedburner.com/ndtvprofit-latest" to "NDTV Profit",
                    "https://indianexpress.com/section/business/feed/" to "Indian Express",
                    "https://www.thehindu.com/business/feeder/default.rss" to "The Hindu",
                    "https://feeds.bbci.co.uk/news/business/rss.xml" to "BBC Business"
                )
                else -> listOf(
                    "https://timesofindia.indiatimes.com/rssfeedstopstories.cms" to "Times of India",
                    "https://feeds.feedburner.com/ndtvnews-top-stories" to "NDTV",
                    "https://www.hindustantimes.com/feeds/rss/india-news/rssfeed.xml" to "Hindustan Times",
                    "https://www.thehindu.com/feeder/default.rss" to "The Hindu",
                    "https://indianexpress.com/feed/" to "Indian Express",
                    "https://feeds.bbci.co.uk/news/world/rss.xml" to "BBC World"
                )
            }
            val buckets = Array<List<NewsItem>>(feeds.size) { emptyList() }
            val latch = java.util.concurrent.CountDownLatch(feeds.size)
            val pool = Executors.newFixedThreadPool(feeds.size)
            feeds.forEachIndexed { idx, (u, s) ->
                pool.execute {
                    try { buckets[idx] = parseRssFeed(u, s, 6) } finally { latch.countDown() }
                }
            }
            try { latch.await(6, java.util.concurrent.TimeUnit.SECONDS) } catch (_: Exception) {}
            pool.shutdownNow()

            val merged = mutableListOf<NewsItem>()
            val seen = HashSet<String>()
            for (round in 0 until 6) {
                for (b in buckets) {
                    if (round < b.size) {
                        val item = b[round]
                        val key = item.title.lowercase().take(40)
                        if (seen.add(key)) merged.add(item)
                    }
                    if (merged.size >= 18) break
                }
                if (merged.size >= 18) break
            }

            if (merged.isNotEmpty()) {
                synchronized(cachedNews) { cachedNews.clear(); cachedNews.addAll(merged); lastNewsFetchMs = System.currentTimeMillis(); lastNewsCat = cat }
                runOnUiThread { if (targetWv != null && targetWv.url?.startsWith(HOME_URL) == true && isDiscoverEnabled) targetWv.evaluateJavascript("if(window.renderNews) renderNews(${buildNewsJson()});", null) }
            }
        }.start()
    }

    private fun buildOfflineHtml(failedUrl: String, errCode: Int, errDesc: String): String {
        val bg = cBgMain(); val card = cSurface(); val border = cCardStroke()
        val text = cTextPrimary(); val sub = cTextSecondary(); val a1 = accStart()
        val gridDot = if (isDarkMode) "rgba(255,255,255,0.06)" else "rgba(20,20,19,0.07)"
        val safeUrl = escapeHtml(failedUrl)
        val safeDesc = escapeHtml(errDesc)
        return """
            <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
            <style>
              * { box-sizing:border-box; font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif; }
              body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center; padding:12px; background:$bg; color:$text; background-image:radial-gradient($gridDot 1px,transparent 1px); background-size:20px 20px; }
              .box { width:100%; max-width:440px; background:$card; border:1.5px solid $border; border-radius:22px; padding:16px; text-align:center; box-shadow:0 12px 32px rgba(0,0,0,0.10); }
              .top { display:flex; align-items:center; justify-content:space-between; gap:8px; text-align:left; margin-bottom:10px; }
              .kicker { font-size:9.5px; font-weight:800; letter-spacing:1.1px; text-transform:uppercase; color:$a1; }
              h2 { margin:2px 0 0; font-size:17px; font-weight:800; }
              .url { margin:0 0 10px; font-size:11px; color:$sub; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; background:$bg; border:1px solid $border; border-radius:8px; padding:5px 9px; }
              .gwrap { background:#070B14; border:1.5px solid $border; border-radius:16px; padding:8px; margin-bottom:12px; }
              .ghd { display:flex; justify-content:space-between; font-size:10.5px; font-weight:800; letter-spacing:.7px; color:#94A3B8; margin-bottom:6px; padding:0 4px; }
              .ghd b { color:$a1; }
              canvas { width:100%; height:280px; display:block; border-radius:10px; touch-action:none; user-select:none; -webkit-user-select:none; }
              .acts { display:flex; gap:10px; }
              .btn { flex:1; text-decoration:none; padding:11px 10px; border-radius:12px; font-size:13.5px; font-weight:800; color:#fff; background:$a1; display:inline-block; }
              .btn.sec { background:$bg; color:$text; border:1px solid $border; }
            </style></head><body>
              <div class="box">
                <div class="top">
                  <div><div class="kicker">NO CONNECTION &bull; $safeDesc ($errCode)</div><h2>You're Offline</h2></div>
                </div>
                <div class="url">$safeUrl</div>
                <div class="gwrap">
                  <div class="ghd"><span>GALAXY BLASTER</span><span>SCORE <b id="sc">0</b> &bull; BEST <b id="bs">0</b></span></div>
                  <canvas id="g" width="340" height="280"></canvas>
                </div>
                <div class="acts">
                  <a class="btn" href="$safeUrl">Try Again</a>
                  <a class="btn sec" href="$HOME_URL">Go Home</a>
                </div>
              </div>
              <script>
                (function(){
                  var c = document.getElementById('g'), ctx = c.getContext('2d');
                  var scEl = document.getElementById('sc'), bsEl = document.getElementById('bs');
                  var W = 340, H = 280;
                  var best = 0; try { best = parseInt(localStorage.getItem('tb_space_best') || '0', 10) || 0; } catch(e){}
                  bsEl.textContent = best;
                  var state = 'idle', score = 0, last = 0, fireT = 0, spawnT = 0.5, twinT = 0;
                  var sx = W / 2, sy = H - 30, targetX = sx;
                  var bolts = [], rocks = [], sparks = [], orbs = [], stars = [];
                  for(var s = 0; s < 36; s++) stars.push({ x: Math.random()*W, y: Math.random()*H, v: 20 + Math.random()*45, r: 0.7 + Math.random()*1.4 });
                  var keys = { l: false, r: false };

                  function start(){
                    state = 'run'; score = 0; fireT = 0; spawnT = 0.45; twinT = 0;
                    sx = W / 2; targetX = sx; bolts = []; rocks = []; sparks = []; orbs = [];
                    scEl.textContent = '0';
                  }
                  function setTouchX(clientX){
                    var rect = c.getBoundingClientRect();
                    targetX = Math.max(18, Math.min(W - 18, (clientX - rect.left) * (W / rect.width)));
                  }
                  c.addEventListener('pointerdown', function(e){ e.preventDefault(); setTouchX(e.clientX); if(state !== 'run') start(); });
                  c.addEventListener('pointermove', function(e){ if(state === 'run' && (e.buttons !== 0 || e.pointerType === 'touch')){ e.preventDefault(); setTouchX(e.clientX); } });
                  document.addEventListener('keydown', function(e){
                    if(e.code === 'ArrowLeft' || e.code === 'KeyA') keys.l = true;
                    if(e.code === 'ArrowRight' || e.code === 'KeyD') keys.r = true;
                    if(e.code === 'Space' && state !== 'run'){ e.preventDefault(); start(); }
                  });
                  document.addEventListener('keyup', function(e){
                    if(e.code === 'ArrowLeft' || e.code === 'KeyA') keys.l = false;
                    if(e.code === 'ArrowRight' || e.code === 'KeyD') keys.r = false;
                  });

                  function boom(x, y, col, n){
                    for(var i = 0; i < n; i++){
                      var ang = Math.random() * Math.PI * 2, spd = 40 + Math.random() * 130;
                      sparks.push({ x: x, y: y, vx: Math.cos(ang)*spd, vy: Math.sin(ang)*spd, life: 0.42, col: col });
                    }
                  }

                  function step(now){
                    if(!last) last = now;
                    var dt = Math.min(0.05, (now - last) / 1000); last = now;
                    ctx.fillStyle = '#070B14'; ctx.fillRect(0, 0, W, H);

                    for(var i = 0; i < stars.length; i++){
                      var st = stars[i]; st.y += st.v * dt * (state === 'run' ? 1.5 : 0.6);
                      if(st.y > H){ st.y = -2; st.x = Math.random()*W; }
                      ctx.fillStyle = 'rgba(226,232,240,0.55)'; ctx.fillRect(st.x, st.y, st.r, st.r);
                    }

                    if(state === 'run'){
                      if(keys.l) targetX = Math.max(18, targetX - 240 * dt);
                      if(keys.r) targetX = Math.min(W - 18, targetX + 240 * dt);
                      sx += (targetX - sx) * Math.min(1, dt * 18);

                      if(twinT > 0) twinT -= dt;
                      fireT -= dt;
                      if(fireT <= 0){
                        if(twinT > 0){
                          bolts.push({ x: sx - 8, y: sy - 10 }); bolts.push({ x: sx + 8, y: sy - 10 });
                          fireT = 0.13;
                        } else {
                          bolts.push({ x: sx, y: sy - 12 }); fireT = 0.17;
                        }
                      }

                      spawnT -= dt;
                      if(spawnT <= 0){
                        var big = Math.random() < 0.25 + Math.min(0.25, score * 0.0005);
                        var rad = big ? (16 + Math.random()*6) : (10 + Math.random()*5);
                        var hp = big ? 3 : 1;
                        rocks.push({ x: rad + Math.random()*(W - rad*2), y: -rad, r: rad, hp: hp, maxHp: hp, vy: (big ? 72 : 105) + Math.min(130, score * 0.28), vx: (Math.random()-0.5)*36 });
                        spawnT = Math.max(0.24, 0.72 - score * 0.0008);
                      }

                      for(var b = bolts.length - 1; b >= 0; b--){
                        bolts[b].y -= 420 * dt;
                        if(bolts[b].y < -10) bolts.splice(b, 1);
                      }

                      for(var o = orbs.length - 1; o >= 0; o--){
                        var ob = orbs[o]; ob.y += 90 * dt;
                        if(ob.y > H + 14){ orbs.splice(o, 1); continue; }
                        if(Math.hypot(ob.x - sx, ob.y - sy) < 22){ twinT = 7; boom(ob.x, ob.y, '#10B981', 10); orbs.splice(o, 1); }
                      }

                      for(var r = rocks.length - 1; r >= 0; r--){
                        var rk = rocks[r]; rk.y += rk.vy * dt; rk.x += rk.vx * dt;
                        if(rk.x < rk.r || rk.x > W - rk.r) rk.vx *= -1;
                        if(rk.y > H + rk.r + 6){ rocks.splice(r, 1); continue; }

                        var hit = false;
                        for(var b2 = bolts.length - 1; b2 >= 0; b2--){
                          if(Math.hypot(bolts[b2].x - rk.x, bolts[b2].y - rk.y) < rk.r + 4){
                            bolts.splice(b2, 1); rk.hp--;
                            if(rk.hp <= 0){
                              hit = true; score += rk.maxHp * 10; scEl.textContent = score;
                              if(score > best){ best = score; bsEl.textContent = best; try { localStorage.setItem('tb_space_best', best); } catch(e){} }
                              boom(rk.x, rk.y, rk.maxHp > 1 ? '#F59E0B' : '$a1', 12);
                              if(Math.random() < 0.12) orbs.push({ x: rk.x, y: rk.y });
                              rocks.splice(r, 1);
                            } else {
                              boom(rk.x, rk.y, '#F8FAFC', 4);
                            }
                            break;
                          }
                        }
                        if(!hit && Math.hypot(rk.x - sx, rk.y - sy) < rk.r + 11){
                          boom(sx, sy, '#EF4444', 22); state = 'over';
                        }
                      }
                    }

                    for(var sp = sparks.length - 1; sp >= 0; sp--){
                      var p = sparks[sp]; p.x += p.vx * dt; p.y += p.vy * dt; p.life -= dt;
                      if(p.life <= 0){ sparks.splice(sp, 1); continue; }
                      ctx.globalAlpha = Math.max(0, p.life * 2.2);
                      ctx.fillStyle = p.col; ctx.fillRect(p.x, p.y, 3, 3);
                    }
                    ctx.globalAlpha = 1;

                    ctx.fillStyle = twinT > 0 ? '#10B981' : '#38BDF8';
                    for(var bi = 0; bi < bolts.length; bi++) ctx.fillRect(bolts[bi].x - 1.5, bolts[bi].y - 6, 3, 12);

                    for(var oi = 0; oi < orbs.length; oi++){
                      ctx.fillStyle = '#10B981'; ctx.beginPath(); ctx.arc(orbs[oi].x, orbs[oi].y, 7, 0, Math.PI*2); ctx.fill();
                      ctx.fillStyle = '#fff'; ctx.font = 'bold 9px sans-serif'; ctx.textAlign = 'center'; ctx.fillText('2X', orbs[oi].x, orbs[oi].y + 3);
                    }

                    for(var ri = 0; ri < rocks.length; ri++){
                      var r2 = rocks[ri];
                      ctx.fillStyle = r2.maxHp > 1 ? '#F59E0B' : '#94A3B8';
                      ctx.beginPath(); ctx.arc(r2.x, r2.y, r2.r, 0, Math.PI*2); ctx.fill();
                      ctx.strokeStyle = 'rgba(255,255,255,0.28)'; ctx.lineWidth = 1.5; ctx.stroke();
                      if(r2.hp > 1){ ctx.fillStyle = '#0F172A'; ctx.font = 'bold 11px sans-serif'; ctx.textAlign = 'center'; ctx.fillText(r2.hp, r2.x, r2.y + 4); }
                    }

                    // Player jet
                    ctx.fillStyle = '$a1';
                    ctx.beginPath(); ctx.moveTo(sx, sy - 14); ctx.lineTo(sx - 13, sy + 10); ctx.lineTo(sx, sy + 5); ctx.lineTo(sx + 13, sy + 10); ctx.closePath(); ctx.fill();
                    ctx.fillStyle = '#fff'; ctx.beginPath(); ctx.arc(sx, sy - 2, 3, 0, Math.PI*2); ctx.fill();

                    if(state !== 'run'){
                      ctx.fillStyle = 'rgba(15,23,42,0.78)';
                      ctx.fillRect(46, H/2 - 26, W - 92, 52);
                      ctx.strokeStyle = '$a1'; ctx.lineWidth = 1.5; ctx.strokeRect(46, H/2 - 26, W - 92, 52);
                      ctx.fillStyle = '#fff'; ctx.font = 'bold 13px sans-serif'; ctx.textAlign = 'center';
                      ctx.fillText(state === 'idle' ? 'DRAG & TAP TO LAUNCH' : 'GAME OVER • TAP TO RETRY', W/2, H/2 + 5);
                    }
                    requestAnimationFrame(step);
                  }
                  requestAnimationFrame(step);
                })();
              </script>
            </body></html>
        """.trimIndent()
    }

        private fun buildHomeHtml(): String {
        val bg = cBgMain()
        val customWallFile = File(filesDir, "home_wall.jpg")
        val hasPhoto = homeWall == 6 && customWallFile.exists()
        val text = if (hasPhoto) "#F8FAFC" else cTextPrimary()
        val sub = if (hasPhoto) "#CBD5E1" else cTextSecondary()
        val muted = cPillMuted()
        val border = if (hasPhoto) "rgba(255,255,255,0.20)" else cCardStroke()
        val glass = if (hasPhoto) "rgba(12,12,18,0.58)" else if (isDarkMode) "rgba(22,22,28,0.68)" else "rgba(255,255,255,0.74)"
        val glassStrong = if (hasPhoto) "rgba(18,18,26,0.76)" else if (isDarkMode) "rgba(26,26,34,0.84)" else "rgba(255,255,255,0.90)"
        val gridDot = if (isDarkMode) "rgba(255,255,255,0.08)" else "rgba(20,20,19,0.09)"
        val a1 = accStart(); val a1Txt = accVisible(); val bms = dbHelper.getAllBookmarks().take(6)

        val wallCss = if (hasPhoto) {
            val b64 = Base64.encodeToString(customWallFile.readBytes(), Base64.NO_WRAP)
            "background-image: linear-gradient(rgba(10,10,16,0.38), rgba(10,10,16,0.58)), url('data:image/jpeg;base64,$b64'); background-size: cover; background-position: center; background-attachment: fixed;"
        } else when (homeWall) {
            1 -> "background-image: linear-gradient(150deg, ${a1}4D 0%, rgba(236,72,153,0.28) 50%, rgba(139,92,246,0.30) 100%); background-attachment: fixed;"
            2 -> "background-image: radial-gradient(circle at 15% 12%, rgba(16,185,129,0.38) 0%, transparent 50%), radial-gradient(circle at 85% 80%, rgba(14,165,233,0.35) 0%, transparent 52%); background-attachment: fixed;"
            3 -> "background-image: linear-gradient(to right, $gridDot 1px, transparent 1px), linear-gradient(to bottom, $gridDot 1px, transparent 1px), radial-gradient(circle at 50% 0%, ${a1}42 0%, transparent 58%); background-size: 26px 26px, 26px 26px, 100% 100%; background-attachment: fixed;"
            4 -> "background-image: radial-gradient($gridDot 1.2px, transparent 1.2px); background-size: 20px 20px;"
            5 -> "background-image: none;"
            else -> "background-image: radial-gradient(circle at 12% 8%, ${a1}55 0%, transparent 50%), radial-gradient(circle at 88% 22%, rgba(99,102,241,0.38) 0%, transparent 48%), radial-gradient(circle at 50% 95%, rgba(236,72,153,0.25) 0%, transparent 55%); background-attachment: fixed;"
        }

        fun makeTile(name: String, url: String): String {
            val host = try { Uri.parse(url).host ?: "google.com" } catch (_: Exception) { "google.com" }
            val fav = "https://www.google.com/s2/favicons?domain=${escapeHtml(host)}&sz=128"
            val g = getAvatarGradient(url); val ltr = escapeHtml(name.firstOrNull()?.uppercaseChar()?.toString() ?: "W")
            return """<a class="etile" href="${escapeHtml(url)}"><div class="eico"><img class="fav" src="$fav" onload="fixFav(this,'${escapeHtml(host)}',true)" onerror="fixFav(this,'${escapeHtml(host)}',false)" /><div class="fb" style="display:none;background:linear-gradient(135deg,${g.first},${g.second})">$ltr</div></div><span class="elbl">${escapeHtml(name)}</span></a>"""
        }

        val topHtml = getPinnedSites().joinToString("") { makeTile(it.first, it.second) }
        val bmSection = if (bms.isNotEmpty()) """<div class="sec-hd"><span>BOOKMARKS</span></div><div class="glass-box"><div class="hrail">${bms.joinToString("") { makeTile(it.title, it.url) }}</div></div>""" else ""
        fun catTab(id: String, label: String) = """<button class="ctab${if (newsCategory == id) " active" else ""}" onclick="selCat('$id', this)">$label</button>"""
        val discSection = if (isDiscoverEnabled) {
            """<div class="sec-hd"><span>DISCOVER FEED</span><button class="mini-btn" onclick="AndroidHomeBridge.toggleDiscover()">HIDE</button></div><div class="ctabs">${catTab("top","Top")}${catTab("tech","Tech")}${catTab("sports","Sports")}${catTab("business","Business")}</div><div id="newsFeed" class="news-list"><div class="nload">Loading stories...</div></div>"""
        } else """<div class="disc-off"><span>DISCOVER FEED HIDDEN</span><button class="mini-btn" onclick="AndroidHomeBridge.toggleDiscover()">SHOW</button></div>"""
        val initialNews = if (isDiscoverEnabled) buildNewsJson() else "[]"

        return """
            <!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0"><meta name="color-scheme" content="${if (isDarkMode) "dark" else "light"}">
            <style>
              * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; }
              body { margin: 0; padding: 14px 15px 38px; min-height: 100vh; color: $text; background-color: $bg; $wallCss }
              .main { width: 100%; max-width: 480px; margin: 0 auto; }
              .top-pills { display: flex; justify-content: space-between; align-items: center; margin-bottom: 14px; }
              .ed-pill { background: $glassStrong; backdrop-filter: blur(14px); -webkit-backdrop-filter: blur(14px); border: 1px solid $border; color: $text; padding: 6px 12px; border-radius: 99px; font-size: 11px; font-weight: 700; }
              .hero-center { text-align: center; padding: 18px 16px 20px; border-radius: 24px; background: $glass; backdrop-filter: blur(18px); -webkit-backdrop-filter: blur(18px); border: 1px solid $border; margin-bottom: 14px; box-shadow: 0 10px 30px rgba(0,0,0,0.08); }
              .ed-kicker { font-size: 10.5px; font-weight: 800; letter-spacing: 1.6px; text-transform: uppercase; color: $a1Txt; margin-bottom: 4px; }
              .ed-clk { font-size: 46px; font-weight: 800; letter-spacing: -1.8px; line-height: 1.05; }
              .ed-dt { font-size: 11.5px; font-weight: 600; color: $sub; margin-top: 4px; }
              .swrap { position: relative; z-index: 60; margin-bottom: 20px; }
              .sbox { width: 100%; display: flex; align-items: center; background: $glassStrong; backdrop-filter: blur(18px); -webkit-backdrop-filter: blur(18px); border: 1.5px solid $border; border-radius: 99px; padding: 5px 5px 5px 18px; margin-bottom: 0; box-shadow: 0 8px 24px rgba(0,0,0,0.08); }
              .qsug { display: none; position: absolute; left: 0; right: 0; top: calc(100% + 6px); z-index: 50; background: $glassStrong; backdrop-filter: blur(18px); -webkit-backdrop-filter: blur(18px); border: 1.5px solid $border; border-radius: 18px; padding: 6px; box-shadow: 0 12px 30px rgba(0,0,0,0.14); max-height: 250px; overflow-y: auto; }
              .qsug-it { display: flex; align-items: center; gap: 10px; padding: 10px 12px; border-radius: 12px; color: $text; font-size: 13.5px; font-weight: 600; cursor: pointer; }
              .qsug-it:active { background: $muted; }
              .qsug-ico { opacity: .75; font-size: 13px; flex-shrink: 0; }
              .qsug-txt { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
              .qsug-fill { border: none; background: transparent; color: $sub; font-size: 14px; padding: 2px 6px; font-weight: 700; }
              .sbox:focus-within { border-color: $a1; }
              .sbox input { flex: 1; border: none; outline: none; background: transparent; color: $text; font-size: 14.5px; min-width: 0; }
              .sbox input::placeholder { color: $sub; }
              .sbox button { border: none; border-radius: 99px; background: $a1; color: #fff; font-weight: 800; padding: 10px 18px; font-size: 12px; letter-spacing: 0.4px; }
              .sec-hd { display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px; padding: 0 4px; }
              .sec-hd span { font-size: 10.5px; font-weight: 800; letter-spacing: 1.2px; color: $sub; }
              .mini-btn { border: 1px solid $border; background: $glassStrong; color: $sub; font-size: 10px; font-weight: 800; letter-spacing: 0.6px; padding: 4px 10px; border-radius: 99px; }
              .glass-box { background: $glass; backdrop-filter: blur(16px); -webkit-backdrop-filter: blur(16px); border: 1px solid $border; border-radius: 22px; padding: 14px 10px; margin-bottom: 20px; }
              .grid4 { display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px 6px; }
              .hrail { display: flex; gap: 10px; overflow-x: auto; scrollbar-width: none; }
              .hrail::-webkit-scrollbar { display: none; }
              .hrail .etile { flex: 0 0 68px; }
              .etile { text-decoration: none; color: $text; display: flex; flex-direction: column; align-items: center; transition: transform .12s; }
              .etile:active { transform: scale(0.91); }
              @keyframes fadeUp { from { opacity: 0; transform: translateY(10px); } to { opacity: 1; transform: translateY(0); } }
              .main > * { animation: fadeUp .26s ease-out both; }
              .erow, .hero-news { transition: transform .14s ease, opacity .14s ease; }
              .erow:active, .hero-news:active { transform: scale(0.985); }
              .ctab, .ed-pill, .mini-btn { transition: transform .12s ease, background-color .16s ease, color .16s ease; }
              .ctab:active, .ed-pill:active, .mini-btn:active { transform: scale(0.94); }
              .eico { width: 50px; height: 50px; border-radius: 17px; background: $glassStrong; border: 1px solid $border; display: flex; align-items: center; justify-content: center; margin-bottom: 6px; overflow: hidden; box-shadow: 0 4px 12px rgba(0,0,0,0.06); }
              ${if (isDarkMode) ".fav { width: 32px; height: 32px; padding: 4px; border-radius: 10px; background: rgba(255,255,255,0.92); object-fit: contain; }" else ".fav { width: 24px; height: 24px; border-radius: 6px; object-fit: contain; }"}
              .fb { width: 50px; height: 50px; align-items: center; justify-content: center; color: #fff; font-weight: 800; font-size: 17px; }
              .elbl { font-size: 11px; font-weight: 600; max-width: 68px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
              .ctabs { display: flex; gap: 8px; margin-bottom: 14px; overflow-x: auto; scrollbar-width: none; }
              .ctab { background: $glass; border: 1px solid $border; border-radius: 99px; padding: 6px 14px; font-size: 12px; font-weight: 700; color: $sub; }
              .ctab.active { color: #fff; background: $a1; border-color: $a1; }
              .news-list { display: flex; flex-direction: column; gap: 10px; }
              .hero-news { position: relative; border-radius: 20px; overflow: hidden; height: 210px; display: block; text-decoration: none; border: 1px solid $border; margin-bottom: 2px; box-shadow: 0 10px 26px rgba(0,0,0,0.14); }
              .hero-news img { width: 100%; height: 100%; object-fit: cover; display: block; }
              .hero-ov { position: absolute; inset: 0; background: linear-gradient(to top, rgba(10,10,14,0.92) 12%, rgba(10,10,14,0.16) 65%, transparent); display: flex; flex-direction: column; justify-content: flex-end; padding: 16px; }
              .hero-src { display: inline-block; align-self: flex-start; font-size: 9.5px; font-weight: 800; letter-spacing: 0.7px; text-transform: uppercase; color: #fff; background: $a1; padding: 3px 9px; border-radius: 99px; margin-bottom: 6px; }
              .hero-h { color: #fff; font-size: 16.5px; font-weight: 700; line-height: 1.32; }
              .erow { display: flex; gap: 12px; align-items: center; padding: 12px; background: $glass; backdrop-filter: blur(14px); -webkit-backdrop-filter: blur(14px); border: 1px solid $border; border-radius: 18px; text-decoration: none; color: $text; }
              .erow-txt { flex: 1; min-width: 0; }
              .erow-src { font-size: 10px; font-weight: 800; text-transform: uppercase; letter-spacing: 0.6px; color: $a1Txt; margin-bottom: 4px; }
              .erow-h { font-size: 13.5px; font-weight: 700; line-height: 1.38; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
              .erow-img { width: 88px; height: 70px; border-radius: 12px; object-fit: cover; flex-shrink: 0; background: $muted; }
              .nload { text-align: center; padding: 20px; font-size: 12px; color: $sub; background: $glass; border: 1px dashed $border; border-radius: 16px; }
              .disc-off { display: flex; align-items: center; justify-content: space-between; background: $glass; border: 1px solid $border; border-radius: 16px; padding: 12px 14px; font-size: 11px; font-weight: 700; letter-spacing: 0.5px; color: $sub; }
            </style></head><body>
              <div class="main">
                <div class="top-pills">
                  <div class="ed-pill">🛡 ${blockedAdsCount.get()} Blocked</div>
                  <button class="ed-pill" onclick="AndroidHomeBridge.openNotes()">📝 Notes</button>
                </div>
                <div class="hero-center">
                  <div class="ed-kicker">TASADDUQUE'S BROWSER</div>
                  <div id="clkBig" class="ed-clk">--:--</div>
                  <div id="dtSub" class="ed-dt">TODAY</div>
                </div>
                <div class="swrap"><form class="sbox" onsubmit="goSearch(event)"><input id="q" type="text" placeholder="Search ${ENGINES[engineIdx].name} or enter URL..." autocomplete="off"><button type="submit">GO</button></form><div id="qSug" class="qsug"></div></div>
                <div class="sec-hd"><span>QUICK ACCESS</span><button class="mini-btn" onclick="AndroidHomeBridge.editQuickAccess()">✎ EDIT</button></div>
                <div class="glass-box"><div class="grid4">$topHtml</div></div>$bmSection$discSection
              </div>
              <script>
                function fixFav(el,h,ok){ var s=parseInt(el.getAttribute('data-st')||'0',10); if(ok&&(s===0?el.naturalWidth>16:el.naturalWidth>0))return; if(s===0){el.setAttribute('data-st','1');el.src='https://'+h+'/favicon.ico';} else if(s===1){el.setAttribute('data-st','2');el.src='https://icons.duckduckgo.com/ip3/'+h+'.ico';} else{el.style.display='none';if(el.nextElementSibling)el.nextElementSibling.style.display='flex';} }
                function updClk(){ var d=new Date(), h=d.getHours(), g=h<12?'GOOD MORNING':(h<17?'GOOD AFTERNOON':'GOOD EVENING'); document.getElementById('clkBig').innerText=d.toLocaleTimeString([],{hour:'2-digit',minute:'2-digit',hour12:false}); document.getElementById('dtSub').innerText=g+' • '+d.toLocaleDateString([],{weekday:'short',month:'short',day:'numeric'}); }
                updClk(); setInterval(updClk, 15000);
                function goSearch(e){ e.preventDefault(); var v=document.getElementById('q').value.trim(); if(!v)return; if(v.indexOf(' ')===-1&&(v.indexOf('http://')===0||v.indexOf('https://')===0))window.location.href=v; else if(v.indexOf(' ')===-1&&v.indexOf('.')>0)window.location.href='https://'+v; else window.location.href='${ENGINES[engineIdx].searchUrl}'+encodeURIComponent(v); }
                function selCat(c, el){ document.querySelectorAll('.ctab').forEach(function(x){x.classList.remove('active');}); el.classList.add('active'); var box=document.getElementById('newsFeed'); if(box) box.innerHTML='<div class="nload">Loading stories...</div>'; AndroidHomeBridge.loadCategory(c); }
                function esc(t){ var d=document.createElement('div'); d.textContent=t; return d.innerHTML; }
                window.renderNews = function(arr){
                  var box = document.getElementById('newsFeed'); if(!box) return;
                  if(!arr || arr.length === 0){ box.innerHTML = '<div class="nload">No stories available right now.</div>'; return; }
                  box.innerHTML = arr.map(function(n, idx){
                    var u = n.url.replace(/"/g,'&quot;'), im = n.img.replace(/"/g,'&quot;');
                    if(idx === 0) return '<a class="hero-news" href="'+u+'"><img src="'+im+'" onerror="this.style.display=\'none\'" /><div class="hero-ov"><div class="hero-src">'+esc(n.source)+'</div><div class="hero-h">'+esc(n.title)+'</div></div></a>';
                    return '<a class="erow" href="'+u+'"><div class="erow-txt"><div class="erow-src">'+esc(n.source)+'</div><div class="erow-h">'+esc(n.title)+'</div></div><img class="erow-img" src="'+im+'" onerror="this.style.display=\'none\'" /></a>';
                  }).join('');
                };
                var initN = $initialNews; if(initN && initN.length > 0) window.renderNews(initN);
                (function(){
                  var qIn = document.getElementById('q'), qBox = document.getElementById('qSug');
                  if(!qIn || !qBox) return;
                  function updHomeSug(e){
                    var v = qIn.value.trim();
                    if(!v){ qBox.style.display='none'; qBox.innerHTML=''; return; }
                    var arr = [];
                    try { arr = JSON.parse(AndroidHomeBridge.searchHistory(v) || '[]'); } catch(err){}
                    var isForward = e && e.type === 'input' && (!e.inputType || e.inputType.indexOf('delete') !== 0);
                    if(isForward && v.length >= 2 && arr.length > 0 && qIn.selectionStart === qIn.value.length && qIn.selectionEnd === qIn.value.length){
                      var vl = v.toLowerCase(), topT = '';
                      for(var k = 0; k < arr.length; k++){
                        var cand = arr[k].t || '';
                        if(cand.length > v.length && cand.toLowerCase().indexOf(vl) === 0){ topT = cand; break; }
                      }
                      if(topT){ qIn.value = v + topT.slice(v.length); qIn.setSelectionRange(v.length, qIn.value.length); }
                    }
                    if(!arr.length){ qBox.style.display='none'; qBox.innerHTML=''; return; }
                    qBox.innerHTML = arr.map(function(it){
                      var u = (it.u||'').replace(/"/g,'&quot;'), t = esc(it.t||'');
                      return '<div class="qsug-it" data-u="'+u+'" data-t="'+t.replace(/"/g,'&quot;')+'"><span class="qsug-ico">&#128338;</span><span class="qsug-txt">'+t+'</span><button type="button" class="qsug-fill">&#8598;</button></div>';
                    }).join('');
                    qBox.style.display='block';
                  }
                  qIn.addEventListener('input', updHomeSug);
                  qIn.addEventListener('focus', updHomeSug);
                  qBox.addEventListener('click', function(e){
                    var row = e.target.closest('.qsug-it'); if(!row) return;
                    if(e.target.classList.contains('qsug-fill')){ qIn.value = row.getAttribute('data-t'); qIn.focus(); updHomeSug(); return; }
                    window.location.href = row.getAttribute('data-u');
                  });
                  document.addEventListener('click', function(e){ if(!e.target.closest('.swrap')) qBox.style.display='none'; });
                })();
              </script>
            </body></html>
        """.trimIndent()
    }

    private fun loadHomePage(webView: WebView) {
        setBarsVisible(true, force = true)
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
        btnCopy.setOnClickListener { val cl = cleanTrackingUrl(target); (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Link", cl)); Toast.makeText(this, "Copied!", Toast.LENGTH_SHORT).show(); dialog.dismiss() }
        btnShare.setOnClickListener { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, cleanTrackingUrl(target)) }, "Share via")); dialog.dismiss() }
        dialog.show()
    }

    private fun createNewTab(url: String?): WebView {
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

        var touchStartX = 0f; var touchStartY = 0f; var touchStartScrollY = 0; var maxPointers = 1
        webView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isWebViewTouching = true; pendingBarShow = null
                    touchStartX = event.x; touchStartY = event.y; touchStartScrollY = webView.scrollY; maxPointers = 1
                }
                MotionEvent.ACTION_POINTER_DOWN -> { maxPointers = maxOf(maxPointers, event.pointerCount) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isWebViewTouching = false
                    val pending = pendingBarShow; pendingBarShow = null
                    if (pending != null) {
                        setBarsVisible(pending, force = pending)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP && maxPointers == 1 && webView == getCurrentWebView()
                        && webView.url?.startsWith(HOME_URL) != true && llFindBar.visibility != View.VISIBLE
                        && !etUrl.hasFocus() && webView !in loadingTabs && webView.scrollY == touchStartScrollY) {
                        val dyTouch = event.y - touchStartY; val dxTouch = abs(event.x - touchStartX)
                        val contentPx = webView.contentHeight * resources.displayMetrics.density
                        if (abs(dyTouch) > dp(56f) && abs(dyTouch) > dxTouch * 1.4f && contentPx >= webView.height * 0.85f) {
                            if (dyTouch < 0 && barsVisible) setBarsVisible(false)
                            else if (dyTouch > 0 && !barsVisible) setBarsVisible(true, force = true)
                        }
                    }
                }
            }
            false
        }

        webView.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            if (webView != getCurrentWebView()) return@setOnScrollChangeListener
            setScrollTopVisible(scrollY > 450)
            val isHome = webView.url?.startsWith(HOME_URL) == true
            if (isHome || llFindBar.visibility == View.VISIBLE || etUrl.hasFocus()) { setBarsVisible(true, force = true); return@setOnScrollChangeListener }
            if (webView in loadingTabs) return@setOnScrollChangeListener
            val now = System.currentTimeMillis()
            if (now < ignoreScrollUntilMs) {
                if (scrollY <= 15 && !barsVisible) setBarsVisible(true, force = true)
                return@setOnScrollChangeListener
            }
            val dy = scrollY - oldScrollY
            val downThresh = dp(52f).toInt()
            val upThresh = dp(44f).toInt()
            val topSnap = dp(16f).toInt()
            if (dy > 0) {
                scrollUpAcc = 0; scrollDownAcc += dy
                if (scrollDownAcc > downThresh && scrollY > dp(90f).toInt() && webView.canScrollVertically(1)) {
                    if (isWebViewTouching) { if (barsVisible) pendingBarShow = false }
                    else setBarsVisible(false)
                }
            } else if (dy < 0) {
                scrollDownAcc = 0; scrollUpAcc += (-dy)
                if (scrollUpAcc > upThresh || scrollY <= topSnap) {
                    if (isWebViewTouching) { if (!barsVisible) pendingBarShow = true }
                    else setBarsVisible(true, force = true)
                }
            }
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
                if (isAdBlockEnabled && isAdHost(request?.url)) { blockedAdsCount.incrementAndGet(); if (view != null) { val h = request?.url?.host?.removePrefix("www."); if (!h.isNullOrBlank()) synchronized(tabBlockedHosts) { tabBlockedHosts.getOrPut(view) { Collections.synchronizedSet(linkedSetOf()) }.add(h) } }; return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) }
                return super.shouldInterceptRequest(view, request)
            }
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val targetUrl = request?.url.toString()
                if (targetUrl.startsWith(HOME_URL)) { view?.let { loadHomePage(it) }; return true }
                if (targetUrl.lowercase().substringBefore("?").substringBefore("#").endsWith(".pdf")) { openInlinePdf(targetUrl, null, URLUtil.guessFileName(targetUrl, null, "application/pdf")); return true }
                if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
                    val origin = view?.let { externalAppTabs[it] }
                    if (origin != null && request?.isForMainFrame != false && tryLaunchExternalHttps(targetUrl, origin, request?.isRedirect == true, request?.hasGesture() == true)) {
                        finishExternalAuthTab(view); return true
                    }
                    return false
                }
                return handleExternalSchemeOrIntent(view, targetUrl)
            }
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { super.onPageStarted(view, url, favicon); if (view != null) { loadingTabs.add(view); synchronized(tabBlockedHosts) { tabBlockedHosts[view]?.clear() }; view.setBackgroundColor(if (url?.startsWith(HOME_URL) == true) Color.parseColor(cBgMain()) else Color.WHITE) }; if (view == getCurrentWebView()) { swipeRefresh.isRefreshing = false; scrollDownAcc = 0; scrollUpAcc = 0; setBarsVisible(true, force = true); if (!etUrl.hasFocus() && !url.isNullOrEmpty()) { suppressSuggestChange = true; etUrl.setText(getDisplayUrl(url)); suppressSuggestChange = false }; updateNavButtons() } }
            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                super.onPageFinished(view, loadedUrl); if (view != null) loadingTabs.remove(view)
                if (!loadedUrl.isNullOrEmpty() && loadedUrl != "about:blank") {
                    CookieManager.getInstance().flush()
                    if (loadedUrl.startsWith(HOME_URL)) view?.clearHistory()
                    if (isDarkMode && !loadedUrl.startsWith(HOME_URL)) view?.evaluateJavascript("(function(){try{var b=document.body,h=document.documentElement;if(!b)return;var bc=getComputedStyle(b).backgroundColor,hc=getComputedStyle(h).backgroundColor,tc=getComputedStyle(b).color;function lum(s){var m=s&&s.match(/\\d+/g);if(!m||m.length<3)return -1;if(m.length>=4&&parseFloat(m[3])===0)return -1;return 0.299*m[0]+0.587*m[1]+0.114*m[2];}var bl=lum(bc);if(bl<0)bl=lum(hc);var tl=lum(tc);if(bl<0&&tl>160){h.style.backgroundColor='#121214';b.style.backgroundColor='#121214';}else if(bl>=0&&bl<70&&tl>=0&&tl<80){b.style.color='#E5E7EB';}}catch(e){}})();", null)
                    if (isDesktopMode && !loadedUrl.startsWith(HOME_URL)) view?.evaluateJavascript("(function(){var m=document.querySelector('meta[name=\"viewport\"]');if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}m.setAttribute('content','width=1280, initial-scale=0.35');})();", null)
                    if (view == getCurrentWebView()) { swipeRefresh.isRefreshing = false;
                        if (!etUrl.hasFocus()) { suppressSuggestChange = true; etUrl.setText(getDisplayUrl(loadedUrl)); suppressSuggestChange = false }
                        updateNavButtons()
                    }
                    if (!loadedUrl.startsWith(HOME_URL)) {
                        view?.evaluateJavascript("document.contentType") { ct -> if (ct?.contains("pdf", true) == true) openInlinePdf(loadedUrl, null, URLUtil.guessFileName(loadedUrl, null, "application/pdf")) }
                        if (view?.tag != loadedUrl) { view?.tag = loadedUrl; val rawT = view?.title?.trim() ?: ""
                            val safeT = extractGoogleQuery(loadedUrl) ?: (if (!isBadTitle(rawT)) rawT else getDisplayUrl(loadedUrl).ifBlank { loadedUrl })
                            if (!loadedUrl.startsWith("https://mybrowser.local", true) && !isBadTitle(rawT)) saveHistoryAndCloud(safeT, loadedUrl)
                            else if (extractGoogleQuery(loadedUrl) != null) saveHistoryAndCloud(safeT, loadedUrl) }
                        if (videoSpeed != 1.0f) applyVideoSpeed(view, videoSpeed)
                        injectCookieBlocker(view)
                        if (view == getCurrentWebView()) view?.postDelayed({ captureTabPreview(view) }, 220)
                    }
                }
            }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame != true || view == null) return; if (view == getCurrentWebView()) swipeRefresh.isRefreshing = false
                val failedUrl = request.url?.toString() ?: return
                if (failedUrl.startsWith(HOME_URL) || failedUrl == "about:blank") return
                val errDesc = error?.description?.toString() ?: "Connection failed"
                if (errDesc.contains("ERR_ABORTED", true)) return
                val html = buildOfflineHtml(failedUrl, error?.errorCode ?: -2, errDesc)
                view.post { view.loadDataWithBaseURL(failedUrl, html, "text/html", "UTF-8", failedUrl) }
            }

        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view != getCurrentWebView()) return
                if (newProgress < 100) {
                    progressBar.animate().cancel(); progressBar.tag = null
                    progressBar.alpha = 1f; progressBar.visibility = View.VISIBLE; progressBar.progress = newProgress
                } else if (progressBar.visibility == View.VISIBLE && progressBar.tag != "fading") {
                    progressBar.progress = 100; progressBar.tag = "fading"
                    progressBar.animate().alpha(0f).setDuration(180).withEndAction { progressBar.tag = null; progressBar.visibility = View.GONE; progressBar.alpha = 1f }.start()
                }
            }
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
                    AlertDialog.Builder(this@MainActivity).setTitle("Camera Permission").setMessage("Allow this website to access your camera?")
                        .setPositiveButton("Allow") { _, _ -> if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else { pendingWebPermissionRequest = request; cameraPermForWebRtc.launch(Manifest.permission.CAMERA) } }
                        .setNegativeButton("Deny") { _, _ -> request.deny() }.setOnCancelListener { request.deny() }.show()
                }
            }
                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null || view == null) { callback?.onCustomViewHidden(); return }
                customView = view; customViewCallback = callback
                preFullscreenOrientation = requestedOrientation
                rootLayout.visibility = View.GONE
                fullscreenContainer.removeAllViews()

                val osdPill = TextView(this@MainActivity).apply {
                    textSize = 15f; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.WHITE); background = roundedBg("#B30F172A", 99f, "#33FFFFFF", 1f)
                    setPadding(dp(18f).toInt(), dp(9f).toInt(), dp(18f).toInt(), dp(9f).toInt())
                    visibility = View.GONE
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                }
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                var startBright = 0.5f; var startVol = 0

                val wrap = VideoSwipeContainer(
                    this@MainActivity,
                    onVerticalDragStart = { isLeft ->
                        if (isLeft) {
                            val curB = window.attributes.screenBrightness
                            startBright = if (curB in 0.01f..1.0f) curB else 0.5f
                        } else {
                            startVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        }
                    },
                    onVerticalDrag = { isLeft, ratio ->
                        if (isLeft) {
                            val nb = (startBright + ratio * 1.1f).coerceIn(0.05f, 1.0f)
                            window.attributes = window.attributes.apply { screenBrightness = nb }
                            osdPill.text = "☀  ${(nb * 100).toInt()}%"
                        } else {
                            val nv = (startVol + Math.round(ratio * maxVol * 1.1f)).coerceIn(0, maxVol)
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, nv, 0)
                            osdPill.text = "🔊  ${(nv * 100 / maxVol)}%"
                        }
                        osdPill.animate().cancel(); osdPill.alpha = 1f; osdPill.visibility = View.VISIBLE
                    },
                    onVerticalDragEnd = {
                        osdPill.animate().alpha(0f).setStartDelay(550).setDuration(220).withEndAction { osdPill.visibility = View.GONE }.start()
                    }
                )
                wrap.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                fullscreenContainer.addView(wrap, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                fullscreenContainer.addView(osdPill)
                fullscreenContainer.visibility = View.VISIBLE
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                updateSystemBarsMode()
            }
            override fun onHideCustomView() { hideCustomVideoView() }
            override fun onCloseWindow(window: WebView?) { if (window != null && window in externalAppTabs) { finishExternalAuthTab(window); moveTaskToBack(true) } }
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                if (!isDialog) {
                    val nw = createNewTab(null)
                    (resultMsg?.obj as? WebView.WebViewTransport)?.webView = nw
                    resultMsg?.sendToTarget()
                    return true
                }
                closePopupWebView()
                val pop = WebView(this@MainActivity); pop.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                val s = pop.settings; s.javaScriptEnabled = true; s.domStorageEnabled = true; s.databaseEnabled = true; s.useWideViewPort = true; s.loadWithOverviewMode = true; s.setSupportMultipleWindows(true); s.javaScriptCanOpenWindowsAutomatically = true; s.userAgentString = if (isDesktopMode) DESKTOP_UA else defaultMobileUa
                CookieManager.getInstance().setAcceptCookie(true); CookieManager.getInstance().setAcceptThirdPartyCookies(pop, true)
                pop.setDownloadListener { dlUrl, ua, cd, mime, _ -> val fn = URLUtil.guessFileName(dlUrl, cd, mime); closePopupWebView(); if (mime?.contains("pdf", true) == true || fn.endsWith(".pdf", true)) openInlinePdf(dlUrl, ua, fn) else if (dlUrl.startsWith("http")) startSystemDownload(dlUrl, ua, mime, fn) }
                pop.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                        val u = req?.url.toString(); if (u.lowercase().substringBefore("?").substringBefore("#").endsWith(".pdf")) { closePopupWebView(); openInlinePdf(u, null, URLUtil.guessFileName(u, null, "application/pdf")); return true }
                        if (u.startsWith("http://") || u.startsWith("https://")) {
                            val cur = getCurrentWebView(); val origin = cur?.let { externalAppTabs[it] }
                            if (origin != null && req?.isForMainFrame != false && tryLaunchExternalHttps(u, origin, req?.isRedirect == true, req?.hasGesture() == true)) {
                                closePopupWebView(); finishExternalAuthTab(cur); return true
                            }
                            return false
                        }
                        closePopupWebView(); return handleExternalSchemeOrIntent(getCurrentWebView(), u)
                    }
                    override fun onPageFinished(v: WebView?, u: String?) { super.onPageFinished(v, u); CookieManager.getInstance().flush(); if (!u.isNullOrEmpty()) v?.evaluateJavascript("document.contentType") { ct -> if (ct?.contains("pdf", true) == true) { closePopupWebView(); openInlinePdf(u, null, URLUtil.guessFileName(u, null, "application/pdf")) } } }
                }
                pop.webChromeClient = object : WebChromeClient() { override fun onCloseWindow(window: WebView?) { closePopupWebView() } }
                webContainer.addView(pop); popupWebView = pop; (resultMsg?.obj as? WebView.WebViewTransport)?.webView = pop; resultMsg?.sendToTarget(); return true
            }
        }
        webContainer.addView(webView); tabs.add(webView); switchToTab(tabs.size - 1)
        if (url != null) { if (url.startsWith(HOME_URL)) loadHomePage(webView) else webView.loadUrl(toDesktopOrMobileUrl(url, isDesktopMode)) }
        return webView
    }

    private fun switchToTab(index: Int) {
        closePopupWebView(); if (index !in tabs.indices) return
        val prevIdx = currentTabIndex
        if (prevIdx in tabs.indices && prevIdx != index) captureTabPreview(tabs[prevIdx])
        currentTabIndex = index
        swipeRefresh.isRefreshing = false
        setBarsVisible(true, force = true)
        val slideOffset = if (prevIdx >= 0 && prevIdx != index) (if (index > prevIdx) dp(24f) else -dp(24f)) else 0f
        for (i in tabs.indices) {
            tabs[i].animate().cancel()
            if (i == index) {
                tabs[i].onResume()
                tabs[i].alpha = 0f; tabs[i].translationX = slideOffset; tabs[i].visibility = View.VISIBLE
                tabs[i].animate().alpha(1f).translationX(0f).setDuration(190).setInterpolator(DecelerateInterpolator()).start()
            } else {
                if (tabs[i].visibility == View.VISIBLE || i == prevIdx) {
                    tabs[i].evaluateJavascript("try{document.querySelectorAll('video,audio').forEach(function(m){if(!m.paused)m.pause();});}catch(e){}", null)
                    tabs[i].onPause()
                }
                tabs[i].translationX = 0f; tabs[i].visibility = View.GONE
            }
        }
        etUrl.clearFocus(); suppressSuggestChange = true; etUrl.setText(getDisplayUrl(tabs[index].url)); suppressSuggestChange = false
        tvTabCount.text = "${tabs.size}"; setScrollTopVisible(tabs[index].scrollY > 450, instant = true)
        updateNavButtons()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        val u = tabs[index].url ?: ""
        if (u.isNotEmpty() && !u.startsWith(HOME_URL) && u != "about:blank") { closedTabs.add(u); if (closedTabs.size > 15) closedTabs.removeAt(0) }
        if (tabs.size <= 1) { tabPreviews.remove(tabs[0])?.recycle(); loadHomePage(tabs[0]); switchToTab(0); return }
        val wv = tabs.removeAt(index); loadingTabs.remove(wv); externalAppTabs.remove(wv); tabPreviews.remove(wv)?.recycle(); synchronized(tabBlockedHosts) { tabBlockedHosts.remove(wv) }; webContainer.removeView(wv); wv.destroy()
        switchToTab(if (index >= tabs.size) tabs.size - 1 else index)
    }

    private fun closePopupWebView() { val pop = popupWebView ?: return; webContainer.removeView(pop); pop.destroy(); popupWebView = null }
    private fun loadUrlOrSearch(rawInput: String) {
        val input = rawInput.trim()
        if (input.isEmpty()) return
        val targetUrl = when {
            input.startsWith("http://", true) || input.startsWith("https://", true) -> input
            !input.contains(" ") && (Patterns.WEB_URL.matcher(input).matches() || input.contains(".")) -> "https://$input"
            else -> ENGINES[engineIdx].searchUrl + URLEncoder.encode(input, "UTF-8")
        }
        val finalUrl = toDesktopOrMobileUrl(targetUrl, isDesktopMode)
        val wv = getCurrentWebView()
        if (wv == null) createNewTab(finalUrl) else wv.loadUrl(finalUrl)
    }

    private fun showNotesDialog() {
        val prefs = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tvTitle = TextView(this).apply {
            text = "Quick Notes"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt())
        }
        header.addView(tvTitle); header.addView(btnClose); root.addView(header)

        val etNotes = EditText(this).apply {
            setText(prefs.getString("quick_notes", "") ?: "")
            hint = "Write your notes, links, or reminders here..."
            setHintTextColor(Color.parseColor(cTextSecondary()))
            setTextColor(Color.parseColor(cTextPrimary()))
            textSize = 14f; gravity = Gravity.TOP or Gravity.START; minLines = 6; maxLines = 10
            setPadding(dp(14f).toInt(), dp(12f).toInt(), dp(14f).toInt(), dp(12f).toInt())
            background = roundedBg(cSurface(), 14f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12f).toInt(); bottomMargin = dp(12f).toInt()
            }
        }
        root.addView(etNotes)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun makeBtn(lbl: String, primary: Boolean = false) = TextView(this).apply {
            text = lbl; textSize = 13f; gravity = Gravity.CENTER
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(if (primary) Color.WHITE else Color.parseColor(cTextPrimary()))
            background = if (primary) gradientBg(accStart(), accEnd(), 12f) else roundedBg(cCard(), 12f, cCardStroke(), 1f)
            setPadding(dp(10f).toInt(), dp(11f).toInt(), dp(10f).toInt(), dp(11f).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f).toInt() }
        }
        val btnSave = makeBtn("Save", true)
        val btnCopy = makeBtn("Copy")
        val btnShare = makeBtn("Share").apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 0 }
        row.addView(btnSave); row.addView(btnCopy); row.addView(btnShare); root.addView(row)

        btnClose.setOnClickListener { dialog.dismiss() }
        btnSave.setOnClickListener {
            prefs.edit().putString("quick_notes", etNotes.text.toString()).apply()
            Toast.makeText(this, "Notes saved!", Toast.LENGTH_SHORT).show(); dialog.dismiss()
        }
        btnCopy.setOnClickListener {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Notes", etNotes.text.toString()))
            Toast.makeText(this, "Copied!", Toast.LENGTH_SHORT).show()
        }
        btnShare.setOnClickListener {
            val txt = etNotes.text.toString().trim()
            if (txt.isNotEmpty()) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, txt) }, "Share Note"))
        }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showDownloadsDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tvTitle = TextView(this).apply {
            text = "Downloads"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSys = TextView(this).apply {
            text = "Folder"; textSize = 12f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 10f)
            setPadding(dp(10f).toInt(), dp(6f).toInt(), dp(10f).toInt(), dp(6f).toInt())
        }
        val btnClose = TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt()).apply { marginStart = dp(8f).toInt() }
        }
        header.addView(tvTitle); header.addView(btnSys); header.addView(btnClose); root.addView(header)

        val list = dbHelper.getAllDownloads().toMutableList()
        val lv = ListView(this).apply {
            divider = null; dividerHeight = dp(8f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.52).toInt()).apply {
                topMargin = dp(12f).toInt()
            }
        }
        val tvEmpty = TextView(this).apply {
            text = "No downloads yet"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); setPadding(0, dp(30f).toInt(), 0, dp(30f).toInt())
            visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        }
        root.addView(tvEmpty); root.addView(lv)

        lateinit var adapter: BaseAdapter
        adapter = object : BaseAdapter() {
            override fun getCount() = list.size
            override fun getItem(p: Int) = list[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val item = list[pos]
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
                    background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
                }
                val g = getAvatarGradient(item.fileName)
                val badge = TextView(this@MainActivity).apply {
                    text = item.fileName.substringAfterLast('.', "FILE").uppercase().take(4)
                    textSize = 9.5f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    background = gradientBg(g.first, g.second, 10f)
                    layoutParams = LinearLayout.LayoutParams(dp(38f).toInt(), dp(38f).toInt())
                }
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10f).toInt(); marginEnd = dp(8f).toInt() }
                }
                val tvName = TextView(this@MainActivity).apply {
                    text = item.fileName; textSize = 13.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary()))
                }
                val tvSub = TextView(this@MainActivity).apply {
                    text = item.time; textSize = 11f; setTextColor(Color.parseColor(cTextSecondary()))
                }
                col.addView(tvName); col.addView(tvSub)
                val btnDel = TextView(this@MainActivity).apply {
                    text = "✕"; textSize = 13f; gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 14f)
                    layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), dp(28f).toInt())
                    setOnClickListener {
                        dbHelper.removeDownload(item.id); list.removeAt(pos)
                        tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                        adapter.notifyDataSetChanged()
                    }
                }
                row.addView(badge); row.addView(col); row.addView(btnDel)
                row.setOnClickListener {
                    try { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                    catch (_: Exception) { Toast.makeText(this@MainActivity, "Saved in Downloads folder", Toast.LENGTH_SHORT).show() }
                }
                return row
            }
        }
        lv.adapter = adapter
        btnSys.setOnClickListener { try { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) } catch (_: Exception) {} }
        btnClose.setOnClickListener { dialog.dismiss() }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showTabsDialog() {
        getCurrentWebView()?.let { captureTabPreview(it) }
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f).toInt(), dp(16f).toInt(), dp(16f).toInt(), dp(16f).toInt())
            background = roundedBg(cBgMain(), 24f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tvTitle = TextView(this).apply {
            text = "Tabs (${tabs.size})"; textSize = 17.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnReopen = TextView(this).apply {
            text = "Reopen"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 10f)
            setPadding(dp(9f).toInt(), dp(6f).toInt(), dp(9f).toInt(), dp(6f).toInt())
            visibility = if (closedTabs.isNotEmpty()) View.VISIBLE else View.GONE
        }
        val btnCloseAll = TextView(this).apply {
            text = "Clear All"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#EF4444")); background = roundedBg(cPillMuted(), 10f)
            setPadding(dp(9f).toInt(), dp(6f).toInt(), dp(9f).toInt(), dp(6f).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6f).toInt() }
            visibility = if (tabs.size > 1) View.VISIBLE else View.GONE
        }
        val btnNew = TextView(this).apply {
            text = "+ New"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 10f)
            setPadding(dp(11f).toInt(), dp(6f).toInt(), dp(11f).toInt(), dp(6f).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6f).toInt() }
        }
        header.addView(tvTitle); header.addView(btnReopen); header.addView(btnCloseAll); header.addView(btnNew); root.addView(header)

        val gv = GridView(this).apply {
            numColumns = 2
            horizontalSpacing = dp(10f).toInt()
            verticalSpacing = dp(10f).toInt()
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.56).toInt()).apply {
                topMargin = dp(12f).toInt()
            }
        }
        root.addView(gv)

        lateinit var adapter: BaseAdapter
        adapter = object : BaseAdapter() {
            override fun getCount() = tabs.size
            override fun getItem(p: Int) = tabs[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val wv = tabs[pos]
                val u = wv.url ?: HOME_URL
                val isHome = u.startsWith(HOME_URL)
                val title = if (isHome) "Start Page" else (wv.title?.ifBlank { getDisplayUrl(u) } ?: getDisplayUrl(u))
                val isCurrent = pos == currentTabIndex

                val card = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(cCard(), 16f, if (isCurrent) accStart() else cCardStroke(), if (isCurrent) 2.2f else 1.1f)
                    setPadding(dp(8f).toInt(), dp(8f).toInt(), dp(8f).toInt(), dp(8f).toInt())
                }
                val topRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f).toInt() }
                }
                val g = getAvatarGradient(u)
                val badge = TextView(this@MainActivity).apply {
                    text = if (isHome) "H" else title.firstOrNull()?.uppercaseChar()?.toString() ?: "W"
                    textSize = 10.5f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    background = gradientBg(g.first, g.second, 7f)
                    layoutParams = LinearLayout.LayoutParams(dp(22f).toInt(), dp(22f).toInt())
                }
                val tvName = TextView(this@MainActivity).apply {
                    text = title; textSize = 12f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary()))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6f).toInt(); marginEnd = dp(4f).toInt() }
                }
                val btnCloseTab = TextView(this@MainActivity).apply {
                    text = "✕"; textSize = 11f; gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 11f)
                    layoutParams = LinearLayout.LayoutParams(dp(22f).toInt(), dp(22f).toInt())
                    setOnClickListener {
                        val wasSingleOrCurrent = tabs.size <= 1 || isCurrent
                        closeTab(pos)
                        if (wasSingleOrCurrent || tabs.size <= 1) { dialog.dismiss(); return@setOnClickListener }
                        tvTitle.text = "Tabs (${tabs.size})"
                        btnReopen.visibility = if (closedTabs.isNotEmpty()) View.VISIBLE else View.GONE
                        btnCloseAll.visibility = if (tabs.size > 1) View.VISIBLE else View.GONE
                        adapter.notifyDataSetChanged()
                    }
                }
                topRow.addView(badge); topRow.addView(tvName); topRow.addView(btnCloseTab)
                card.addView(topRow)

                val previewFrame = FrameLayout(this@MainActivity).apply {
                    background = roundedBg(cBgMain(), 11f, cCardStroke(), 0.8f)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(126f).toInt())
                }
                val bmp = tabPreviews[wv]
                if (bmp != null && !bmp.isRecycled) {
                    previewFrame.addView(ImageView(this@MainActivity).apply {
                        setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    })
                } else {
                    previewFrame.addView(TextView(this@MainActivity).apply {
                        text = if (isHome) "Start Page" else getDisplayUrl(u)
                        textSize = 11.5f; gravity = Gravity.CENTER; setTextColor(Color.parseColor(cTextSecondary()))
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    })
                }
                card.addView(previewFrame)
                card.setOnClickListener { switchToTab(pos); dialog.dismiss() }
                return card
            }
        }
        gv.adapter = adapter
        btnReopen.setOnClickListener {
            if (closedTabs.isNotEmpty()) { createNewTab(closedTabs.removeAt(closedTabs.lastIndex)); dialog.dismiss() }
        }
        btnCloseAll.setOnClickListener {
            while (tabs.size > 1) {
                val wv = tabs.removeAt(tabs.lastIndex)
                loadingTabs.remove(wv); externalAppTabs.remove(wv); tabPreviews.remove(wv)?.recycle(); synchronized(tabBlockedHosts) { tabBlockedHosts.remove(wv) }; webContainer.removeView(wv); wv.destroy()
            }
            tabPreviews.remove(tabs[0])?.recycle(); loadHomePage(tabs[0]); switchToTab(0); dialog.dismiss()
        }
        btnNew.setOnClickListener { createNewTab(HOME_URL); dialog.dismiss() }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showBookmarksDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tvTitle = TextView(this).apply {
            text = "Bookmarks"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt())
        }
        header.addView(tvTitle); header.addView(btnClose); root.addView(header)

        val list = dbHelper.getAllBookmarks().toMutableList()
        val lv = ListView(this).apply {
            divider = null; dividerHeight = dp(8f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.54).toInt()).apply {
                topMargin = dp(12f).toInt()
            }
        }
        val tvEmpty = TextView(this).apply {
            text = "No bookmarks saved yet"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); setPadding(0, dp(30f).toInt(), 0, dp(30f).toInt())
            visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        }
        root.addView(tvEmpty); root.addView(lv)

        lateinit var adapter: BaseAdapter
        adapter = object : BaseAdapter() {
            override fun getCount() = list.size
            override fun getItem(p: Int) = list[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val item = list[pos]
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
                    background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
                }
                val g = getAvatarGradient(item.url)
                val badge = TextView(this@MainActivity).apply {
                    text = item.title.firstOrNull()?.uppercaseChar()?.toString() ?: "B"
                    textSize = 14f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    background = gradientBg(g.first, g.second, 10f)
                    layoutParams = LinearLayout.LayoutParams(dp(36f).toInt(), dp(36f).toInt())
                }
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10f).toInt(); marginEnd = dp(8f).toInt() }
                }
                val tvName = TextView(this@MainActivity).apply {
                    text = item.title; textSize = 13.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary()))
                }
                val tvSub = TextView(this@MainActivity).apply {
                    text = item.url; textSize = 11f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(Color.parseColor(cTextSecondary()))
                }
                col.addView(tvName); col.addView(tvSub)
                val btnDel = TextView(this@MainActivity).apply {
                    text = "✕"; textSize = 13f; gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 14f)
                    layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), dp(28f).toInt())
                    setOnClickListener {
                        dbHelper.removeBookmark(item.url)
                        auth.currentUser?.uid?.let { uid ->
                            firestore.collection("users").document(uid).collection("bookmarks").whereEqualTo("url", item.url).get()
                                .addOnSuccessListener { s -> for (d in s.documents) d.reference.delete() }
                        }
                        list.removeAt(pos); tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                        adapter.notifyDataSetChanged()
                        for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
                    }
                }
                row.addView(badge); row.addView(col); row.addView(btnDel)
                row.setOnClickListener { loadUrlOrSearch(item.url); dialog.dismiss() }
                return row
            }
        }
        lv.adapter = adapter
        btnClose.setOnClickListener { dialog.dismiss() }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showHistoryDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val tvTitle = TextView(this).apply {
            text = "History"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt()).apply { marginStart = dp(8f).toInt() }
        }
        header.addView(tvTitle); header.addView(btnClose); root.addView(header)

        val etSearch = EditText(this).apply {
            hint = "Filter history..."; setHintTextColor(Color.parseColor(cTextSecondary()))
            setTextColor(Color.parseColor(cTextPrimary())); textSize = 13.5f; isSingleLine = true
            setPadding(dp(12f).toInt(), dp(9f).toInt(), dp(12f).toInt(), dp(9f).toInt())
            background = roundedBg(cSurface(), 12f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f).toInt() }
        }
        root.addView(etSearch)

        val allItems = dbHelper.getAllHistory().toMutableList()
        val shown = allItems.toMutableList()
        val lv = ListView(this).apply {
            divider = null; dividerHeight = dp(8f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.50).toInt()).apply {
                topMargin = dp(10f).toInt()
            }
        }
        val tvEmpty = TextView(this).apply {
            text = "No browsing history"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); setPadding(0, dp(30f).toInt(), 0, dp(30f).toInt())
            visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        }
        root.addView(tvEmpty); root.addView(lv)

        lateinit var adapter: BaseAdapter
        adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(p: Int) = shown[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val item = shown[pos]
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
                    background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
                }
                val g = getAvatarGradient(item.url)
                val badge = TextView(this@MainActivity).apply {
                    text = item.title.firstOrNull()?.uppercaseChar()?.toString() ?: "W"
                    textSize = 14f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    background = gradientBg(g.first, g.second, 10f)
                    layoutParams = LinearLayout.LayoutParams(dp(36f).toInt(), dp(36f).toInt())
                }
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10f).toInt() }
                }
                val tvName = TextView(this@MainActivity).apply {
                    text = item.title.ifBlank { item.url }; textSize = 13.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary()))
                }
                val tvSub = TextView(this@MainActivity).apply {
                    text = "${item.time} • ${getDisplayUrl(item.url)}"; textSize = 11f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(Color.parseColor(cTextSecondary()))
                }
                col.addView(tvName); col.addView(tvSub); row.addView(badge); row.addView(col)
                row.setOnClickListener { loadUrlOrSearch(item.url); dialog.dismiss() }
                return row
            }
        }
        lv.adapter = adapter
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                shown.clear()
                if (q.isEmpty()) shown.addAll(allItems)
                else shown.addAll(allItems.filter { it.title.lowercase().contains(q) || it.url.lowercase().contains(q) })
                tvEmpty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        btnClose.setOnClickListener { dialog.dismiss() }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun printCurrentPage() {
        val wv = getCurrentWebView() ?: return
        val u = wv.url ?: ""
        if (u.isEmpty() || u.startsWith(HOME_URL)) { Toast.makeText(this, "Open a webpage to print or save as PDF", Toast.LENGTH_SHORT).show(); return }
        val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
        val jobName = (wv.title?.ifBlank { "MyBrowser_Page" } ?: "MyBrowser_Page").take(40)
        pm.print(jobName, wv.createPrintDocumentAdapter(jobName), PrintAttributes.Builder().build())
    }

    private fun makeSliderSwitch(isOn: Boolean): FrameLayout {
        val track = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46f).toInt(), dp(26f).toInt())
            background = if (isOn) gradientBg(accStart(), accEnd(), 13f) else roundedBg(cPillMuted(), 13f, cCardStroke(), 1f)
            setPadding(dp(3f).toInt(), dp(3f).toInt(), dp(3f).toInt(), dp(3f).toInt())
        }
        track.addView(View(this).apply {
            background = roundedBg("#FFFFFF", 10f)
            layoutParams = FrameLayout.LayoutParams(dp(20f).toInt(), dp(20f).toInt()).apply {
                gravity = if (isOn) Gravity.END or Gravity.CENTER_VERTICAL else Gravity.START or Gravity.CENTER_VERTICAL
            }
        })
        return track
    }

    private fun showQuickMenuDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setDimAmount(0.55f)

        val curWv = getCurrentWebView()
        val curUrl = curWv?.url ?: ""
        val isRealPage = curUrl.isNotEmpty() && !curUrl.startsWith(HOME_URL) && curUrl != "about:blank"
        val isBm = isRealPage && dbHelper.isBookmarked(curUrl)

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            background = topSheetBg(cBgMain(), 26f, cCardStroke(), 1f)
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(10f).toInt(), dp(18f).toInt(), dp(22f).toInt())
        }
        scroll.addView(root)

        // Minimal Grab Pill
        root.addView(View(this).apply {
            background = roundedBg(cCardStroke(), 99f)
            layoutParams = LinearLayout.LayoutParams(dp(38f).toInt(), dp(4f).toInt()).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14f).toInt() }
        })

        // Top 4 Clean Circular Quick Actions
        val circleStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(16f).toInt() }
        }
        fun addCircleBtn(symbol: String, label: String, active: Boolean = false, iconRes: Int? = null, onTap: () -> Unit) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val orb = FrameLayout(this).apply {
                background = if (active) gradientBg(accStart(), accEnd(), 24f) else roundedBg(cCard(), 24f, cCardStroke(), 1.1f)
                layoutParams = LinearLayout.LayoutParams(dp(48f).toInt(), dp(48f).toInt()).apply { bottomMargin = dp(6f).toInt() }
            }
            if (iconRes != null) {
                orb.addView(ImageView(this).apply {
                    setImageResource(iconRes); setColorFilter(if (active) Color.WHITE else Color.parseColor(cTextPrimary()))
                    layoutParams = FrameLayout.LayoutParams(dp(20f).toInt(), dp(20f).toInt(), Gravity.CENTER)
                })
            } else {
                orb.addView(TextView(this).apply {
                    text = symbol; textSize = 18f; gravity = Gravity.CENTER
                    setTextColor(if (active) Color.WHITE else Color.parseColor(cTextPrimary()))
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                })
            }
            col.addView(orb)
            col.addView(TextView(this).apply {
                text = label; textSize = 11f; gravity = Gravity.CENTER; maxLines = 1
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(if (active) accVisible() else cTextSecondary()))
            })
            col.setOnClickListener { animateTap(orb); onTap() }
            circleStrip.addView(col)
        }
        addCircleBtn(if (isBm) "★" else "☆", if (isBm) "Saved" else "Bookmark", isBm) { toggleBookmarkForCurrentPage(); dialog.dismiss() }
        addCircleBtn("↓", "Downloads") { dialog.dismiss(); showDownloadsDialog() }
        addCircleBtn("", "Share", false, R.drawable.ic_share) {
            dialog.dismiss()
            if (isRealPage) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, cleanTrackingUrl(curUrl)) }, "Share URL"))
            else Toast.makeText(this, "Open a webpage first", Toast.LENGTH_SHORT).show()
        }
        addCircleBtn("⚙", "Settings", true) { dialog.dismiss(); showSettingsDialog() }
        root.addView(circleStrip)

        fun makeGroupCard(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(cCard(), 18f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        }
        fun addDiv(card: LinearLayout) {
            card.addView(View(this).apply {
                setBackgroundColor(Color.parseColor(cCardStroke()))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { leftMargin = dp(46f).toInt() }
            })
        }
        fun addSheetRow(card: LinearLayout, glyph: String, title: String, badge: String? = null, toggle: Boolean? = null, hasDiv: Boolean = true, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f).toInt(), dp(12f).toInt(), dp(14f).toInt(), dp(12f).toInt())
            }
            row.addView(TextView(this).apply {
                text = glyph; textSize = 15f; gravity = Gravity.CENTER
                setTextColor(Color.parseColor(accVisible()))
                layoutParams = LinearLayout.LayoutParams(dp(24f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10f).toInt() }
            })
            row.addView(TextView(this).apply {
                text = title; textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(cTextPrimary()))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (toggle != null) {
                row.addView(makeSliderSwitch(toggle))
            } else if (!badge.isNullOrEmpty()) {
                row.addView(TextView(this).apply {
                    text = badge; textSize = 11f; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 8f)
                    setPadding(dp(9f).toInt(), dp(3f).toInt(), dp(9f).toInt(), dp(3f).toInt())
                })
            } else {
                row.addView(TextView(this).apply {
                    text = "›"; textSize = 17f; setTextColor(Color.parseColor(cTextSecondary()))
                })
            }
            row.setOnClickListener { onClick() }
            card.addView(row)
            if (hasDiv) addDiv(card)
        }

        // Group 1: Tools & Pages
        val card1 = makeGroupCard()
        addSheetRow(card1, "+", "New Tab") { dialog.dismiss(); createNewTab(HOME_URL) }
        addSheetRow(card1, "★", "Bookmarks", "${dbHelper.getAllBookmarks().size}") { dialog.dismiss(); showBookmarksDialog() }
        addSheetRow(card1, "✎", "Quick Notes") { dialog.dismiss(); showNotesDialog() }
        addSheetRow(card1, "⌕", "Find in Page") {
            dialog.dismiss()
            if (isRealPage) {
                setBarsVisible(true, force = true); llFindBar.animate().cancel(); llFindBar.alpha = 0f; llFindBar.visibility = View.VISIBLE; llFindBar.animate().alpha(1f).setDuration(150).start(); etFindQuery.requestFocus()
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(etFindQuery, InputMethodManager.SHOW_IMPLICIT)
            } else Toast.makeText(this, "Open a webpage first", Toast.LENGTH_SHORT).show()
        }
        addSheetRow(card1, "文", "Translate Page") {
            dialog.dismiss()
            if (isRealPage) showTranslateDialog(curUrl) else Toast.makeText(this, "Open a webpage first", Toast.LENGTH_SHORT).show()
        }
        addSheetRow(card1, "⊞", "Page QR Code") {
            dialog.dismiss()
            if (isRealPage) showPageQrDialog(curUrl) else Toast.makeText(this, "Open a webpage first", Toast.LENGTH_SHORT).show()
        }
        addSheetRow(card1, "⎙", "Save Page as PDF", null, null, false) { dialog.dismiss(); printCurrentPage() }
        root.addView(card1)

        // Group 2: Display & Media Controls
        val card2 = makeGroupCard()
        addSheetRow(card2, "▶", "Floating Video (PiP)") {
            dialog.dismiss()
            if (isRealPage) enterPipMode() else Toast.makeText(this, "Open a video page first", Toast.LENGTH_SHORT).show()
        }
        addSheetRow(card2, "▢", "Desktop Site", null, isDesktopMode) {
            isDesktopMode = !isDesktopMode
            for (wv in tabs) applyWebViewDarkAndDesktop(wv)
            val cur = getCurrentWebView(); val u = cur?.url ?: ""
            if (u.isNotEmpty() && !u.startsWith(HOME_URL)) cur?.loadUrl(toDesktopOrMobileUrl(u, isDesktopMode))
            dialog.dismiss()
        }
        addSheetRow(card2, "◐", "Eye-Comfort Warm Tint", null, isWarmTint) {
            isWarmTint = !isWarmTint
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("warm_tint", isWarmTint).apply()
            warmTintOverlay.visibility = if (isWarmTint) View.VISIBLE else View.GONE
            dialog.dismiss()
            Toast.makeText(this, if (isWarmTint) "Warm Tint ON" else "Warm Tint OFF", Toast.LENGTH_SHORT).show()
        }
        val themeLbl = when (themeMode) { 2 -> "AMOLED"; 1 -> "Dark"; else -> "Light" }
        addSheetRow(card2, "☀", "Theme Mode", themeLbl) {
            themeMode = (themeMode + 1) % 3; isDarkMode = themeMode > 0
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("theme_mode", themeMode).putBoolean("dark_mode_v2", isDarkMode).apply()
            AppCompatDelegate.setDefaultNightMode(if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)
            applyTheme(); dialog.dismiss()
        }

        // Video Speed compact row inside card2
        val spdWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f).toInt(), dp(10f).toInt(), dp(14f).toInt(), dp(10f).toInt())
        }
        val spdTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        spdTop.addView(TextView(this).apply {
            text = "Video Speed"; textSize = 13f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val tvSpdVal = TextView(this).apply {
            text = "${if (videoSpeed == 1f || videoSpeed == 2f) videoSpeed.toInt().toString() else videoSpeed.toString()}x"
            textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(accVisible()))
        }
        spdTop.addView(tvSpdVal); spdWrap.addView(spdTop)

        val speeds = floatArrayOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f)
        val spdRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f).toInt() }
        }
        val spdBtns = mutableListOf<TextView>()
        fun refreshSpd() {
            tvSpdVal.text = "${if (videoSpeed == 1f || videoSpeed == 2f) videoSpeed.toInt().toString() else videoSpeed.toString()}x"
            spdBtns.forEachIndexed { idx, b ->
                val sel = abs(speeds[idx] - videoSpeed) < 0.05f
                b.background = if (sel) gradientBg(accStart(), accEnd(), 9f) else roundedBg(cPillMuted(), 9f)
                b.setTextColor(if (sel) Color.WHITE else Color.parseColor(cTextPrimary()))
            }
        }
        speeds.forEachIndexed { idx, spd ->
            val lbl = if (spd == 1f || spd == 2f) "${spd.toInt()}x" else "${spd}x"
            val b = TextView(this).apply {
                text = lbl; textSize = 11f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(0, dp(6f).toInt(), 0, dp(6f).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (idx > 0) marginStart = dp(4f).toInt() }
                setOnClickListener {
                    videoSpeed = spd; refreshSpd(); applyVideoSpeed(curWv, spd)
                    Toast.makeText(this@MainActivity, "Video speed: $lbl", Toast.LENGTH_SHORT).show()
                }
            }
            spdBtns.add(b); spdRow.addView(b)
        }
        refreshSpd(); spdWrap.addView(spdRow); card2.addView(spdWrap)
        addDiv(card2)

        // Text Size inline row inside card2
        val zoomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f).toInt(), dp(10f).toInt(), dp(14f).toInt(), dp(10f).toInt())
        }
        zoomRow.addView(TextView(this).apply {
            text = "Text Size"; textSize = 13.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val tvZ = TextView(this).apply {
            text = "$textZoomPercent%"; textSize = 12f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); setPadding(dp(10f).toInt(), 0, dp(10f).toInt(), 0)
        }
        fun setZoom(nz: Int) {
            textZoomPercent = nz.coerceIn(75, 160); tvZ.text = "$textZoomPercent%"
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("text_zoom", textZoomPercent).apply()
            for (wv in tabs) wv.settings.textZoom = textZoomPercent
        }
        zoomRow.addView(TextView(this).apply {
            text = "A−"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 9f)
            setPadding(dp(11f).toInt(), dp(5f).toInt(), dp(11f).toInt(), dp(5f).toInt())
            setOnClickListener { setZoom(textZoomPercent - 10) }
        })
        zoomRow.addView(tvZ)
        zoomRow.addView(TextView(this).apply {
            text = "A+"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 9f)
            setPadding(dp(11f).toInt(), dp(5f).toInt(), dp(11f).toInt(), dp(5f).toInt())
            setOnClickListener { setZoom(textZoomPercent + 10) }
        })
        card2.addView(zoomRow)
        root.addView(card2)

        dialog.setContentView(scroll)
        dialog.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        scroll.animate().cancel()
        scroll.alpha = 0f; scroll.translationY = dp(240f)
        scroll.animate().alpha(1f).translationY(0f).setDuration(230).setInterpolator(DecelerateInterpolator()).start()
        dialog.show()
    }

    private fun showCustomColorDialog(onPicked: () -> Unit) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        root.addView(TextView(this).apply {
            text = "Custom Accent Color"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        })

        val swatches = listOf("#E8502A", "#FF2E93", "#A855F7", "#6366F1", "#3B82F6", "#06B6D4", "#10B981", "#84CC16", "#F59E0B", "#EF4444", "#EC4899", "#14B8A6")
        for (r in 0 until 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
            }
            for (c in 0 until 6) {
                val hex = swatches[r * 6 + c]
                row.addView(View(this).apply {
                    background = roundedBg(hex, 18f, if (customAccHex.equals(hex, true)) cTextPrimary() else null, if (customAccHex.equals(hex, true)) 2.5f else 0f)
                    layoutParams = LinearLayout.LayoutParams(dp(36f).toInt(), dp(36f).toInt()).apply { marginStart = dp(4f).toInt(); marginEnd = dp(4f).toInt() }
                    setOnClickListener {
                        customAccHex = hex
                        getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putString("custom_acc_hex", hex).apply()
                        applyTheme(); dialog.dismiss(); onPicked()
                    }
                })
            }
            root.addView(row)
        }

        val etHex = EditText(this).apply {
            setText(if (customAccHex.isNotEmpty()) customAccHex else accStart())
            hint = "#FF5A36"; isSingleLine = true
            setHintTextColor(Color.parseColor(cTextSecondary())); setTextColor(Color.parseColor(cTextPrimary()))
            setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            background = roundedBg(cSurface(), 12f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f).toInt(); bottomMargin = dp(12f).toInt() }
        }
        root.addView(etHex)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnApply = TextView(this).apply {
            text = "Apply Hex"; textSize = 14f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 12f)
            setPadding(0, dp(11f).toInt(), 0, dp(11f).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f).toInt() }
            setOnClickListener {
                var h = etHex.text.toString().trim()
                if (!h.startsWith("#")) h = "#$h"
                if (h.matches(Regex("^#[0-9A-Fa-f]{6}$"))) {
                    customAccHex = h.uppercase()
                    getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putString("custom_acc_hex", customAccHex).apply()
                    applyTheme(); dialog.dismiss(); onPicked()
                } else Toast.makeText(this@MainActivity, "Enter valid 6-digit hex like #FF2E93", Toast.LENGTH_SHORT).show()
            }
        }
        val btnCancel = TextView(this).apply {
            text = "Cancel"; textSize = 14f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cCard(), 12f, cCardStroke(), 1f)
            setPadding(0, dp(11f).toInt(), 0, dp(11f).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6f).toInt() }
            setOnClickListener { dialog.dismiss() }
        }
        btnRow.addView(btnApply); btnRow.addView(btnCancel); root.addView(btnRow)

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showSearchEngineDialog(onPicked: () -> Unit) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        }
        header.addView(TextView(this).apply {
            text = "Search Engine"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt())
            setOnClickListener { dialog.dismiss(); onPicked() }
        })
        root.addView(header)

        ENGINES.forEachIndexed { idx, eng ->
            val sel = idx == engineIdx
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f).toInt(), dp(13f).toInt(), dp(14f).toInt(), dp(13f).toInt())
                background = roundedBg(cCard(), 14f, if (sel) accStart() else cCardStroke(), if (sel) 1.8f else 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
            }
            row.addView(TextView(this).apply {
                text = eng.name; textSize = 15f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (sel) {
                row.addView(TextView(this).apply {
                    text = "✓ Active"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 8f)
                    setPadding(dp(9f).toInt(), dp(4f).toInt(), dp(9f).toInt(), dp(4f).toInt())
                })
            }
            row.setOnClickListener {
                engineIdx = idx
                getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("engine_idx", engineIdx).apply()
                for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
                dialog.dismiss(); onPicked()
            }
            root.addView(row)
        }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.88).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showWallpaperDialog(onPicked: () -> Unit) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        }
        header.addView(TextView(this).apply {
            text = "Home Wallpaper"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt())
            setOnClickListener { dialog.dismiss(); onPicked() }
        })
        root.addView(header)

        val btnPhoto = TextView(this).apply {
            text = if (homeWall == 6) "📷 Custom Gallery Photo (Active) • Change" else "📷 Pick Photo from Gallery"
            textSize = 13.5f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 14f)
            setPadding(0, dp(12f).toInt(), 0, dp(12f).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
            setOnClickListener { dialog.dismiss(); wallPhotoLauncher.launch("image/*") }
        }
        root.addView(btnPhoto)

        val items = listOf(
            Triple(0, "Aurora Mesh", accStart() to "#6366F1"),
            Triple(1, "Sunset Glow", "#EC4899" to "#8B5CF6"),
            Triple(2, "Emerald Ocean", "#10B981" to "#0EA5E9"),
            Triple(3, "Cyber Grid", accStart() to "#1E293B"),
            Triple(4, "Editorial Dot", cSurface() to cPillMuted()),
            Triple(5, "Minimal Pure", cBgMain() to cBgMain())
        )

        for (r in 0 until 3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
            }
            for (c in 0 until 2) {
                val (idx, title, cols) = items[r * 2 + c]
                val sel = homeWall == idx
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8f).toInt(), dp(8f).toInt(), dp(8f).toInt(), dp(10f).toInt())
                    background = roundedBg(cCard(), 16f, if (sel) accStart() else cCardStroke(), if (sel) 2f else 1f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (c == 0) marginEnd = dp(5f).toInt() else marginStart = dp(5f).toInt()
                    }
                }
                card.addView(View(this).apply {
                    background = gradientBg(cols.first, cols.second, 12f, cCardStroke(), 1f)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52f).toInt()).apply { bottomMargin = dp(6f).toInt() }
                })
                card.addView(TextView(this).apply {
                    text = if (sel) "✓ $title" else title; textSize = 12f; gravity = Gravity.CENTER
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(Color.parseColor(if (sel) accStart() else cTextPrimary()))
                })
                card.setOnClickListener {
                    homeWall = idx
                    getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("home_wall", homeWall).apply()
                    for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
                    dialog.dismiss(); onPicked()
                }
                row.addView(card)
            }
            root.addView(row)
        }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showSettingsDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        }
        header.addView(TextView(this).apply {
            text = "Settings"; textSize = 19f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt())
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(header)

        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(box); root.addView(scroll)

        fun addSection(title: String) {
            box.addView(TextView(this).apply {
                text = title; textSize = 10.5f; setTypeface(null, android.graphics.Typeface.BOLD)
                letterSpacing = 0.08f; setTextColor(Color.parseColor(accVisible()))
                setPadding(dp(4f).toInt(), dp(8f).toInt(), 0, dp(6f).toInt())
            })
        }
        fun addSetRow(label: String, subText: String? = null, pillText: String? = null, toggleState: Boolean? = null, primaryPill: Boolean = false, onClick: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f).toInt(), dp(12f).toInt(), dp(14f).toInt(), dp(12f).toInt())
                background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            col.addView(TextView(this).apply { text = label; textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary())) })
            if (!subText.isNullOrEmpty()) col.addView(TextView(this).apply { text = subText; textSize = 11.5f; setTextColor(Color.parseColor(cTextSecondary())) })
            r.addView(col)
            if (toggleState != null) {
                r.addView(makeSliderSwitch(toggleState))
            } else if (!pillText.isNullOrEmpty()) {
                r.addView(TextView(this).apply {
                    text = pillText; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(if (primaryPill) Color.WHITE else Color.parseColor(cTextPrimary()))
                    background = if (primaryPill) gradientBg(accStart(), accEnd(), 9f) else roundedBg(cPillMuted(), 9f)
                    setPadding(dp(10f).toInt(), dp(5f).toInt(), dp(10f).toInt(), dp(5f).toInt())
                })
            }
            r.setOnClickListener { onClick() }
            box.addView(r)
        }

        addSection("ACCOUNT & SYNC")
        val user = auth.currentUser
        addSetRow(if (user != null) (user.email ?: "Signed In") else "Guest Mode", if (user != null) "Cloud Sync active" else "Sign in to sync history & bookmarks", if (user != null) "Sign Out" else "Sign In", null, user == null) {
            dialog.dismiss()
            if (user != null) {
                auth.signOut(); getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("guest_mode", true).apply()
                Toast.makeText(this, "Signed out", Toast.LENGTH_SHORT).show()
            } else showAuthDialog()
        }
        if (user != null) {
            addSetRow("Sync Cloud Data Now", "Pull latest history & bookmarks", "Sync") {
                Toast.makeText(this, "Syncing...", Toast.LENGTH_SHORT).show()
                syncFromCloud { Toast.makeText(this, "Cloud synced!", Toast.LENGTH_SHORT).show() }
            }
        }

        addSection("PRIVACY & SHIELD")
        addSetRow("AdBlock Shield", "Blocked ${blockedAdsCount.get()} ads & trackers", null, isAdBlockEnabled) {
            isAdBlockEnabled = !isAdBlockEnabled
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("ad_block", isAdBlockEnabled).apply()
            dialog.dismiss(); showSettingsDialog()
        }
        addSetRow("Lite / Data Saver", "Skip heavy images to save data & speed up", null, isLiteMode) {
            isLiteMode = !isLiteMode
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("lite_mode", isLiteMode).apply()
            for (wv in tabs) applyWebViewDarkAndDesktop(wv)
            getCurrentWebView()?.let { if (it.url?.startsWith(HOME_URL) == false) it.reload() }
            dialog.dismiss(); showSettingsDialog()
        }
        addSetRow("App Lock (Fingerprint / PIN)", "Require device lock when opening browser", null, isAppLockEnabled) {
            if (!isAppLockEnabled) {
                val bm = androidx.biometric.BiometricManager.from(this)
                val ok = bm.canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                if (ok != androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) {
                    Toast.makeText(this, "Set a phone PIN or Fingerprint in Device Settings first", Toast.LENGTH_LONG).show()
                    return@addSetRow
                }
                isAppLockEnabled = true; isAppUnlocked = true
            } else isAppLockEnabled = false
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("app_lock", isAppLockEnabled).apply()
            dialog.dismiss(); showSettingsDialog()
        }

        addSection("SEARCH & HOME FEED")
        addSetRow("Default Search Engine", "Tap to choose from list", "${ENGINES[engineIdx].name} ›") {
            dialog.dismiss()
            showSearchEngineDialog { showSettingsDialog() }
        }
        addSetRow("Discover News Feed", "TOI, NDTV, HT, The Hindu, Express & BBC", null, isDiscoverEnabled) {
            isDiscoverEnabled = !isDiscoverEnabled
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("discover_enabled", isDiscoverEnabled).apply()
            for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
            dialog.dismiss(); showSettingsDialog()
        }

        addSection("APPEARANCE & COLORS")
        val tNames = arrayOf("Paper Light", "Obsidian Dark", "AMOLED Black")
        val tPills = arrayOf("Light", "Dark", "AMOLED")
        addSetRow("Theme Mode", tNames[themeMode], "${tPills[themeMode]} ›") {
            themeMode = (themeMode + 1) % 3; isDarkMode = themeMode > 0
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("theme_mode", themeMode).putBoolean("dark_mode_v2", isDarkMode).apply()
            AppCompatDelegate.setDefaultNightMode(if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO)
            applyTheme(); dialog.dismiss(); showSettingsDialog()
        }

        val wNames = arrayOf("Aurora Mesh", "Sunset Glow", "Emerald Ocean", "Cyber Grid", "Editorial Dot", "Minimal Pure", "Custom Photo")
        addSetRow("Home Wallpaper", wNames[homeWall.coerceIn(0, 6)], "Choose ›") {
            dialog.dismiss()
            showWallpaperDialog { showSettingsDialog() }
        }

        val accCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f).toInt(), dp(12f).toInt(), dp(14f).toInt(), dp(12f).toInt())
            background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
        }
        val accTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        accTop.addView(TextView(this).apply {
            text = "Accent Color"; textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        accTop.addView(TextView(this).apply {
            text = "+ Custom"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 9f)
            setPadding(dp(10f).toInt(), dp(5f).toInt(), dp(10f).toInt(), dp(5f).toInt())
            setOnClickListener { dialog.dismiss(); showCustomColorDialog { showSettingsDialog() } }
        })
        accCard.addView(accTop)
        val dotsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        ACCENTS.forEachIndexed { idx, preset ->
            val sel = customAccHex.isEmpty() && idx == accentIdx
            dotsRow.addView(View(this).apply {
                background = gradientBg(preset.startHex, preset.endHex, 13f, if (sel) cTextPrimary() else null, if (sel) 2f else 0f)
                layoutParams = LinearLayout.LayoutParams(dp(26f).toInt(), dp(26f).toInt()).apply { marginStart = dp(4f).toInt(); marginEnd = dp(4f).toInt() }
                setOnClickListener {
                    customAccHex = ""; accentIdx = idx
                    getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("accent_idx", accentIdx).putString("custom_acc_hex", "").apply()
                    applyTheme(); dialog.dismiss(); showSettingsDialog()
                }
            })
        }
        accCard.addView(dotsRow); box.addView(accCard)

        val zoomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f).toInt(), dp(10f).toInt(), dp(14f).toInt(), dp(10f).toInt())
            background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
        }
        val tvZoomLbl = TextView(this).apply {
            text = "Text Size: $textZoomPercent%"; textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun mkZBtn(txt: String) = TextView(this).apply {
            text = txt; textSize = 15f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 10f)
            layoutParams = LinearLayout.LayoutParams(dp(34f).toInt(), dp(30f).toInt()).apply { marginStart = dp(6f).toInt() }
        }
        val btnZMinus = mkZBtn("-"); val btnZPlus = mkZBtn("+")
        btnZMinus.setOnClickListener {
            textZoomPercent = (textZoomPercent - 10).coerceAtLeast(70)
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("text_zoom", textZoomPercent).apply()
            for (wv in tabs) wv.settings.textZoom = textZoomPercent; tvZoomLbl.text = "Text Size: $textZoomPercent%"
        }
        btnZPlus.setOnClickListener {
            textZoomPercent = (textZoomPercent + 10).coerceAtMost(160)
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("text_zoom", textZoomPercent).apply()
            for (wv in tabs) wv.settings.textZoom = textZoomPercent; tvZoomLbl.text = "Text Size: $textZoomPercent%"
        }
        zoomRow.addView(tvZoomLbl); zoomRow.addView(btnZMinus); zoomRow.addView(btnZPlus); box.addView(zoomRow)

        addSection("ABOUT & UPDATES")
        val verName = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "5.7" } catch (_: Exception) { "5.7" }
        addSetRow("Check for App Updates", "Installed: v$verName", "Check") { dialog.dismiss(); checkForAppUpdate(true) }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), (resources.displayMetrics.heightPixels * 0.82).toInt())
        animateDialogEntry(root); dialog.show()
    }

    

    

    private fun showAuthDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f).toInt(), dp(20f).toInt(), dp(20f).toInt(), dp(20f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val tvTitle = TextView(this).apply {
            text = "Cloud Sync Account"; textSize = 19f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
        }
        val tvSub = TextView(this).apply {
            text = "Sign in to sync your history & bookmarks"; textSize = 12.5f
            setTextColor(Color.parseColor(cTextSecondary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f).toInt(); bottomMargin = dp(14f).toInt() }
        }
        val etEmail = EditText(this).apply {
            hint = "Email address"; inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; isSingleLine = true
            setHintTextColor(Color.parseColor(cTextSecondary())); setTextColor(Color.parseColor(cTextPrimary()))
            setPadding(dp(12f).toInt(), dp(11f).toInt(), dp(12f).toInt(), dp(11f).toInt())
            background = roundedBg(cSurface(), 12f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        val passRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(cSurface(), 12f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14f).toInt() }
        }
        val etPass = EditText(this).apply {
            hint = "Password (min 6 chars)"; isSingleLine = true; transformationMethod = PasswordTransformationMethod.getInstance()
            setHintTextColor(Color.parseColor(cTextSecondary())); setTextColor(Color.parseColor(cTextPrimary()))
            background = null; setPadding(dp(12f).toInt(), dp(11f).toInt(), dp(8f).toInt(), dp(11f).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        var passVisible = false
        val btnToggle = TextView(this).apply {
            text = "SHOW"; textSize = 11f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(accStart())); setPadding(dp(10f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            setOnClickListener {
                passVisible = !passVisible
                etPass.transformationMethod = if (passVisible) HideReturnsTransformationMethod.getInstance() else PasswordTransformationMethod.getInstance()
                etPass.setSelection(etPass.text.length)
                text = if (passVisible) "HIDE" else "SHOW"
            }
        }
        passRow.addView(etPass); passRow.addView(btnToggle)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnSignIn = TextView(this).apply {
            text = "Sign In"; textSize = 14f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 12f)
            setPadding(0, dp(12f).toInt(), 0, dp(12f).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f).toInt() }
        }
        val btnSignUp = TextView(this).apply {
            text = "Register"; textSize = 14f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cCard(), 12f, cCardStroke(), 1f)
            setPadding(0, dp(12f).toInt(), 0, dp(12f).toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6f).toInt() }
        }
        btnRow.addView(btnSignIn); btnRow.addView(btnSignUp)

        val btnGuest = TextView(this).apply {
            text = "Continue as Guest"; textSize = 13f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); setPadding(0, dp(12f).toInt(), 0, dp(2f).toInt())
        }
        root.addView(tvTitle); root.addView(tvSub); root.addView(etEmail); root.addView(passRow); root.addView(btnRow); root.addView(btnGuest)

        fun handleAuth(isRegister: Boolean) {
            val em = etEmail.text.toString().trim(); val pw = etPass.text.toString()
            if (em.isEmpty() || pw.length < 6) { Toast.makeText(this, "Enter valid email & 6+ char password", Toast.LENGTH_SHORT).show(); return }
            val task = if (isRegister) auth.createUserWithEmailAndPassword(em, pw) else auth.signInWithEmailAndPassword(em, pw)
            task.addOnSuccessListener {
                getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("guest_mode", false).apply()
                syncFromCloud(); Toast.makeText(this, "Signed in!", Toast.LENGTH_SHORT).show(); dialog.dismiss()
            }.addOnFailureListener { e ->
                Toast.makeText(this, "Auth failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
            }
        }
        btnSignIn.setOnClickListener { handleAuth(false) }
        btnSignUp.setOnClickListener { handleAuth(true) }
        btnGuest.setOnClickListener {
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putBoolean("guest_mode", true).apply()
            dialog.dismiss()
        }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun installApkFile(apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Install failed: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private fun downloadAndInstallUpdate(apkUrl: String, tag: String) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(false)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f).toInt(), dp(20f).toInt(), dp(20f).toInt(), dp(20f).toInt())
            background = roundedBg(cBgMain(), 20f, cCardStroke(), 1.2f)
        }
        val tvHead = TextView(this).apply {
            text = "Downloading Update $tag"; textSize = 16.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
        }
        val tvPct = TextView(this).apply {
            text = "Connecting..."; textSize = 12.5f; setTextColor(Color.parseColor(cTextSecondary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f).toInt(); bottomMargin = dp(10f).toInt() }
        }
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0; isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14f).toInt() }
        }
        var cancelled = false
        val btnCancel = TextView(this).apply {
            text = "Cancel"; textSize = 13f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 10f)
            setPadding(0, dp(10f).toInt(), 0, dp(10f).toInt())
            setOnClickListener { cancelled = true; dialog.dismiss() }
        }
        root.addView(tvHead); root.addView(tvPct); root.addView(pb); root.addView(btnCancel)
        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.86).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()

        Thread {
            val outFile = File(cacheDir, "update_${tag.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.apk")
            try {
                var curUrl = apkUrl; var conn: HttpURLConnection; var hops = 0
                while (true) {
                    conn = URL(curUrl).openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = false; conn.connectTimeout = 12000; conn.readTimeout = 20000
                    conn.setRequestProperty("User-Agent", "MyBrowser")
                    val code = conn.responseCode
                    if (code in listOf(301, 302, 303, 307, 308) && hops < 6) {
                        val loc = conn.getHeaderField("Location") ?: break; conn.disconnect(); curUrl = URL(URL(curUrl), loc).toString(); hops++
                    } else break
                }
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong
                var downloaded = 0L
                val buf = ByteArray(8192)
                conn.inputStream.use { inp ->
                    FileOutputStream(outFile).use { out ->
                        while (!cancelled) {
                            val r = inp.read(buf); if (r == -1) break
                            out.write(buf, 0, r); downloaded += r
                            if (total > 0) {
                                val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                                val mbDone = String.format("%.1f", downloaded / 1048576.0)
                                val mbTot = String.format("%.1f", total / 1048576.0)
                                runOnUiThread {
                                    if (dialog.isShowing) { pb.isIndeterminate = false; pb.progress = pct; tvPct.text = "$pct% • $mbDone / $mbTot MB" }
                                }
                            } else {
                                val mbDone = String.format("%.1f", downloaded / 1048576.0)
                                runOnUiThread { if (dialog.isShowing) tvPct.text = "Downloaded $mbDone MB..." }
                            }
                        }
                    }
                }
                conn.disconnect()
                if (cancelled) { outFile.delete(); return@Thread }
                runOnUiThread {
                    if (dialog.isShowing) dialog.dismiss()
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                        pendingInstallApk = outFile
                        Toast.makeText(this, "Allow 'Install unknown apps' once to install update", Toast.LENGTH_LONG).show()
                        installPermLauncher.launch(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    } else {
                        installApkFile(outFile)
                    }
                }
            } catch (_: Exception) {
                outFile.delete()
                if (!cancelled) runOnUiThread {
                    if (dialog.isShowing) dialog.dismiss()
                    Toast.makeText(this, "Direct download failed, opening site...", Toast.LENGTH_SHORT).show()
                    createNewTab("https://tasadduque2004.github.io/MyBrowser-/")
                }
            }
        }.start()
    }

    private fun checkForAppUpdate(manual: Boolean) {
        Thread {
            try {
                val pInfo = try { packageManager.getPackageInfo(packageName, 0) } catch (_: Exception) { null }
                val curVer = pInfo?.versionName ?: "5.4"
                val curCode = if (pInfo == null) 0L else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pInfo.longVersionCode else @Suppress("DEPRECATION") pInfo.versionCode.toLong()
                fun isNewer(remote: String, local: String): Boolean {
                    val r = remote.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
                    val l = local.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
                    for (i in 0 until maxOf(r.size, l.size)) {
                        val rv = r.getOrElse(i) { 0 }; val lv = l.getOrElse(i) { 0 }
                        if (rv != lv) return rv > lv
                    }
                    return false
                }

                var tag = ""
                var remoteBuild = 0L
                var sizeStr = ""
                var apkUrl = "https://tasadduque2004.github.io/MyBrowser-/Tasadduques-Browser.apk"

                try {
                    val conn = URL("https://tasadduque2004.github.io/MyBrowser-/version.json?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
                    conn.connectTimeout = 5000; conn.readTimeout = 5000; conn.setRequestProperty("User-Agent", "MyBrowser")
                    if (conn.responseCode == 200) {
                        val j = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        tag = j.optString("tag", "")
                        remoteBuild = j.optLong("build", 0L)
                        sizeStr = j.optString("apkSize", "")
                    }
                    conn.disconnect()
                } catch (_: Exception) {}

                if (tag.isBlank() || remoteBuild == 0L) {
                    try {
                        val conn = URL("https://api.github.com/repos/Tasadduque2004/MyBrowser-/releases/latest").openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000; conn.readTimeout = 5000
                        conn.setRequestProperty("Accept", "application/vnd.github+json")
                        conn.setRequestProperty("User-Agent", "MyBrowser")
                        if (conn.responseCode == 200) {
                            val j = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                            if (tag.isBlank()) tag = j.optString("tag_name", "")
                            val b = j.optString("body", "")
                            Regex("Build #(\\d+)").find(b)?.groupValues?.get(1)?.toLongOrNull()?.let { if (it > remoteBuild) remoteBuild = it }
                            val assets = j.optJSONArray("assets")
                            if (assets != null && assets.length() > 0) {
                                val dl = assets.optJSONObject(0)?.optString("browser_download_url", "") ?: ""
                                if (dl.startsWith("http")) apkUrl = dl
                            }
                        }
                        conn.disconnect()
                    } catch (_: Exception) {}
                }

                val hasUpdate = tag.isNotBlank() && (isNewer(tag, curVer) || (remoteBuild > 0L && (remoteBuild + 10L) > curCode))
                if (hasUpdate) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val bStr = if (remoteBuild > 0L) " (Build #$remoteBuild)" else ""
                        val info = if (sizeStr.isNotEmpty()) " • $sizeStr" else ""
                        AlertDialog.Builder(this)
                            .setTitle("Update Available • $tag")
                            .setMessage("A new update $tag$bStr$info is ready to install.")
                            .setPositiveButton("Install Now") { _, _ -> downloadAndInstallUpdate(apkUrl, tag) }
                            .setNeutralButton("Open Site") { _, _ -> createNewTab("https://tasadduque2004.github.io/MyBrowser-/") }
                            .setNegativeButton("Later", null)
                            .show()
                    }
                } else if (manual) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) Toast.makeText(this, "MyBrowser v$curVer is up to date", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Exception) {
                if (manual) runOnUiThread {
                    if (!isFinishing && !isDestroyed) Toast.makeText(this, "Update check failed", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun hostKeyOf(url: String): String {
        return try {
            (Uri.parse(url).host ?: url).lowercase().removePrefix("www.").removePrefix("m.").removePrefix("en.")
        } catch (_: Exception) { url.lowercase() }
    }

    private fun getRemovedQuickHosts(): MutableSet<String> {
        val raw = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).getString("removed_quick_sites", null) ?: return mutableSetOf()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
    }

    private fun saveRemovedQuickHosts(set: Set<String>) {
        getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putString("removed_quick_sites", set.joinToString("|")).apply()
    }

    private fun getPinnedSites(): List<Pair<String, String>> {
        val prefs = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("custom_quick_sites", null)
        val res = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val n = o.optString("name", "").trim(); val u = o.optString("url", "").trim()
                    if (n.isNotEmpty() && u.startsWith("http")) {
                        val k = hostKeyOf(u)
                        if (seen.add(k)) res.add(n to u)
                    }
                }
            } catch (_: Exception) {}
        }
        if (res.size < 8) {
            val removed = getRemovedQuickHosts()
            for (top in dbHelper.getTopSites(16)) {
                if (res.size >= 8) break
                val k = hostKeyOf(top.url)
                if (k !in removed && seen.add(k)) res.add(top.name to top.url)
            }
        }
        return res.take(8)
    }

    private fun savePinnedSites(list: List<Pair<String, String>>) {
        val arr = JSONArray()
        for ((n, u) in list.take(8)) arr.put(JSONObject().apply { put("name", n); put("url", u) })
        getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putString("custom_quick_sites", arr.toString()).apply()
        for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
    }

    private fun showManageQuickAccessDialog() {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        header.addView(TextView(this).apply {
            text = "Edit Quick Access"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val btnReset = TextView(this).apply {
            text = "Reset Auto"; textSize = 11.5f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cPillMuted(), 9f)
            setPadding(dp(9f).toInt(), dp(5f).toInt(), dp(9f).toInt(), dp(5f).toInt())
        }
        val btnClose = TextView(this).apply {
            text = "✕"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 15f)
            layoutParams = LinearLayout.LayoutParams(dp(30f).toInt(), dp(30f).toInt()).apply { marginStart = dp(8f).toInt() }
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(btnReset); header.addView(btnClose); root.addView(header)

        val list = getPinnedSites().toMutableList()
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            background = roundedBg(cCard(), 14f, cCardStroke(), 1f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
        }
        val etName = EditText(this).apply {
            hint = "Name (e.g. YouTube)"; isSingleLine = true; textSize = 13.5f
            setHintTextColor(Color.parseColor(cTextSecondary())); setTextColor(Color.parseColor(cTextPrimary()))
            background = roundedBg(cSurface(), 10f, cCardStroke(), 1f); setPadding(dp(10f).toInt(), dp(8f).toInt(), dp(10f).toInt(), dp(8f).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f).toInt() }
        }
        val etSiteUrl = EditText(this).apply {
            hint = "URL (e.g. youtube.com)"; isSingleLine = true; textSize = 13.5f
            setHintTextColor(Color.parseColor(cTextSecondary())); setTextColor(Color.parseColor(cTextPrimary()))
            background = roundedBg(cSurface(), 10f, cCardStroke(), 1f); setPadding(dp(10f).toInt(), dp(8f).toInt(), dp(10f).toInt(), dp(8f).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
        }
        val btnAdd = TextView(this).apply {
            text = "+ Pin Shortcut (Max 8)"; textSize = 13f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 10f)
            setPadding(0, dp(9f).toInt(), 0, dp(9f).toInt())
        }
        addRow.addView(etName); addRow.addView(etSiteUrl); addRow.addView(btnAdd); root.addView(addRow)

        val lv = ListView(this).apply {
            divider = null; dividerHeight = dp(6f).toInt()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.34).toInt())
        }
        root.addView(lv)

        lateinit var adapter: BaseAdapter
        adapter = object : BaseAdapter() {
            override fun getCount() = list.size
            override fun getItem(p: Int) = list[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(pos: Int, cv: View?, parent: ViewGroup): View {
                val (n, u) = list[pos]
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12f).toInt(), dp(9f).toInt(), dp(12f).toInt(), dp(9f).toInt())
                    background = roundedBg(cCard(), 12f, cCardStroke(), 1f)
                }
                val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                col.addView(TextView(this@MainActivity).apply { text = n; textSize = 13.5f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(cTextPrimary())) })
                col.addView(TextView(this@MainActivity).apply { text = u; textSize = 11f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(Color.parseColor(cTextSecondary())) })
                val btnDel = TextView(this@MainActivity).apply {
                    text = "✕"; textSize = 13f; gravity = Gravity.CENTER
                    setTextColor(Color.parseColor(cTextSecondary())); background = roundedBg(cPillMuted(), 13f)
                    layoutParams = LinearLayout.LayoutParams(dp(26f).toInt(), dp(26f).toInt())
                    setOnClickListener {
                        val removedItem = list.removeAt(pos)
                        val rSet = getRemovedQuickHosts(); rSet.add(hostKeyOf(removedItem.second)); saveRemovedQuickHosts(rSet)
                        val raw = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).getString("custom_quick_sites", null)
                        val manual = mutableListOf<Pair<String, String>>()
                        if (!raw.isNullOrBlank()) try {
                            val arr = JSONArray(raw)
                            for (i in 0 until arr.length()) {
                                val o = arr.getJSONObject(i); val n = o.optString("name", "").trim(); val u = o.optString("url", "").trim()
                                if (n.isNotEmpty() && u.startsWith("http") && hostKeyOf(u) != hostKeyOf(removedItem.second)) manual.add(n to u)
                            }
                        } catch (_: Exception) {}
                        savePinnedSites(manual)
                        list.clear(); list.addAll(getPinnedSites())
                        adapter.notifyDataSetChanged()
                    }
                }
                row.addView(col); row.addView(btnDel); return row
            }
        }
        lv.adapter = adapter
        btnAdd.setOnClickListener {
            val n = etName.text.toString().trim(); var u = etSiteUrl.text.toString().trim()
            if (n.isEmpty() || u.isEmpty()) { Toast.makeText(this, "Enter name & URL", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) u = "https://$u"
            val rSet = getRemovedQuickHosts(); rSet.remove(hostKeyOf(u)); saveRemovedQuickHosts(rSet)
            val raw = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).getString("custom_quick_sites", null)
            val manual = mutableListOf<Pair<String, String>>()
            if (!raw.isNullOrBlank()) try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i); val pn = o.optString("name", "").trim(); val pu = o.optString("url", "").trim()
                    if (pn.isNotEmpty() && pu.startsWith("http") && hostKeyOf(pu) != hostKeyOf(u)) manual.add(pn to pu)
                }
            } catch (_: Exception) {}
            manual.add(0, n to u)
            savePinnedSites(manual)
            list.clear(); list.addAll(getPinnedSites())
            etName.setText(""); etSiteUrl.setText(""); adapter.notifyDataSetChanged()
        }
        btnReset.setOnClickListener {
            getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().remove("custom_quick_sites").remove("removed_quick_sites").apply()
            list.clear(); list.addAll(getPinnedSites()); adapter.notifyDataSetChanged()
            for (wv in tabs) if (wv.url?.startsWith(HOME_URL) == true) loadHomePage(wv)
            Toast.makeText(this, "Reset to Top Sites", Toast.LENGTH_SHORT).show()
        }

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showTranslateDialog(pageUrl: String) {
        val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt(), dp(18f).toInt())
            background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
        }
        root.addView(TextView(this).apply {
            text = "Translate Page To"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
        })
        val langs = listOf("Hindi (हिन्दी)" to "hi", "English" to "en", "Urdu (اردو)" to "ur", "Arabic (العربية)" to "ar", "Spanish (Español)" to "es")
        for ((lbl, code) in langs) {
            val row = TextView(this).apply {
                text = lbl; textSize = 14.5f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(cTextPrimary())); background = roundedBg(cCard(), 13f, cCardStroke(), 1f)
                setPadding(dp(14f).toInt(), dp(12f).toInt(), dp(14f).toInt(), dp(12f).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f).toInt() }
                setOnClickListener {
                    val trUrl = "https://translate.google.com/translate?sl=auto&tl=$code&u=${URLEncoder.encode(pageUrl, "UTF-8")}"
                    getCurrentWebView()?.loadUrl(trUrl); dialog.dismiss()
                }
            }
            root.addView(row)
        }
        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.86).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        animateDialogEntry(root); dialog.show()
    }

    private fun showPageQrDialog(pageUrl: String) {
        try {
            val bmp = com.journeyapps.barcodescanner.BarcodeEncoder().encodeBitmap(pageUrl, com.google.zxing.BarcodeFormat.QR_CODE, 600, 600)
            val dialog = Dialog(this); dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(20f).toInt(), dp(20f).toInt(), dp(20f).toInt(), dp(20f).toInt())
                background = roundedBg(cBgMain(), 22f, cCardStroke(), 1.2f)
            }
            root.addView(TextView(this).apply {
                text = "Page QR Code"; textSize = 18f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.parseColor(cTextPrimary()))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12f).toInt() }
            })
            val qrCard = LinearLayout(this).apply {
                setPadding(dp(12f).toInt(), dp(12f).toInt(), dp(12f).toInt(), dp(12f).toInt())
                background = roundedBg("#FFFFFF", 16f, cCardStroke(), 1f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10f).toInt() }
            }
            qrCard.addView(ImageView(this).apply { setImageBitmap(bmp); layoutParams = LinearLayout.LayoutParams(dp(210f).toInt(), dp(210f).toInt()) })
            root.addView(qrCard)
            root.addView(TextView(this).apply {
                text = pageUrl; textSize = 11.5f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                setTextColor(Color.parseColor(cTextSecondary()))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14f).toInt() }
            })
            val btnClose = TextView(this).apply {
                text = "Close"; textSize = 14f; gravity = Gravity.CENTER; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 12f)
                setPadding(0, dp(11f).toInt(), 0, dp(11f).toInt())
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setOnClickListener { dialog.dismiss() }
            }
            root.addView(btnClose)
            dialog.setContentView(root)
            dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.86).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            animateDialogEntry(root); dialog.show()
        } catch (_: Exception) {
            Toast.makeText(this, "Could not generate QR", Toast.LENGTH_SHORT).show()
        }
    }

    private fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try {
                val params = android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                Toast.makeText(this, "PiP unavailable on this device", Toast.LENGTH_SHORT).show()
            }
        } else Toast.makeText(this, "PiP requires Android 8.0+", Toast.LENGTH_SHORT).show()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (customView != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) enterPipMode()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            llTopBar.visibility = View.GONE; llBottomOuter.visibility = View.GONE; llFindBar.visibility = View.GONE
            setScrollTopVisible(false, instant = true); lvSuggestions.visibility = View.GONE; clipBannerView?.visibility = View.GONE
        } else setBarsVisible(true, force = true)
    }

    private fun showLockOverlay() {
        if (lockOverlayView != null) { lockOverlayView?.visibility = View.VISIBLE; return }
        val parent = rootLayout.parent as? FrameLayout ?: return
        val ov = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(cBgMain()))
            isClickable = true; isFocusable = true; elevation = dp(24f)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        box.addView(TextView(this).apply { text = "🔒"; textSize = 44f; gravity = Gravity.CENTER })
        box.addView(TextView(this).apply {
            text = "Browser Locked"; textSize = 20f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(cTextPrimary()))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f).toInt(); bottomMargin = dp(16f).toInt() }
        })
        box.addView(TextView(this).apply {
            text = "Tap to Unlock"; textSize = 14f; setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(Color.WHITE); background = gradientBg(accStart(), accEnd(), 14f)
            setPadding(dp(24f).toInt(), dp(12f).toInt(), dp(24f).toInt(), dp(12f).toInt())
            setOnClickListener { promptAppUnlock() }
        })
        ov.addView(box); parent.addView(ov); lockOverlayView = ov
    }

    private fun promptAppUnlock() {
        showLockOverlay()
        if (isBiometricPromptShowing) return
        isBiometricPromptShowing = true
        val executor = androidx.core.content.ContextCompat.getMainExecutor(this)
        val prompt = androidx.biometric.BiometricPrompt(this, executor, object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                isAppUnlocked = true; isBiometricPromptShowing = false; lockOverlayView?.visibility = View.GONE
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { isBiometricPromptShowing = false }
            override fun onAuthenticationFailed() { isBiometricPromptShowing = false }
        })
        val info = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Tasadduque's Browser")
            .setSubtitle("Verify Fingerprint or Device PIN")
            .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        try { prompt.authenticate(info) } catch (_: Exception) { isAppUnlocked = true; isBiometricPromptShowing = false; lockOverlayView?.visibility = View.GONE }
    }

    private fun showClipboardPill(clipUrl: String) {
        val parent = webAreaFrame
        lastClipPrompted = clipUrl
        getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putString("last_clip_prompted", clipUrl).apply()
        clipBannerView?.let { parent.removeView(it) }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; elevation = dp(10f)
            setPadding(dp(12f).toInt(), dp(8f).toInt(), dp(10f).toInt(), dp(8f).toInt())
            background = roundedBg(cSurface(), 18f, accVisible(), 1.4f)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                leftMargin = dp(14f).toInt(); rightMargin = dp(14f).toInt(); bottomMargin = dp(12f).toInt()
            }
        }
        fun dismissPill() {
            if (clipBannerView !== pill) return
            clipBannerView = null
            pill.animate().alpha(0f).translationY(dp(16f)).setDuration(180).withEndAction { parent.removeView(pill) }.start()
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f).toInt() } }
        col.addView(TextView(this).apply { text = "Link you copied"; textSize = 10.5f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.parseColor(accVisible())) })
        col.addView(TextView(this).apply { text = getDisplayUrl(clipUrl).ifBlank { clipUrl }; textSize = 12.5f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setTextColor(Color.parseColor(cTextPrimary())) })
        val btnGo = TextView(this).apply {
            text = "Open"; textSize = 12f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.WHITE)
            background = gradientBg(accStart(), accEnd(), 10f); setPadding(dp(12f).toInt(), dp(6f).toInt(), dp(12f).toInt(), dp(6f).toInt())
            setOnClickListener { dismissPill(); loadUrlOrSearch(clipUrl) }
        }
        val btnDis = TextView(this).apply {
            text = "✕"; textSize = 13f; gravity = Gravity.CENTER; setTextColor(Color.parseColor(cTextSecondary()))
            layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), dp(28f).toInt()).apply { marginStart = dp(4f).toInt() }
            setOnClickListener { dismissPill() }
        }
        pill.addView(col); pill.addView(btnGo); pill.addView(btnDis)
        pill.alpha = 0f; pill.translationY = dp(18f)
        parent.addView(pill); clipBannerView = pill
        pill.animate().alpha(1f).translationY(0f).setDuration(200).start()
        pill.postDelayed({ dismissPill() }, 5000L)
    }

    private fun checkClipboardForLink() {
        if (isAppLockEnabled && !isAppUnlocked) return
        try {
            if (lastClipPrompted.isEmpty()) {
                lastClipPrompted = getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).getString("last_clip_prompted", "") ?: ""
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim() ?: return
            if ((clip.startsWith("http://", true) || clip.startsWith("https://", true)) && !clip.contains(" ") && clip != lastClipPrompted && clip != getCurrentWebView()?.url) {
                showClipboardPill(clip)
            }
        } catch (_: Exception) {}
    }

    override fun onResume() {
        super.onResume()
        Handler(Looper.getMainLooper()).postDelayed({ checkClipboardForLink() }, 350)
    }

    override fun onPause() {
        super.onPause()
        dbHelper.saveSessionTabs(tabs.mapNotNull { it.url }.filter { !it.startsWith(HOME_URL) && it != "about:blank" })
        getSharedPreferences("mybrowser_prefs", Context.MODE_PRIVATE).edit().putInt("last_tab_idx", currentTabIndex).apply()
    }

    override fun onDestroy() {
        suggestExecutor.shutdownNow()
        tabPreviews.values.forEach { if (!it.isRecycled) it.recycle() }; tabPreviews.clear(); synchronized(tabBlockedHosts) { tabBlockedHosts.clear() }; tabs.forEach { it.destroy() }; tabs.clear()
        super.onDestroy()
    }
}
