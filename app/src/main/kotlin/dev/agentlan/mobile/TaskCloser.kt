package dev.agentlan.mobile

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.agentlan.mobile.service.BackExitMark
import dev.agentlan.mobile.service.taskRemovalIsFullStop
import java.lang.ref.WeakReference

/**
 * Remembers the current AgentLAN activity for two task-lifecycle decisions:
 *
 * - an explicit Stop AgentLAN, which may run in the alert service (notification
 *   action) or in the settings screen, closes the tracked task so nothing is
 *   left in Recents;
 * - a Back press that finishes the root screen is ordinary leaving, while a
 *   Recents swipe is a full stop. Android reports both as task removal, so the
 *   Back path sets a short-lived [BackExitMark] that
 *   [dev.agentlan.mobile.service.AlertService.onTaskRemoved] consumes to keep
 *   the alert service running. A Recents swipe has no mark.
 *
 * Only a weak reference to the activity is kept, so a destroyed activity is
 * never held alive.
 */
object TaskCloser {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var current: WeakReference<Activity>? = null
    private val backExit = BackExitMark(now = { SystemClock.elapsedRealtime() })

    /** Tracks a new activity and clears any stale Back mark from a previous task. */
    @Synchronized
    fun attach(activity: Activity) {
        current = WeakReference(activity)
        backExit.clear()
    }

    @Synchronized
    fun detach(activity: Activity) {
        if (current?.get() === activity) current = null
    }

    /** Marks that the activity is finishing because the user pressed Back. */
    fun markBackFinish() {
        backExit.markBackFinish()
    }

    /**
     * True when the task removal that just happened is a Recents swipe and must
     * run the complete stop. False when it is the result of a Back finish, which
     * leaves background work running.
     */
    fun shouldStopOnTaskRemoved(): Boolean = taskRemovalIsFullStop(backExit)

    /**
     * Finishes the tracked activity and removes its task from Recents. When
     * Android already reclaimed the activity instance while the task card
     * stayed in Recents, the task record is removed through [ActivityManager]
     * using [context] instead. Safe to call from any thread; a no-op when
     * there is neither a live activity nor a task.
     */
    fun finishTask(context: Context? = null) {
        val activity = synchronized(this) { current?.get() }
        val app = context?.applicationContext
        val finish = Runnable {
            if (activity != null) {
                runCatching { activity.finishAndRemoveTask() }
                return@Runnable
            }
            if (app != null) {
                runCatching {
                    val manager = app.getSystemService(ActivityManager::class.java) ?: return@runCatching
                    manager.appTasks.forEach { task -> task.finishAndRemoveTask() }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            finish.run()
        } else {
            mainHandler.post(finish)
        }
    }
}
