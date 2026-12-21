package dev.agentlan.mobile.alerts

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.proto.ActiveRunAlert
import dev.agentlan.mobile.proto.AlertsSnapshot
import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionEvent
import dev.agentlan.mobile.proto.PendingAlert
import dev.agentlan.mobile.proto.RunError
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.proto.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertSessionTest {

    private val connection = SavedConnection(
        id = "conn-1",
        name = "Desk DSH",
        host = "192.168.1.20",
        port = 3083,
        harness = "dsh",
        pinSaved = true,
    )

    private fun session(id: String = "s1", title: String = "Fix login") =
        SessionSummary(id = id, title = title, createdAt = 1, updatedAt = 2)

    private fun interaction(id: String, kind: String = "confirm", prompt: String = "Allow?") =
        Interaction(id = id, kind = kind, prompt = prompt, createdAt = 1, status = "pending")

    private fun pending(id: String, sessionId: String = "s1", title: String = "Fix login", prompt: String = "Allow?") =
        PendingAlert(session = session(sessionId, title), interaction = interaction(id, prompt = prompt))

    private fun snapshot(vararg pending: PendingAlert, activeRuns: List<ActiveRunAlert> = emptyList()) =
        AlertsSnapshot(watching = true, pending = pending.toList(), activeRuns = activeRuns)

    private fun posts(ops: List<AlertOp>): List<AlertNotification> = ops.filterIsInstance<AlertOp.Post>().map { it.notification }
    private fun cancels(ops: List<AlertOp>): List<Int> = ops.filterIsInstance<AlertOp.Cancel>().map { it.notificationId }

    private fun interactionKey(interactionId: String, sessionId: String = "s1") =
        AlertKeys.notificationId(AlertKeys.interaction("conn-1", sessionId, interactionId))

    private fun notificationKey(interactionId: String, sessionId: String = "s1") =
        AlertKeys.interaction("conn-1", sessionId, interactionId)

    @Test
    fun snapshotPostsEveryPendingInteractionAndTracksActiveRuns() {
        val session = AlertSession(connection)
        val ops = session.onSnapshot(
            snapshot(pending("i1"), pending("i2", prompt = "Second question"), activeRuns = listOf(ActiveRunAlert(session(), "r9", 5))),
        )
        val notifications = posts(ops)
        assertEquals(listOf("i1", "i2"), notifications.map { it.deepLink!!.interactionId })
        assertEquals(listOf(AlertChannel.APPROVALS, AlertChannel.APPROVALS), notifications.map { it.channel })
        assertEquals("conn-1", notifications[0].connectionId)
        assertEquals("Desk DSH", notifications[0].connectionName)
        assertEquals("Fix login", notifications[0].chatTitle)
        assertEquals("Second question", notifications[1].preview)
        assertTrue(cancels(ops).isEmpty())
        assertEquals(2, session.pendingCount)
        assertEquals(1, session.activeRunCount)
    }

    @Test
    fun repeatedSnapshotIsIdempotentAndPostsTheSameNotificationIds() {
        val session = AlertSession(connection)
        val first = session.onSnapshot(snapshot(pending("i1")))
        val second = session.onSnapshot(snapshot(pending("i1")))
        assertEquals(posts(first).single().notificationId, posts(second).single().notificationId)
        assertTrue(cancels(second).isEmpty())
        assertEquals(1, session.pendingCount)
    }

    @Test
    fun reconnectSnapshotResyncsPendingInteractionsAndCancelsStaleOnes() {
        val session = AlertSession(connection)
        val initial = session.onSnapshot(snapshot(pending("i1")))
        assertEquals(interactionKey("i1"), posts(initial).single().notificationId)

        // While offline, i1 was answered on the desktop and i2 appeared.
        val resynced = session.onSnapshot(snapshot(pending("i2"), pending("i3")))
        assertEquals(listOf(interactionKey("i1")), cancels(resynced))
        assertEquals(
            listOf(interactionKey("i2"), interactionKey("i3")),
            posts(resynced).map { it.notificationId },
        )
        assertEquals(2, session.pendingCount)

        val cleared = session.onSnapshot(snapshot())
        assertEquals(setOf(interactionKey("i2"), interactionKey("i3")), cancels(cleared).toSet())
        assertTrue(posts(cleared).isEmpty())
        assertEquals(0, session.pendingCount)
    }

    @Test
    fun liveRequestedAndResolvedEventsPostAndCancelTheSameNotification() {
        val session = AlertSession(connection)
        val requested = session.onInteractionRequested(
            InteractionEvent(
                sessionId = "s1",
                action = "requested",
                interaction = interaction("i7", kind = "text", prompt = "Which branch?"),
                session = session(title = "Deploy"),
            ),
        )
        val post = posts(requested).single()
        assertEquals(AlertChannel.APPROVALS, post.channel)
        assertEquals("Text requested", post.eventKind)
        assertEquals("Which branch?", post.preview)
        assertEquals("Deploy", post.chatTitle)
        assertEquals(ChatDeepLink("conn-1", "s1", "i7"), post.deepLink)
        assertEquals(1, session.pendingCount)

        // A duplicate requested event replaces in place (still one pending entry).
        session.onInteractionRequested(
            InteractionEvent("s1", "requested", interaction("i7", kind = "text", prompt = "Updated question"), session()),
        )
        assertEquals(1, session.pendingCount)

        val resolved = session.onInteractionResolved(
            InteractionEvent("s1", "resolved", interaction("i7", kind = "text"), session()),
        )
        assertEquals(listOf(post.notificationId), cancels(resolved))
        assertEquals(0, session.pendingCount)
    }

    @Test
    fun requestedEventWithoutSessionSummaryStillProducesAUsableNotification() {
        val session = AlertSession(connection)
        val ops = session.onInteractionRequested(
            InteractionEvent(sessionId = "s9", action = "requested", interaction = interaction("i1"), session = null),
        )
        val post = posts(ops).single()
        assertEquals("Untitled chat", post.chatTitle)
        assertEquals(ChatDeepLink("conn-1", "s9", "i1"), post.deepLink)
        assertEquals(1, session.pendingCount)
    }

    @Test
    fun resolvedEventForAnUnknownInteractionCancelsDefensivelyWithoutCrashing() {
        val session = AlertSession(connection)
        val ops = session.onInteractionResolved(
            InteractionEvent("s1", "resolved", interaction("ghost"), session()),
        )
        assertEquals(listOf(interactionKey("ghost")), cancels(ops))
        assertTrue(posts(ops).isEmpty())
        assertEquals(0, session.pendingCount)
    }

    @Test
    fun terminalRunEventsNotifyAndRemoveTheActiveRun() {
        val session = AlertSession(connection)
        session.onSnapshot(snapshot(activeRuns = listOf(ActiveRunAlert(session(), "r1", 5))))
        assertEquals(1, session.activeRunCount)

        val finished = session.onRunEvent(RunEvent("s1", "r1", "finished", session = session(title = "Deploy")))
        val post = posts(finished).single()
        assertEquals(AlertChannel.FINISHED, post.channel)
        assertEquals("Run finished", post.eventKind)
        assertEquals("Deploy", post.chatTitle)
        assertEquals(ChatDeepLink("conn-1", "s1"), post.deepLink)
        assertEquals(0, session.activeRunCount)

        val started = session.onRunEvent(RunEvent("s1", "r2", "started", startedAt = 1))
        assertTrue(started.isEmpty())

        val failed = session.onRunEvent(
            RunEvent("s1", "r2", "error", error = RunError("bad-request", "Provider failed."), session = session()),
        )
        assertEquals(AlertChannel.ERRORS, posts(failed).single().channel)
        assertEquals("Provider failed.", posts(failed).single().preview)
        assertEquals(0, session.activeRunCount)
    }

    @Test
    fun errorEventsNotifyThroughTheErrorsChannel() {
        val session = AlertSession(connection)
        val sessionError = session.onError(
            ErrorEvent("upload-failed", "Disk full.", "alerts", "s1", session = session(title = "Fix login")),
        )
        val post = posts(sessionError).single()
        assertEquals(AlertChannel.ERRORS, post.channel)
        assertEquals("Chat error", post.eventKind)
        assertEquals("Disk full.", post.preview)
        assertEquals("Fix login", post.chatTitle)

        val hostError = session.onError(ErrorEvent("busy", "Host overloaded.", "alerts"))
        assertEquals("Host error", posts(hostError).single().eventKind)
        assertNull(posts(hostError).single().deepLink)
    }

    @Test
    fun alertSessionNeverProducesAnythingButPostAndCancelOps() {
        val session = AlertSession(connection)
        val all = mutableListOf<AlertOp>()
        all += session.onSnapshot(snapshot(pending("i1")))
        all += session.onInteractionRequested(InteractionEvent("s1", "requested", interaction("i2"), session()))
        all += session.onInteractionResolved(InteractionEvent("s1", "resolved", interaction("i1"), session()))
        all += session.onRunEvent(RunEvent("s1", "r1", "finished", session = session()))
        all += session.onError(ErrorEvent("busy", "Host overloaded.", "alerts"))
        assertTrue(all.all { it is AlertOp.Post || it is AlertOp.Cancel })
        assertTrue(all.isNotEmpty())
    }

    @Test
    fun viewingAChatCancelsOnlyThatChatsPendingNotifications() {
        val views = AlertChatViewState()
        val session = AlertSession(connection, views)
        session.onSnapshot(
            snapshot(
                pending("i1", sessionId = "s1"),
                pending("i2", sessionId = "s2", title = "Other chat", prompt = "Second?"),
            ),
        )

        views.enterChat("conn-1", "s1")
        val ops = session.onChatViewed("s1")

        assertEquals(listOf(interactionKey("i1", "s1")), cancels(ops))
        assertTrue(posts(ops).isEmpty())
        assertTrue(views.isDismissed(notificationKey("i1", "s1")))
        assertTrue(views.isDismissed(notificationKey("i2", "s2")).not())
        assertEquals(2, session.pendingCount)
    }

    @Test
    fun aPendingInteractionDismissedByViewingIsNotRepostedByLaterSnapshots() {
        val views = AlertChatViewState()
        val session = AlertSession(connection, views)
        val initial = session.onSnapshot(
            snapshot(
                pending("i1", sessionId = "s1"),
                pending("i2", sessionId = "s2", title = "Other chat", prompt = "Second?"),
            ),
        )
        assertEquals(
            listOf(interactionKey("i1", "s1"), interactionKey("i2", "s2")),
            posts(initial).map { it.notificationId },
        )

        views.enterChat("conn-1", "s1")
        session.onChatViewed("s1")
        views.leaveChat("conn-1", "s1")

        // Reconnect resync still lists both pending interactions; only the chat
        // that was viewed stays silent (its stale notification is withdrawn).
        val resync = session.onSnapshot(
            snapshot(
                pending("i1", sessionId = "s1"),
                pending("i2", sessionId = "s2", title = "Other chat", prompt = "Second?"),
            ),
        )
        assertEquals(listOf(interactionKey("i1", "s1")), cancels(resync))
        assertEquals(listOf(interactionKey("i2", "s2")), posts(resync).map { it.notificationId })
    }

    @Test
    fun viewingAChatWhileItsInteractionIsPendingDismissesItWithoutAnyPost() {
        val views = AlertChatViewState()
        val session = AlertSession(connection, views)
        views.enterChat("conn-1", "s1")

        // A snapshot while the chat is on screen marks its pending interactions
        // seen without posting them, and other chats still post.
        val ops = session.onSnapshot(
            snapshot(
                pending("i1", sessionId = "s1"),
                pending("i2", sessionId = "s2", title = "Other chat", prompt = "Second?"),
            ),
        )
        assertEquals(listOf(interactionKey("i1", "s1")), cancels(ops))
        assertEquals(listOf(interactionKey("i2", "s2")), posts(ops).map { it.notificationId })
        assertTrue(views.isDismissed(notificationKey("i1", "s1")))

        // Leaving the chat does not bring the already-viewed interaction back;
        // the other chat's now-absent pending interaction is withdrawn as usual.
        views.leaveChat("conn-1", "s1")
        val resync = session.onSnapshot(snapshot(pending("i1", sessionId = "s1")))
        assertTrue(posts(resync).isEmpty())
        assertTrue(cancels(resync).contains(interactionKey("i1", "s1")))
        assertTrue(cancels(resync).contains(interactionKey("i2", "s2")))
    }

    @Test
    fun liveEventsForAViewedChatAreSuppressedAndNewInteractionsAfterLeavingNotify() {
        val views = AlertChatViewState()
        val session = AlertSession(connection, views)
        views.enterChat("conn-1", "s1")

        val whileViewed = session.onInteractionRequested(
            InteractionEvent("s1", "requested", interaction("i5", kind = "text", prompt = "Which branch?"), session(title = "Deploy")),
        )
        assertTrue(posts(whileViewed).isEmpty())
        assertEquals(listOf(interactionKey("i5", "s1")), cancels(whileViewed))
        assertTrue(views.isDismissed(notificationKey("i5", "s1")))

        // Terminal run events and chat errors of the viewed chat stay silent;
        // host-level errors still notify.
        assertTrue(session.onRunEvent(RunEvent("s1", "r1", "finished", session = session())).isEmpty())
        assertTrue(
            session.onError(ErrorEvent("upload-failed", "Disk full.", "alerts", "s1", session = session())).isEmpty(),
        )
        val hostError = session.onError(ErrorEvent("busy", "Host overloaded.", "alerts"))
        assertEquals("Host error", posts(hostError).single().eventKind)

        // Another chat is not affected by the viewed chat.
        val otherChat = session.onInteractionRequested(
            InteractionEvent("s2", "requested", interaction("i6", kind = "text", prompt = "Other?"), session("s2", "Other chat")),
        )
        assertEquals(
            listOf(AlertKeys.interaction("conn-1", "s2", "i6")),
            posts(otherChat).map { it.key },
        )

        views.leaveChat("conn-1", "s1")
        val afterLeaving = session.onInteractionRequested(
            InteractionEvent("s1", "requested", interaction("i7", kind = "text", prompt = "Next?"), session(title = "Deploy")),
        )
        assertEquals(listOf(notificationKey("i7", "s1")), posts(afterLeaving).map { it.key })
        // The interaction seen while viewing stays dismissed.
        assertTrue(views.isDismissed(notificationKey("i5", "s1")))
        assertTrue(views.isDismissed(notificationKey("i7", "s1")).not())
    }

    @Test
    fun resolvingADismissedInteractionForgetsItsDismissalSoALaterInteractionNotifies() {
        val views = AlertChatViewState()
        val session = AlertSession(connection, views)
        session.onSnapshot(snapshot(pending("i1", sessionId = "s1")))
        views.enterChat("conn-1", "s1")
        session.onChatViewed("s1")
        assertTrue(views.isDismissed(notificationKey("i1", "s1")))

        val resolved = session.onInteractionResolved(
            InteractionEvent("s1", "resolved", interaction("i1"), session()),
        )
        assertEquals(listOf(interactionKey("i1", "s1")), cancels(resolved))
        assertTrue(views.isDismissed(notificationKey("i1", "s1")).not())
        assertEquals(0, session.pendingCount)

        // If the host later reports the same interaction id again, it is a new
        // pending interaction and notifies normally once the chat is left.
        views.leaveChat("conn-1", "s1")
        val again = session.onSnapshot(snapshot(pending("i1", sessionId = "s1")))
        assertEquals(listOf(interactionKey("i1", "s1")), posts(again).map { it.notificationId })
    }

    @Test
    fun aResyncWithoutADismissedPendingInteractionForgetsTheDismissal() {
        val views = AlertChatViewState()
        val session = AlertSession(connection, views)
        session.onSnapshot(snapshot(pending("i1", sessionId = "s1")))
        views.enterChat("conn-1", "s1")
        session.onChatViewed("s1")
        views.leaveChat("conn-1", "s1")
        assertTrue(views.isDismissed(notificationKey("i1", "s1")))

        val cleared = session.onSnapshot(snapshot())
        assertTrue(posts(cleared).isEmpty())
        assertTrue(cancels(cleared).contains(interactionKey("i1", "s1")))
        assertTrue(views.isDismissed(notificationKey("i1", "s1")).not())

        // The same interaction pending again later is no longer a stale copy.
        val later = session.onSnapshot(snapshot(pending("i1", sessionId = "s1")))
        assertEquals(listOf(interactionKey("i1", "s1")), posts(later).map { it.notificationId })
    }

    @Test
    fun aNonAuthoritativeSnapshotDoesNotDropDismissedInteractions() {
        val views = AlertChatViewState()
        val session = AlertSession(connection, views)
        session.onSnapshot(snapshot(pending("i1", sessionId = "s1")))
        views.enterChat("conn-1", "s1")
        session.onChatViewed("s1")
        views.leaveChat("conn-1", "s1")

        // watching=false is not an authoritative pending list; the dismissal
        // must survive so a later real snapshot still suppresses the stale alert.
        session.onSnapshot(AlertsSnapshot(watching = false))
        assertTrue(views.isDismissed(notificationKey("i1", "s1")))

        val resync = session.onSnapshot(snapshot(pending("i1", sessionId = "s1")))
        assertTrue(posts(resync).isEmpty())
        assertTrue(cancels(resync).contains(interactionKey("i1", "s1")))
    }
}
