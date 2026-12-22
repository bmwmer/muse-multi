package com.museai.container.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

enum class AccountStatus(val label: String) {
    ACTIVE("Aktif"),
    NEW("Baru")
}

enum class AccountFilter(val label: String) {
    ALL("Semua"),
    ACTIVE("Aktif"),
    NEW("Baru")
}

enum class HomeTab(val label: String) {
    ACCOUNTS("Akun"),
    MONITOR("Monitor"),
    GROUP_ROOM("Grup"),
    SETTINGS("Pengaturan")
}

enum class AccentPreset(
    val id: String,
    val label: String,
    val color: Color
) {
    ORANGE("emerald", "Oranye", Color(0xFFEC6619)),
    TEAL("mint", "Hijau", Color(0xFF1F9D55)),
    CYAN("cyan", "Biru", Color(0xFF2F7CF6)),
    LAVENDER("lavender", "Ungu", Color(0xFF7C5CFC)),
    PINK("coral", "Rose", Color(0xFFD9538F)),
    YELLOW("amber", "Ochre", Color(0xFFB87314));

    companion object {
        fun fromId(id: String): AccentPreset =
            entries.firstOrNull { it.id == id } ?: ORANGE
    }
}

enum class AvatarIconPreset(
    val id: String,
    val label: String
) {
    INITIALS("initials", "Inisial"),
    PERSON("person", "Profil"),
    HEADPHONES("headphones", "Audio"),
    WORK("work", "Kerja"),
    CODE("code", "Kode"),
    FACE("face", "Santai"),
    BOLT("bolt", "Cepat");

    companion object {
        fun fromId(id: String?): AvatarIconPreset =
            entries.firstOrNull { it.id == id } ?: INITIALS
    }
}

@Immutable
data class MuseUsageQuota(
    val planName: String = "",
    val weeklyUsedPercent: Int? = null,
    val weeklyResetText: String = "",
    val additionalUsedPercent: Int? = null,
    val additionalLeftText: String = "",
    val additionalPermanent: Boolean = false,
    val syncedAtEpochMs: Long = 0L,
    val syncedAtText: String = ""
)

@Immutable
data class MuseAccount(
    val id: String,
    val label: String,
    val status: AccountStatus = AccountStatus.NEW,
    val accentId: String = AccentPreset.ORANGE.id,
    val avatarPath: String? = null,
    val avatarIconId: String = AvatarIconPreset.INITIALS.id,
    val lastOpenedText: String = "Belum dibuka",
    val targetUrl: String = MUSE_BASE_URL,
    val openCount: Int = 0,
    val totalSessionSeconds: Long = 0L,
    val lastOpenedEpochMs: Long = 0L,
    val usageQuota: MuseUsageQuota? = null,
    val detectedName: String? = null,
    val vmState: String? = null,
    val vmName: String? = null,
    val sessionExpired: Boolean = false,
    val unreadCount: Int = 0,
    val pendingApprovalsCount: Int = 0,
    val autoApprovedCount: Int = 0,
    val lastAutoApprovedAtEpochMs: Long = 0L,
    val scheduledTasks: List<String> = emptyList()
) {
    val accentColor: Color
        get() = AccentPreset.fromId(accentId).color

    val initials: String
        get() = label
            .trim()
            .split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { "M" }

    companion object {
        const val MUSE_BASE_URL = "https://muse.ai"
    }
}

@Immutable
data class DailyActivityPoint(
    val dayLabel: String,
    val count: Int
)

@Immutable
data class HomeTelemetry(
    val appHeapUsedMb: Int = 0,
    val appHeapMaxMb: Int = 1,
    val deviceRamUsedGb: Float = 0f,
    val deviceRamTotalGb: Float = 0f,
    val deviceRamPercent: Int = 0,
    val profileStorageBytes: Long = 0L,
    val deviceFreeGb: Float = 0f,
    val webViewVersion: String = "-",
    val multiProfileSupported: Boolean = true,
    val warmWebViewCount: Int = 0,
    val cookieProfileCount: Int = 0,
    val museOnline: Boolean? = null,
    val museLatencyMs: Long? = null,
    val museHttpStatus: Int? = null,
    val isProbing: Boolean = false,
    val lastUpdatedText: String = "-"
)
