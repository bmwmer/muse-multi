package com.museai.container

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.museai.container.ui.MuseAccount
import com.museai.container.ui.MuseUsageQuota
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder

class MuseWebViewManager {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cachedWebViews = LinkedHashMap<String, WebView>(4, 0.75f, true)
    private val progressCallbacks = mutableMapOf<String, (Int) -> Unit>()
    private val usageCallbacks = mutableMapOf<String, (MuseUsageQuota, Boolean) -> Unit>()
    private val syncFailedCallbacks = mutableMapOf<String, () -> Unit>()
    private val rendererGoneCallbacks = mutableMapOf<String, () -> Unit>()
    private val identityCallbacks = mutableMapOf<String, (String) -> Unit>()
    private val sessionStatusCallbacks = mutableMapOf<String, (String?, String?, Boolean) -> Unit>()
    private val incomingMessageCallbacks = mutableMapOf<String, (String) -> Unit>()
    private val approvalsCallbacks = mutableMapOf<String, (Int) -> Unit>()
    private val autoApprovedCallbacks = mutableMapOf<String, (Int) -> Unit>()
    private val scheduledTasksCallbacks = mutableMapOf<String, (List<String>) -> Unit>()

    fun setAccountEventCallbacks(
        accountId: String,
        onIdentityDetected: (String) -> Unit,
        onSessionStatus: (vmState: String?, vmName: String?, expired: Boolean) -> Unit,
        onIncomingMessage: (String) -> Unit,
        onApprovalsUpdated: (Int) -> Unit,
        onScheduledTasksUpdated: (List<String>) -> Unit,
        onAutoApproved: (Int) -> Unit = {}
    ) {
        identityCallbacks[accountId] = onIdentityDetected
        sessionStatusCallbacks[accountId] = onSessionStatus
        incomingMessageCallbacks[accountId] = onIncomingMessage
        approvalsCallbacks[accountId] = onApprovalsUpdated
        scheduledTasksCallbacks[accountId] = onScheduledTasksUpdated
        autoApprovedCallbacks[accountId] = onAutoApproved
    }

    @Volatile
    var autoApproveEnabled: Boolean = false
        private set

    fun setAutoApproveEnabled(enabled: Boolean) {
        autoApproveEnabled = enabled
        if (enabled) {
            startAutoApproveTicker()
        } else {
            stopAutoApproveTicker()
        }
        val flagJs = "window.__museAutoApprove = $enabled; " +
            "if (window.__museAutoApproveScan) window.__museAutoApproveScan();"
        cachedWebViews.values.toList().forEach { webView ->
            webView.post {
                runCatching { webView.evaluateJavascript(flagJs, null) }
            }
        }
    }

    // Paused WebViews freeze their own timers/MutationObservers, so while auto-approve
    // is on, Kotlin periodically pokes each warm WebView to run a scan from the outside.
    private val autoApproveTicker = object : Runnable {
        override fun run() {
            if (!autoApproveEnabled) return
            cachedWebViews.values.toList().forEach { webView ->
                webView.post {
                    runCatching {
                        webView.evaluateJavascript(
                            "window.__museAutoApproveScan && window.__museAutoApproveScan();",
                            null
                        )
                    }
                }
            }
            mainHandler.postDelayed(this, AUTO_APPROVE_TICK_MS)
        }
    }

    private fun startAutoApproveTicker() {
        mainHandler.removeCallbacks(autoApproveTicker)
        mainHandler.postDelayed(autoApproveTicker, AUTO_APPROVE_TICK_MS)
    }

    private fun stopAutoApproveTicker() {
        mainHandler.removeCallbacks(autoApproveTicker)
    }

    fun triggerWebAction(accountId: String, testId: String): Boolean {
        val webView = cachedWebViews[accountId] ?: return false
        val safeId = JSONObject.quote(testId)
        webView.post {
            webView.evaluateJavascript(
                "(function(){var el=document.querySelector('[data-testid='+$safeId+']');if(el){el.click();return true;}return false;})()",
                null
            )
        }
        return true
    }

    val isMultiProfileSupported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    val warmAccountIds: Set<String>
        get() = cachedWebViews.keys.toSet()

    val warmCount: Int
        get() = cachedWebViews.size

