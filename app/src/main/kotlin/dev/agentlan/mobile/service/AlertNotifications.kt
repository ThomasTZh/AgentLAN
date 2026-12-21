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
import androidx.core.content.edit
import dev.agentlan.mobile.MainActivity
import dev.agentlan.mobile.R
import dev.agentlan.mobile.alerts.AlertChannel
import dev.agentlan.mobile.alerts.AlertChatViewState
import dev.agentlan.mobile.alerts.AlertKeys
import dev.agentlan.mobile.alerts.AlertNotification
import dev.agentlan.mobile.alerts.AlertNotificationLedger

/**
 * Android notification plumbing for alerts: four channels (approvals/questions
 * high importance, finished runs, errors, low-importance alert service), the
 * ongoing foreground-service notification (with a Stop AgentLAN action) and
 * per-alert notifications whose content comes only from [AlertNotification]
 * (connection, chat title, event kind, short preview). PINs, cookies and
 * transcripts are never passed here.
 *
 * Every posted alert notification is recorded in a private ledger
 * ([AlertNotificationLedger]) together with its connection, chat session and
 * stable key, so a complete background stop can withdraw all pending alerts
 * even when the alert service is no longer running, and viewing a chat can
 * dismiss only that chat's notifications. Dismissed pending interactions are
 * remembered in [AlertChatViewState] (persisted in private preferences) so a
 * later `alerts.watch` resync, reconnect or service restart cannot bring a
 * stale notification back.
 */
object AlertNotifications {
    const val FOREGROUND_ID = 1001
    const val STOP_REQUEST_CODE = 1002
    const val CHANNEL_APPROVALS = "agentlan_approvals"
    const val CHANNEL_RUNS = "agentlan_runs"
    const val CHANNEL_ERRORS = "agentlan_errors"
    const val CHANNEL_SERVICE = "agentlan_service"
    const val ACTION_OPEN_CHAT = "dev.agentlan.mobile.action.OPEN_CHAT"

    private const val LEDGER_PREFS = "agentlan_alert_notifications"
    private const val LEDGER_PREFIX = "posted:"
    private const val LEDGER_SESSION_PREFIX = "posted-session:"
    private const val LEDGER_KEY_PREFIX = "posted-key:"
    private const val DISMISSED_PREFS = "agentlan_alert_dismissed"
    private const val DISMISSED_PREFIX = "dismissed:"
    private val ledgerLock = Any()
    private val chatStateLock = Any()

    /** Serializes ongoing-notification status updates against removing it on a stop. */
    private val foregroundLock = Any()

    @Volatile
    private var foregroundAllowed = true

    @Volatile
    private var cachedLedger: AlertNotificationLedger? = null

    @Volatile
    private var cachedChatViews: AlertChatViewState? = null

    private fun ledger(context: Context): AlertNotificationLedger {
        cachedLedger?.let { return it }
        synchronized(ledgerLock) {
            cachedLedger?.let { return it }
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(LEDGER_PREFS, Context.MODE_PRIVATE)
            val connections = LinkedHashMap<Int, String>()
            val sessions = HashMap<Int, String>()
            val keys = HashMap<Int, String>()
            for ((key, value) in prefs.all) {
                if (value !is String) continue
                when {
                    key.startsWith(LEDGER_PREFIX) -> {
                        val id = key.removePrefix(LEDGER_PREFIX).toIntOrNull() ?: continue
                        connections[id] = value
                    }

                    key.startsWith(LEDGER_SESSION_PREFIX) -> {
                        val id = key.removePrefix(LEDGER_SESSION_PREFIX).toIntOrNull() ?: continue
                        sessions[id] = value
                    }

                    key.startsWith(LEDGER_KEY_PREFIX) -> {
                        val id = key.removePrefix(LEDGER_KEY_PREFIX).toIntOrNull() ?: continue
                        keys[id] = value
                    }
                }
            }
            val restored = AlertNotificationLedger()
            for ((id, connectionId) in connections) {
                restored.record(id, connectionId, sessions[id], keys[id])
            }
            return restored.also { cachedLedger = it }
        }
    }

