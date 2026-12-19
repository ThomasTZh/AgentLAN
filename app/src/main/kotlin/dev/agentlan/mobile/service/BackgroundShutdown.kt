package dev.agentlan.mobile.service

/** How the user asked AgentLAN to stop completely. */
enum class StopTrigger {
    /** The user swiped AgentLAN away from the Android Recents screen. */
    RECENTS_SWIPE,

    /** The user chose Stop AgentLAN in the app settings or on the alert notification. */
    STOP_ACTION,
}

/**
 * Android-facing side effects of a complete background stop. [AlertService]
 * supplies the real hooks; JVM tests supply recorders so the order and
 * completeness of the stop lifecycle are covered without a device.
 */
interface BackgroundStopHooks {
    /** Stops the alert engine: every `alerts.watch` watcher, reconnect and status job. */
    fun stopAlertWatchers()

    /** Withdraws every posted approval, question, finished-run and error notification. */
    fun cancelPendingAlerts()

    /** Removes the ongoing "AgentLAN alerts" notification and leaves the foreground. */
    fun removeForegroundNotification()

    /** Stops the in-app chat connection and resets its coroutine scope. */
    fun stopActiveConnection()

    /** Closes the activity task and removes it from Recents (explicit Stop only). */
    fun closeTask()

    /** Ends the foreground service instance. */
    fun stopService()
}

/** What a complete stop did; the basis for the stop tests and the completion report. */
data class StopReport(
    val trigger: StopTrigger,
    val stoppedAlertWatchers: Boolean = true,
    val cancelledPendingAlerts: Boolean = true,
    val removedForegroundNotification: Boolean = true,
    val stoppedActiveConnection: Boolean = true,
    val closedTask: Boolean,
    val stoppedService: Boolean = true,
) {
    /** User-facing summary of the stop; no secrets, endpoints or host data. */
    val summary: String
        get() = when (trigger) {
            StopTrigger.RECENTS_SWIPE ->
                "AgentLAN stopped from Recents: alerts, connections and pending notifications ended."

            StopTrigger.STOP_ACTION ->
                "AgentLAN stopped: alerts, connections and pending notifications ended; the app closed."
        }
}

/**
 * Short-lived mark recording that the root screen was finished by pressing
 * Back. Android reports a Back exit as task removal, exactly like a Recents
 * swipe, so [taskRemovalIsFullStop] consumes this mark to keep the alert
 * service, watchers, connections and ongoing notification running for Back; a
 * Recents swipe has no mark and stops everything.
 */
class BackExitMark(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val windowMs: Long = 2_000L,
) {
    private var markedAt: Long? = null

    /** Marks an exit through Back; called before the activity finishes. */
    @Synchronized
    fun markBackFinish() {
        markedAt = now()
    }

    /** Forgets a previous Back finish (a new activity/task started). */
    @Synchronized
    fun clear() {
        markedAt = null
    }

    /** Consumes the mark: true only when a Back finish just happened. */
    @Synchronized
    fun consumeBackFinish(): Boolean {
        val at = markedAt ?: return false
        markedAt = null
        return now() - at <= windowMs
    }
}

/**
 * Decides whether a task-removal callback is a complete stop. A Recents swipe
 * has no Back mark and returns true; a fresh Back mark is consumed and returns
 * false, because Back only leaves the app and background work keeps running.
 */
fun taskRemovalIsFullStop(backExit: BackExitMark): Boolean = !backExit.consumeBackFinish()

/**
 * The user-stopped mark shared by the app graph and the alert service. A
 * complete stop parks every background start (the in-app connection and the
 * alert service) until the app is opened again; opening the app clears the
 * mark so the saved settings are restored.
 */
class BackgroundStopState {
    @Volatile
    private var stopped = false

    val isStopped: Boolean get() = stopped

    /** Marks the complete stop; returns true when this call is the one that set the mark. */
    fun stop(): Boolean {
        if (stopped) return false
        stopped = true
        return true
    }

    /** Called when the app is opened; returns true when it was stopped before. */
    fun onAppOpened(): Boolean {
        val wasStopped = stopped
        stopped = false
        return wasStopped
    }
}

/**
 * The single complete background stop used by the Recents swipe
 * ([StopTrigger.RECENTS_SWIPE]) and the explicit Stop AgentLAN action
 * ([StopTrigger.STOP_ACTION]). The order matters:
 *
 * 1. alert watchers stop first so no event can post a notification while the
 *    stop is running;
 * 2. pending alert notifications and the foreground notification are removed;
 * 3. the in-app chat connection and its scope stop;
 * 4. an explicit stop closes the activity task; a Recents swipe has already
 *    removed it;
 * 5. the service ends itself.
 *
 * The stop runs at most once per lifecycle: a second trigger (the task-removal
 * callback that Android may deliver after `finishAndRemoveTask`) returns the
 * original report without repeating the side effects.
 */
class BackgroundShutdown(private val hooks: BackgroundStopHooks) {
    @Volatile
    private var lastReport: StopReport? = null

    val isStopped: Boolean get() = lastReport != null

    val report: StopReport? get() = lastReport

    @Synchronized
    fun stop(trigger: StopTrigger): StopReport {
        lastReport?.let { return it }
        hooks.stopAlertWatchers()
        hooks.cancelPendingAlerts()
        hooks.removeForegroundNotification()
        hooks.stopActiveConnection()
        if (trigger == StopTrigger.STOP_ACTION) hooks.closeTask()
        hooks.stopService()
        val report = StopReport(trigger = trigger, closedTask = trigger == StopTrigger.STOP_ACTION)
        lastReport = report
        return report
    }
}