    fun accountsWithCookies(accountIds: List<String>): Set<String> {
        if (!isMultiProfileSupported) {
            // Tanpa MultiProfile semua akun berbagi satu cookie jar WebView.
            // hasCookies() akan true karena cookie situs lain mana pun, jadi
            // cek cookie muse.ai secara spesifik. Semua akun mewakili sesi yang
            // sama di jar tunggal itu, jadi semuanya dianggap siap.
            val museCookie = runCatching {
                CookieManager.getInstance().getCookie("https://muse.ai")
            }.getOrNull()
            return if (!museCookie.isNullOrBlank()) accountIds.toSet() else emptySet()
        }
        val store = ProfileStore.getInstance()
        return buildSet {
            accountIds.forEach { id ->
                val hasCookie = runCatching {
                    store.getProfile(id)?.cookieManager?.hasCookies() == true
                }.getOrDefault(false)
                if (hasCookie) add(id)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(
        context: Context,
        account: MuseAccount,
        onProgressChanged: (Int) -> Unit,
        onUsageCaptured: (MuseUsageQuota, isManual: Boolean) -> Unit,
        onUsageSyncFailed: () -> Unit,
        onRendererGone: () -> Unit,
        onShowFileChooser: (
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: WebChromeClient.FileChooserParams
        ) -> Boolean,
        forBackground: Boolean = false
    ): WebView {
        progressCallbacks[account.id] = onProgressChanged
        usageCallbacks[account.id] = onUsageCaptured
        syncFailedCallbacks[account.id] = onUsageSyncFailed
        rendererGoneCallbacks[account.id] = onRendererGone

        cachedWebViews[account.id]?.let { existing ->
            if (!forBackground) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                setWebViewFocusability(existing, allowFocus = true)
            } else {
                setWebViewFocusability(existing, allowFocus = false)
            }
            existing.post {
                existing.resumeTimers()
                existing.onResume()
                if (!forBackground) {
                    setAccountBackgroundState(account.id, inBackground = false)
                }
                existing.requestLayout()
                existing.invalidate()
                if (existing.url.isNullOrBlank() || existing.url == "about:blank") {
                    existing.loadUrl(getSavedOrDefaultUrl(context, account))
                } else if (!forBackground) {
                    existing.evaluateJavascript("window.__museSyncUsageNow && window.__museSyncUsageNow(false)", null)
                }
            }
            return existing
        }

        evictOldestWarmIfNeeded(exceptId = account.id)

        if (isMultiProfileSupported) {
            ProfileStore.getInstance().getOrCreateProfile(account.id)
        }

        val webView = WebView(context).apply {
            // Assign isolated profile immediately before touching WebSettings or navigation
            configureIsolatedProfile(this, account.id)

            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0xFF060A07.toInt())
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setWebViewFocusability(this, allowFocus = !forBackground)

            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    val wv = v as? WebView ?: return
                    nudgeWebViewPaint(wv)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    (v as? WebView)?.onPause()
                }
            })

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            }

            addJavascriptInterface(MuseUsageBridge(context.applicationContext, account.id), "MuseContainerBridge")

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase() ?: return false
                    if (scheme == "https" || scheme == "http") {
                        return false
                    }
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (view != null && url?.contains("muse.ai", ignoreCase = true) == true) {
                        saveLastMuseUrl(context, account.id, url)
                        view.evaluateJavascript("window.__museAutoApprove = ${autoApproveEnabled};", null)
                        view.evaluateJavascript(USAGE_OBSERVER_JS, null)
                        view.evaluateJavascript(NET_TAP_JS, null)
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    destroyWebView(account.id, clearCache = false)
                    rendererGoneCallbacks[account.id]?.invoke()
                    return true
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressCallbacks[account.id]?.invoke(newProgress)
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    if (filePathCallback == null || fileChooserParams == null) {
                        return false
                    }
                    return onShowFileChooser(filePathCallback, fileChooserParams)
                }
            }

            setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                enqueueDownload(
                    context = context,
                    webView = this,
                    profileId = account.id,
                    url = url,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimeType = mimetype
                )
            }
        }

        cachedWebViews[account.id] = webView
        return webView
    }

    private fun configureIsolatedProfile(webView: WebView, profileId: String) {
        if (isMultiProfileSupported) {
            bindIsolatedProfile(webView, profileId)
        } else {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(webView, true)
        }
    }

    internal fun bindIsolatedProfile(webView: WebView, profileId: String) {
        check(isMultiProfileSupported)
        val profile = ProfileStore.getInstance().getOrCreateProfile(profileId)
        WebViewCompat.setProfile(webView, profileId)
        profile.cookieManager.setAcceptCookie(true)
        profile.cookieManager.setAcceptThirdPartyCookies(webView, true)
    }

    private fun enqueueDownload(
        context: Context,
        webView: WebView,
        profileId: String,
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String
    ) {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase()

        if (scheme == "blob") {
            fetchBlobDownload(
                context = context,
                webView = webView,
                blobUrl = url,
                contentDisposition = contentDisposition,
                mimeType = mimeType
            )
            return
        }

        if (scheme == "data") {
            val suggested = URLUtil.guessFileName(url, contentDisposition, mimeType)
            saveDataUrlAsync(
                appContext = context.applicationContext,
                dataUrl = url,
                suggestedFileName = suggested,
                fallbackMimeType = mimeType
            )
            return
        }

        if (scheme != "https" && scheme != "http") {
            Toast.makeText(
                context,
                "Unduhan skema $scheme belum didukung langsung.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        runCatching {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val cookie = if (isMultiProfileSupported) {
                runCatching { ProfileStore.getInstance().getProfile(profileId) }
                    .getOrNull()
                    ?.cookieManager
                    ?.getCookie(url)
            } else {
                CookieManager.getInstance().getCookie(url)
            }

            val request = DownloadManager.Request(uri).apply {
                setMimeType(mimeType)
                if (!cookie.isNullOrBlank()) {
                    addRequestHeader("Cookie", cookie)
                }
                if (userAgent.isNotBlank()) {
                    addRequestHeader("User-Agent", userAgent)
                }
                setTitle(fileName)
                setDescription("Mengunduh dari Muse AI")
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }

            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            Toast.makeText(context, "Mengunduh $fileName", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, "Gagal memulai unduhan", Toast.LENGTH_SHORT).show()
        }
    }

    private fun fetchBlobDownload(
        context: Context,
        webView: WebView,
        blobUrl: String,
        contentDisposition: String,
        mimeType: String
    ) {
        Toast.makeText(context, "Menyiapkan unduhan...", Toast.LENGTH_SHORT).show()
        val guessed = runCatching {
            URLUtil.guessFileName(blobUrl, contentDisposition, mimeType)
        }.getOrDefault("")
        val qUrl = JSONObject.quote(blobUrl)
        val qName = JSONObject.quote(guessed)
        val qMime = JSONObject.quote(mimeType)
        val script = """
            (async function() {
              try {
                var targetUrl = $qUrl;
                var cachedEntry = window.__museBlobCache && window.__museBlobCache[targetUrl];
                var blob = cachedEntry && cachedEntry.blob ? cachedEntry.blob : null;
                if (!blob) {
                  var res = await fetch(targetUrl);
                  if (!res.ok) throw new Error('HTTP ' + res.status);
                  blob = await res.blob();
                }
                var preferredName = (window.__museBlobNames && window.__museBlobNames[targetUrl]) || $qName || '';
                var resolvedMime = (blob && blob.type) || $qMime || 'application/octet-stream';
                var reader = new FileReader();
                reader.onloadend = function() {
                  if (window.MuseContainerBridge && window.MuseContainerBridge.onBlobDownloadData) {
                    window.MuseContainerBridge.onBlobDownloadData(
                      String(reader.result || ''),
                      String(preferredName || ''),
                      String(resolvedMime || '')
                    );
                  }
                };
                reader.onerror = function() {
                  if (window.MuseContainerBridge && window.MuseContainerBridge.onBlobDownloadFailed) {
                    window.MuseContainerBridge.onBlobDownloadFailed('Gagal membaca data file');
                  }
                };
                reader.readAsDataURL(blob);
              } catch (e) {
                if (window.MuseContainerBridge && window.MuseContainerBridge.onBlobDownloadFailed) {
                  window.MuseContainerBridge.onBlobDownloadFailed(String((e && e.message) || e || 'error'));
                }
              }
            })();
        """.trimIndent()
        webView.post {
            webView.evaluateJavascript(script, null)
        }
    }

    private fun saveDataUrlAsync(
        appContext: Context,
        dataUrl: String,
        suggestedFileName: String,
        fallbackMimeType: String
    ) {
        Thread {
            runCatching {
                val commaIdx = dataUrl.indexOf(',')
                require(commaIdx > 0) { "Format data unduhan tidak valid" }
                val meta = dataUrl.substring(5, commaIdx) // strip "data:"
                val payload = dataUrl.substring(commaIdx + 1)
                val isBase64 = meta.endsWith(";base64", ignoreCase = true)
                val extractedMime = meta.substringBefore(';').trim()
                val mimeType = extractedMime.ifBlank { fallbackMimeType.trim() }
                    .ifBlank { "application/octet-stream" }

                val bytes = if (isBase64) {
                    Base64.decode(payload, Base64.DEFAULT)
                } else {
                    URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8)
                }
                require(bytes.isNotEmpty()) { "File kosong" }

                val finalName = resolveSafeDownloadFileName(suggestedFileName, mimeType)
                saveBytesToDownloads(appContext, finalName, mimeType, bytes)
                mainHandler.post {
                    Toast.makeText(appContext, "Tersimpan di Download: $finalName", Toast.LENGTH_LONG).show()
                }
            }.onFailure { err ->
                mainHandler.post {
                    val msg = err.localizedMessage?.takeIf { it.isNotBlank() } ?: "Gagal menyimpan unduhan"
                    Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun resolveSafeDownloadFileName(rawName: String, mimeType: String): String {
        val cleaned = rawName.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
            .trim()
        val extFromMime = MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(mimeType.substringBefore(';').trim().lowercase())
            ?.takeIf { it.isNotBlank() }
            ?: when (mimeType.substringBefore(';').trim().lowercase()) {
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
                "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
                "text/markdown" -> "md"
                "text/csv" -> "csv"
                "application/json" -> "json"
                "application/pdf" -> "pdf"
                "application/zip" -> "zip"
                else -> null
            }

        val isGeneric = cleaned.isBlank() ||
            cleaned.equals("downloadfile.bin", ignoreCase = true) ||
            cleaned.equals("downloadfile", ignoreCase = true) ||
            cleaned.matches(Regex("^[0-9a-f]{8}-[0-9a-f-]{20,}(\\.bin)?$", RegexOption.IGNORE_CASE))

        val baseName = if (isGeneric) {
            "muse_file_${System.currentTimeMillis()}"
        } else {
            cleaned
        }

        if (baseName.endsWith(".bin", ignoreCase = true) && extFromMime != null && extFromMime != "bin") {
            return baseName.dropLast(4) + ".$extFromMime"
        }
        if (!baseName.contains('.') && extFromMime != null) {
            return "$baseName.$extFromMime"
        }
        return baseName
    }

    private fun saveBytesToDownloads(
        appContext: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Tidak bisa membuat file di folder Download")
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("Gagal membuka aliran tulis file")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(itemUri, null, null) }
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?.takeIf { it.exists() || it.mkdirs() }
                ?: appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: appContext.filesDir
            var target = File(dir, fileName)
            var suffix = 1
            while (target.exists()) {
                val stem = fileName.substringBeforeLast('.', fileName)
                val ext = fileName.substringAfterLast('.', "")
                target = File(dir, if (ext.isNotEmpty() && fileName.contains('.')) "${stem}_$suffix.$ext" else "${stem}_$suffix")
                suffix++
            }
            FileOutputStream(target).use { out ->
                out.write(bytes)
                out.flush()
            }
            runCatching {
                MediaScannerConnection.scanFile(appContext, arrayOf(target.absolutePath), arrayOf(mimeType), null)
            }
        }
    }

    fun pauseOtherWebViews(exceptId: String? = null) {
        // Auto-approve needs live JS timers/observers in warm background accounts.
        if (autoApproveEnabled) return
        cachedWebViews.forEach { (id, webView) ->
            if (id != exceptId) {
                runCatching { webView.onPause() }
            }
        }
    }

    fun pauseAllWebViews(exceptIds: Set<String> = emptySet()) {
        if (autoApproveEnabled) return
        cachedWebViews.forEach { (id, webView) ->
            if (id !in exceptIds) {
                runCatching { webView.onPause() }
            }
        }
    }

    fun nudgeWarmWebViews(accountIds: Set<String>) {
        accountIds.forEach { id ->
            val webView = cachedWebViews[id] ?: return@forEach
            runCatching {
                webView.resumeTimers()
                webView.onResume()
                nudgeWebViewPaint(webView)
                webView.evaluateJavascript("window.dispatchEvent(new Event('focus'));", null)
                webView.evaluateJavascript(
                    "window.__museAutoApproveScan && window.__museAutoApproveScan();",
                    null
                )
            }
        }
    }

    fun resumeActiveWebView(accountId: String) {
        val webView = cachedWebViews[accountId] ?: return
        runCatching {
            setWebViewFocusability(webView, allowFocus = true)
            nudgeWebViewPaint(webView)
        }
    }

    fun resumeAllWarmWebViews() {
        cachedWebViews.values.forEach { webView ->
            runCatching {
                webView.resumeTimers()
                webView.onResume()
                webView.evaluateJavascript(
                    "window.__museAutoApproveScan && window.__museAutoApproveScan();",
                    null
                )
            }
        }
    }

    private fun setWebViewFocusability(webView: WebView, allowFocus: Boolean) {
        if (!allowFocus) {
            webView.clearFocus()
        }
        webView.isFocusable = allowFocus
        webView.isFocusableInTouchMode = allowFocus
        webView.descendantFocusability = if (allowFocus) {
            ViewGroup.FOCUS_BEFORE_DESCENDANTS
        } else {
            ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
    }

    fun attachToBackgroundHost(accountId: String, host: ViewGroup) {
        val webView = cachedWebViews[accountId] ?: return
        runCatching {
            setWebViewFocusability(webView, allowFocus = false)
            val currentParent = webView.parent as? ViewGroup
            if (currentParent !== host) {
                currentParent?.removeView(webView)
                host.addView(
                    webView,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
            webView.visibility = View.VISIBLE
            webView.resumeTimers()
            webView.onResume()
            nudgeWebViewPaint(webView)
            setAccountBackgroundState(accountId, inBackground = true)
        }
    }

    fun setAccountBackgroundState(accountId: String, inBackground: Boolean) {
        val webView = cachedWebViews[accountId] ?: return
        runCatching {
            webView.evaluateJavascript(
                "window.__museSetBackground && window.__museSetBackground($inBackground);",
                null
            )
        }
    }

    fun resetUnreadBaseline(accountId: String) {
        val webView = cachedWebViews[accountId] ?: return
        runCatching {
            webView.post {
                webView.evaluateJavascript(
                    "window.__museResetUnreadBaseline && window.__museResetUnreadBaseline();",
                    null
                )
            }
        }
    }

    fun syncAccountUsageById(accountId: String): Boolean {
        val webView = cachedWebViews[accountId] ?: return false
        scanUsageNow(webView)
        return true
    }

    private fun nudgeWebViewPaint(webView: WebView) {
        webView.resumeTimers()
        webView.onResume()
        webView.post {
            webView.requestLayout()
            webView.invalidate()
            webView.evaluateJavascript(
                "(function(){try{requestAnimationFrame(function(){if(document.documentElement){document.documentElement.style.opacity='0.999';requestAnimationFrame(function(){document.documentElement.style.opacity='';});}});}catch(e){}})()",
                null
            )
        }
    }

    /**
     * Akun yang sedang dipakai dispatch (Grup): WebView-nya tidak boleh
     * di-evict, karena pending evaluateJavascript bisa tidak pernah
     * kembali dan turn berhenti tanpa status/error.
     */
    var isAccountBusy: (String) -> Boolean = { false }

    private fun evictOldestWarmIfNeeded(exceptId: String) {
        while (cachedWebViews.size >= MAX_WARM_WEBVIEWS) {
            val victim = cachedWebViews.keys.firstOrNull {
                it != exceptId && !isAccountBusy(it)
            } ?: break
            destroyWebView(victim, clearCache = false)
        }
    }

    fun flushAllCookies() {
        if (isMultiProfileSupported) {
            val store = ProfileStore.getInstance()
            cachedWebViews.keys.forEach { id ->
                runCatching { store.getProfile(id)?.cookieManager?.flush() }
            }
        } else {
            runCatching { CookieManager.getInstance().flush() }
        }
    }

    fun destroyWebView(profileId: String, clearCache: Boolean = true) {
        progressCallbacks.remove(profileId)
        usageCallbacks.remove(profileId)
        syncFailedCallbacks.remove(profileId)
        rendererGoneCallbacks.remove(profileId)
        autoApprovedCallbacks.remove(profileId)
        val webView = cachedWebViews.remove(profileId) ?: return
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.clearHistory()
        if (clearCache) {
            webView.clearCache(true)
        }
        webView.removeAllViews()
        webView.destroy()
    }

    fun resetOrDeleteProfile(profileId: String) {
        destroyWebView(profileId, clearCache = true)

        if (isMultiProfileSupported) {
            val profileStore = ProfileStore.getInstance()
            val profile = runCatching { profileStore.getProfile(profileId) }.getOrNull()
            if (profile != null) {
                profile.cookieManager.removeAllCookies(null)
                profile.cookieManager.flush()
                profile.webStorage.deleteAllData()
                runCatching { profileStore.deleteProfile(profileId) }
            }
        } else {
            val cookieManager = CookieManager.getInstance()
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
            WebStorage.getInstance().deleteAllData()
        }
    }

    fun destroyAll() {
        val keys = cachedWebViews.keys.toList()
        keys.forEach { destroyWebView(it, clearCache = false) }
    }

    fun getSavedOrDefaultUrl(context: Context, account: MuseAccount): String =
        resolveInitialUrl(context, account)

    private fun saveLastMuseUrl(context: Context, accountId: String, rawUrl: String?) {
        val url = rawUrl?.trim() ?: return
        if (!url.startsWith("https://") || !url.contains("muse.ai", ignoreCase = true)) return
        val lower = url.lowercase()
        if (lower.contains("/login") || lower.contains("/signin") || lower.contains("/auth") || lower.contains("/oauth") || lower.contains("/logout")) {
            return
        }
        context.applicationContext
            .getSharedPreferences(PREFS_LAST_URLS, Context.MODE_PRIVATE)
            .edit()
            .putString(accountId, url)
            .apply()
    }

    fun clearSavedUrl(context: Context, accountId: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_LAST_URLS, Context.MODE_PRIVATE)
            .edit()
            .remove(accountId)
            .apply()
    }

    fun scanUsageNow(webView: WebView) {
        webView.evaluateJavascript(USAGE_OBSERVER_JS) {
            webView.evaluateJavascript("window.__museSyncUsageNow && window.__museSyncUsageNow(true)", null)
        }
    }

    private inner class MuseUsageBridge(
        private val appContext: Context,
        private val accountId: String
    ) {
        @JavascriptInterface
        fun onUrlChanged(url: String) {
            saveLastMuseUrl(appContext, accountId, url)
        }

        @JavascriptInterface
        fun onBlobDownloadData(dataUrl: String, suggestedFileName: String, mimeType: String) {
            saveDataUrlAsync(
                appContext = appContext,
                dataUrl = dataUrl,
                suggestedFileName = suggestedFileName,
                fallbackMimeType = mimeType
            )
        }

        @JavascriptInterface
        fun onBlobDownloadFailed(reason: String) {
            mainHandler.post {
                Toast.makeText(appContext, "Gagal mengunduh file dari Muse", Toast.LENGTH_SHORT).show()
            }
        }
        @JavascriptInterface
        fun onUsageParsed(jsonPayload: String, isManual: Boolean) {
            val parsed = runCatching {
                val obj = JSONObject(jsonPayload)
                MuseUsageQuota(
                    planName = obj.optString("planName", "").trim(),
                    weeklyUsedPercent = if (obj.has("weeklyUsedPercent") && !obj.isNull("weeklyUsedPercent")) {
                        obj.optInt("weeklyUsedPercent").coerceIn(0, 100)
                    } else {
                        null
                    },
                    weeklyResetText = obj.optString("weeklyResetText", "").trim(),
                    additionalUsedPercent = if (obj.has("additionalUsedPercent") && !obj.isNull("additionalUsedPercent")) {
                        obj.optInt("additionalUsedPercent").coerceIn(0, 100)
                    } else {
                        null
                    },
                    additionalLeftText = obj.optString("additionalLeftText", "").trim(),
                    additionalPermanent = obj.optBoolean("additionalPermanent", false),
                    syncedAtEpochMs = System.currentTimeMillis()
                )
            }.getOrNull() ?: return

            if (parsed.weeklyUsedPercent == null && parsed.additionalUsedPercent == null) return

            mainHandler.post {
                usageCallbacks[accountId]?.invoke(parsed, isManual)
            }
        }

        @JavascriptInterface
        fun onSyncFailed() {
            mainHandler.post {
                syncFailedCallbacks[accountId]?.invoke()
            }
        }

        @JavascriptInterface
        fun onIdentityDetected(name: String) {
            val clean = name.trim()
            if (clean.isEmpty()) return
            postToWebView { identityCallbacks[accountId]?.invoke(clean) }
        }

        @JavascriptInterface
        fun onSessionStatus(vmState: String?, vmName: String?, expired: Boolean) {
            val cleanState = vmState?.trim()?.takeIf { it.isNotEmpty() }
            val cleanName = vmName?.trim()?.takeIf { it.isNotEmpty() }
            postToWebView { sessionStatusCallbacks[accountId]?.invoke(cleanState, cleanName, expired) }
        }

        @JavascriptInterface
        fun onIncomingMessage(preview: String) {
            val clean = preview.trim()
            postToWebView { incomingMessageCallbacks[accountId]?.invoke(clean) }
        }

        @JavascriptInterface
        fun onApprovalsUpdated(count: Int) {
            postToWebView { approvalsCallbacks[accountId]?.invoke(count.coerceAtLeast(0)) }
        }

        @JavascriptInterface
        fun onAutoApproved(count: Int) {
            val clean = count.coerceAtLeast(0)
            if (clean > 0) {
                postToWebView { autoApprovedCallbacks[accountId]?.invoke(clean) }
            }
        }

        @JavascriptInterface
        fun onScheduledTasksUpdated(tasksJson: String) {
            val list = runCatching {
                val arr = org.json.JSONArray(tasksJson)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val item = arr.optString(i, "").trim()
                        if (item.isNotEmpty()) add(item)
                    }
                }
            }.getOrDefault(emptyList())
            postToWebView { scheduledTasksCallbacks[accountId]?.invoke(list) }
        }

        private fun postToWebView(block: () -> Unit) {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val MAX_WARM_WEBVIEWS = 6
        private const val AUTO_APPROVE_TICK_MS = 20_000L
        private const val PREFS_LAST_URLS = "muse_last_urls"

        fun resolveInitialUrl(context: Context, account: MuseAccount): String {
            val saved = context.applicationContext
                .getSharedPreferences(PREFS_LAST_URLS, Context.MODE_PRIVATE)
                .getString(account.id, null)
                ?.trim()
            return if (!saved.isNullOrBlank() && saved.startsWith("https://") && saved.contains("muse.ai", ignoreCase = true)) {
                saved
            } else {
                account.targetUrl
            }
        }
        // Pencegat jaringan untuk mempelajari endpoint approval muse.ai dari request nyata.
        private val NET_TAP_JS = """
            (function() {
              if (window.__museNetTapInstalled) return;
              window.__museNetTapInstalled = true;
              function report(kind, url, method, body) {
                try {
                  if (!/approv|mcp|tool|permission/i.test(String(url))) return;
                  console.log('[MuseNetTap] ' + kind + ' ' + method + ' ' + url +
                    ' body=' + String(body || '').slice(0, 600));
                } catch (e) {}
              }
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function(input, init) {
                  try {
                    var url = typeof input === 'string' ? input : ((input && input.url) || '');
                    var method = (init && init.method) || (input && input.method) || 'GET';
                    var body = init && init.body ? (typeof init.body === 'string' ? init.body : '[binary]') : '';
                    report('fetch', url, method, body);
                  } catch (e) {}
                  return origFetch.apply(this, arguments);
                };
              }
              var origOpen = XMLHttpRequest.prototype.open;
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function(method, url) {
                this.__museTap = { method: method, url: url };
                return origOpen.apply(this, arguments);
              };
              XMLHttpRequest.prototype.send = function(body) {
                try {
                  if (this.__museTap) report('xhr', this.__museTap.url, this.__museTap.method, typeof body === 'string' ? body : '[binary]');
                } catch (e) {}
                return origSend.apply(this, arguments);
              };
            })();
        """.trimIndent()

        private val USAGE_OBSERVER_JS = """
            (function() {
              if (!location.hostname || location.hostname.indexOf('muse.ai') === -1) return;

              if (!window.__museVisibilityPatched) {
                window.__museVisibilityPatched = true;
                try {
                  Object.defineProperty(document, 'hidden', { configurable: true, get: function() { return false; } });
                  Object.defineProperty(document, 'visibilityState', { configurable: true, get: function() { return 'visible'; } });
                } catch (e) {}
              }

              if (!window.__museBlobHookInstalled) {
                window.__museBlobHookInstalled = true;
                window.__museBlobCache = {};
                window.__museBlobNames = {};
                try {
                  var origCreateObjUrl = URL.createObjectURL.bind(URL);
                  var origRevokeObjUrl = URL.revokeObjectURL.bind(URL);
                  URL.createObjectURL = function(obj) {
                    var resUrl = origCreateObjUrl(obj);
                    try {
                      if (obj instanceof Blob && typeof resUrl === 'string' && resUrl.indexOf('blob:') === 0) {
                        window.__museBlobCache[resUrl] = { blob: obj, createdAt: Date.now() };
                        var keys = Object.keys(window.__museBlobCache);
                        if (keys.length > 8) {
                          keys.sort(function(a, b) {
                            return (window.__museBlobCache[a].createdAt || 0) - (window.__museBlobCache[b].createdAt || 0);
                          });
                          while (keys.length > 8) {
                            var oldKey = keys.shift();
                            delete window.__museBlobCache[oldKey];
                            delete window.__museBlobNames[oldKey];
                          }
                        }
                      }
                    } catch (e) {}
                    return resUrl;
                  };
                  URL.revokeObjectURL = function(targetUrl) {
                    if (window.__museBlobCache && window.__museBlobCache[targetUrl]) {
                      setTimeout(function() {
                        try {
                          delete window.__museBlobCache[targetUrl];
                          delete window.__museBlobNames[targetUrl];
                          origRevokeObjUrl(targetUrl);
                        } catch (e) {}
                      }, 12000);
                      return;
                    }
                    origRevokeObjUrl(targetUrl);
                  };
                  var origAnchorClick = HTMLAnchorElement.prototype.click;
                  HTMLAnchorElement.prototype.click = function() {
                    try {
                      if (this.href && this.href.indexOf('blob:') === 0 && this.download) {
                        window.__museBlobNames[this.href] = String(this.download).trim();
                      }
                    } catch (e) {}
                    return origAnchorClick.apply(this, arguments);
                  };
                  document.addEventListener('click', function(ev) {
                    try {
                      var a = ev.target && ev.target.closest ? ev.target.closest('a[href^="blob:"]') : null;
                      if (a && a.href && a.download) {
                        window.__museBlobNames[a.href] = String(a.download).trim();
                      }
                    } catch (e) {}
                  }, true);
                } catch (e) {}
              }

              if (!window.__museUrlTrackerInstalled) {
                window.__museUrlTrackerInstalled = true;
                var notifyUrl = function() {
                  try {
                    if (window.MuseContainerBridge && window.MuseContainerBridge.onUrlChanged) {
                      window.MuseContainerBridge.onUrlChanged(String(location.href || ''));
                    }
                    if (window.__museAutoApproveScan) {
                      setTimeout(function() { window.__museAutoApproveScan(); }, 900);
                    }
                  } catch (e) {}
                };
                var origPush = history.pushState;
                var origReplace = history.replaceState;
                if (origPush) {
                  history.pushState = function() {
                    var r = origPush.apply(this, arguments);
                    notifyUrl();
                    return r;
                  };
                }
                if (origReplace) {
                  history.replaceState = function() {
                    var r = origReplace.apply(this, arguments);
                    notifyUrl();
                    return r;
                  };
                }
                window.addEventListener('popstate', notifyUrl);
                notifyUrl();
              }

              var FALLBACK_SUB_ACTION_ID = '406cd44441421b58cea8309747129141947de9f499';

              function parseSubscriptionObject(sub) {
                if (!sub || typeof sub !== 'object') return null;
                var usage = sub.usage || {};
                var weeklyPct = typeof usage.percentUsed === 'number' ? Math.round(usage.percentUsed) : null;
                if (weeklyPct === null && typeof sub.usageRowValueLabel === 'string') {
                  var wm = sub.usageRowValueLabel.match(/(\d{1,3})\s*%/);
                  if (wm) weeklyPct = parseInt(wm[1], 10);
                }

                var resetText = '';
                if (typeof sub.statusSubtitle === 'string' && sub.statusSubtitle.trim()) {
                  resetText = sub.statusSubtitle
                    .replace(/^weekly\s+limit\s+resets?(?:\s+on)?\s+/i, '')
                    .replace(/^resets?(?:\s+on)?\s+/i, '')
                    .trim();
                } else if (typeof usage.resetsAt === 'number' && usage.resetsAt > 0) {
                  try {
                    var d = new Date(usage.resetsAt * 1000);
                    resetText = d.toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
                  } catch (e) {}
                }

                var planName = '';
                if (typeof sub.usageRowLabel === 'string' && sub.usageRowLabel.trim()) {
                  planName = sub.usageRowLabel.trim();
                } else if (sub.tier && typeof sub.tier.name === 'string') {
                  planName = sub.tier.name.trim();
                }

                var addPct = null;
                var addLeft = '';
                if (typeof sub.topupRowValueLabel === 'string' && sub.topupRowValueLabel.trim()) {
                  var am = sub.topupRowValueLabel.match(/(\d{1,3})\s*%\s*used(?:\s*\(([^)]+)\))?/i);
                  if (am) {
                    addPct = parseInt(am[1], 10);
                    if (am[2]) addLeft = am[2].trim();
                  } else {
                    addLeft = sub.topupRowValueLabel.trim();
                  }
                }
                if (addPct === null && typeof sub.topupTotal === 'number' && sub.topupTotal > 0 && typeof sub.topupBalance === 'number') {
                  addPct = Math.max(0, Math.min(100, Math.round((1 - (sub.topupBalance / sub.topupTotal)) * 100)));
                }
                var addPermanent = !!(
                  (typeof sub.topupTotal === 'number' && sub.topupTotal > 0) ||
                  (typeof sub.topupBalance === 'number' && sub.topupBalance > 0) ||
                  (typeof sub.topupRowLabel === 'string' && sub.topupRowLabel.trim())
                );

                if (weeklyPct === null && addPct === null) return null;
                return {
                  planName: planName,
                  weeklyUsedPercent: weeklyPct,
                  weeklyResetText: resetText,
                  additionalUsedPercent: addPct,
                  additionalLeftText: addLeft,
                  additionalPermanent: addPermanent
                };
              }

              function parseRscText(text) {
                if (!text || text.indexOf('"subscription"') === -1) return null;
                var lines = text.split(/\r?\n/);
                for (var i = 0; i < lines.length; i++) {
                  var line = lines[i].trim();
                  var colonIdx = line.indexOf(':');
                  var jsonPart = colonIdx > 0 && colonIdx <= 4 ? line.slice(colonIdx + 1) : line;
                  if (jsonPart.charAt(0) !== '{') continue;
                  try {
                    var parsed = JSON.parse(jsonPart);
                    if (parsed && parsed.subscription) {
                      return parseSubscriptionObject(parsed.subscription);
                    }
                  } catch (e) {}
                }
                return null;
              }

              function extractDomUsage() {
                var body = document.body;
                if (!body) return null;
                var rawText = body.innerText || '';
                if (!rawText || (rawText.indexOf('% used') === -1 && rawText.indexOf('Weekly limit') === -1)) {
                  return null;
                }

                var lines = rawText.split(/\r?\n/).map(function(s) { return s.trim(); }).filter(Boolean);
                var usageIdx = -1;
                for (var i = 0; i < lines.length; i++) {
                  if (/^usage$/i.test(lines[i])) {
                    usageIdx = i;
                    break;
                  }
                }

                var slice = usageIdx >= 0 ? lines.slice(usageIdx + 1, usageIdx + 24) : lines;
                var endIdx = slice.length;
                for (var j = 0; j < slice.length; j++) {
                  if (/^(language|appearance|meta account|redeem invite code)$/i.test(slice[j])) {
                    endIdx = j;
                    break;
                  }
                }
                var block = slice.slice(0, endIdx);
                var addIdx = -1;
                for (var k = 0; k < block.length; k++) {
                  if (/additional\s+tokens/i.test(block[k])) {
                    addIdx = k;
                    break;
                  }
                }

                var weeklyLines = addIdx >= 0 ? block.slice(0, addIdx) : block;
                var addLines = addIdx >= 0 ? block.slice(addIdx) : [];

                var weeklyText = weeklyLines.join('\n');
                var addText = addLines.join('\n');

                var weeklyPctMatch = weeklyText.match(/(\d{1,3})\s*%\s*used/i);
                var weeklyResetMatch = weeklyText.match(/weekly\s+limit\s+resets?(?:\s+on)?\s+([^\n]+)/i);
                var planName = '';
                for (var p = 0; p < weeklyLines.length; p++) {
                  var line = weeklyLines[p];
                  if (/%|\bweekly\b|\bupgrade\b|\bnever expires\b/i.test(line)) continue;
                  if (line.length >= 2 && line.length <= 36) {
                    planName = line;
                    break;
                  }
                }

                var addPctMatch = addText.match(/(\d{1,3})\s*%\s*used(?:\s*\(([^)]+)\))?/i);
                var addLeftMatch = addText.match(/\(([^)]*(?:left|tokens)[^)]*)\)/i);
                var addPermanent = /never\s+expires/i.test(addText);

                var weeklyPct = weeklyPctMatch ? parseInt(weeklyPctMatch[1], 10) : null;
                var addPct = addPctMatch ? parseInt(addPctMatch[1], 10) : null;
                if (weeklyPct === null && addPct === null) return null;

                return {
                  planName: planName,
                  weeklyUsedPercent: weeklyPct,
                  weeklyResetText: weeklyResetMatch ? weeklyResetMatch[1].trim() : '',
                  additionalUsedPercent: addPct,
                  additionalLeftText: addPctMatch && addPctMatch[2]
                    ? addPctMatch[2].trim()
                    : (addLeftMatch ? addLeftMatch[1].trim() : ''),
                  additionalPermanent: addPermanent
                };
              }

              function emitQuota(parsed, isManual) {
                if (!parsed) return false;
                var key = JSON.stringify(parsed);
                if (isManual || window.__museLastUsagePayload !== key) {
                  window.__museLastUsagePayload = key;
                  if (window.MuseContainerBridge && window.MuseContainerBridge.onUsageParsed) {
                    window.MuseContainerBridge.onUsageParsed(key, !!isManual);
                  }
                }
                return true;
              }

              async function resolveSubscriptionActionId() {
                if (window.__museSubActionId) return window.__museSubActionId;
                try {
                  var scripts = document.querySelectorAll('script[src*="/_next/static/"]');
                  for (var i = 0; i < scripts.length; i++) {
                    var src = scripts[i].src;
                    if (!src) continue;
                    try {
                      var res = await window.__museRawFetch(src, { cache: 'force-cache' });
                      var txt = await res.text();
                      var m = txt.match(/["']([0-9a-f]{40,42})["'][^;\n]{0,120}"fetchSubscriptionAction"/);
                      if (m && m[1]) {
                        window.__museSubActionId = m[1];
                        return m[1];
                      }
                    } catch (e) {}
                  }
                } catch (e) {}
                return FALLBACK_SUB_ACTION_ID;
              }

              async function fetchQuotaDirect(isManual) {
                if (window.__museQuotaFetching) return false;
                window.__museQuotaFetching = true;
                try {
                  var actionId = await resolveSubscriptionActionId();
                  var endpoints = [location.pathname || '/', '/'];
                  for (var ei = 0; ei < endpoints.length; ei++) {
                    var res = await window.__museRawFetch(endpoints[ei], {
                      method: 'POST',
                      credentials: 'include',
                      headers: {
                        'Accept': 'text/x-component',
                        'Content-Type': 'text/plain;charset=UTF-8',
                        'Next-Action': actionId
                      },
                      body: JSON.stringify([{ includeAgreement: false }])
                    });
                    if (res && res.ok) {
                      var txt = await res.text();
                      var parsed = parseRscText(txt);
                      if (parsed) {
                        return emitQuota(parsed, isManual);
                      }
                    }
                  }
                } catch (e) {
                } finally {
                  window.__museQuotaFetching = false;
                }
                return false;
              }

              window.__museSyncUsageNow = async function(isManual) {
                var ok = await fetchQuotaDirect(isManual);
                if (!ok) {
                  var domParsed = extractDomUsage();
                  ok = emitQuota(domParsed, isManual);
                }
                if (!ok && isManual && window.MuseContainerBridge && window.MuseContainerBridge.onSyncFailed) {
                  window.MuseContainerBridge.onSyncFailed();
                }
                return ok;
              };

              if (!window.__museRawFetch) {
                window.__museRawFetch = window.fetch.bind(window);
                window.fetch = async function() {
                  var args = arguments;
                  var url = typeof args[0] === 'string' ? args[0] : (args[0] && args[0].url) || '';
                  var res = await window.__museRawFetch.apply(window, args);
                  try {
                    if (url && url.indexOf('/api/session') !== -1) {
                      var sClone = res.clone();
                      sClone.json().then(function(sData) {
                        if (window.MuseContainerBridge && window.MuseContainerBridge.onSessionStatus) {
                          window.MuseContainerBridge.onSessionStatus(
                            sData && (sData.vm_state || sData.status) ? String(sData.vm_state || sData.status) : '',
                            sData && sData.vm_name ? String(sData.vm_name) : '',
                            res.status === 401
                          );
                        }
                      }).catch(function() {
                        if (res.status === 401 && window.MuseContainerBridge && window.MuseContainerBridge.onSessionStatus) {
                          window.MuseContainerBridge.onSessionStatus('', '', true);
                        }
                      });
                    } else if (res.status === 401 && url && url.indexOf('muse.ai') !== -1) {
                      if (window.MuseContainerBridge && window.MuseContainerBridge.onSessionStatus) {
                        window.MuseContainerBridge.onSessionStatus('', '', true);
                      }
                    }
                    if (url && (url === '/' || url.indexOf('muse.ai/') !== -1) && url.indexOf('/api/falco') === -1) {
                      var clone = res.clone();
                      clone.text().then(function(txt) {
                        var subParsed = parseRscText(txt);
                        if (subParsed) {
                          emitQuota(subParsed, false);
                        } else if (/\/api\/hatch\/.*(chat|message|run|agent|stream)/i.test(url)) {
                          if (window.__musePostChatTimer) clearTimeout(window.__musePostChatTimer);
                          window.__musePostChatTimer = setTimeout(function() {
                            window.__museSyncUsageNow(false);
                          }, 2200);
                        }
                      }).catch(function() {});
                    }
                  } catch (e) {}
                  return res;
                };
              }

              if (!window.__museUsageObserverInstalled) {
                window.__museUsageObserverInstalled = true;
                var timer = null;
                var observer = new MutationObserver(function() {
                  if (timer) clearTimeout(timer);
                  timer = setTimeout(function() {
                    var domParsed = extractDomUsage();
                    if (domParsed) emitQuota(domParsed, false);
                  }, 500);
                });
                if (document.body) {
                  observer.observe(document.body, { childList: true, subtree: true, characterData: true });
                }
              }

              if (!window.__museExtendedObserversInstalled) {
                window.__museExtendedObserversInstalled = true;
                window.__musePageSettled = false;
                window.__museInBackground = false;
                window.__museBgBaselineText = '';
                window.__museBgLastEmittedText = '';
                window.__museBgPollTimer = null;
                window.__museLastAssistantCount = 0;
                window.__museLastAssistantText = '';
                window.__musePendingPreview = '';
                window.__museReplyDebounce = null;
                window.__museLastIdentity = '';
                window.__museLastApprovals = -1;
                window.__museAutoApprove = window.__museAutoApprove || false;
                window.__museLastTasksJson = '';

                function queryAssistantNodes() {
                  var primary = document.querySelectorAll(
                    '[data-message-item][data-message-role="assistant"], ' +
                    '[data-message-author-role="assistant"], ' +
                    '[data-testid*="assistant-message" i], ' +
                    '[aria-label*="Assistant message" i], ' +
                    '[data-role="assistant"]'
                  );
                  if (primary && primary.length > 0) return primary;
                  return document.querySelectorAll('main [class*="prose"], main article');
                }

                function extractCleanText(el) {
                  if (!el) return '';
                  return String(el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                }

                function getReadableBodyText() {
                  try {
                    var root = document.querySelector('main') || document.body;
                    if (!root) return '';
                    var raw = String(root.innerText || '').replace(/\b\d{1,2}:\d{2}(?::\d{2})?\b/g, '').replace(/\s+/g, ' ').trim();
                    return raw;
                  } catch (e) {
                    return '';
                  }
                }

                function checkBackgroundBodyDelta() {
                  try {
                    if (!window.__museInBackground || !window.__museBgReady || !window.__musePageSettled) return;
                    // When structured assistant message nodes exist, rely strictly on detectIncomingAssistant()
                    // so UI banners, hydration, status text, or modals never trigger false unread badges.
                    var structuredNodes = queryAssistantNodes();
                    if (structuredNodes && structuredNodes.length > 0) return;
                    var nowText = getReadableBodyText();
                    if (!nowText) return;
                    if (!window.__museBgBaselineText || window.__museBgBaselineText.length < 20) {
                      window.__museBgBaselineText = nowText;
                      window.__museBgLastEmittedText = nowText.slice(-140);
                      return;
                    }
                    // Only trigger when genuinely new reply text is added (length grows by >= 20 chars)
                    var grew = nowText.length - window.__museBgBaselineText.length >= 20;
                    var tailNow = nowText.slice(-140);
                    if (grew && tailNow !== window.__museBgLastEmittedText) {
                      window.__museBgBaselineText = nowText;
                      window.__museBgLastEmittedText = tailNow;
                      if (window.MuseContainerBridge && window.MuseContainerBridge.onIncomingMessage) {
                        window.MuseContainerBridge.onIncomingMessage(tailNow);
                      }
                    }
                  } catch (e) {}
                }

                window.__museResetUnreadBaseline = function() {
                  try {
                    if (window.__museReplyDebounce) {
                      clearTimeout(window.__museReplyDebounce);
                      window.__museReplyDebounce = null;
                    }
                    var msgs = queryAssistantNodes();
                    window.__museLastAssistantCount = msgs.length;
                    window.__museLastAssistantText = msgs.length > 0 ? extractCleanText(msgs[msgs.length - 1]) : '';
                    window.__museBgBaselineText = getReadableBodyText();
                    window.__museBgLastEmittedText = window.__museBgBaselineText.slice(-140);
                  } catch (e) {}
                };

                window.__museSetBackground = function(inBg) {
                  window.__museInBackground = !!inBg;
                  window.__museBgReady = false;
                  if (window.__museBgPollTimer) {
                    clearInterval(window.__museBgPollTimer);
                    window.__museBgPollTimer = null;
                  }
                  if (window.__museBgArmTimer) {
                    clearTimeout(window.__museBgArmTimer);
                    window.__museBgArmTimer = null;
                  }
                  if (window.__museReplyDebounce) {
                    clearTimeout(window.__museReplyDebounce);
                    window.__museReplyDebounce = null;
                  }
                  if (window.__museInBackground) {
                    // Snapshot baseline immediately and re-snapshot after settle so hydration/transitions are ignored
                    window.__museResetUnreadBaseline();
                    window.__museBgArmTimer = setTimeout(function() {
                      if (!window.__museInBackground) return;
                      window.__museResetUnreadBaseline();
                      window.__museBgReady = true;
                      window.__museBgPollTimer = setInterval(checkBackgroundBodyDelta, 1500);
                    }, 1200);
                  } else {
                    window.__museBgBaselineText = '';
                    window.__museBgLastEmittedText = '';
                    var msgs = queryAssistantNodes();
                    window.__museLastAssistantCount = msgs.length;
                    window.__museLastAssistantText = msgs.length > 0 ? extractCleanText(msgs[msgs.length - 1]) : '';
                  }
                };

                function probeSessionOnce() {
                  try {
                    if (window.__museSessionProbed) return;
                    window.__museSessionProbed = true;
                    window.__museRawFetch('/api/session', { credentials: 'include' }).then(function(r) {
                      if (!r.ok) {
                        if (r.status === 401 && window.MuseContainerBridge && window.MuseContainerBridge.onSessionStatus) {
                          window.MuseContainerBridge.onSessionStatus('', '', true);
                        }
                        return null;
                      }
                      return r.json();
                    }).then(function(sData) {
                      if (sData && window.MuseContainerBridge && window.MuseContainerBridge.onSessionStatus) {
                        var st = sData.vm_state || sData.status || (sData.vm && sData.vm.state) || '';
                        var nm = sData.vm_name || (sData.vm && sData.vm.name) || '';
                        if (st || nm) {
                          window.MuseContainerBridge.onSessionStatus(String(st), String(nm), false);
                        }
                      }
                    }).catch(function() {});
                  } catch (e) {}
                }

                function detectIdentity() {
                  try {
                    var t = document.title || '';
                    var m = t.match(/Chat\s*[—\-]\s*(.+)$/i);
                    var name = m && m[1] ? m[1].trim() : '';
                    if (!name) {
                      var idEl = document.querySelector('[data-testid="hatch-status-panel-sliding-surface"] [data-testid*="identity"], header [data-testid*="user"]');
                      if (idEl && idEl.textContent) name = idEl.textContent.trim().split('\n')[0].trim();
                    }
                    if (name && name !== window.__museLastIdentity && window.MuseContainerBridge && window.MuseContainerBridge.onIdentityDetected) {
                      window.__museLastIdentity = name;
                      window.MuseContainerBridge.onIdentityDetected(name);
                    }
                  } catch (e) {}
                }

                function autoApproveScan() {
                  if (!window.__museAutoApprove) return;
                  try {
                    var negRe = /\b(deny|reject|cancel|decline|block|revoke|tolak|batal)\b/i;
                    var posRe = /\b(approve|allow|accept|izinkan|setujui)\b/i;
                    var exactSet = { 'approve': 1, 'allow': 1, 'accept': 1, 'approve all': 1, 'allow all': 1, 'accept all': 1, 'izinkan': 1, 'setujui': 1 };
                    var clicked = 0;
                    var MAX_CLICKS_PER_SCAN = 5;

                    function labelOf(el) {
                      var label = String(el.getAttribute('aria-label') || el.title || '').trim();
                      if (!label && el.querySelector) {
                        var srOnly = el.querySelector('.sr-only, [class*="sr-only"]');
                        if (srOnly) label = String(srOnly.textContent || '').trim();
                      }
                      if (!label && el.querySelector) {
                        var svgTitle = el.querySelector('svg title');
                        if (svgTitle) label = String(svgTitle.textContent || '').trim();
                      }
                      if (!label) {
                        var tid = el.getAttribute('data-testid') || '';
                        if (tid) label = String(tid).replace(/[-_]+/g, ' ').trim();
                      }
                      if (!label) {
                        label = String(el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
                      }
                      return label.replace(/\s+/g, ' ').trim();
                    }

                    function clickable(el, key, allowZeroRect) {
                      if (!el || el.disabled) return false;
                      if (el.getAttribute('aria-disabled') === 'true') return false;
                      if (!allowZeroRect) {
                        var r = el.getBoundingClientRect ? el.getBoundingClientRect() : null;
                        if (r && (r.width === 0 || r.height === 0)) return false;
                      }
                      var now = Date.now();
                      if (el.__museAutoClickedKey === key && el.__museAutoClickedAt && now - el.__museAutoClickedAt < 3000) return false;
                      return true;
                    }

                    function ancestorHasApproval(el) {
                      var node = el.parentElement;
                      for (var depth = 0; depth < 5 && node; depth++) {
                        var t = node.innerText || node.textContent || '';
                        if (/approv/i.test(t)) return true;
                        node = node.parentElement;
                      }
                      return false;
                    }

                    function scanScope(scope, mode, allowZeroRect) {
                      var btns = scope.querySelectorAll('button, [role="button"]');
                      for (var i = 0; i < btns.length; i++) {
                        if (clicked >= MAX_CLICKS_PER_SCAN) return;
                        var el = btns[i];
                        var label = labelOf(el);
                        if (!label || negRe.test(label)) continue;
                        var ok;
                        if (mode === 'exact') ok = !!exactSet[label.toLowerCase()];
                        else if (mode === 'ancestor') ok = posRe.test(label) && ancestorHasApproval(el);
                        else if (mode === 'dialog') ok = /^(approve|allow|accept|confirm|proceed|continue|run|yes|izinkan|setujui)\b/i.test(label);
                        else ok = posRe.test(label);
                        if (!ok) continue;
                        var ptxt = el.parentElement ? String(el.parentElement.innerText || el.parentElement.textContent || '').slice(0, 80) : '';
                        var clickKey = label.toLowerCase() + '|' + ptxt;
                        if (!clickable(el, clickKey, allowZeroRect)) continue;
                        el.__museAutoClickedKey = clickKey;
                        el.__museAutoClickedAt = Date.now();
                        el.click();
                        clicked++;
                      }
                    }

                    var panel = document.querySelector('[data-testid="hatch-status-panel-sliding-surface"]');
                    var panelText = panel ? (panel.innerText || panel.textContent || '') : '';
                    var panelPending = (window.__museLastApprovals || 0) > 0 || /approv/i.test(panelText);
                    var clickedBeforePanel = clicked;
                    if (panel && panelPending) scanScope(panel, 'panel', true);
                    if (document.body) {
                      scanScope(document.body, 'ancestor', false);
                      scanScope(document.body, 'exact', false);
                      var dialogs = document.querySelectorAll('[role="dialog"], [role="alertdialog"], [aria-modal="true"]');
                      for (var d = 0; d < dialogs.length; d++) {
                        var dlgText = dialogs[d].innerText || dialogs[d].textContent || '';
                        if (!/approv|permission|perizinan|persetujuan|proceed|confirm|command|run anyway/i.test(dlgText)) continue;
                        scanScope(dialogs[d], 'dialog', false);
                      }
                    }
                    if (panel && panelPending && clicked === clickedBeforePanel) {
                      // Kartu approval bisa tertutup (expand-then-approve): buka satu, lalu scan ulang.
                      var rows = panel.querySelectorAll('button, [role="button"]');
                      for (var rIdx = 0; rIdx < rows.length; rIdx++) {
                        var row = rows[rIdx];
                        if (row.getAttribute('aria-expanded') !== 'false') continue;
                        var rowLabel = labelOf(row);
                        if (!/detail|show more|expand|lihat/i.test(rowLabel)) continue;
                        var rowKey = rowLabel.toLowerCase();
                        if (row.__museAutoClickedKey === rowKey && row.__museAutoClickedAt && Date.now() - row.__museAutoClickedAt < 3000) continue;
                        row.__museAutoClickedKey = rowKey;
                        row.__museAutoClickedAt = Date.now();
                        row.click();
                        setTimeout(function() { autoApproveScan(); }, 600);
                        break;
                      }
                    }

                    if (clicked > 0) {
                      window.__museAutoClickBuffer = (window.__museAutoClickBuffer || 0) + clicked;
                      if (window.__museAutoReportTimer) clearTimeout(window.__museAutoReportTimer);
                      window.__museAutoReportTimer = setTimeout(function() {
                        var total = window.__museAutoClickBuffer || 0;
                        window.__museAutoClickBuffer = 0;
                        if (total > 0 && window.MuseContainerBridge && window.MuseContainerBridge.onAutoApproved) {
                          window.MuseContainerBridge.onAutoApproved(total);
                        }
                      }, 1200);
                      // Approval berurutan muncul satu per satu: jadwalkan scan lanjutan.
                      setTimeout(function() { autoApproveScan(); }, 900);
                    }
                  } catch (e) {}
                }
                window.__museAutoApproveScan = autoApproveScan;

                function detectPanelState() {
                  try {
                    var panel = document.querySelector('[data-testid="hatch-status-panel-sliding-surface"]');
                    if (!panel) return;
                    var text = panel.innerText || panel.textContent || '';
                    var apprMatch = text.match(/Approvals?\s*\(?(\d+)\)?/i);
                    var apprCount = apprMatch ? parseInt(apprMatch[1], 10) : 0;
                    if (apprCount !== window.__museLastApprovals) {
                      window.__museLastApprovals = apprCount;
                      if (window.MuseContainerBridge && window.MuseContainerBridge.onApprovalsUpdated) {
                        window.MuseContainerBridge.onApprovalsUpdated(apprCount);
                      }
                    }
                    autoApproveScan();
                    var tasks = [];
                    var headings = panel.querySelectorAll('h3');
                    for (var i = 0; i < headings.length; i++) {
                      var ht = (headings[i].textContent || '').trim();
                      if (/scheduled tasks?/i.test(ht)) {
                        tasks.push(ht);
                        var nextEl = headings[i].nextElementSibling;
                        if (nextEl) {
                          var items = nextEl.querySelectorAll('li, [role="listitem"], p');
                          for (var j = 0; j < items.length && tasks.length < 6; j++) {
                            var it = (items[j].textContent || '').trim();
                            if (it) tasks.push(it);
                          }
                        }
                      }
                    }
                    var tJson = JSON.stringify(tasks);
                    if (tJson !== window.__museLastTasksJson && window.MuseContainerBridge && window.MuseContainerBridge.onScheduledTasksUpdated) {
                      window.__museLastTasksJson = tJson;
                      window.MuseContainerBridge.onScheduledTasksUpdated(tJson);
                    }
                  } catch (e) {}
                }

                function detectIncomingAssistant() {
                  try {
                    if (!window.__museInBackground) return;
                    var msgs = queryAssistantNodes();
                    var count = msgs.length;
                    var last = count > 0 ? msgs[count - 1] : null;
                    var lastText = extractCleanText(last);

                    if (!window.__musePageSettled) {
                      window.__museLastAssistantCount = count;
                      window.__museLastAssistantText = lastText;
                      return;
                    }

                    var countIncreased = count > window.__museLastAssistantCount;
                    var textChangedSignificantly = count > 0 &&
                      lastText.length >= 6 &&
                      lastText !== window.__museLastAssistantText &&
                      (lastText.length - window.__museLastAssistantText.length >= 6 || countIncreased);

                    if (countIncreased || textChangedSignificantly) {
                      window.__museLastAssistantCount = count;
                      window.__musePendingPreview = lastText.slice(0, 140) || 'Pesan baru dari Muse';
                      if (window.__museReplyDebounce) clearTimeout(window.__museReplyDebounce);
                      window.__museReplyDebounce = setTimeout(function() {
                        var latestMsgs = queryAssistantNodes();
                        var latestEl = latestMsgs.length > 0 ? latestMsgs[latestMsgs.length - 1] : null;
                        var finalText = extractCleanText(latestEl) || window.__musePendingPreview;
                        if (finalText && finalText !== window.__museLastAssistantText) {
                          window.__museLastAssistantText = finalText;
                          if (window.MuseContainerBridge && window.MuseContainerBridge.onIncomingMessage) {
                            window.MuseContainerBridge.onIncomingMessage(finalText.slice(0, 140));
                          }
                        }
                      }, 1400);
                    }
                  } catch (e) {}
                }

                if (window.Notification && !window.__museNotifHooked) {
                  window.__museNotifHooked = true;
                  var OrigNotif = window.Notification;
                  window.Notification = function(title, opts) {
                    try {
                      var body = (opts && opts.body) ? String(opts.body) : String(title || '');
                      if (window.MuseContainerBridge && window.MuseContainerBridge.onIncomingMessage) {
                        window.MuseContainerBridge.onIncomingMessage(body.slice(0, 140));
                      }
                    } catch (e) {}
                    return new OrigNotif(title, opts);
                  };
                  window.Notification.permission = OrigNotif.permission;
                  window.Notification.requestPermission = OrigNotif.requestPermission ? OrigNotif.requestPermission.bind(OrigNotif) : undefined;
                }

                setTimeout(function() {
                  window.__musePageSettled = true;
                  detectIdentity();
                  detectPanelState();
                  probeSessionOnce();
                  window.__museResetUnreadBaseline();
                }, 3200);

                var extTimer = null;
                var extObserver = new MutationObserver(function() {
                  if (extTimer) clearTimeout(extTimer);
                  extTimer = setTimeout(function() {
                    detectIdentity();
                    detectPanelState();
                    autoApproveScan();
                    detectIncomingAssistant();
                    checkBackgroundBodyDelta();
                  }, 1500);
                });
                if (document.body) {
                  extObserver.observe(document.body, { childList: true, subtree: true, characterData: true });
                }
              }

              // Auto-sync once shortly after page load without needing to open General
              if (!window.__museInitialSyncScheduled) {
                window.__museInitialSyncScheduled = true;
                setTimeout(function() {
                  window.__museSyncUsageNow(false);
                }, 1400);
              }
            })();
        """.trimIndent()
    }
}