    private fun persist(context: Context, ledger: AlertNotificationLedger) {
        context.applicationContext
            .getSharedPreferences(LEDGER_PREFS, Context.MODE_PRIVATE)
            .edit {
                clear()
                for ((id, owner) in ledger.ownerSnapshot()) {
                    putString("$LEDGER_PREFIX$id", owner.connectionId)
                    owner.sessionId?.let { putString("$LEDGER_SESSION_PREFIX$id", it) }
                    owner.notificationKey?.let { putString("$LEDGER_KEY_PREFIX$id", it) }
                }
            }
    }

    /**
     * Shared viewed-chat and dismissed-interaction state. The alert service and
     * the foreground UI use this same instance in-process; dismissed keys are
     * mirrored into private preferences so a later service start still knows
     * which pending interactions the user already saw by viewing the chat.
     */
    fun chatViews(context: Context): AlertChatViewState {
        cachedChatViews?.let { return it }
        synchronized(chatStateLock) {
            cachedChatViews?.let { return it }
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(DISMISSED_PREFS, Context.MODE_PRIVATE)
            val initial = LinkedHashSet<String>()
            for ((key, value) in prefs.all) {
                if (value != true || !key.startsWith(DISMISSED_PREFIX)) continue
                initial.add(key.removePrefix(DISMISSED_PREFIX))
            }
            lateinit var state: AlertChatViewState
            state = AlertChatViewState(initial) { persistDismissals(app, state) }
            cachedChatViews = state
            return state
        }
    }

    private fun persistDismissals(context: Context, state: AlertChatViewState) {
        context.applicationContext
            .getSharedPreferences(DISMISSED_PREFS, Context.MODE_PRIVATE)
            .edit {
                clear()
                for (key in state.dismissedSnapshot()) putBoolean("$DISMISSED_PREFIX$key", true)
            }
    }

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

    /**
     * Posts an alert notification and records it as pending; returns true when it
     * was posted. Notifications of the chat currently on screen and pending
     * interactions already dismissed by viewing are not posted again.
     */
    @SuppressLint("MissingPermission")
    fun post(context: Context, notification: AlertNotification): Boolean {
        val views = chatViews(context)
        val sessionId = notification.sessionId
        var suppressed = false
        var posted = false
        // The viewed/dismissed check, the notification post and the ledger record
        // are serialized with the ledger so viewing a chat (which enters the
        // viewed state before clearing the ledger) can never race a post into
        // leaving a stale notification behind.
        synchronized(ledgerLock) {
            val viewed = sessionId != null && views.isViewed(notification.connectionId, sessionId)
            if (viewed || views.isDismissed(notification.key)) {
                suppressed = true
                val ledger = ledger(context)
                if (ledger.forget(notification.notificationId) != null) persist(context, ledger)
            } else if (canPost(context)) {
                posted = runCatching {
                    NotificationManagerCompat.from(context).notify(notification.notificationId, build(context, notification))
                }.isSuccess
                if (posted) {
                    val ledger = ledger(context)
                    ledger.record(
                        notificationId = notification.notificationId,
                        connectionId = notification.connectionId,
                        sessionId = notification.sessionId,
                        notificationKey = notification.key,
                    )
                    persist(context, ledger)
                }
            }
        }
        if (suppressed) {
            // The user is reading this chat: a pending interaction is seen in the
            // app, so keep it silent after leaving as well; run/error alerts are
            // simply not shown while their chat is on screen.
            if (notification.isInteraction) views.dismiss(listOf(notification.key))
            runCatching { NotificationManagerCompat.from(context).cancel(notification.notificationId) }
        }
        return posted
    }

