package dev.agentlan.mobile.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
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
import dev.agentlan.mobile.MainActivity
import dev.agentlan.mobile.R
import dev.agentlan.mobile.alerts.AlertChannel
import dev.agentlan.mobile.alerts.AlertNotification

/**
 * Android notification plumbing for alerts: four channels (approvals/questions
 * high importance, finished runs, errors, low-importance alert service), the
 * ongoing foreground-service notification and per-alert notifications whose
 * content comes only from [AlertNotification] (connection, chat title, event
 * kind, short preview). PINs, cookies and transcripts are never passed here.
 */
object AlertNotifications {
    const val FOREGROUND_ID = 1001
    const val CHANNEL_APPROVALS = "agentlan_approvals"
    const val CHANNEL_RUNS = "agentlan_runs"
    const val CHANNEL_ERRORS = "agentlan_errors"
    const val CHANNEL_SERVICE = "agentlan_service"
    const val ACTION_OPEN_CHAT = "dev.agentlan.mobile.action.OPEN_CHAT"

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val approvals = NotificationChannel(
            CHANNEL_APPROVALS,
            context.getString(R.string.alert_channel_approvals),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.alert_channel_approvals_description)
        }
        val runs = NotificationChannel(
            CHANNEL_RUNS,
            context.getString(R.string.alert_channel_runs),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.alert_channel_runs_description)
        }
        val errors = NotificationChannel(
            CHANNEL_ERRORS,
            context.getString(R.string.alert_channel_errors),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.alert_channel_errors_description)
        }
        val service = NotificationChannel(
            CHANNEL_SERVICE,
            context.getString(R.string.alert_channel_service),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.alert_channel_service_description)
            setShowBadge(false)
        }
        manager.createNotificationChannels(listOf(approvals, runs, errors, service))
    }

    fun channelId(channel: AlertChannel): String = when (channel) {
        AlertChannel.APPROVALS -> CHANNEL_APPROVALS
        AlertChannel.FINISHED -> CHANNEL_RUNS
        AlertChannel.ERRORS -> CHANNEL_ERRORS
    }

    /** True when the app may post notifications (runtime permission on API 33+ and app switch on). */
    fun canPost(context: Context): Boolean {
        val managerAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!managerAllowed) return false
        if (Build.VERSION.SDK_INT >= 33) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun post(context: Context, notification: AlertNotification) {
        if (!canPost(context)) return
        runCatching { NotificationManagerCompat.from(context).notify(notification.notificationId, build(context, notification)) }
    }

    fun cancel(context: Context, notificationId: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(notificationId) }
    }

    fun build(context: Context, notification: AlertNotification): Notification {
        val approvals = notification.channel == AlertChannel.APPROVALS
        val builder = NotificationCompat.Builder(context, channelId(notification.channel))
            .setSmallIcon(R.drawable.ic_stat_agentlan)
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notification.body))
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(if (approvals) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_STATUS)
            .setPriority(if (approvals) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent(context, notification))
        return builder.build()
    }

    fun contentIntent(context: Context, notification: AlertNotification): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_CHAT
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        notification.deepLink?.let { DeepLinkIntents.applyToIntent(intent, it) }
        return PendingIntent.getActivity(
            context,
            notification.notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun foregroundNotification(context: Context, text: String): Notification {
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            FOREGROUND_ID,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_agentlan)
            .setContentTitle(context.getString(R.string.alert_service_title))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(pending)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun updateForeground(context: Context, text: String) {
        runCatching { NotificationManagerCompat.from(context).notify(FOREGROUND_ID, foregroundNotification(context, text)) }
    }
}
