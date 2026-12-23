package com.tubeflow.app

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.tubeflow.app.bridge.TubeFlowBridge
import com.tubeflow.app.download.DownloadService
import com.tubeflow.app.security.CookieStore
import com.tubeflow.app.storage.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var appWebView: WebView
    private lateinit var ytWebView: WebView
    private lateinit var ytDownloadPill: TextView
    private lateinit var fullscreenContainer: FrameLayout

    private lateinit var storageManager: StorageManager
    private lateinit var cookieStore: CookieStore
    private lateinit var bridge: TubeFlowBridge

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var lastDetectedYtUrl: String = ""
    private var isYtLayerVisible = false
    private var isOverlayOpen = false

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            storageManager.savePickedTreeUri(uri)
            emitToWeb("onStoragePicked", storageManager.getStorageInfoJson().toString())
        }
    }

    private val cookieFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val count = cookieStore.saveRawCookies(text)
                val payload = cookieStore.getStatusJson().apply {
                    put("ok", true)
                    put("savedCount", count)
                }
                emitToWeb("onCookiesChanged", payload.toString())
            }.onFailure { err ->
                emitToWeb(
                    "onCookiesChanged",
                    JSONObject().apply {
                        put("ok", false)
                        put("error", err.message ?: "Failed to read cookie file")
                    }.toString()
                )
            }
        }
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* handled gracefully */ }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        storageManager = StorageManager(this)
        cookieStore = CookieStore(this)

        window.statusBarColor = Color.parseColor("#08080D")
        window.navigationBarColor = Color.parseColor("#111119")

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#08080D"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Embedded YouTube player/browser layer (sits behind or above the app bottom nav area)
        ytWebView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                topMargin = dp(58)
                bottomMargin = dp(74)
            }
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#0F0F0F"))
        }

        // Main TubeFlow WebApp UI layer
        appWebView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.TRANSPARENT)
        }

        fullscreenContainer = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }

        ytDownloadPill = TextView(this).apply {
            text = "⬇  Download"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(18), dp(11), dp(20), dp(11))
            elevation = dp(10).toFloat()
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#FF2E54"), Color.parseColor("#FF7A45"))
            ).apply {
                cornerRadius = dp(999).toFloat()
            }
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                rightMargin = dp(16)
                bottomMargin = dp(86)
            }
            setOnClickListener {
                if (lastDetectedYtUrl.isNotBlank()) {
                    val title = ytWebView.title?.removeSuffix(" - YouTube").orEmpty()
                    val payload = JSONObject().apply {
                        put("url", lastDetectedYtUrl)
                        put("title", title)
                    }
                    emitToWeb("onOpenQualitySheet", payload.toString())
                }
            }
        }

        // Put YouTube WebView on top of appWebView area when visible, leaving top bar & bottom nav accessible
        rootContainer.addView(appWebView)
        rootContainer.addView(ytWebView)
        rootContainer.addView(ytDownloadPill)
        rootContainer.addView(fullscreenContainer)
        setContentView(rootContainer)

        // Apply system bar & cutout insets safely AFTER setContentView so decorView is attached
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(rootContainer)
        runCatching {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }

        bridge = TubeFlowBridge(this, lifecycleScope) { event, payload ->
            emitToWeb(event, payload)
        }

        setupAppWebView()
        setupYouTubeWebView()
        observeEngineAndDownloads()
        requestNotificationPermissionIfNeeded()
        setupBackNavigation()

        appWebView.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupAppWebView() {
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        appWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        appWebView.addJavascriptInterface(bridge, "TubeFlowNative")
        appWebView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYouTubeWebView() {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(ytWebView, true)

        ytWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(false)
            databaseEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        ytWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                // If Google sign-in page is blocked inside embedded WebView, inform WebApp gracefully
                if (url.contains("accounts.google.com")) {
                    emitToWeb("onGoogleAuthNotice", "{}")
                }
                return false
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (!url.isNullOrBlank() && url != lastDetectedYtUrl) {
                    lastDetectedYtUrl = url
                    val isVideo = isYouTubeVideoUrl(url)
                    updatePillVisibility()
                    val title = view?.title?.removeSuffix(" - YouTube").orEmpty()
                    val payload = JSONObject().apply {
                        put("url", url)
                        put("isVideo", isVideo)
                        put("title", title)
                    }
                    emitToWeb("onYouTubeUrlChanged", payload.toString())
                }
            }
        }

        ytWebView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Gravity.CENTER
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                ytDownloadPill.visibility = View.GONE
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }

            override fun onHideCustomView() {
                fullscreenContainer.removeAllViews()
                fullscreenContainer.visibility = View.GONE
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                updatePillVisibility()
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    fun toggleYouTubeLayer(visible: Boolean, targetUrl: String?) {
        isYtLayerVisible = visible
        applyYtVisibility()
        if (visible) {
            val desired = targetUrl ?: if (ytWebView.url.isNullOrBlank()) "https://m.youtube.com/" else null
            if (!desired.isNullOrBlank()) {
                ytWebView.loadUrl(desired)
            }
        } else {
            // Pause YouTube video playback gently when switching away to Downloads/Settings
            ytWebView.evaluateJavascript(
                "document.querySelectorAll('video').forEach(v => v.pause());",
                null
            )
        }
    }

    fun setOverlayOpen(open: Boolean) {
        isOverlayOpen = open
        applyYtVisibility()
    }

    private fun applyYtVisibility() {
        ytWebView.visibility = if (isYtLayerVisible && !isOverlayOpen) View.VISIBLE else View.GONE
        updatePillVisibility()
    }

    private fun updatePillVisibility() {
        ytDownloadPill.visibility =
            if (isYtLayerVisible && !isOverlayOpen && customView == null && isYouTubeVideoUrl(lastDetectedYtUrl)) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    /**
     * Smooth native Bezier arc animation rendered on top of both ytWebView and appWebView,
     * flying the video thumbnail card down into the bottom Downloads tab icon without leaving
     * the current YouTube video page.
     */
    fun playDownloadFlyAnimation(thumbnailUrl: String) {
        runOnUiThread {
            val w = rootContainer.width.toFloat()
            val h = rootContainer.height.toFloat()
            if (w <= 0f || h <= 0f) {
                emitToWeb("onDownloadBadgePop", "{}")
                return@runOnUiThread
            }

            val cardW = dp(66)
            val cardH = dp(42)

            val flyCard = FrameLayout(this).apply {
                layoutParams = FrameLayout.LayoutParams(cardW, cardH)
                elevation = dp(16).toFloat()
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.parseColor("#FF2E54"), Color.parseColor("#FF7A45"))
                ).apply {
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), Color.parseColor("#CCFFFFFF"))
                }
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }

            val thumbView = ImageView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val arrowFallback = TextView(this).apply {
                text = "⬇"
                setTextColor(Color.WHITE)
                textSize = 18f
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            flyCard.addView(thumbView)
            flyCard.addView(arrowFallback)

            val startX = (w / 2f) - (cardW / 2f)
            val startY = (h * 0.56f) - (cardH / 2f)
            // Downloads tab is the 3rd of 4 equal bottom-nav columns -> center ≈ 62.5% width
            val endX = (w * 0.625f) - (cardW / 2f)
            val endY = (h - dp(38) - rootContainer.paddingBottom) - (cardH / 2f)
            val ctrlX = startX + (w * 0.16f)
            val ctrlY = startY - dp(64)

            flyCard.translationX = startX
            flyCard.translationY = startY
            rootContainer.addView(flyCard)

            if (thumbnailUrl.startsWith("http")) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val bmp = runCatching {
                        val conn = (URL(thumbnailUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 2_500
                            readTimeout = 2_500
                            instanceFollowRedirects = true
                        }
                        try {
                            conn.inputStream.use { BitmapFactory.decodeStream(it) }
                        } finally {
                            conn.disconnect()
                        }
                    }.getOrNull()
                    if (bmp != null) {
                        withContext(Dispatchers.Main) {
                            if (flyCard.parent != null) {
                                thumbView.setImageBitmap(bmp)
                                arrowFallback.visibility = View.GONE
                            }
                        }
                    }
                }
            }

            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 640L
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    val t = anim.animatedValue as Float
                    val inv = 1f - t
                    val x = inv * inv * startX + 2f * inv * t * ctrlX + t * t * endX
                    val y = inv * inv * startY + 2f * inv * t * ctrlY + t * t * endY
                    val scale = 1f - (0.76f * t)
                    flyCard.translationX = x
                    flyCard.translationY = y
                    flyCard.scaleX = scale
                    flyCard.scaleY = scale
                    flyCard.rotation = 10f * t
                    flyCard.alpha = if (t < 0.72f) 1f else (1f - ((t - 0.72f) / 0.28f)).coerceIn(0f, 1f)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        rootContainer.removeView(flyCard)
                        emitToWeb("onDownloadBadgePop", "{}")
                    }
                })
                start()
            }
        }
    }

    fun launchFolderPicker() {
        folderPickerLauncher.launch(null)
    }

    fun launchCookieFilePicker() {
        cookieFilePickerLauncher.launch(arrayOf("text/plain", "application/json", "*/*"))
    }

    private fun observeEngineAndDownloads() {
        lifecycleScope.launch {
            TubeFlowApp.engineState.collect { state ->
                val payload = JSONObject().apply {
                    put("state", state.name)
                    put("error", TubeFlowApp.engineError.value ?: "")
                }
                emitToWeb("onEngineStatus", payload.toString())
            }
        }
        lifecycleScope.launch {
            DownloadService.updates.collect { taskJson ->
                emitToWeb("onDownloadProgress", taskJson.toString())
            }
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val url = Regex("""https?://\S+""").find(shared)?.value ?: return
            val payload = JSONObject().apply { put("url", url) }
            appWebView.postDelayed({ emitToWeb("onSharedUrl", payload.toString()) }, 700L)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private var lastBackPressMs: Long = 0L

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    ytWebView.webChromeClient?.onHideCustomView()
                    return
                }
                if (isYtLayerVisible && !isOverlayOpen && ytWebView.canGoBack()) {
                    ytWebView.goBack()
                    return
                }
                appWebView.evaluateJavascript(
                    "(window.__TubeFlow && window.__TubeFlow.handleBack) ? window.__TubeFlow.handleBack() : 'root';"
                ) { rawResult ->
                    val action = rawResult?.trim('"').orEmpty()
                    if (action == "handled") {
                        return@evaluateJavascript
                    }
                    if (isYtLayerVisible && ytWebView.canGoBack()) {
                        ytWebView.goBack()
                        return@evaluateJavascript
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressMs < 2_000L) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    } else {
                        lastBackPressMs = now
                        emitToWeb("onBackExitHint", "{}")
                    }
                }
            }
        })
    }

    private fun emitToWeb(eventName: String, jsonPayload: String) {
        val safeArg = JSONObject.quote(jsonPayload)
        runOnUiThread {
            appWebView.evaluateJavascript(
                "window.__TubeFlow && window.__TubeFlow.emit('$eventName', $safeArg);",
                null
            )
        }
    }

    private fun isYouTubeVideoUrl(url: String): Boolean {
        return url.contains("youtube.com/watch") ||
            url.contains("youtube.com/shorts/") ||
            url.contains("youtu.be/")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        ytWebView.destroy()
        appWebView.destroy()
        super.onDestroy()
    }
}
