package dev.agentlan.mobile.alerts

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.net.ReconnectBackoff
import dev.agentlan.mobile.proto.obj
import dev.agentlan.mobile.proto.str
import dev.agentlan.mobile.service.BackExitMark
import dev.agentlan.mobile.service.taskRemovalIsFullStop
import dev.agentlan.mobile.support.FakeHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * End-to-end JVM tests for the alert engine against fake LAN hosts: one
 * connection per eligible saved connection, alerts.watch subscription after
 * every (re)connect, snapshot resync of pending interactions, live event
 * routing, reconnect behavior and no chat commands (no auto-send).
 */
class AlertHubTest {

    private lateinit var scope: CoroutineScope
    private val hosts = mutableListOf<FakeHost>()
    private var hub: AlertHub? = null

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        hub?.stop()
        scope.cancel()
        hosts.forEach { it.shutdown() }
    }

    private fun host(name: String = "Desk Host", pin: String = "123456"): FakeHost {
        val created = FakeHost(displayName = name, expectedPin = pin).start()
        hosts.add(created)
        return created
    }

    private fun connection(
        id: String,
        host: FakeHost,
        name: String,
        alertsEnabled: Boolean = true,
        pinSaved: Boolean = true,
    ) = SavedConnection(
        id = id,
        name = name,
        host = "localhost",
        port = host.server.port,
        harness = "dsh",
        hostName = name,
        pinSaved = pinSaved,
        alertsEnabled = alertsEnabled,
        lastUsedAt = 1,
        createdAt = 1,
    )

    private fun alertResponder(host: FakeHost, snapshot: () -> String, watches: AtomicInteger) {
        host.commandResponder = { command, id, _ ->
            if (command == "alerts.watch") {
                watches.incrementAndGet()
                """{"type":"result","id":"$id","data":${snapshot()}}"""
            } else {
                null
            }
        }
    }

    private fun snapshot(pending: String = "", activeRuns: String = ""): String =
        """{"watching":true,"pending":[$pending],"activeRuns":[$activeRuns]}"""

    private fun pendingJson(
        interactionId: String = "i1",
        kind: String = "confirm",
        prompt: String = "Allow bash?",
        sessionId: String = "s1",
        title: String = "Fix login",
    ): String =
        """{"session":{"id":"$sessionId","title":"$title","createdAt":1,"updatedAt":2},"interaction":{"id":"$interactionId","kind":"$kind","prompt":"$prompt","createdAt":1,"status":"pending"}}"""

    private fun startHub(
        connections: List<SavedConnection>,
        ops: MutableList<AlertOp>,
        pinProvider: (String) -> String? = { "123456" },
    ): AlertHub {
        val created = AlertHub(
            connections = connections,
            pinProvider = pinProvider,
            scope = scope,
            backoff = ReconnectBackoff(listOf(50L, 50L, 100L)),
            onOps = { op -> ops.add(op) },
        )
        hub = created
        created.start()
        return created
    }

    private suspend fun awaitUntil(timeoutMs: Long = 8_000, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) delay(10)
        }
    }

    private fun List<AlertOp>.posts(): List<AlertNotification> =
        filterIsInstance<AlertOp.Post>().map { it.notification }

    private fun List<AlertOp>.cancels(): List<Int> =
        filterIsInstance<AlertOp.Cancel>().map { it.notificationId }

    @Test
    fun connectsOnlyToEligibleHostsAndSubscribesWithAlertsWatch() = runBlocking {
        val deskA = host("Desk A")
        val deskB = host("Desk B")
        val deskC = host("Desk C")
        val watches = AtomicInteger(0)
        alertResponder(deskA, { snapshot(pendingJson()) }, watches)

        val saved = listOf(
            connection("a", deskA, "Desk A"),
            connection("b", deskB, "Desk B", alertsEnabled = false),
            connection("c", deskC, "Desk C", pinSaved = false),
        )
        val eligible = AlertSettings.alertConnections(saved)
        assertEquals(listOf("a"), eligible.map { it.id })
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(eligible, ops)

        awaitUntil { ops.posts().isNotEmpty() && started.status.value.watching == 1 }
        val post = ops.posts().single()
        assertEquals(AlertChannel.APPROVALS, post.channel)
        assertEquals("Desk A", post.connectionName)
        assertEquals("Fix login", post.chatTitle)
        assertEquals("Approval needed", post.eventKind)
        assertEquals("Allow bash?", post.preview)
        assertEquals(ChatDeepLink("a", "s1", "i1"), post.deepLink)
        assertEquals("Desk A · Fix login", post.title)
        assertEquals("Approval needed: Allow bash?", post.body)

        // Disabled / PIN-less connections are never contacted.
        assertEquals(0, deskB.infoCount.get())
        assertEquals(0, deskC.infoCount.get())
        assertTrue(deskA.infoCount.get() >= 1)
        assertEquals(1, watches.get())

        // Only alerts.watch is ever sent: the alert service never prompts or answers.
        val commands = deskA.commandEnvelopes.mapNotNull { it.str("command") }
        assertTrue(commands.isNotEmpty())
        assertEquals(setOf("alerts.watch"), commands.toSet())
        val watch = deskA.commandEnvelopes.first { it.str("command") == "alerts.watch" }
        assertEquals("true", watch.obj("params")?.get("enabled")?.toString())

        val status = started.status.value
        assertEquals(1, status.total)
        assertEquals(1, status.online)
        assertEquals(1, status.watching)
        assertEquals("Watching 1 of 1 host", status.summary)
    }

    @Test
    fun relaysLiveInteractionRunAndErrorEvents() = runBlocking {
        val desk = host("Desk A")
        val watches = AtomicInteger(0)
        alertResponder(desk, { snapshot() }, watches)
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(listOf(connection("a", desk, "Desk A")), ops)
        awaitUntil { watches.get() >= 1 && started.status.value.watching == 1 }

        desk.push(
            """{"type":"interaction","sessionId":"s1","action":"requested","interaction":{"id":"i2","kind":"text","prompt":"Which branch?","createdAt":1,"status":"pending"},"session":{"id":"s1","title":"Deploy","createdAt":1,"updatedAt":2}}""",
        )
        awaitUntil { ops.posts().any { it.deepLink?.interactionId == "i2" } }
        val requested = ops.posts().first { it.deepLink?.interactionId == "i2" }
        assertEquals(AlertChannel.APPROVALS, requested.channel)
        assertEquals("Text requested", requested.eventKind)
        assertEquals("Which branch?", requested.preview)
        assertEquals("Deploy", requested.chatTitle)

        desk.push(
            """{"type":"interaction","sessionId":"s1","action":"resolved","interaction":{"id":"i2","kind":"text","status":"answered","resolution":{"status":"answered","answeredAt":4,"answeredBy":"desktop"}},"session":{"id":"s1","title":"Deploy","createdAt":1,"updatedAt":2}}""",
        )
        awaitUntil { ops.cancels().contains(requested.notificationId) }

        desk.push(
            """{"type":"run","sessionId":"s1","runId":"r1","status":"finished","endedAt":5,"session":{"id":"s1","title":"Deploy","preview":"All done","createdAt":1,"updatedAt":2}}""",
        )
        awaitUntil { ops.posts().any { it.eventKind == "Run finished" } }
        val finished = ops.posts().first { it.eventKind == "Run finished" }
        assertEquals(AlertChannel.FINISHED, finished.channel)
        assertEquals("Deploy", finished.chatTitle)
        assertEquals("All done", finished.preview)
        assertEquals(ChatDeepLink("a", "s1"), finished.deepLink)

        desk.push(
            """{"type":"run","sessionId":"s1","runId":"r2","status":"error","error":{"code":"bad-request","message":"Provider failed."},"session":{"id":"s1","title":"Deploy","createdAt":1,"updatedAt":2}}""",
        )
        awaitUntil { ops.posts().any { it.eventKind == "Run failed" } }
        val failed = ops.posts().first { it.eventKind == "Run failed" }
        assertEquals(AlertChannel.ERRORS, failed.channel)
        assertEquals("Provider failed.", failed.preview)

        desk.push("""{"type":"error","code":"busy","message":"Host overloaded.","scope":"alerts"}""")
        awaitUntil { ops.posts().any { it.eventKind == "Host error" } }
        val hostError = ops.posts().first { it.eventKind == "Host error" }
        assertEquals(AlertChannel.ERRORS, hostError.channel)
        assertEquals("Host overloaded.", hostError.preview)
        assertEquals("Host alerts", hostError.chatTitle)

        // The alert connection still never sends prompts/answers.
        val commands = desk.commandEnvelopes.mapNotNull { it.str("command") }.toSet()
        assertEquals(setOf("alerts.watch"), commands)
    }

    @Test
    fun reconnectResyncsPendingInteractionsFromTheNewSnapshot() = runBlocking {
        val desk = host("Desk A")
        val watches = AtomicInteger(0)
        val current = AtomicReference(snapshot(pendingJson(interactionId = "i1", prompt = "Allow bash?")))
        alertResponder(desk, { current.get() }, watches)
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(listOf(connection("a", desk, "Desk A")), ops)

        awaitUntil { ops.posts().any { it.deepLink?.interactionId == "i1" } && watches.get() >= 1 }
        val firstId = ops.posts().first { it.deepLink?.interactionId == "i1" }.notificationId
        assertEquals(1, started.status.value.watching)

        // While the service is away, i1 is answered on the desktop and i2 appears.
        current.set(snapshot(pendingJson(interactionId = "i2", kind = "text", prompt = "Which branch?")))
        desk.closeSocket(1001, "host restart")

        awaitUntil {
            watches.get() >= 2 &&
                ops.cancels().contains(firstId) &&
                ops.posts().any { it.deepLink?.interactionId == "i2" }
        }
        val second = ops.posts().first { it.deepLink?.interactionId == "i2" }
        assertEquals("Which branch?", second.preview)
        assertEquals("Text requested", second.eventKind)
        assertEquals("Desk A", second.connectionName)
        assertTrue(ops.cancels().contains(firstId))
        assertEquals(1, started.status.value.watching)
        assertEquals(1, started.status.value.online)
    }

    @Test
    fun restartResubscribesAndRepostsPendingInteractions() = runBlocking {
        val desk = host("Desk A")
        val watches = AtomicInteger(0)
        alertResponder(desk, { snapshot(pendingJson()) }, watches)
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(listOf(connection("a", desk, "Desk A")), ops)
        awaitUntil { ops.posts().isNotEmpty() && watches.get() >= 1 }

        started.restart()
        awaitUntil { watches.get() >= 2 && ops.posts().size >= 2 && started.status.value.watching == 1 }

        val posts = ops.posts().filter { it.deepLink?.interactionId == "i1" }
        assertEquals(2, posts.size)
        assertEquals(posts[0].notificationId, posts[1].notificationId)
        assertTrue(ops.cancels().isEmpty())
    }

    @Test
    fun unsupportedAlertsWatchLeavesTheHostOnlineButNotWatching() = runBlocking {
        val desk = host("Desk A")
        desk.commandResponder = { command, id, _ ->
            if (command == "alerts.watch") {
                """{"type":"error","id":"$id","code":"not-supported","message":"Not supported yet: alerts."}"""
            } else {
                null
            }
        }
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(listOf(connection("a", desk, "Desk A")), ops)
        awaitUntil {
            desk.commandEnvelopes.any { it.str("command") == "alerts.watch" } &&
                started.status.value.online == 1 &&
                started.status.value.watching == 0
        }
        delay(150)
        assertTrue(ops.isEmpty())
        assertEquals(1, started.status.value.total)
        assertEquals("Connected · subscribing…", started.status.value.summary)
    }

    @Test
    fun wrongPinNeverSubscribesAndNeverNotifies() = runBlocking {
        val desk = host("Desk Locked", pin = "999999")
        val watches = AtomicInteger(0)
        alertResponder(desk, { snapshot(pendingJson()) }, watches)
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(listOf(connection("a", desk, "Desk Locked")), ops, pinProvider = { "123456" })
        awaitUntil { desk.loginCount.get() >= 1 }
        delay(250)
        assertTrue(ops.isEmpty())
        assertEquals(0, watches.get())
        assertEquals(0, started.status.value.online)
        assertEquals(0, started.status.value.watching)
        assertEquals(1, started.status.value.total)
    }

    @Test
    fun stopEndsConnectionsAndResetsStatus() = runBlocking {
        val desk = host("Desk A")
        val watches = AtomicInteger(0)
        alertResponder(desk, { snapshot(pendingJson()) }, watches)
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(listOf(connection("a", desk, "Desk A")), ops)
        awaitUntil { started.status.value.watching == 1 && ops.posts().isNotEmpty() }

        started.stop()
        val status = started.status.value
        assertEquals(1, status.total)
        assertEquals(0, status.online)
        assertEquals(0, status.watching)
        assertFalse(status.running)
        assertEquals("Stopped", status.summary)
        val postsAfterStop = ops.posts().size
        val infoAfterStop = desk.infoCount.get()
        delay(250)
        assertEquals(postsAfterStop, ops.posts().size)
        assertEquals(infoAfterStop, desk.infoCount.get())
    }

    @Test
    fun aBackExitLeavesWatchersRunningWhileARecentsSwipeStopsThem() = runBlocking {
        val desk = host("Desk A")
        val watches = AtomicInteger(0)
        alertResponder(desk, { snapshot() }, watches)
        val ops = CopyOnWriteArrayList<AlertOp>()
        val started = startHub(listOf(connection("a", desk, "Desk A")), ops)
        awaitUntil { watches.get() >= 1 && started.status.value.watching == 1 }

        // Back finish: a fresh mark means the task removal is not a Recents
        // swipe, so the service keeps the hub and its watchers running.
        val backExit = BackExitMark(now = { 1_000L }, windowMs = 2_000L)
        backExit.markBackFinish()
        assertFalse(taskRemovalIsFullStop(backExit))
        assertEquals("Watching 1 of 1 host", started.status.value.summary)
        assertTrue(started.status.value.running)
        desk.push(
            """{"type":"run","sessionId":"s1","runId":"r1","status":"finished","endedAt":5,"session":{"id":"s1","title":"Deploy","preview":"All done","createdAt":1,"updatedAt":2}}""",
        )
        awaitUntil { ops.posts().any { it.eventKind == "Run finished" } }
        assertEquals(1, started.status.value.watching)
        assertTrue(ops.cancels().isEmpty())

        // Recents swipe (no Back mark): the full stop ends the watchers and reports stopped.
        assertTrue(taskRemovalIsFullStop(backExit))
        started.stop()
        assertFalse(started.status.value.running)
        assertEquals("Stopped", started.status.value.summary)
        val infoAfterStop = desk.infoCount.get()
        delay(250)
        assertEquals(infoAfterStop, desk.infoCount.get())
        assertEquals(0, started.status.value.watching)
    }

    @Test
    fun viewingAChatWithdrawsItsNotificationsAndResyncDoesNotRepostThem() = runBlocking {
        val deskA = host("Desk A")
        val deskB = host("Desk B")
        val watchesA = AtomicInteger(0)
        val watchesB = AtomicInteger(0)
        val pendingBoth = pendingJson(interactionId = "i1", sessionId = "s1", title = "Fix login") +
            "," +
            pendingJson(interactionId = "i2", sessionId = "s2", title = "Other chat")
        alertResponder(deskA, { snapshot(pendingBoth) }, watchesA)
        alertResponder(deskB, { snapshot(pendingJson(interactionId = "i9", sessionId = "s9", title = "Desk B chat")) }, watchesB)

        val views = AlertChatViewState()
        val ops = CopyOnWriteArrayList<AlertOp>()
        val created = AlertHub(
            connections = listOf(
                connection("a", deskA, "Desk A"),
                connection("b", deskB, "Desk B"),
            ),
            pinProvider = { "123456" },
            scope = scope,
            backoff = ReconnectBackoff(listOf(50L, 50L, 100L)),
            onOps = { op -> ops.add(op) },
            chatViews = views,
        )
        hub = created
        created.start()
        awaitUntil {
            created.status.value.watching == 2 &&
                ops.posts().any { it.deepLink == ChatDeepLink("a", "s1", "i1") } &&
                ops.posts().any { it.deepLink == ChatDeepLink("a", "s2", "i2") } &&
                ops.posts().any { it.deepLink == ChatDeepLink("b", "s9", "i9") }
        }
        val viewedId = ops.posts().first { it.deepLink == ChatDeepLink("a", "s1", "i1") }.notificationId
        val otherChatId = ops.posts().first { it.deepLink == ChatDeepLink("a", "s2", "i2") }.notificationId
        val otherHostId = ops.posts().first { it.deepLink == ChatDeepLink("b", "s9", "i9") }.notificationId

        views.enterChat("a", "s1")
        created.onChatViewed("a", "s1")
        assertEquals(listOf(viewedId), ops.cancels().distinct())
        assertFalse(ops.cancels().contains(otherChatId))
        assertFalse(ops.cancels().contains(otherHostId))
        assertTrue(views.isDismissed(AlertKeys.interaction("a", "s1", "i1")))
        assertFalse(views.isDismissed(AlertKeys.interaction("a", "s2", "i2")))
        assertFalse(views.isDismissed(AlertKeys.interaction("b", "s9", "i9")))

        // Leaving the chat and resubscribing (snapshot resync) must not bring the
        // viewed pending notification back; other chats and hosts still notify.
        views.leaveChat("a", "s1")
        val postsBeforeRestart = ops.posts().size
        created.restart()
        awaitUntil {
            watchesA.get() >= 2 &&
                watchesB.get() >= 2 &&
                created.status.value.watching == 2 &&
                ops.posts().size >= postsBeforeRestart + 2
        }
        val afterRestart = ops.posts().drop(postsBeforeRestart)
        assertFalse(afterRestart.any { it.deepLink == ChatDeepLink("a", "s1", "i1") })
        assertTrue(afterRestart.any { it.deepLink == ChatDeepLink("a", "s2", "i2") })
        assertTrue(afterRestart.any { it.deepLink == ChatDeepLink("b", "s9", "i9") })
        // The dismissed interaction is withdrawn again instead of reposted.
        assertTrue(ops.cancels().count { it == viewedId } >= 2)
        // Nothing from the other chats was ever withdrawn.
        assertFalse(ops.cancels().contains(otherChatId))
        assertFalse(ops.cancels().contains(otherHostId))
    }

    @Test
    fun stoppedHubReportsStoppedUntilItIsStartedAgain() = runBlocking {
        val desk = host("Desk A")
        val watches = AtomicInteger(0)
        alertResponder(desk, { snapshot(pendingJson()) }, watches)
        val ops = CopyOnWriteArrayList<AlertOp>()
        val created = AlertHub(
            connections = listOf(connection("a", desk, "Desk A")),
            pinProvider = { "123456" },
            scope = scope,
            backoff = ReconnectBackoff(listOf(50L, 50L, 100L)),
            onOps = { op -> ops.add(op) },
        )
        hub = created
        // A hub that was never started reports stopped instead of "Connecting…".
        assertFalse(created.status.value.running)
        assertEquals("Stopped", created.status.value.summary)

        created.start()
        awaitUntil { created.status.value.watching == 1 && ops.posts().isNotEmpty() }
        assertTrue(created.status.value.running)
        assertEquals("Watching 1 of 1 host", created.status.value.summary)

        created.stop()
        assertEquals("Stopped", created.status.value.summary)

        // Opening the app again restores the watchers and reposts the pending interaction.
        val postsBeforeReopen = ops.posts().size
        created.start()
        awaitUntil {
            watches.get() >= 2 &&
                created.status.value.watching == 1 &&
                created.status.value.running &&
                ops.posts().size > postsBeforeReopen
        }
        assertEquals("Watching 1 of 1 host", created.status.value.summary)
        assertEquals(
            ops.posts().first().notificationId,
            ops.posts().last().notificationId,
        )
    }
}
