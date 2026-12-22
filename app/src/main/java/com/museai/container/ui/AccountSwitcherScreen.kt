package com.museai.container.ui

import android.graphics.BitmapFactory

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import com.museai.container.AppUpdateInfo
import com.museai.container.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.util.Locale
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private fun cardGradientColors(accentId: String): Pair<Color, Color> = when (AccentPreset.fromId(accentId)) {
    AccentPreset.CYAN -> Color(0xFF1F74EA) to Color(0xFF5DC4F6)      // Ocean Sky-Cobalt (reference VISA card)
    AccentPreset.ORANGE -> Color(0xFFD9501E) to Color(0xFFF69E4B)    // Warm Coral-Amber
    AccentPreset.TEAL -> Color(0xFF117A58) to Color(0xFF3CC793)      // Emerald-Mint
    AccentPreset.LAVENDER -> Color(0xFF543AD1) to Color(0xFF9C81F7)  // Deep Indigo-Violet
    AccentPreset.PINK -> Color(0xFFC2306C) to Color(0xFFF27AA7)      // Ruby-Rose
    AccentPreset.YELLOW -> Color(0xFF2B303B) to Color(0xFF555E70)    // Slate-Charcoal (reference back card)
}

@Composable
fun AccountSwitcherScreen(
    accounts: List<MuseAccount>,
    groupRoomContent: @Composable () -> Unit,
    selectedHomeTab: HomeTab,
    selectedFilter: AccountFilter,
    telemetry: HomeTelemetry,
    warmAccountIds: Set<String>,
    cookieAccountIds: Set<String>,
    onHomeTabSelected: (HomeTab) -> Unit,
    onFilterSelected: (AccountFilter) -> Unit,
    onRefreshTelemetry: () -> Unit,
    onOpenAccount: (MuseAccount) -> Unit,
    onAddAccountClick: () -> Unit,
    onRenameAccount: (MuseAccount, String) -> Unit,
    onPickAvatarPhoto: (MuseAccount) -> Unit,
    onUpdateAvatarStyle: (MuseAccount, String, String, Boolean) -> Unit,
    onResetSession: (MuseAccount) -> Unit,
    onDeleteAccount: (MuseAccount) -> Unit,
    onCloseWarmTab: (MuseAccount) -> Unit,
    onCloseAllWarmTabs: () -> Unit,
    onSyncAccountQuota: (MuseAccount) -> Unit,
    installedVersion: String = "1.3.3",
    availableUpdate: AppUpdateInfo? = null,
    showUpdateDialog: Boolean = false,
    isCheckingUpdate: Boolean = false,
    updateStatusMessage: String? = null,
    isDownloadingUpdate: Boolean = false,
    downloadProgress: Int = 0,
    downloadError: String? = null,
    hasDownloadedApk: Boolean = false,
    cardSoundEnabled: Boolean = true,
    backgroundMonitorEnabled: Boolean = true,
    autoApproveEnabled: Boolean = false,
    onCheckUpdateClick: () -> Unit = {},
    onOpenUpdateDialog: () -> Unit = {},
    onDismissUpdateDialog: () -> Unit = {},
    onStartUpdateDownload: () -> Unit = {},
    onToggleCardSound: (Boolean) -> Unit = {},
    onToggleBackgroundMonitor: (Boolean) -> Unit = {},
    onToggleAutoApprove: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var inspectingAccountId by remember { mutableStateOf<String?>(null) }
    var renamingAccount by remember { mutableStateOf<MuseAccount?>(null) }
    var avatarEditingAccountId by remember { mutableStateOf<String?>(null) }
    var resettingAccount by remember { mutableStateOf<MuseAccount?>(null) }
    var deletingAccount by remember { mutableStateOf<MuseAccount?>(null) }

    val inspectingAccount = remember(accounts, inspectingAccountId) {
        accounts.firstOrNull { it.id == inspectingAccountId }
    }
    val avatarEditingAccount = remember(accounts, avatarEditingAccountId) {
        accounts.firstOrNull { it.id == avatarEditingAccountId }
    }

    MonitorCanvasBackground(modifier = modifier) {
        Box(modifier = Modifier.fillMaxSize()) {
            Crossfade(
                targetState = selectedHomeTab,
                animationSpec = tween(durationMillis = 150),
                label = "home_tab_crossfade"
            ) { tab ->
                when (tab) {
                    HomeTab.ACCOUNTS -> AccountsPage(
                        accounts = accounts,
                        selectedFilter = selectedFilter,
                        telemetry = telemetry,
                        warmAccountIds = warmAccountIds,
                        availableUpdate = availableUpdate,
                        onOpenUpdateDialog = onOpenUpdateDialog,
                        onCheckUpdateClick = onCheckUpdateClick,
                        onFilterSelected = onFilterSelected,
                        onRefreshTelemetry = onRefreshTelemetry,
                        onInspectAccount = { inspectingAccountId = it.id },
                        onOpenAccount = onOpenAccount,
                        onAddAccountClick = onAddAccountClick,
                        onEditAvatar = { avatarEditingAccountId = it.id }
                    )

                    HomeTab.MONITOR -> MonitorPage(
                        accounts = accounts,
                        telemetry = telemetry,
                        warmAccountIds = warmAccountIds,
                        cookieAccountIds = cookieAccountIds,
                        onRefreshTelemetry = onRefreshTelemetry,
                        onAddAccountClick = onAddAccountClick,
                        onOpenAccount = onOpenAccount,
                        onSyncAccountQuota = onSyncAccountQuota,
                        onCloseWarmTab = onCloseWarmTab,
                        onCloseAllWarmTabs = onCloseAllWarmTabs,
                        onResetSession = { resettingAccount = it }
                    )

                    HomeTab.GROUP_ROOM -> groupRoomContent()

                    HomeTab.SETTINGS -> SettingsPage(
                        installedVersion = installedVersion,
                        availableUpdate = availableUpdate,
                        isCheckingUpdate = isCheckingUpdate,
                        updateStatusMessage = updateStatusMessage,
                        cardSoundEnabled = cardSoundEnabled,
                        backgroundMonitorEnabled = backgroundMonitorEnabled,
                        autoApproveEnabled = autoApproveEnabled,
                        warmCount = warmAccountIds.size,
                        profileStorageBytes = telemetry.profileStorageBytes,
                        onCheckUpdateClick = onCheckUpdateClick,
                        onOpenUpdateDialog = onOpenUpdateDialog,
                        onToggleCardSound = onToggleCardSound,
                        onToggleBackgroundMonitor = onToggleBackgroundMonitor,
                        onToggleAutoApprove = onToggleAutoApprove,
                        onCloseAllWarmTabs = onCloseAllWarmTabs
                    )
                }
            }

            val totalUnread = remember(accounts) { accounts.sumOf { it.unreadCount } }
            EditorialBottomNavBar(
                selectedTab = selectedHomeTab,
                totalUnread = totalUnread,
                hasUpdateAvailable = availableUpdate != null,
                onTabSelected = onHomeTabSelected,
                onAddClick = onAddAccountClick,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }

    inspectingAccount?.let { target ->
        AccountTokenPopupDialog(
            account = target,
            isWarmInRam = target.id in warmAccountIds,
            hasSavedCookie = target.id in cookieAccountIds,
            onDismiss = { inspectingAccountId = null },
            onEnterAccount = {
                inspectingAccountId = null
                onOpenAccount(target)
            },
            onEditAvatar = {
                inspectingAccountId = null
                avatarEditingAccountId = target.id
            },
            onRename = {
                inspectingAccountId = null
                renamingAccount = target
            },
            onReset = {
                inspectingAccountId = null
                resettingAccount = target
            },
            onDelete = {
                inspectingAccountId = null
                deletingAccount = target
            }
        )
    }

    avatarEditingAccount?.let { target ->
        ChangeAvatarSheet(
            account = target,
            onDismiss = { avatarEditingAccountId = null },
            onPickFromGallery = { onPickAvatarPhoto(target) },
            onSaveStyle = { accentId, iconId, clearPhoto ->
                onUpdateAvatarStyle(target, accentId, iconId, clearPhoto)
                avatarEditingAccountId = null
            }
        )
    }

    renamingAccount?.let { target ->
        RenameAccountDialog(
            account = target,
            onDismiss = { renamingAccount = null },
            onConfirm = { newLabel ->
                onRenameAccount(target, newLabel)
                renamingAccount = null
            }
        )
    }

    resettingAccount?.let { target ->
        ConfirmActionDialog(
            title = "Reset Sesi Akun?",
            message = "Cookie dan data lokal untuk \"${target.label}\" akan dibersihkan. Anda perlu login ulang ke muse.ai pada profil ini.",
            confirmLabel = "Reset Sesi",
            isDestructive = true,
            onDismiss = { resettingAccount = null },
            onConfirm = {
                onResetSession(target)
                resettingAccount = null
            }
        )
    }

    deletingAccount?.let { target ->
        ConfirmActionDialog(
            title = "Hapus Profil Akun?",
            message = "Profil \"${target.label}\" beserta seluruh data sesinya akan dihapus permanen dari perangkat ini.",
            confirmLabel = "Hapus",
            isDestructive = true,
            onDismiss = { deletingAccount = null },
            onConfirm = {
                onDeleteAccount(target)
                deletingAccount = null
            }
        )
    }

    if (showUpdateDialog && availableUpdate != null) {
        AppUpdateDialog(
            installedVersion = installedVersion,
            updateInfo = availableUpdate,
            isDownloading = isDownloadingUpdate,
            downloadProgress = downloadProgress,
            downloadError = downloadError,
            hasDownloadedApk = hasDownloadedApk,
            onDismiss = onDismissUpdateDialog,
            onDownloadOrInstall = onStartUpdateDownload
        )
    }
}

@Composable
private fun AccountsPage(
    accounts: List<MuseAccount>,
    selectedFilter: AccountFilter,
    telemetry: HomeTelemetry,
    warmAccountIds: Set<String>,
    availableUpdate: AppUpdateInfo?,
    onOpenUpdateDialog: () -> Unit,
    onCheckUpdateClick: () -> Unit,
    onFilterSelected: (AccountFilter) -> Unit,
    onRefreshTelemetry: () -> Unit,
    onInspectAccount: (MuseAccount) -> Unit,
    onOpenAccount: (MuseAccount) -> Unit,
    onAddAccountClick: () -> Unit,
    onEditAvatar: (MuseAccount) -> Unit
) {
    val activeCount = remember(accounts) { accounts.count { it.status == AccountStatus.ACTIVE } }
    val newCount = remember(accounts) { accounts.count { it.status == AccountStatus.NEW } }
    val filteredAccounts = remember(accounts, selectedFilter) {
        when (selectedFilter) {
            AccountFilter.ALL -> accounts
            AccountFilter.ACTIVE -> accounts.filter { it.status == AccountStatus.ACTIVE }
            AccountFilter.NEW -> accounts.filter { it.status == AccountStatus.NEW }
        }
    }

    var frontIndex by remember { mutableIntStateOf(0) }
    val haptic = LocalHapticFeedback.current
    val mascotWobble = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(4_200L)
            mascotWobble.animateTo(1f, tween(durationMillis = 150))
            mascotWobble.animateTo(-0.75f, tween(durationMillis = 180))
            mascotWobble.animateTo(0.5f, tween(durationMillis = 150))
            mascotWobble.animateTo(0f, tween(durationMillis = 240))
        }
    }

    LaunchedEffect(filteredAccounts.size) {
        if (filteredAccounts.isEmpty()) {
            frontIndex = 0
        } else if (frontIndex >= filteredAccounts.size) {
            frontIndex = 0
        }
    }

    fun selectCardIndex(nextIndex: Int) {
        if (filteredAccounts.isEmpty()) return
        val wrapped = ((nextIndex % filteredAccounts.size) + filteredAccounts.size) % filteredAccounts.size
        if (wrapped != frontIndex) {
            frontIndex = wrapped
            CardSoundEffects.playCardSwap()
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Clean airy header with large transparent 3-mascot PNG trio
        item(key = "cards_header", contentType = "header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_muse_mascots),
                            contentDescription = "3 Maskot Muse Berjubah Perang",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .height(44.dp)
                                .width(88.dp)
                                .graphicsLayer {
                                    val pulse = abs(mascotWobble.value)
                                    scaleX = 1f + pulse * 0.04f
                                    scaleY = 1f - pulse * 0.02f
                                    rotationZ = mascotWobble.value * 1.7f
                                }
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Muse Multi",
                                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp),
                                color = MuseColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val statusLine = when {
                                telemetry.isProbing -> "Memeriksa muse.ai..."
                                telemetry.museOnline == true -> "Online • ${telemetry.museLatencyMs ?: 0} ms"
                                telemetry.museOnline == false -> "muse.ai Offline"
                                else -> "${accounts.size} kartu akun"
                            }
                            Text(
                                text = statusLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (telemetry.museOnline == false) MuseColors.StatusDanger else MuseColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val hasUpdate = availableUpdate != null
                        Surface(
                            onClick = {
                                if (hasUpdate) onOpenUpdateDialog() else onCheckUpdateClick()
                            },
                            shape = CircleShape,
                            color = if (hasUpdate) MuseColors.AccentSoft else MuseColors.SurfaceWhite,
                            border = BorderStroke(
                                1.dp,
                                if (hasUpdate) MuseColors.AccentBorder else MuseColors.BorderSubtle
                            )
                        ) {
                            Box(modifier = Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (hasUpdate) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
                                    contentDescription = if (hasUpdate) {
                                        "Update v${availableUpdate?.latestVersion} tersedia"
                                    } else {
                                        "Cek pembaruan aplikasi"
                                    },
                                    tint = if (hasUpdate) MuseColors.Accent else MuseColors.TextSecondary,
                                    modifier = Modifier.size(19.dp)
                                )
                                if (hasUpdate) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = (-7).dp, y = 7.dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MuseColors.StatusDanger)
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = onRefreshTelemetry,
                            shape = CircleShape,
                            color = MuseColors.SurfaceWhite,
                            border = BorderStroke(1.dp, MuseColors.BorderSubtle)
                        ) {
                            Box(modifier = Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Segarkan telemetri",
                                    tint = MuseColors.TextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Surface(
                            onClick = onAddAccountClick,
                            shape = CircleShape,
                            color = MuseColors.SurfaceWhite,
                            border = BorderStroke(1.dp, MuseColors.BorderSubtle)
                        ) {
                            Box(modifier = Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Tambah akun",
                                    tint = MuseColors.Accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Compact filter bar
        item(key = "filter_bar", contentType = "filter") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AccountFilter.entries.forEach { filter ->
                    val selected = filter == selectedFilter
                    val count = when (filter) {
                        AccountFilter.ALL -> accounts.size
                        AccountFilter.ACTIVE -> activeCount
                        AccountFilter.NEW -> newCount
                    }
                    Surface(
                        onClick = { onFilterSelected(filter) },
                        shape = CircleShape,
                        color = if (selected) MuseColors.TextPrimary else MuseColors.SurfaceWhite,
                        border = if (selected) null else BorderStroke(1.dp, MuseColors.BorderSubtle),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier.height(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${filter.label} ($count)",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) Color.White else MuseColors.TextSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (filteredAccounts.isEmpty()) {
            item(key = "empty_state", contentType = "empty_state") {
                Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                    EmptyAccountsCard(
                        isFiltered = selectedFilter != AccountFilter.ALL,
                        onAddClick = onAddAccountClick
                    )
                }
            }
        } else {
            // Swipeable stacked wallet card deck (gradient + frosted blur + swap sound)
            item(key = "card_deck", contentType = "card_deck") {
                SwipeableAccountCardDeck(
                    accounts = filteredAccounts,
                    frontIndex = frontIndex.coerceIn(0, filteredAccounts.lastIndex),
                    warmAccountIds = warmAccountIds,
                    onSwipeNext = { selectCardIndex(frontIndex + 1) },
                    onSwipePrev = { selectCardIndex(frontIndex - 1) },
                    onSelectIndex = { selectCardIndex(it) },
                    onInspectFront = { onInspectAccount(it) },
                    onEnterAccount = { onOpenAccount(it) },
                    onEditAvatar = { onEditAvatar(it) },
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }

            // Section header for clean quick-jump list (matches "LAST ACTIONS" / "Subscriptions")
            item(key = "list_label", contentType = "section_label") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SEMUA KARTU (${filteredAccounts.size})",
                        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.6.sp),
                        color = MuseColors.TextMuted
                    )
                    Text(
                        text = "Geser kartu ke kiri atau kanan",
                        style = MaterialTheme.typography.bodySmall,
                        color = MuseColors.TextMuted
                    )
                }
            }

            // Compact 3-column mini-card grid so user never has to scroll far
            val miniGridRows = filteredAccounts.withIndex().toList().chunked(3)
            items(
                items = miniGridRows,
                key = { row -> "mini_row_" + row.joinToString("_") { it.value.id } },
                contentType = { "mini_grid_row" }
            ) { rowItems ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { indexed ->
                        val index = indexed.index
                        val account = indexed.value
                        val isSelected = index == frontIndex
                        val isWarm = account.id in warmAccountIds
                        CompactMiniAccountTile(
                            account = account,
                            isFrontCard = isSelected,
                            isWarmInRam = isWarm,
                            onTileClick = {
                                if (!isSelected) {
                                    selectCardIndex(index)
                                } else {
                                    onInspectAccount(account)
                                }
                            },
                            onEnterClick = { onOpenAccount(account) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(3 - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeableAccountCardDeck(
    accounts: List<MuseAccount>,
    frontIndex: Int,
    warmAccountIds: Set<String>,
    onSwipeNext: () -> Unit,
    onSwipePrev: () -> Unit,
    onSelectIndex: (Int) -> Unit,
    onInspectFront: (MuseAccount) -> Unit,
    onEnterAccount: (MuseAccount) -> Unit,
    onEditAvatar: (MuseAccount) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 58.dp.toPx() }
    val throwDistancePx = with(density) { 360.dp.toPx() }
    val sideShiftPx = with(density) { 96.dp.toPx() }

    val frontAccount = accounts[frontIndex]
    val (frontStartColor, frontEndColor) = cardGradientColors(frontAccount.accentId)
    val prevIndex = if (accounts.size > 1) (frontIndex - 1 + accounts.size) % accounts.size else -1
    val nextIndex = if (accounts.size > 2) {
        (frontIndex + 1) % accounts.size
    } else if (accounts.size == 2) {
        (frontIndex + 1) % accounts.size
    } else {
        -1
    }

    val dragProgress = (abs(dragX.value) / swipeThresholdPx).coerceIn(0f, 1f)
    val draggingLeft = dragX.value < 0f

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(338.dp),
            contentAlignment = Alignment.Center
        ) {
            // Subtle colored glow under the active center card
            Box(
                modifier = Modifier
                    .width(210.dp)
                    .height(54.dp)
                    .align(Alignment.BottomCenter)
                    .offset(y = (-8).dp)
                    .blur(26.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                frontStartColor.copy(alpha = 0.36f),
                                frontEndColor.copy(alpha = 0.36f)
                            )
                        )
                    )
            )

            // Left tilted peeking card (previous account, shown when 3+ accounts)
            if (accounts.size >= 3 && prevIndex >= 0) {
                val leftAccount = accounts[prevIndex]
                val focusBoost = if (!draggingLeft) dragProgress else 0f
                Box(
                    modifier = Modifier
                        .width(232.dp)
                        .height(302.dp)
                        .graphicsLayer {
                            translationX = -sideShiftPx + (sideShiftPx * 0.28f * focusBoost)
                            translationY = (14f - 6f * focusBoost) * density.density
                            rotationZ = -8f + (3.5f * focusBoost)
                            val s = 0.87f + (0.06f * focusBoost)
                            scaleX = s
                            scaleY = s
                            alpha = 0.92f + (0.08f * focusBoost)
                        }
                ) {
                    WalletAccountCard(
                        account = leftAccount,
                        isFront = false,
                        isWarmInRam = leftAccount.id in warmAccountIds,
                        onCardClick = { onSelectIndex(prevIndex) },
                        onEnterClick = { onSelectIndex(prevIndex) },
                        onAvatarClick = { onSelectIndex(prevIndex) }
                    )
                }
            }

            // Right tilted peeking card (next account, shown when 2+ accounts)
            if (nextIndex >= 0) {
                val rightAccount = accounts[nextIndex]
                val focusBoost = if (draggingLeft) dragProgress else 0f
                Box(
                    modifier = Modifier
                        .width(232.dp)
                        .height(302.dp)
                        .graphicsLayer {
                            translationX = sideShiftPx - (sideShiftPx * 0.28f * focusBoost)
                            translationY = (16f - 6f * focusBoost) * density.density
                            rotationZ = 8f - (3.5f * focusBoost)
                            val s = 0.87f + (0.06f * focusBoost)
                            scaleX = s
                            scaleY = s
                            alpha = 0.92f + (0.08f * focusBoost)
                        }
                ) {
                    WalletAccountCard(
                        account = rightAccount,
                        isFront = false,
                        isWarmInRam = rightAccount.id in warmAccountIds,
                        onCardClick = { onSelectIndex(nextIndex) },
                        onEnterClick = { onSelectIndex(nextIndex) },
                        onAvatarClick = { onSelectIndex(nextIndex) }
                    )
                }
            }

            // Center active foreground card with horizontal left/right swipe
            Box(
                modifier = Modifier
                    .width(252.dp)
                    .height(322.dp)
                    .offset { IntOffset(dragX.value.roundToInt(), 0) }
                    .graphicsLayer {
                        val tilt = (dragX.value / swipeThresholdPx).coerceIn(-1.6f, 1.6f) * 6.5f
                        rotationZ = tilt
                        val s = 1f - (0.035f * dragProgress)
                        scaleX = s
                        scaleY = s
                        alpha = (1f - (abs(dragX.value) / (throwDistancePx * 1.45f))).coerceIn(0.35f, 1f)
                    }
                    .then(
                        if (accounts.size > 1) {
                            Modifier.pointerInput(frontIndex, accounts.size) {
                                detectHorizontalDragGestures(
                                    onDragEnd = {
                                        scope.launch {
                                            val current = dragX.value
                                            when {
                                                current < -swipeThresholdPx -> {
                                                    dragX.animateTo(-throwDistancePx, tween(175))
                                                    onSwipeNext()
                                                    dragX.snapTo(0f)
                                                }
                                                current > swipeThresholdPx -> {
                                                    dragX.animateTo(throwDistancePx, tween(175))
                                                    onSwipePrev()
                                                    dragX.snapTo(0f)
                                                }
                                                else -> {
                                                    dragX.animateTo(
                                                        0f,
                                                        spring(
                                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                                            stiffness = Spring.StiffnessMedium
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            dragX.animateTo(0f, spring(stiffness = Spring.StiffnessMedium))
                                        }
                                    }
                                ) { change, dragAmount ->
                                    change.consume()
                                    scope.launch {
                                        val clamped = (dragX.value + dragAmount).coerceIn(-throwDistancePx, throwDistancePx)
                                        dragX.snapTo(clamped)
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                WalletAccountCard(
                    account = frontAccount,
                    isFront = true,
                    isWarmInRam = frontAccount.id in warmAccountIds,
                    onCardClick = { onInspectFront(frontAccount) },
                    onEnterClick = { onEnterAccount(frontAccount) },
                    onAvatarClick = { onEditAvatar(frontAccount) }
                )
            }
        }

        // Deck controls & position indicator
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                accounts.forEachIndexed { idx, _ ->
                    val active = idx == frontIndex
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(if (active) 20.dp else 6.dp)
                            .clip(CircleShape)
                            .background(if (active) MuseColors.Accent else MuseColors.SurfaceMuted)
                            .clickable { onSelectIndex(idx) }
                    )
                }
            }

            if (accounts.size > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${frontIndex + 1} / ${accounts.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MuseColors.TextMuted
                    )
                    Surface(
                        onClick = onSwipePrev,
                        shape = CircleShape,
                        color = MuseColors.SurfaceWhite,
                        border = BorderStroke(1.dp, MuseColors.BorderSubtle)
                    ) {
                        Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronLeft,
                                contentDescription = "Kartu sebelumnya",
                                tint = MuseColors.TextPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Surface(
                        onClick = onSwipeNext,
                        shape = CircleShape,
                        color = MuseColors.SurfaceWhite,
                        border = BorderStroke(1.dp, MuseColors.BorderSubtle)
                    ) {
                        Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "Kartu berikutnya",
                                tint = MuseColors.TextPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun topRightNotchedShape(
    cornerRadiusPx: Float,
    notchSizePx: Float,
    outerFilletPx: Float,
    innerRadiusPx: Float
): GenericShape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    val r = cornerRadiusPx.coerceAtMost(minOf(w, h) * 0.25f)
    val n = notchSizePx.coerceAtMost(minOf(w, h) * 0.45f)
    val f = outerFilletPx.coerceAtMost(n * 0.45f)
    val nr = innerRadiusPx.coerceAtMost(n * 0.55f)

    moveTo(0f, r)
    quadraticTo(0f, 0f, r, 0f)
    lineTo(w - n - f, 0f)
    quadraticTo(w - n, 0f, w - n, f)
    lineTo(w - n, n - nr)
    quadraticTo(w - n, n, w - n + nr, n)
    lineTo(w - f, n)
    quadraticTo(w, n, w, n + f)
    lineTo(w, h - r)
    quadraticTo(w, h, w - r, h)
    lineTo(r, h)
    quadraticTo(0f, h, 0f, h - r)
    close()
}

@Composable
private fun WalletAccountCard(
    account: MuseAccount,
    isFront: Boolean,
    isWarmInRam: Boolean,
    onCardClick: () -> Unit,
    onEnterClick: () -> Unit,
    onAvatarClick: () -> Unit
) {
    val density = LocalDensity.current
    val (gradStart, gradEnd) = cardGradientColors(account.accentId)
    val notchShape = remember(density) {
        with(density) {
            topRightNotchedShape(
                cornerRadiusPx = 20.dp.toPx(),
                notchSizePx = 56.dp.toPx(),
                outerFilletPx = 13.dp.toPx(),
                innerRadiusPx = 22.dp.toPx()
            )
        }
    }

    val quota = account.usageQuota
    val weeklyRemainPct = quota?.weeklyUsedPercent?.let { (100 - it).coerceIn(0, 100) }
    val badgeText = when {
        account.unreadCount > 0 -> "${account.unreadCount} pesan baru"
        account.sessionExpired -> "Login ulang"
        isWarmInRam -> "RAM Aktif"
        account.status == AccountStatus.ACTIVE -> "Siap"
        else -> "Standby"
    }
    val rightSubtitle = when {
        !account.detectedName.isNullOrBlank() -> account.detectedName
        quota?.weeklyResetText?.isNotBlank() == true -> "Reset ${quota.weeklyResetText}"
        else -> account.lastOpenedText
    }

    Surface(
        onClick = onCardClick,
        shape = RoundedCornerShape(28.dp),
        color = Color.White,
        border = BorderStroke(1.dp, MuseColors.BorderSubtle),
        shadowElevation = if (isFront) 14.dp else 4.dp,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top gradient card panel with top-right concave notch cradling circular profile photo
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(notchShape)
                        .background(Brush.linearGradient(listOf(gradStart, gradEnd)))
                ) {
                    // Subtle ambient highlight & initials watermark (no cover photo)
                    Box(
                        modifier = Modifier
                            .size(130.dp)
                            .align(Alignment.BottomStart)
                            .offset(x = (-28).dp, y = 26.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.12f))
                    )
                    Text(
                        text = account.initials,
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontSize = 84.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-3).sp
                        ),
                        color = Color.White.copy(alpha = 0.16f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset(x = (-10).dp, y = (-6).dp)
                    )

                    // Top-left frosted status pill (matches "Top rated" pill in reference)
                    Surface(
                        shape = CircleShape,
                        color = if (account.unreadCount > 0 || account.sessionExpired) {
                            MuseColors.StatusDanger
                        } else {
                            Color.Black.copy(alpha = 0.28f)
                        },
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (account.unreadCount > 0) {
                                Icon(
                                    imageVector = Icons.Rounded.MarkChatUnread,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }

                    // Bottom token/quota glass bar inside gradient panel
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color.Black.copy(alpha = 0.24f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(10.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (weeklyRemainPct != null) "Weekly tersisa $weeklyRemainPct%" else "Ketuk kartu cek kuota",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                quota?.additionalLeftText?.takeIf { it.isNotBlank() }?.let { extra ->
                                    Text(
                                        text = extra,
                                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
                                        color = Color.White.copy(alpha = 0.85f),
                                        maxLines = 1
                                    )
                                }
                            }
                            if (weeklyRemainPct != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.24f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(weeklyRemainPct / 100f)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(Color.White)
                                    )
                                }
                            }
                        }
                    }
                }

                // Top-right corner circular profile avatar sitting cleanly inside the white notch
                Surface(
                    onClick = onAvatarClick,
                    shape = CircleShape,
                    color = Color(0xFF17191E),
                    border = BorderStroke(2.dp, Color.White),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AccountAvatar(
                            account = account,
                            size = 44.dp,
                            showLiveDot = isWarmInRam
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Bottom white card caption row (Title left, subtitle right - matching reference)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = account.label,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MuseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = rightSubtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MuseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Full-width dark pill CTA button (matching "Book Now" pill in reference)
            Surface(
                onClick = onEnterClick,
                shape = CircleShape,
                color = Color(0xFF1A1B1F),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Masuk Akun",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Icon(
                        imageVector = Icons.Rounded.NorthEast,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactMiniAccountTile(
    account: MuseAccount,
    isFrontCard: Boolean,
    isWarmInRam: Boolean,
    onTileClick: () -> Unit,
    onEnterClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (gradStart, _) = cardGradientColors(account.accentId)
    val caption = account.usageQuota?.weeklyUsedPercent?.let { used ->
        "Sisa ${(100 - used).coerceIn(0, 100)}%"
    } ?: if (isWarmInRam) "RAM Aktif" else "${account.openCount}x"

    EditorialCard(
        onClick = onTileClick,
        shape = RoundedCornerShape(16.dp),
        containerColor = MuseColors.SurfaceWhite,
        borderColor = if (isFrontCard) gradStart else MuseColors.BorderSubtle,
        borderWidth = if (isFrontCard) 1.5.dp else 1.dp,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box {
                    AccountAvatar(account = account, size = 34.dp, showLiveDot = isWarmInRam)
                    if (account.unreadCount > 0) {
                        Surface(
                            shape = CircleShape,
                            color = MuseColors.StatusDanger,
                            border = BorderStroke(1.dp, Color.White),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 6.dp, y = (-4).dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MarkChatUnread,
                                    contentDescription = "Pesan baru",
                                    tint = Color.White,
                                    modifier = Modifier.size(10.dp)
                                )
                                Text(
                                    text = "${account.unreadCount}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 9.sp),
                                    color = Color.White
                                )
                            }
                        }
                    }
                }

                Surface(
                    onClick = onEnterClick,
                    shape = CircleShape,
                    color = if (isFrontCard) gradStart else MuseColors.SurfaceSoft,
                    modifier = Modifier.size(28.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.NorthEast,
                            contentDescription = "Masuk ${account.label}",
                            tint = if (isFrontCard) Color.White else MuseColors.TextPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = account.label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MuseColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = if (isWarmInRam) MuseColors.StatusLiveText else MuseColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountTokenPopupDialog(
    account: MuseAccount,
    isWarmInRam: Boolean,
    hasSavedCookie: Boolean,
    onDismiss: () -> Unit,
    onEnterAccount: () -> Unit,
    onEditAvatar: () -> Unit,
    onRename: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit
) {
    val quota = account.usageQuota

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MuseColors.SurfaceWhite,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AccountAvatar(
                    account = account,
                    size = 48.dp,
                    showLiveDot = isWarmInRam,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onEditAvatar)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.label,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MuseColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = account.detectedName?.takeIf { it.isNotBlank() }
                            ?: "${account.openCount}x dibuka • ${formatCompactDuration(account.totalSessionSeconds)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MuseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isWarmInRam) {
                        CompactPillTag("RAM Aktif", MuseColors.StatusLiveBg, MuseColors.StatusLiveText)
                    }
                    if (hasSavedCookie) {
                        CompactPillTag("Cookie Login", MuseColors.StatusInfoBg, MuseColors.StatusInfoText)
                    }
                    if (account.unreadCount > 0) {
                        CompactPillTag("${account.unreadCount} pesan", MuseColors.StatusDangerBg, MuseColors.StatusDangerText)
                    }
                    if (account.pendingApprovalsCount > 0) {
                        CompactPillTag("${account.pendingApprovalsCount} approval", MuseColors.AccentSoft, MuseColors.AccentText)
                    }
                    if (account.autoApprovedCount > 0) {
                        CompactPillTag("Auto-approve ${account.autoApprovedCount}", MuseColors.SurfaceSoft, MuseColors.TextSecondary)
                    }
                    if (account.sessionExpired) {
                        CompactPillTag("Sesi Kedaluwarsa", MuseColors.StatusDangerBg, MuseColors.StatusDangerText)
                    } else if (!account.vmState.isNullOrBlank()) {
                        CompactPillTag("VM ${account.vmState}", MuseColors.SurfaceSoft, MuseColors.TextSecondary)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MuseColors.SurfaceSoft,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Sisa Token",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MuseColors.TextPrimary
                            )
                            if (quota != null && quota.planName.isNotEmpty()) {
                                CompactPillTag(quota.planName, MuseColors.AccentSoft, MuseColors.AccentText)
                            }
                        }

                        if (quota == null) {
                            Text(
                                text = "Kuota belum tersinkron. Masuk ke akun yang sudah login di muse.ai untuk membaca sisa token Weekly & Additional.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MuseColors.TextSecondary
                            )
                        } else {
                            quota.weeklyUsedPercent?.let { usedPct ->
                                val leftPct = (100 - usedPct).coerceIn(0, 100)
                                val barColor = when {
                                    usedPct >= 90 -> MuseColors.StatusDanger
                                    usedPct >= 70 -> Color(0xFFF2994A)
                                    else -> MuseColors.StatusLive
                                }
                                PopupQuotaBar(
                                    label = "Weekly Token",
                                    primaryValue = "Sisa $leftPct% ($usedPct% terpakai)",
                                    subCaption = if (quota.weeklyResetText.isNotEmpty()) "Reset: ${quota.weeklyResetText}" else "",
                                    usedPercent = usedPct,
                                    barColor = barColor
                                )
                            }

                            if (quota.additionalUsedPercent != null || quota.additionalLeftText.isNotEmpty()) {
                                val extraUsed = quota.additionalUsedPercent ?: 0
                                val extraLeftPct = (100 - extraUsed).coerceIn(0, 100)
                                val primaryVal = buildString {
                                    if (quota.additionalLeftText.isNotEmpty()) {
                                        append(quota.additionalLeftText)
                                        if (quota.additionalUsedPercent != null) append(" (sisa $extraLeftPct%)")
                                    } else {
                                        append("Sisa $extraLeftPct% ($extraUsed% terpakai)")
                                    }
                                }
                                PopupQuotaBar(
                                    label = if (quota.additionalPermanent) "Additional • Permanen" else "Additional Token",
                                    primaryValue = primaryVal,
                                    subCaption = "",
                                    usedPercent = extraUsed,
                                    barColor = MuseColors.StatusInfo
                                )
                            }

                            if (quota.syncedAtText.isNotEmpty()) {
                                Text(
                                    text = "Terakhir sinkron: ${quota.syncedAtText}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                                    color = MuseColors.TextMuted
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MuseColors.BorderSubtle)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    PopupMiniAction(
                        icon = Icons.Rounded.PhotoCamera,
                        label = "Avatar",
                        tint = MuseColors.TextPrimary,
                        onClick = onEditAvatar
                    )
                    PopupMiniAction(
                        icon = Icons.Rounded.Edit,
                        label = "Nama",
                        tint = MuseColors.TextPrimary,
                        onClick = onRename
                    )
                    PopupMiniAction(
                        icon = Icons.Rounded.Refresh,
                        label = "Reset",
                        tint = MuseColors.AccentText,
                        onClick = onReset
                    )
                    PopupMiniAction(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Hapus",
                        tint = MuseColors.StatusDanger,
                        onClick = onDelete
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onEnterAccount,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MuseColors.Accent,
                    contentColor = Color.White
                )
            ) {
                Text("Masuk Akun", style = MaterialTheme.typography.labelLarge)
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.NorthEast,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Tutup", color = MuseColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun PopupQuotaBar(
    label: String,
    primaryValue: String,
    subCaption: String,
    usedPercent: Int,
    barColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MuseColors.TextSecondary
            )
            Text(
                text = primaryValue,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MuseColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(MuseColors.SurfaceWhite)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth((usedPercent.coerceIn(0, 100) / 100f).coerceAtLeast(if (usedPercent > 0) 0.04f else 0f))
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(barColor)
            )
        }
        if (subCaption.isNotEmpty()) {
            Text(
                text = subCaption,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = MuseColors.TextMuted
            )
        }
    }
}

@Composable
private fun PopupMiniAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
            color = tint
        )
    }
}

@Composable
internal fun DotMatrixIndicator(
    filledCount: Int,
    totalSlots: Int,
    columns: Int,
    activeColor: Color = MuseColors.Accent,
    modifier: Modifier = Modifier
) {
    val rows = ((totalSlots + columns - 1) / columns).coerceAtLeast(1)
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        for (r in 0 until rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (c in 0 until columns) {
                    val idx = r * columns + c
                    if (idx < totalSlots) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (idx < filledCount) activeColor else MuseColors.SurfaceMuted)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorialBottomNavBar(
    selectedTab: HomeTab,
    totalUnread: Int,
    hasUpdateAvailable: Boolean,
    onTabSelected: (HomeTab) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = MuseColors.NavBarBg,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavIconItem(
                icon = Icons.Rounded.Home,
                label = "Akun",
                selected = selectedTab == HomeTab.ACCOUNTS,
                badgeCount = totalUnread,
                onClick = { onTabSelected(HomeTab.ACCOUNTS) }
            )
            BottomNavIconItem(
                icon = Icons.Rounded.QueryStats,
                label = "Monitor",
                selected = selectedTab == HomeTab.MONITOR,
                onClick = { onTabSelected(HomeTab.MONITOR) }
            )

            Surface(
                onClick = onAddClick,
                shape = CircleShape,
                color = MuseColors.Accent,
                modifier = Modifier
                    .width(64.dp)
                    .height(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Tambah Akun",
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            BottomNavIconItem(
                icon = Icons.Rounded.Groups,
                label = "Grup",
                selected = selectedTab == HomeTab.GROUP_ROOM,
                onClick = { onTabSelected(HomeTab.GROUP_ROOM) }
            )
            BottomNavIconItem(
                icon = Icons.Rounded.Settings,
                label = "Pengaturan",
                selected = selectedTab == HomeTab.SETTINGS,
                badgeCount = if (hasUpdateAvailable) 1 else 0,
                onClick = { onTabSelected(HomeTab.SETTINGS) }
            )
        }
    }
}

@Composable
private fun BottomNavIconItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeCount: Int = 0,
    onClick: () -> Unit
) {
    val tint = if (selected) MuseColors.NavIconActive else MuseColors.NavIconInactive
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(22.dp)
                )
                if (badgeCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 4.dp, y = (-2).dp)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(MuseColors.StatusDanger)
                    )
                }
            }
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(MuseColors.Accent)
                )
            }
        }
    }
}

@Composable
internal fun LightPageHeader(
    title: String,
    onRefresh: () -> Unit,
    onAddClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp),
            color = MuseColors.TextPrimary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                onClick = onRefresh,
                shape = CircleShape,
                color = MuseColors.SurfaceWhite,
                border = BorderStroke(1.dp, MuseColors.BorderSubtle)
            ) {
                Box(
                    modifier = Modifier.size(42.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Segarkan telemetri",
                        tint = MuseColors.TextPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Surface(
                onClick = onAddClick,
                shape = CircleShape,
                color = MuseColors.SurfaceWhite,
                border = BorderStroke(1.dp, MuseColors.BorderSubtle)
            ) {
                Box(
                    modifier = Modifier.size(42.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Tambah akun",
                        tint = MuseColors.Accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactPillTag(
    text: String,
    bg: Color,
    fg: Color
) {
    Surface(
        shape = CircleShape,
        color = bg
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangeAvatarSheet(
    account: MuseAccount,
    onDismiss: () -> Unit,
    onPickFromGallery: () -> Unit,
    onSaveStyle: (accentId: String, iconId: String, clearPhoto: Boolean) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedAccent by remember(account.id) { mutableStateOf(AccentPreset.fromId(account.accentId)) }
    var selectedIcon by remember(account.id) { mutableStateOf(AvatarIconPreset.fromId(account.avatarIconId)) }
    var clearPhoto by remember(account.id) { mutableStateOf(false) }

    val previewAccount = account.copy(
        accentId = selectedAccent.id,
        avatarIconId = selectedIcon.id,
        avatarPath = if (clearPhoto) null else account.avatarPath
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MuseColors.SurfaceWhite,
        contentColor = MuseColors.TextPrimary,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AccountAvatar(account = previewAccount, size = 64.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Ganti Avatar & Warna Kartu",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                        color = MuseColors.TextPrimary
                    )
                    Text(
                        text = account.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MuseColors.TextSecondary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onPickFromGallery,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MuseColors.Accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoCamera,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pilih dari Galeri", style = MaterialTheme.typography.labelLarge)
                }

                if (!account.avatarPath.isNullOrBlank() && !clearPhoto) {
                    OutlinedButton(
                        onClick = { clearPhoto = true },
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MuseColors.BorderStrong),
                        modifier = Modifier.height(46.dp)
                    ) {
                        Text("Hapus Foto", color = MuseColors.StatusDanger)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Ikon Bawaan",
                    style = MaterialTheme.typography.labelLarge,
                    color = MuseColors.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AvatarIconPreset.entries.forEach { preset ->
                        val isSelected = preset == selectedIcon && (clearPhoto || account.avatarPath.isNullOrBlank())
                        val vec = avatarPresetVector(preset)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) selectedAccent.color.copy(alpha = 0.16f) else MuseColors.SurfaceSoft)
                                .border(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) selectedAccent.color else MuseColors.BorderSubtle,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable(role = Role.RadioButton) {
                                    selectedIcon = preset
                                    clearPhoto = true
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (vec != null) {
                                Icon(
                                    imageVector = vec,
                                    contentDescription = preset.label,
                                    tint = if (isSelected) selectedAccent.color else MuseColors.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Text(
                                    text = account.initials,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) selectedAccent.color else MuseColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Tema Gradien Kartu",
                    style = MaterialTheme.typography.labelLarge,
                    color = MuseColors.TextSecondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AccentPreset.entries.forEach { preset ->
                        val isSelected = preset == selectedAccent
                        val (gStart, gEnd) = cardGradientColors(preset.id)
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(gStart, gEnd)))
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) MuseColors.TextPrimary else Color.Transparent,
                                    shape = CircleShape
                                )
                                .clickable(role = Role.RadioButton) {
                                    selectedAccent = preset
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = preset.label,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = { onSaveStyle(selectedAccent.id, selectedIcon.id, clearPhoto) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MuseColors.TextPrimary,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Simpan Perubahan", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun EmptyAccountsCard(
    isFiltered: Boolean,
    onAddClick: () -> Unit
) {
    EditorialCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = MuseColors.SurfaceWhite,
        borderColor = MuseColors.BorderSubtle
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (isFiltered) "Tidak ada kartu di filter ini" else "Belum ada akun Muse",
                style = MaterialTheme.typography.titleMedium,
                color = MuseColors.TextPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (isFiltered) {
                    "Pilih filter Semua atau tambah kartu akun baru."
                } else {
                    "Tambahkan profil pertama untuk mulai login ke muse.ai."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MuseColors.TextSecondary,
                textAlign = TextAlign.Center
            )
            if (!isFiltered) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    onClick = onAddClick,
                    shape = CircleShape,
                    color = MuseColors.Accent
                ) {
                    Text(
                        text = "Tambah Akun Pertama",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameAccountDialog(
    account: MuseAccount,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(account.id) { mutableStateOf(account.label) }
    val trimmed = text.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MuseColors.SurfaceWhite,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = "Ubah Nama Profil",
                style = MaterialTheme.typography.titleMedium,
                color = MuseColors.TextPrimary
            )
        },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= 32) text = it },
                singleLine = true,
                label = { Text("Nama Akun") },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MuseColors.Accent,
                    unfocusedBorderColor = MuseColors.BorderStrong,
                    focusedTextColor = MuseColors.TextPrimary,
                    unfocusedTextColor = MuseColors.TextPrimary,
                    focusedLabelColor = MuseColors.AccentText,
                    unfocusedLabelColor = MuseColors.TextSecondary,
                    cursorColor = MuseColors.Accent
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = trimmed.isNotEmpty()
            ) {
                Text("Simpan", color = MuseColors.Accent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = MuseColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmLabel: String,
    isDestructive: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MuseColors.SurfaceWhite,
        shape = RoundedCornerShape(22.dp),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MuseColors.TextPrimary
            )
        },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MuseColors.TextSecondary
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    color = if (isDestructive) MuseColors.StatusDanger else MuseColors.Accent,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Batal", color = MuseColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun AppUpdateDialog(
    installedVersion: String,
    updateInfo: AppUpdateInfo,
    isDownloading: Boolean,
    downloadProgress: Int,
    downloadError: String?,
    hasDownloadedApk: Boolean,
    onDismiss: () -> Unit,
    onDownloadOrInstall: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MuseColors.SurfaceWhite,
        shape = RoundedCornerShape(24.dp),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MuseColors.AccentSoft,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = MuseColors.Accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column {
                    Text(
                        text = "Update Tersedia",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MuseColors.TextPrimary
                    )
                    Text(
                        text = "v$installedVersion -> v${updateInfo.latestVersion}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MuseColors.AccentText
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = updateInfo.releaseTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MuseColors.TextPrimary
                )

                if (updateInfo.releaseNotes.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MuseColors.SurfaceSoft,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(148.dp)
                    ) {
                        Text(
                            text = updateInfo.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MuseColors.TextSecondary,
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                }

                if (updateInfo.apkSizeBytes > 0L) {
                    Text(
                        text = "Ukuran file: ${formatBytes(updateInfo.apkSizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MuseColors.TextMuted
                    )
                }

                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Mengunduh APK...",
                                style = MaterialTheme.typography.labelMedium,
                                color = MuseColors.TextSecondary
                            )
                            Text(
                                text = "$downloadProgress%",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MuseColors.AccentText
                            )
                        }
                        LinearProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                            color = MuseColors.Accent,
                            trackColor = MuseColors.SurfaceSoft
                        )
                    }
                }

                if (!downloadError.isNullOrBlank()) {
                    Text(
                        text = downloadError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MuseColors.StatusDanger
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDownloadOrInstall,
                enabled = !isDownloading,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MuseColors.Accent,
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = when {
                        isDownloading -> "Mengunduh..."
                        hasDownloadedApk -> "Pasang Sekarang"
                        else -> "Unduh & Pasang"
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isDownloading
            ) {
                Text("Nanti", color = MuseColors.TextSecondary)
            }
        }
    )
}

internal fun formatCompactDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return "0m"
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L -> "${hours}j ${minutes}m"
        minutes > 0L -> "${minutes}m"
        else -> "${seconds}d"
    }
}

internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        else -> String.format(Locale.US, "%.0f KB", kb)
    }
}
