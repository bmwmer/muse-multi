package com.museai.container

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object MuseNotificationHelper {
    const val EXTRA_ACCOUNT_ID = "extra_account_id"
    private const val CHANNEL_APPROVALS = "muse_approvals"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val approvalChannel = NotificationChannel(
            CHANNEL_APPROVALS,
            "Persetujuan Muse",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifikasi permintaan persetujuan (Approvals) yang menunggu tindakan"
        }

        manager.createNotificationChannel(approvalChannel)
    }

    fun showApprovalAlert(
        context: Context,
        accountId: String,
        accountLabel: String,
        count: Int
    ) {
        if (count <= 0 || !canPostNotifications(context)) return
        ensureChannels(context)

        val contentText = "$count permintaan persetujuan menunggu di $accountLabel"
        val pendingIntent = buildAccountPendingIntent(context, accountId, requestCodeOffset = 200)

        val notification = NotificationCompat.Builder(context, CHANNEL_APPROVALS)
            .setSmallIcon(R.drawable.ic_notif_muse)
            .setContentTitle("$accountLabel • Approval Dibutuhkan")
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(("appr_$accountId").hashCode(), notification)
        }
    }

    fun cancelApprovalAlert(context: Context, accountId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(("appr_$accountId").hashCode())
        }
    }

    private fun buildAccountPendingIntent(
        context: Context,
        accountId: String,
        requestCodeOffset: Int
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_ACCOUNT_ID, accountId)
        }
        return PendingIntent.getActivity(
            context,
            accountId.hashCode() + requestCodeOffset,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }
}
