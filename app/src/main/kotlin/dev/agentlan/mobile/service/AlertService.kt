package dev.agentlan.mobile.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import dev.agentlan.mobile.AgentLanApp
import dev.agentlan.mobile.R
import dev.agentlan.mobile.alerts.AlertHub
import dev.agentlan.mobile.alerts.AlertOp
import dev.agentlan.mobile.alerts.AlertSettings
import dev.agentlan.mobile.data.SavedConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The single AgentLAN foreground service. It watches every saved connection
 * with alerts enabled (and a saved PIN) through [AlertHub], subscribes with
 * `alerts.watch`, resyncs pending interactions after reconnect and posts
 * approvals/questions, finished runs and error notifications.
 *
 * It never sends chat commands: nothing is auto-sent from a notification;
 * answering happens in the chat's approval sheet after the notification opens
 * the exact chat. When no eligible connection remains it stops itself.
 */
class AlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var hub: AlertHub? = null
    private var runnerJob: Job? = null
    private var foregroundStarted = false
    private val postedOwners = ConcurrentHashMap<Int, String>()
    private var eligibleIds: Set<String> = emptySet()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AlertNotifications.ensureChannels(this)
        startForegroundCompat(AlertNotifications.foregroundNotification(this, getString(R.string.alert_service_connecting)))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(AlertNotifications.foregroundNotification(this, getString(R.string.alert_service_connecting)))
        if (intent?.action == ACTION_RESYNC) {
            hub?.restart()
        }
        ensureRunner()
        return START_STICKY
    }

    override fun onDestroy() {
        runnerJob = null
        val graph = (application as AgentLanApp).graph
        val stillEligible = AlertSettings.shouldRunService(graph.connectionStore.state.value.connections)
        hub?.stop()
        hub = null
        scope.cancel()
        if (!stillEligible) {
            cancelAllNotifications()
            eligibleIds = emptySet()
        }
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (foregroundStarted) return
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                AlertNotifications.FOREGROUND_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(AlertNotifications.FOREGROUND_ID, notification)
        }
        foregroundStarted = true
    }

    private fun ensureRunner() {
        if (runnerJob?.isActive == true) return
        val graph = (application as AgentLanApp).graph
        runnerJob = scope.launch {
            graph.connectionStore.ensureLoaded()
            graph.connectionStore.state
                .map { AlertSettings.alertConnections(it.connections) }
                .distinctUntilChanged { a, b -> signature(a) == signature(b) }
                .collectLatest { eligible ->
                    val newIds = eligible.map { it.id }.toSet()
                    val removedIds = eligibleIds - newIds
                    eligibleIds = newIds
                    hub?.stop()
                    hub = null
                    // Withdraw notifications of connections whose alerts were turned off or that were removed.
                    cancelNotificationsFor(removedIds)
                    if (eligible.isEmpty()) {
                        cancelAllNotifications()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        foregroundStarted = false
                        stopSelf()
                        return@collectLatest
                    }
                    val newHub = AlertHub(
                        connections = eligible,
                        pinProvider = { id -> graph.pinVault.get(id) },
                        scope = scope,
                        onOps = { op -> applyOp(op) },
                    )
                    hub = newHub
                    val statusJob = launch {
                        newHub.status.collect { status ->
                            AlertNotifications.updateForeground(this@AlertService, status.summary)
                        }
                    }
                    newHub.start()
                    try {
                        awaitCancellation()
                    } finally {
                        statusJob.cancel()
                        newHub.stop()
                        if (hub === newHub) hub = null
                    }
                }
        }
    }

    private fun applyOp(op: AlertOp) {
        when (op) {
            is AlertOp.Post -> {
                postedOwners[op.notification.notificationId] = op.notification.connectionId
                AlertNotifications.post(this, op.notification)
            }

            is AlertOp.Cancel -> {
                postedOwners.remove(op.notificationId)
                AlertNotifications.cancel(this, op.notificationId)
            }
        }
    }

    private fun cancelNotificationsFor(connectionIds: Set<String>) {
        if (connectionIds.isEmpty()) return
        val ids = postedOwners.entries.filter { it.value in connectionIds }.map { it.key }
        for (id in ids) {
            postedOwners.remove(id)
            AlertNotifications.cancel(this, id)
        }
    }

    private fun cancelAllNotifications() {
        val ids = postedOwners.keys.toList()
        postedOwners.clear()
        for (id in ids) AlertNotifications.cancel(this, id)
    }

    private fun signature(connections: List<SavedConnection>): String = connections.joinToString("|") {
        "${it.id}:${it.name}:${it.baseUrl}:${it.alertsEnabled}:${it.pinSaved}:${it.harness.orEmpty()}"
    }

    companion object {
        const val ACTION_START = "dev.agentlan.mobile.action.ALERT_START"
        const val ACTION_RESYNC = "dev.agentlan.mobile.action.ALERT_RESYNC"
    }
}

/** Starts/stops the alert service from foreground app code. */
object AlertServiceController {
    fun start(context: Context, resync: Boolean = false) {
        val app = context.applicationContext
        val intent = Intent(app, AlertService::class.java).apply {
            action = if (resync) AlertService.ACTION_RESYNC else AlertService.ACTION_START
        }
        runCatching { ContextCompat.startForegroundService(app, intent) }
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        runCatching { app.stopService(Intent(app, AlertService::class.java)) }
    }
}
