package com.museai.container.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.HowToVote
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.museai.container.AppUpdateInfo
import com.museai.container.R

@Composable
fun SettingsPage(
    installedVersion: String,
    availableUpdate: AppUpdateInfo?,
    isCheckingUpdate: Boolean,
    updateStatusMessage: String?,
    cardSoundEnabled: Boolean,
    backgroundMonitorEnabled: Boolean,
    autoApproveEnabled: Boolean,
    warmCount: Int,
    profileStorageBytes: Long,
    onCheckUpdateClick: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onToggleCardSound: (Boolean) -> Unit,
    onToggleBackgroundMonitor: (Boolean) -> Unit,
    onToggleAutoApprove: (Boolean) -> Unit,
    onCloseAllWarmTabs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showAutoApproveConfirm by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "settings_header", contentType = "header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Pengaturan",
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp),
                    color = MuseColors.TextPrimary
                )
                Text(
                    text = "Update aplikasi, preferensi, dan memori",
                    style = MaterialTheme.typography.bodySmall,
                    color = MuseColors.TextSecondary
                )
            }
        }

        // Card 1: Versi & Auto-Update GitHub
        item(key = "update_card", contentType = "update_card") {
            Box(modifier = Modifier.padding(horizontal = 18.dp)) {
                EditorialCard(
                    shape = RoundedCornerShape(24.dp),
                    containerColor = MuseColors.SurfaceWhite,
                    borderColor = if (availableUpdate != null) MuseColors.AccentBorder else MuseColors.BorderSubtle
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_muse_mascots),
                                contentDescription = "Muse Multi",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .width(72.dp)
                                    .height(36.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Muse Multi v$installedVersion",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MuseColors.TextPrimary
                                )
                                Text(
                                    text = updateStatusMessage
                                        ?: "Terhubung ke GitHub peraja/muse-multi",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (availableUpdate != null) MuseColors.AccentText else MuseColors.TextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                onClick = {
                                    if (availableUpdate != null) onOpenUpdateDialog() else onCheckUpdateClick()
                                },
                                enabled = !isCheckingUpdate,
                                shape = CircleShape,
                                color = if (availableUpdate != null) MuseColors.Accent else MuseColors.TextPrimary,
                                modifier = Modifier.weight(1f)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(44.dp)
                                        .padding(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SystemUpdate,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = when {
                                            isCheckingUpdate -> "  Mengecek..."
                                            availableUpdate != null -> "  Update v${availableUpdate.latestVersion}"
                                            else -> "  Cek Update"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White,
                                        maxLines = 1
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    val url = availableUpdate?.releasePageUrl
                                        ?: "https://github.com/peraja/muse-multi/releases"
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    }
                                },
                                shape = CircleShape,
                                color = MuseColors.SurfaceSoft,
                                border = BorderStroke(1.dp, MuseColors.BorderSubtle)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .height(44.dp)
                                        .padding(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Releases",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MuseColors.TextPrimary
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                        contentDescription = "Buka GitHub Releases",
                                        tint = MuseColors.TextSecondary,
                                        modifier = Modifier
                                            .padding(start = 5.dp)
                                            .size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card 2: Preferensi Aplikasi
        item(key = "prefs_card", contentType = "prefs_card") {
            Box(modifier = Modifier.padding(horizontal = 18.dp)) {
                EditorialCard(
                    shape = RoundedCornerShape(24.dp),
                    containerColor = MuseColors.SurfaceWhite,
                    borderColor = MuseColors.BorderSubtle
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = "Preferensi",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MuseColors.TextPrimary,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )

                        SettingsToggleRow(
                            icon = Icons.Rounded.VolumeUp,
                            title = "Bunyi Geser Kartu",
                            subtitle = "Putar efek suara ringan saat menukar kartu akun",
                            checked = cardSoundEnabled,
                            onCheckedChange = onToggleCardSound
                        )

                        HorizontalDivider(
                            color = MuseColors.BorderSubtle,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )

                        SettingsToggleRow(
                            icon = Icons.Rounded.MarkChatUnread,
                            title = "Pantau Pesan Latar Belakang",
                            subtitle = "Deteksi balasan baru pada tab RAM aktif untuk badge pesan",
                            checked = backgroundMonitorEnabled,
                            onCheckedChange = onToggleBackgroundMonitor
                        )

                        HorizontalDivider(
                            color = MuseColors.BorderSubtle,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )

                        SettingsToggleRow(
                            icon = Icons.Rounded.HowToVote,
                            title = "Auto-Approve",
                            subtitle = "Otomatis klik Approve di akun aktif di RAM, termasuk yang berjalan di latar belakang",
                            checked = autoApproveEnabled,
                            onCheckedChange = { value ->
                                if (value && !autoApproveEnabled) {
                                    showAutoApproveConfirm = true
                                } else {
                                    onToggleAutoApprove(value)
                                }
                            }
                        )

                        if (showAutoApproveConfirm) {
                            AlertDialog(
                                onDismissRequest = { showAutoApproveConfirm = false },
                                title = { Text("Nyalakan Auto-Approve?") },
                                text = {
                                    Text(
                                        "Muse akan otomatis menyetujui permintaan persetujuan agen " +
                                            "di semua akun yang aktif di RAM, termasuk akun di latar belakang. " +
                                            "Matikan kapan saja di sini untuk kembali meninjau setiap persetujuan secara manual."
                                    )
                                },
                                confirmButton = {
                                    TextButton(
                                        onClick = {
                                            showAutoApproveConfirm = false
                                            onToggleAutoApprove(true)
                                        }
                                    ) { Text("Nyalakan") }
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = { showAutoApproveConfirm = false }
                                    ) { Text("Batal") }
                                }
                            )
                        }
                    }
                }
            }
        }

        // Card 3: Memori & Penyimpanan
        item(key = "memory_card", contentType = "memory_card") {
            Box(modifier = Modifier.padding(horizontal = 18.dp)) {
                EditorialCard(
                    shape = RoundedCornerShape(24.dp),
                    containerColor = MuseColors.SurfaceWhite,
                    borderColor = MuseColors.BorderSubtle
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MuseColors.SurfaceSoft,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.CleaningServices,
                                        contentDescription = null,
                                        tint = MuseColors.TextSecondary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Memori WebView",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MuseColors.TextPrimary
                                )
                                Text(
                                    text = "$warmCount tab di RAM • ${formatBytes(profileStorageBytes)} data profil",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MuseColors.TextSecondary
                                )
                            }
                        }

                        Surface(
                            onClick = onCloseAllWarmTabs,
                            enabled = warmCount > 0,
                            shape = CircleShape,
                            color = if (warmCount > 0) MuseColors.StatusDangerBg else MuseColors.SurfaceSoft
                        ) {
                            Text(
                                text = "Bebaskan",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (warmCount > 0) MuseColors.StatusDangerText else MuseColors.TextMuted,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MuseColors.SurfaceSoft,
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (checked) MuseColors.Accent else MuseColors.TextMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MuseColors.TextPrimary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MuseColors.TextSecondary
                )
            }
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MuseColors.Accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = MuseColors.SurfaceMuted,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}
