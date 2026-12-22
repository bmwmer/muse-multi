package com.museai.container

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.museai.container.ui.AccountFilter
import com.museai.container.ui.AccountStatus
import com.museai.container.ui.AccountSwitcherScreen
import com.museai.container.ui.AddAccountSheet
import com.museai.container.ui.CardSoundEffects
import com.museai.container.ui.DailyActivityPoint
import com.museai.container.ui.GroupRoomPage
import com.museai.container.ui.HomeTab
import com.museai.container.ui.HomeTelemetry
import com.museai.container.ui.MuseAccount
import com.museai.container.ui.MuseUsageQuota
import com.museai.container.ui.MuseVaultTheme
import com.museai.container.ui.WebViewWorkspaceScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var accountRepository: AccountRepository
    private lateinit var telemetryCollector: TelemetryCollector
    private lateinit var backgroundWebViewHost: FrameLayout
    private lateinit var groupRoom: GroupRoom
    private val webViewManager = MuseWebViewManager()

    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingAvatarAccountId: String? = null

    private val avatarPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val targetId = pendingAvatarAccountId
        pendingAvatarAccountId = null
        if (targetId == null || uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                accountRepository.saveAvatarImage(targetId, uri)
            }
            if (savedPath != null) {
                updateAccountField(targetId) { it.copy(avatarPath = savedPath) }
                Toast.makeText(this@MainActivity, "Avatar diperbarui", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MainActivity, "Gagal memuat gambar", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFileCallback
        pendingFileCallback = null
        if (callback == null) return@registerForActivityResult

        val data = result.data
        val uris = parseFileChooserResult(result.resultCode, data)
        callback.onReceiveValue(uris)
    }

    private var accounts by mutableStateOf<List<MuseAccount>>(emptyList())
    private var selectedHomeTab by mutableStateOf(HomeTab.ACCOUNTS)
    private var selectedFilter by mutableStateOf(AccountFilter.ALL)
    private var activeAccountId by mutableStateOf<String?>(null)
    private var showAddSheet by mutableStateOf(false)
    private var telemetry by mutableStateOf(HomeTelemetry())
    private var dailyActivity by mutableStateOf<List<DailyActivityPoint>>(emptyList())
    private var cookieAccountIds by mutableStateOf<Set<String>>(emptySet())
    private var warmAccountIds by mutableStateOf<Set<String>>(emptySet())
    private var webViewRenderEpoch by mutableIntStateOf(0)
    private var sessionStartElapsedMs: Long = 0L
    private var lastHomeBackPressedMs: Long = 0L
    private var lastUpdateCheckElapsedMs: Long = 0L
    private lateinit var spaceWebViewBridge: SpaceWebViewBridge

    private var installedVersion by mutableStateOf("1.3.3")
    private var availableUpdate by mutableStateOf<AppUpdateInfo?>(null)
    private var showUpdateDialog by mutableStateOf(false)
    private var isCheckingUpdate by mutableStateOf(false)
    private var updateStatusMessage by mutableStateOf<String?>(null)
    private var isDownloadingUpdate by mutableStateOf(false)
    private var downloadProgress by mutableIntStateOf(0)
    private var downloadError by mutableStateOf<String?>(null)
    private var downloadedApkFile by mutableStateOf<File?>(null)
    private var cardSoundEnabled by mutableStateOf(true)
    private var backgroundMonitorEnabled by mutableStateOf(true)
    private var autoApproveEnabled by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableHighRefreshRate()
        configureSystemBars(isHome = true)

        accountRepository = AccountRepository(this)
        telemetryCollector = TelemetryCollector(this)
        backgroundWebViewHost = object : FrameLayout(this) {
            override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean = false
        }.apply {
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        spaceWebViewBridge = SpaceWebViewBridge(::prepareAccountWebViewForSpace)
        groupRoom = GroupRoom(
            scope = lifecycleScope,
            spaceClient = CloudflareSpaceClient(this),
            webBridge = spaceWebViewBridge,
            onAccountTurnFinished = { accountId ->
                webViewManager.resetUnreadBaseline(accountId)
            }
        )
        accounts = accountRepository.loadAccounts()
        dailyActivity = accountRepository.loadRecentDailyActivity()
        // Dispatch Grup memakai WebView akun secara langsung; jangan
        // pernah evict WebView yang sedang dipakai (JS-nya bisa menggantung).
        webViewManager.isAccountBusy = { id ->
            groupRoom.isDispatchingAccount(id)
        }
        installedVersion = GitHubUpdateManager.getInstalledVersionName(this)
        val appPrefs = getSharedPreferences("muse_app_prefs", MODE_PRIVATE)
        cardSoundEnabled = appPrefs.getBoolean("card_sound_enabled", true)
        backgroundMonitorEnabled = appPrefs.getBoolean("bg_monitor_enabled", true)
        autoApproveEnabled = appPrefs.getBoolean("auto_approve_enabled", false)
        CardSoundEffects.enabled = cardSoundEnabled
        webViewManager.setAutoApproveEnabled(autoApproveEnabled)
        MuseNotificationHelper.ensureChannels(this)
        requestNotificationPermissionIfNeeded()
        handleNotificationIntent(intent)
        checkForAppUpdate(manual = false)

        if (!webViewManager.isMultiProfileSupported) {
            Toast.makeText(
                this,
                "WebView perangkat tidak mendukung Multi-Profile terisolasi.",
                Toast.LENGTH_LONG
            ).show()
        }

        setContent {
            MuseVaultTheme {
                val activeAccount = accounts.firstOrNull { it.id == activeAccountId }

                LaunchedEffect(activeAccountId, selectedHomeTab) {
                    configureSystemBars(isHome = activeAccountId == null, homeTab = selectedHomeTab)
                    if (activeAccountId == null) {
                        val isTelemetryTab = selectedHomeTab == HomeTab.MONITOR
                        refreshTelemetry(probeNetwork = telemetry.museOnline == null, checkCookies = true)
                        if (selectedHomeTab == HomeTab.GROUP_ROOM) {
                            refreshGroupRoom()
                            warmGroupRoomAgents()
                        }
                        if (isTelemetryTab) {
                            while (activeAccountId == null && selectedHomeTab == HomeTab.MONITOR) {
                                delay(5000L)
                                refreshTelemetry(probeNetwork = false, checkCookies = false)
                            }
                        }
                    }
                }

                LaunchedEffect(autoApproveEnabled, cookieAccountIds) {
                    if (autoApproveEnabled && cookieAccountIds.isNotEmpty()) {
                        warmAutoApproveAccounts()
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    // Full-size 1%-alpha host behind opaque Home UI keeps Chromium compositing & SSE streams awake at full speed
                    AndroidView(
                        factory = { backgroundWebViewHost },
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.01f)
                    )

                    if (activeAccount == null) {
                    BackHandler {
                        when {
                            showAddSheet -> showAddSheet = false
                            selectedHomeTab == HomeTab.GROUP_ROOM && groupRoom.replyingTo != null -> {
                                groupRoom.clearReplyTarget()
                            }
                            selectedHomeTab == HomeTab.GROUP_ROOM && groupRoom.activeMentionQuery() != null -> {
                                groupRoom.dismissMentionQuery()
                            }
                            selectedHomeTab != HomeTab.ACCOUNTS -> {
                                selectedHomeTab = HomeTab.ACCOUNTS
                            }
                            groupRoom.activeDispatchAccountIds.isNotEmpty() -> {
                                Toast.makeText(
                                    this@MainActivity,
                                    "Berjalan di latar agar balasan Muse tetap masuk",
                                    Toast.LENGTH_SHORT
                                ).show()
                                moveTaskToBack(true)
                            }
                            else -> {
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastHomeBackPressedMs <= 2000L) {
                                    moveTaskToBack(true)
                                } else {
                                    lastHomeBackPressedMs = now
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Tekan kembali sekali lagi untuk keluar",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }

                    AccountSwitcherScreen(
                        accounts = accounts,
                        groupRoomContent = {
                            GroupRoomPage(
                                room = groupRoom,
                                warmAccountIds = warmAccountIds,
                                onOpenAccount = ::openAccount,
                                onWakeAccount = ::warmGroupRoomAgent
                            )
                        },
                        selectedHomeTab = selectedHomeTab,
                        selectedFilter = selectedFilter,
                        telemetry = telemetry,
                        warmAccountIds = warmAccountIds,
                        cookieAccountIds = cookieAccountIds,
                        onHomeTabSelected = { selectedHomeTab = it },
                        onFilterSelected = { selectedFilter = it },
                        onRefreshTelemetry = { refreshTelemetry(probeNetwork = true, checkCookies = true) },
                        onOpenAccount = { target -> openAccount(target) },
                        onAddAccountClick = { showAddSheet = true },
                        onRenameAccount = { target, newLabel -> renameAccount(target, newLabel) },
                        onPickAvatarPhoto = { target ->
                            pendingAvatarAccountId = target.id
                            avatarPickerLauncher.launch("image/*")
                        },
                        onUpdateAvatarStyle = { target, accentId, iconId, clearPhoto ->
                            if (clearPhoto) {
                                accountRepository.deleteAvatarImage(target.avatarPath)
                            }
                            updateAccountField(target.id) {
                                it.copy(
                                    accentId = accentId,
                                    avatarIconId = iconId,
                                    avatarPath = if (clearPhoto) null else it.avatarPath
                                )
                            }
                        },
                        onResetSession = { target -> resetAccountSession(target) },
                        onDeleteAccount = { target -> deleteAccount(target) },
                        onCloseWarmTab = { target -> closeWarmTab(target) },
                        onCloseAllWarmTabs = { closeAllWarmTabs() },
                        onSyncAccountQuota = { target ->
                            val synced = webViewManager.syncAccountUsageById(target.id)
                            if (!synced) {
                                openAccount(target)
                            }
                        },
                        installedVersion = installedVersion,
                        availableUpdate = availableUpdate,
                        showUpdateDialog = showUpdateDialog,
                        isCheckingUpdate = isCheckingUpdate,
                        updateStatusMessage = updateStatusMessage,
                        isDownloadingUpdate = isDownloadingUpdate,
                        downloadProgress = downloadProgress,
                        downloadError = downloadError,
                        hasDownloadedApk = downloadedApkFile?.exists() == true,
                        cardSoundEnabled = cardSoundEnabled,
                        backgroundMonitorEnabled = backgroundMonitorEnabled,
                        autoApproveEnabled = autoApproveEnabled,
                        onCheckUpdateClick = { checkForAppUpdate(manual = true) },
                        onOpenUpdateDialog = { showUpdateDialog = true },
                        onDismissUpdateDialog = {
                            if (!isDownloadingUpdate) showUpdateDialog = false
                        },
                        onStartUpdateDownload = { startOrInstallUpdate() },
                        onToggleCardSound = { enabled ->
                            cardSoundEnabled = enabled
                            CardSoundEffects.enabled = enabled
                            getSharedPreferences("muse_app_prefs", MODE_PRIVATE)
                                .edit().putBoolean("card_sound_enabled", enabled).apply()
                        },
                        onToggleBackgroundMonitor = { enabled ->
                            backgroundMonitorEnabled = enabled
                            getSharedPreferences("muse_app_prefs", MODE_PRIVATE)
                                .edit().putBoolean("bg_monitor_enabled", enabled).apply()
                            if (!enabled) {
                                webViewManager.pauseOtherWebViews(exceptId = activeAccountId)
                            } else {
                                webViewManager.resumeAllWarmWebViews()
                            }
                        },
                        onToggleAutoApprove = { enabled ->
                            autoApproveEnabled = enabled
                            getSharedPreferences("muse_app_prefs", MODE_PRIVATE)
                                .edit().putBoolean("auto_approve_enabled", enabled).apply()
                            webViewManager.setAutoApproveEnabled(enabled)
                            if (enabled) {
                                accounts.forEach { acc ->
                                    MuseNotificationHelper.cancelApprovalAlert(this@MainActivity, acc.id)
                                }
                                approvalNotifyCounts.clear()
                            }
                        }
                    )

                    if (showAddSheet) {
                        AddAccountSheet(
                            suggestedLabel = accountRepository.nextSuggestedLabel(accounts),
                            onDismiss = { showAddSheet = false },
                            onCreateAndOpen = { label, accentId, iconId ->
                                showAddSheet = false
                                createAndOpenAccount(label, accentId, iconId)
                            }
                        )
                    }
                } else {
                    WebViewWorkspaceScreen(
                        activeAccount = activeAccount,
                        allAccounts = accounts,
                        renderEpoch = webViewRenderEpoch,
                        webViewFactory = { context, account, onProgressChanged ->
                            webViewManager.setAccountEventCallbacks(
                                accountId = account.id,
                                onIdentityDetected = { name ->
                                    updateAccountField(account.id) { it.copy(detectedName = name) }
                                },
                                onSessionStatus = { vmState, vmName, expired ->
                                    updateAccountField(account.id) {
                                        it.copy(
                                            vmState = vmState ?: it.vmState,
                                            vmName = vmName ?: it.vmName,
                                            sessionExpired = expired
                                        )
                                    }
                                },
                                onIncomingMessage = { _ ->
                                    val isForegroundAccount = activeAccountId == account.id
                                    if (!isForegroundAccount && !groupRoom.shouldSuppressUnread(account.id)) {
                                        // Show in-app message icon badge only (no OS status-bar notification)
                                        updateAccountField(account.id) { it.copy(unreadCount = it.unreadCount + 1) }
                                    }
                                },
                                onApprovalsUpdated = { count ->
                                    updateAccountField(account.id) { it.copy(pendingApprovalsCount = count) }
                                    handleApprovalsNotify(account, count)
                                },
                                onAutoApproved = { count -> handleAutoApproved(account, count) },
                                onScheduledTasksUpdated = { tasks ->
                                    updateAccountField(account.id) { it.copy(scheduledTasks = tasks) }
                                }
                            )
                            webViewManager.getOrCreateWebView(
                                context = context,
                                account = account,
                                onProgressChanged = onProgressChanged,
                                onUsageCaptured = { captured, isManual ->
                                    handleUsageCaptured(account.id, captured, showToast = isManual)
                                },
                                onUsageSyncFailed = {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Pastikan akun sudah login di muse.ai untuk sync kuota.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onRendererGone = {
                                    warmAccountIds = webViewManager.warmAccountIds
                                    if (activeAccountId == account.id) {
                                        webViewRenderEpoch++
                                    }
                                },
                                onShowFileChooser = ::launchFileChooser
                            ).also {
                                warmAccountIds = webViewManager.warmAccountIds
                            }
                        },
                        onBackToAccounts = { returnToHome() },
                        onOpenGroupRoom = {
                            selectedHomeTab = HomeTab.GROUP_ROOM
                            returnToHome()
                        },
                        onSwitchAccount = { nextAccount -> openAccount(nextAccount) },
                        onSyncUsage = { webView ->
                            webViewManager.scanUsageNow(webView)
                        },
                        onWebAction = { testId ->
                            webViewManager.triggerWebAction(activeAccount.id, testId)
                        },
                        onWebViewDetached = { detachedAccountId ->
                            if (backgroundMonitorEnabled) {
                                webViewManager.attachToBackgroundHost(detachedAccountId, backgroundWebViewHost)
                            } else {
                                webViewManager.pauseOtherWebViews(exceptId = activeAccountId)
                            }
                        }
                    )
                }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val currentId = activeAccountId
        webViewManager.resumeAllWarmWebViews()
        if (groupRoom.activeDispatchAccountIds.isNotEmpty()) {
            webViewManager.nudgeWarmWebViews(groupRoom.activeDispatchAccountIds)
            groupRoom.refreshNow()
        }
        if (currentId != null) {
            if (sessionStartElapsedMs == 0L) {
                sessionStartElapsedMs = SystemClock.elapsedRealtime()
            }
            webViewManager.resumeActiveWebView(currentId)
        } else {
            refreshTelemetry(probeNetwork = false, checkCookies = true)
            if (SystemClock.elapsedRealtime() - lastUpdateCheckElapsedMs >= 30L * 60L * 1000L) {
                checkForAppUpdate(manual = false)
            }
        }
    }

    override fun onPause() {
        flushActiveSessionDuration()
        // Flush cookie menyentuh disk per profil; jangan di main thread.
        lifecycleScope.launch(Dispatchers.IO) { webViewManager.flushAllCookies() }
        // Keep active Muse Space dispatch WebViews running across brief minimizes
        webViewManager.pauseAllWebViews(exceptIds = groupRoom.activeDispatchAccountIds)
        super.onPause()
    }

    private fun refreshGroupRoom() {
        val cookies = webViewManager.accountsWithCookies(accounts.map { it.id })
        cookieAccountIds = cookies
        groupRoom.syncAccounts(accounts, cookies)
    }

    private fun warmGroupRoomAgents() {
        val toWarm = groupRoom.members.filter { it.hasSavedCookie }.take(6)
        toWarm.forEach { groupRoom.markUnreadSuppressed(it.account.id, 10_000L) }
        lifecycleScope.launch {
            spaceWebViewBridge.warmAccounts(toWarm)
            toWarm.forEach {
                groupRoom.markUnreadSuppressed(it.account.id, 4_000L)
                webViewManager.resetUnreadBaseline(it.account.id)
            }
            warmAccountIds = webViewManager.warmAccountIds
        }
    }

    // Auto-approve hanya memindai WebView yang masih hangat; saat fitur aktif,
    // hangatkan semua akun ber-cookie di latar belakang agar kartu tak perlu dibuka.
    // Diberi jeda antar akun: membuat/menyiapkan WebView berjajar dalam satu blok
    // main thread adalah salah satu pemicu ANR yang terukur.
    private fun warmAutoApproveAccounts() {
        lifecycleScope.launch {
            val targets = accounts.filter { it.id in cookieAccountIds }.take(6)
            targets.forEach { account ->
                prepareAccountWebViewForSpace(account)
                groupRoom.markUnreadSuppressed(account.id, 4_000L)
                webViewManager.resetUnreadBaseline(account.id)
                delay(300L)
            }
            warmAccountIds = webViewManager.warmAccountIds
        }
    }

    private fun warmGroupRoomAgent(account: MuseAccount) {
        val member = groupRoom.members.firstOrNull { it.account.id == account.id } ?: return
        if (!member.hasSavedCookie) return
        groupRoom.markUnreadSuppressed(member.account.id, 10_000L)
        lifecycleScope.launch {
            spaceWebViewBridge.warmAccounts(listOf(member))
            groupRoom.markUnreadSuppressed(member.account.id, 4_000L)
            webViewManager.resetUnreadBaseline(member.account.id)
            warmAccountIds = webViewManager.warmAccountIds
        }
    }

    private fun prepareAccountWebViewForSpace(account: MuseAccount): android.webkit.WebView {
        webViewManager.setAccountEventCallbacks(
            accountId = account.id,
            onIdentityDetected = { name ->
                updateAccountField(account.id) { it.copy(detectedName = name) }
            },
            onSessionStatus = { vmState, vmName, expired ->
                updateAccountField(account.id) {
                    it.copy(
                        vmState = vmState ?: it.vmState,
                        vmName = vmName ?: it.vmName,
                        sessionExpired = expired
                    )
                }
            },
            onIncomingMessage = { _ ->
                if (activeAccountId != account.id && !groupRoom.shouldSuppressUnread(account.id)) {
                    updateAccountField(account.id) { it.copy(unreadCount = it.unreadCount + 1) }
                }
            },
            onApprovalsUpdated = { count ->
                updateAccountField(account.id) { it.copy(pendingApprovalsCount = count) }
                handleApprovalsNotify(account, count)
            },
            onAutoApproved = { count -> handleAutoApproved(account, count) },
            onScheduledTasksUpdated = { tasks ->
                updateAccountField(account.id) { it.copy(scheduledTasks = tasks) }
            }
        )

        val webView = webViewManager.getOrCreateWebView(
            context = this,
            account = account,
            onProgressChanged = {},
            onUsageCaptured = { captured, isManual ->
                handleUsageCaptured(account.id, captured, showToast = isManual)
            },
            onUsageSyncFailed = {},
            onRendererGone = {
                warmAccountIds = webViewManager.warmAccountIds
            },
            onShowFileChooser = ::launchFileChooser,
            forBackground = activeAccountId != account.id
        )
        warmAccountIds = webViewManager.warmAccountIds

        if (activeAccountId != account.id) {
            webViewManager.attachToBackgroundHost(account.id, backgroundWebViewHost)
        }
        webView.resumeTimers()
        webView.onResume()
        if (webView.url.isNullOrBlank() || webView.url == "about:blank") {
            webView.loadUrl(webViewManager.getSavedOrDefaultUrl(this, account))
        }
        return webView
    }

    private fun refreshTelemetry(probeNetwork: Boolean, checkCookies: Boolean = true) {
        lifecycleScope.launch {
            warmAccountIds = webViewManager.warmAccountIds
            val accountIds = accounts.map { it.id }
            val detectedCookies = if (checkCookies) {
                // hasCookies()/getCookie() menyentuh disk profil; jalankan di IO.
                withContext(Dispatchers.IO) {
                    webViewManager.accountsWithCookies(accountIds)
                }.also {
                    cookieAccountIds = it
                }
            } else {
                cookieAccountIds
            }
            groupRoom.syncAccounts(accounts, detectedCookies)
            if (checkCookies) {
                dailyActivity = withContext(Dispatchers.IO) {
                    accountRepository.loadRecentDailyActivity()
                }
            }

            val snapshot = withContext(Dispatchers.IO) {
                telemetryCollector.collectLocalSnapshot(
                    multiProfileSupported = webViewManager.isMultiProfileSupported,
                    warmWebViewCount = webViewManager.warmCount,
                    cookieProfileCount = detectedCookies.size,
                    previous = telemetry
                )
            }
            telemetry = if (probeNetwork) snapshot.copy(isProbing = true) else snapshot

            if (probeNetwork) {
                telemetry = telemetryCollector.probeMuseEndpoint(telemetry)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun enableHighRefreshRate() {
        runCatching {
            val currentDisplay: Display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display ?: windowManager.defaultDisplay
            } else {
                windowManager.defaultDisplay
            } ?: return

            val currentMode = currentDisplay.mode ?: return
            val bestMode = currentDisplay.supportedModes
                .filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
                .maxByOrNull { it.refreshRate }
                ?: return

            if (bestMode.modeId != currentMode.modeId) {
                window.attributes = window.attributes.apply {
                    preferredDisplayModeId = bestMode.modeId
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun configureSystemBars(isHome: Boolean, homeTab: HomeTab = HomeTab.ACCOUNTS) {
        if (isHome) {
            window.statusBarColor = 0xFFF4F6FA.toInt()
            window.navigationBarColor = 0xFFFFFFFF.toInt()
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = true
            }
        } else {
            val obsidian = 0xFF0B0D0F.toInt()
            window.statusBarColor = obsidian
            window.navigationBarColor = obsidian
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
    }

    private fun returnToHome() {
        val leavingId = activeAccountId
        flushActiveSessionDuration()
        webViewManager.flushAllCookies()
        if (leavingId != null) {
            updateAccountField(leavingId) { if (it.unreadCount > 0) it.copy(unreadCount = 0) else it }
        }
        // Keep warm WebViews running while inside the app so incoming messages trigger in-app badges
        activeAccountId = null
        refreshTelemetry(probeNetwork = true, checkCookies = true)
    }

    private fun flushActiveSessionDuration() {
        val currentId = activeAccountId ?: return
        if (sessionStartElapsedMs <= 0L) return

        val elapsedSeconds = ((SystemClock.elapsedRealtime() - sessionStartElapsedMs) / 1000L)
            .coerceAtLeast(0L)
        sessionStartElapsedMs = 0L
        if (elapsedSeconds == 0L) return

        val updated = accounts.map { item ->
            if (item.id == currentId) {
                item.copy(totalSessionSeconds = item.totalSessionSeconds + elapsedSeconds)
            } else {
                item
            }
        }
        accounts = updated
        accountRepository.saveAccounts(updated)
    }

    private fun openAccount(account: MuseAccount) {
        if (activeAccountId != null && activeAccountId != account.id) {
            flushActiveSessionDuration()
        }

        val nowMs = System.currentTimeMillis()
        val updated = accounts.map { item ->
            if (item.id == account.id) {
                item.copy(
                    status = AccountStatus.ACTIVE,
                    lastOpenedText = accountRepository.formatOpenedTimestamp(),
                    openCount = item.openCount + 1,
                    lastOpenedEpochMs = nowMs,
                    unreadCount = 0
                )
            } else {
                item
            }
        }
        accounts = updated
        accountRepository.saveAccounts(updated)
        accountRepository.recordDailyOpen()
        dailyActivity = accountRepository.loadRecentDailyActivity()
        sessionStartElapsedMs = SystemClock.elapsedRealtime()
        activeAccountId = account.id
        webViewManager.setAccountBackgroundState(account.id, inBackground = false)
    }

    private fun createAndOpenAccount(label: String, accentId: String, avatarIconId: String) {
        val nowMs = System.currentTimeMillis()
        val newAccount = MuseAccount(
            id = accountRepository.newProfileId(),
            label = label,
            status = AccountStatus.ACTIVE,
            accentId = accentId,
            avatarIconId = avatarIconId,
            lastOpenedText = accountRepository.formatOpenedTimestamp(),
            openCount = 1,
            lastOpenedEpochMs = nowMs
        )
        val updated = accounts + newAccount
        accounts = updated
        accountRepository.saveAccounts(updated)
        accountRepository.recordDailyOpen()
        dailyActivity = accountRepository.loadRecentDailyActivity()
        sessionStartElapsedMs = SystemClock.elapsedRealtime()
        activeAccountId = newAccount.id
    }

    private fun renameAccount(account: MuseAccount, newLabel: String) {
        val updated = accounts.map { item ->
            if (item.id == account.id) item.copy(label = newLabel) else item
        }
        accounts = updated
        accountRepository.saveAccounts(updated)
    }

    private fun resetAccountSession(account: MuseAccount) {
        groupRoom.invalidate(account.id)
        if (activeAccountId == account.id) {
            flushActiveSessionDuration()
            activeAccountId = null
        }
        webViewManager.clearSavedUrl(this, account.id)
        webViewManager.resetOrDeleteProfile(account.id)
        warmAccountIds = webViewManager.warmAccountIds
        val updated = accounts.map { item ->
            if (item.id == account.id) {
                item.copy(
                    status = AccountStatus.NEW,
                    lastOpenedText = "Sesi direset",
                    usageQuota = null
                )
            } else {
                item
            }
        }
        accounts = updated
        accountRepository.saveAccounts(updated)
        refreshTelemetry(probeNetwork = false, checkCookies = true)
    }

    private fun handleUsageCaptured(
        accountId: String,
        captured: MuseUsageQuota,
        showToast: Boolean
    ) {
        val target = accounts.firstOrNull { it.id == accountId } ?: return
        val normalized = captured.copy(syncedAtText = accountRepository.formatSyncTimestamp())
        val previous = target.usageQuota
        val valuesChanged = previous == null ||
            previous.planName != normalized.planName ||
            previous.weeklyUsedPercent != normalized.weeklyUsedPercent ||
            previous.weeklyResetText != normalized.weeklyResetText ||
            previous.additionalUsedPercent != normalized.additionalUsedPercent ||
            previous.additionalLeftText != normalized.additionalLeftText ||
            previous.additionalPermanent != normalized.additionalPermanent

        val updated = accounts.map { item ->
            if (item.id == accountId) item.copy(usageQuota = normalized) else item
        }
        accounts = updated
        accountRepository.saveAccounts(updated)

        if (showToast) {
            val parts = buildList {
                normalized.weeklyUsedPercent?.let { add("Weekly $it%") }
                normalized.additionalUsedPercent?.let { add("Extra $it%") }
            }.joinToString(" • ")
            val suffix = if (parts.isNotEmpty()) ": $parts" else ""
            Toast.makeText(
                this,
                "Kuota ${target.label} tersimpan$suffix",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun deleteAccount(account: MuseAccount) {
        groupRoom.invalidate(account.id)
        if (activeAccountId == account.id) {
            sessionStartElapsedMs = 0L
            activeAccountId = null
        }
        accountRepository.deleteAvatarImage(account.avatarPath)
        webViewManager.clearSavedUrl(this, account.id)
        webViewManager.resetOrDeleteProfile(account.id)
        warmAccountIds = webViewManager.warmAccountIds
        val updated = accounts.filterNot { it.id == account.id }
        accounts = updated
        accountRepository.saveAccounts(updated)
        refreshTelemetry(probeNetwork = false, checkCookies = true)
    }

    private fun closeWarmTab(account: MuseAccount) {
        webViewManager.destroyWebView(account.id, clearCache = false)
        warmAccountIds = webViewManager.warmAccountIds
        refreshTelemetry(probeNetwork = false, checkCookies = false)
    }

    private fun closeAllWarmTabs() {
        webViewManager.destroyAll()
        warmAccountIds = webViewManager.warmAccountIds
        refreshTelemetry(probeNetwork = false, checkCookies = false)
    }

    private fun launchFileChooser(
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: WebChromeClient.FileChooserParams
    ): Boolean {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = filePathCallback

        val intent = runCatching {
            fileChooserParams.createIntent().apply {
                if (fileChooserParams.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
        }.getOrElse {
            pendingFileCallback = null
            filePathCallback.onReceiveValue(null)
            return false
        }

        return runCatching {
            fileChooserLauncher.launch(intent)
            true
        }.getOrElse {
            pendingFileCallback = null
            filePathCallback.onReceiveValue(null)
            false
        }
    }

    private fun parseFileChooserResult(resultCode: Int, data: Intent?): Array<Uri>? {
        if (resultCode != Activity.RESULT_OK || data == null) return null

        val clipData = data.clipData
        if (clipData != null && clipData.itemCount > 0) {
            return Array(clipData.itemCount) { index ->
                clipData.getItemAt(index).uri
            }
        }
        return WebChromeClient.FileChooserParams.parseResult(resultCode, data)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val targetAccountId = intent?.getStringExtra(MuseNotificationHelper.EXTRA_ACCOUNT_ID) ?: return
        val target = accounts.firstOrNull { it.id == targetAccountId } ?: return
        openAccount(target)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun checkForAppUpdate(manual: Boolean) {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        lastUpdateCheckElapsedMs = SystemClock.elapsedRealtime()
        if (manual) {
            updateStatusMessage = "Memeriksa rilis terbaru di GitHub..."
        }
        lifecycleScope.launch {
            when (val result = GitHubUpdateManager.checkForUpdate(installedVersion)) {
                is UpdateCheckResult.Available -> {
                    availableUpdate = result.info
                    updateStatusMessage = "Update v${result.info.latestVersion} tersedia"
                    if (manual) {
                        showUpdateDialog = true
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    availableUpdate = null
                    updateStatusMessage = "Sudah versi terbaru (v${result.currentVersion})"
                    if (manual) {
                        Toast.makeText(
                            this@MainActivity,
                            "Muse Multi sudah versi terbaru (v${result.currentVersion})",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                is UpdateCheckResult.Error -> {
                    if (manual) {
                        updateStatusMessage = result.message
                        Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            isCheckingUpdate = false
        }
    }

    private fun startOrInstallUpdate() {
        val info = availableUpdate ?: return
        val existingFile = downloadedApkFile
        if (existingFile != null && existingFile.exists()) {
            GitHubUpdateManager.installApk(this, existingFile)
            return
        }
        if (isDownloadingUpdate) return

        isDownloadingUpdate = true
        downloadProgress = 0
        downloadError = null

        lifecycleScope.launch {
            val result = GitHubUpdateManager.downloadApk(
                context = this@MainActivity,
                info = info,
                onProgress = { pct -> downloadProgress = pct }
            )
            isDownloadingUpdate = false
            result.onSuccess { apkFile ->
                downloadedApkFile = apkFile
                GitHubUpdateManager.installApk(this@MainActivity, apkFile)
            }.onFailure { err ->
                downloadError = err.localizedMessage ?: "Gagal mengunduh file APK"
            }
        }
    }

    private val approvalNotifyCounts = mutableMapOf<String, Int>()

    private fun handleApprovalsNotify(account: MuseAccount, count: Int) {
        if (count <= 0) {
            approvalNotifyCounts[account.id] = 0
            MuseNotificationHelper.cancelApprovalAlert(this, account.id)
            return
        }
        val previous = approvalNotifyCounts[account.id] ?: 0
        approvalNotifyCounts[account.id] = count
        if (count != previous && !autoApproveEnabled && activeAccountId != account.id) {
            MuseNotificationHelper.showApprovalAlert(this, account.id, account.label, count)
        }
    }

    private fun handleAutoApproved(account: MuseAccount, count: Int) {
        updateAccountField(account.id) {
            it.copy(
                autoApprovedCount = it.autoApprovedCount + count,
                lastAutoApprovedAtEpochMs = System.currentTimeMillis()
            )
        }
    }

    private fun updateAccountField(accountId: String, transform: (MuseAccount) -> MuseAccount) {
        val updated = accounts.map { if (it.id == accountId) transform(it) else it }
        accounts = updated
        accountRepository.saveAccounts(updated)
    }

    override fun onDestroy() {
        flushActiveSessionDuration()
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        webViewManager.destroyAll()
        super.onDestroy()
    }
}