    /** Cancels one alert notification and forgets it from the pending-alert ledger. */
    fun cancel(context: Context, notificationId: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(notificationId) }
        synchronized(ledgerLock) {
            val ledger = ledger(context)
            if (ledger.forget(notificationId) != null) persist(context, ledger)
        }
    }

    /**
     * Withdraws every posted notification owned by one chat (approvals,
     * questions, finished/stopped runs and chat errors). Pending interaction
     * notifications among them are remembered as dismissed by viewing so an
     * `alerts.watch` resync cannot post them again; notifications of other
     * chats, other connections and host-level alerts (no session) are left
     * untouched. Returns how many notifications were withdrawn.
     */
    fun cancelForChat(context: Context, connectionId: String, sessionId: String): Int {
        val removed = synchronized(ledgerLock) {
            val ledger = ledger(context)
            val found = ledger.clearChat(connectionId, sessionId)
            if (found.isNotEmpty()) persist(context, ledger)
            found
        }
        val interactionKeys = removed
            .mapNotNull { (_, owner) -> owner.notificationKey }
            .filter { AlertKeys.isInteractionKey(it) }
        if (interactionKeys.isNotEmpty()) chatViews(context).dismiss(interactionKeys)
        for ((id, _) in removed) runCatching { NotificationManagerCompat.from(context).cancel(id) }
        return removed.size
    }

    /**
     * A chat became visible: opened from the chat list, a deep link, a new chat
     * or a notification, and the app is in the foreground. Marks it as the
     * viewed chat so notifications for it are suppressed, dismisses every posted
     * notification it owns, remembers its pending interactions as seen and asks
     * the running alert service to withdraw its pending interactions. Other
     * chats' notifications stay intact. Returns how many posted notifications
     * were dismissed.
     */
    fun chatViewed(context: Context, connectionId: String, sessionId: String): Int {
        chatViews(context).enterChat(connectionId, sessionId)
        val cleared = cancelForChat(context, connectionId, sessionId)
        AlertService.notifyChatViewed(connectionId, sessionId)
        return cleared
    }

    /**
     * The viewed chat left the screen (Back, another screen or the app went to
     * the background). Later new alerts for it notify normally again; pending
     * interactions already dismissed by viewing stay silent until they resolve.
     */
    fun chatLeft(context: Context, connectionId: String, sessionId: String) {
        chatViews(context).leaveChat(connectionId, sessionId)
    }

    /**
     * Allows status updates of the ongoing alert-service notification. Called
     * whenever the service starts normally, before its status collector runs.
     */
    fun allowForeground() {
        synchronized(foregroundLock) { foregroundAllowed = true }
    }

    /**
     * Removes the ongoing alert-service notification and blocks further status
     * updates, so a late status emission can never repost it after a stop.
     */
    fun cancelForeground(context: Context) {
        synchronized(foregroundLock) {
            foregroundAllowed = false
            runCatching { NotificationManagerCompat.from(context).cancel(FOREGROUND_ID) }
        }
    }

    /** Withdraws every pending alert notification owned by [connectionIds]. */
    fun cancelForConnections(context: Context, connectionIds: Set<String>): Int {
        if (connectionIds.isEmpty()) return 0
        val ids = synchronized(ledgerLock) {
            val ledger = ledger(context)
            val found = ledger.idsFor(connectionIds)
            if (found.isEmpty()) return 0
            found.forEach { ledger.forget(it) }
            persist(context, ledger)
            found
        }
        for (id in ids) runCatching { NotificationManagerCompat.from(context).cancel(id) }
        return ids.size
    }

    /**
     * Withdraws every pending approval, question, finished-run and error
     * notification and clears the ledger. Used by a complete background stop
     * (Recents swipe or Stop AgentLAN) and when no alerts remain eligible.
     */
    fun cancelAllPending(context: Context): List<Int> {
        val ids = synchronized(ledgerLock) {
            val ledger = ledger(context)
            val all = ledger.clear()
            if (all.isNotEmpty()) persist(context, ledger)
            all
        }
        for (id in ids) runCatching { NotificationManagerCompat.from(context).cancel(id) }
        return ids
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
        // Stop AgentLAN on the ongoing notification runs the same complete stop
        // as the Settings action: no alert watchers, no chat connection, no
        // pending alerts and no service afterwards.
        val stop = Intent(context, AlertService::class.java).apply { action = AlertService.ACTION_STOP }
        val stopPending = PendingIntent.getService(
            context,
            STOP_REQUEST_CODE,
            stop,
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
            .addAction(R.drawable.ic_stat_agentlan, context.getString(R.string.alert_service_stop), stopPending)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun updateForeground(context: Context, text: String) {
        synchronized(foregroundLock) {
            if (!foregroundAllowed) return
            runCatching { NotificationManagerCompat.from(context).notify(FOREGROUND_ID, foregroundNotification(context, text)) }
        }
    }
}
