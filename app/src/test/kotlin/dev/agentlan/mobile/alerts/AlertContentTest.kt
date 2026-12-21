package dev.agentlan.mobile.alerts

import dev.agentlan.mobile.data.SavedConnection
import dev.agentlan.mobile.proto.ErrorEvent
import dev.agentlan.mobile.proto.Interaction
import dev.agentlan.mobile.proto.InteractionOption
import dev.agentlan.mobile.proto.InteractionQuestion
import dev.agentlan.mobile.proto.PendingAlert
import dev.agentlan.mobile.proto.RunError
import dev.agentlan.mobile.proto.RunEvent
import dev.agentlan.mobile.proto.SessionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertContentTest {

    private val connection = SavedConnection(
        id = "conn-1",
        name = "Desk DSH",
        host = "192.168.1.20",
        port = 3083,
        harness = "dsh",
        hostName = "Desk DSH",
        pinSaved = true,
    )

    private fun session(
        id: String = "s1",
        title: String = "Fix login",
        preview: String? = "Last assistant text",
    ) = SessionSummary(id = id, title = title, workspaceName = "site", createdAt = 1, updatedAt = 2, preview = preview)

    private fun interaction(
        id: String = "i1",
        kind: String = "confirm",
        title: String? = "Run command",
        prompt: String? = "Allow bash to run the tests?",
        options: List<InteractionOption>? = null,
        questions: List<InteractionQuestion>? = null,
    ) = Interaction(
        id = id,
        kind = kind,
        title = title,
        prompt = prompt,
        options = options,
        questions = questions,
        createdAt = 1,
        status = "pending",
    )

    @Test
    fun approvalNotificationCarriesConnectionTitleKindAndShortPrompt() {
        val notification = AlertContent.interactionNotification(
            connection,
            PendingAlert(session = session(), interaction = interaction()),
        )
        assertEquals("conn-1", notification.connectionId)
        assertEquals(AlertChannel.APPROVALS, notification.channel)
        assertEquals("conn-1", notification.connectionId)
        assertEquals("Desk DSH", notification.connectionName)
        assertEquals("Fix login", notification.chatTitle)
        assertEquals("Approval needed", notification.eventKind)
        assertEquals("Allow bash to run the tests?", notification.preview)
        assertEquals("Desk DSH · Fix login", notification.title)
        assertEquals("Approval needed: Allow bash to run the tests?", notification.body)
        assertEquals(ChatDeepLink("conn-1", "s1", "i1"), notification.deepLink)
        assertEquals(AlertKeys.interaction("conn-1", "s1", "i1"), notification.key)
        assertEquals(AlertKeys.notificationId(notification.key), notification.notificationId)
        assertTrue(notification.notificationId >= 2000)
    }

    @Test
    fun interactionKindLabelsCoverEveryKind() {
        assertEquals("Approval needed", AlertContent.interactionKindLabel(interaction(kind = "confirm")))
        assertEquals("Choice requested", AlertContent.interactionKindLabel(interaction(kind = "choice")))
        assertEquals("Text requested", AlertContent.interactionKindLabel(interaction(kind = "text")))
        assertEquals("Editor requested", AlertContent.interactionKindLabel(interaction(kind = "editor")))
        assertEquals("Questions waiting", AlertContent.interactionKindLabel(interaction(kind = "questions")))
        assertEquals("Request waiting", AlertContent.interactionKindLabel(interaction(kind = "future")))
    }

    @Test
    fun questionPreviewFallsBackToTheFirstQuestionOptionOrGenericText() {
        val fromQuestion = AlertContent.interactionNotification(
            connection,
            PendingAlert(
                session = session(title = ""),
                interaction = interaction(
                    kind = "questions",
                    title = null,
                    prompt = null,
                    questions = listOf(
                        InteractionQuestion(id = "q1", prompt = "Which branch should I use?", kind = "choice"),
                        InteractionQuestion(id = "q2", prompt = "Anything else?", kind = "text"),
                    ),
                ),
            ),
        )
        assertEquals("Questions waiting", fromQuestion.eventKind)
        assertEquals("Which branch should I use?", fromQuestion.preview)
        assertEquals("Untitled chat", fromQuestion.chatTitle)

        val fromOption = AlertContent.interactionNotification(
            connection,
            PendingAlert(
                session = session(),
                interaction = interaction(
                    kind = "choice",
                    title = null,
                    prompt = null,
                    questions = null,
                    options = listOf(InteractionOption("a", "Use main")),
                ),
            ),
        )
        assertEquals("Use main", fromOption.preview)

        val fallback = AlertContent.interactionNotification(
            connection,
            PendingAlert(
                session = session(),
                interaction = interaction(kind = "text", title = null, prompt = "  ", options = null, questions = null),
            ),
        )
        assertEquals("Open AgentLAN to respond.", fallback.preview)
    }

    @Test
    fun previewCollapsesWhitespaceRemovesControlsAndTruncatesHard() {
        assertEquals("hello world", AlertContent.preview("  hello\n\n world\t"))
        assertEquals("ab cd", AlertContent.preview("ab\u0000cd"))
        assertEquals("", AlertContent.preview(null))
        assertEquals("", AlertContent.preview("   "))

        val long = "x".repeat(500)
        val truncated = AlertContent.preview(long)
        assertEquals(AlertContent.MAX_PREVIEW, truncated.length)
        assertTrue(truncated.endsWith("…"))
        assertEquals(1, truncated.count { it == '…' })

        val short = AlertContent.preview("A".repeat(20))
        assertEquals(20, short.length)
        assertFalse(short.contains("\n"))
    }

    @Test
    fun approvalPreviewNeverIncludesTheSessionPreviewOrLongPrompt() {
        val hugeSessionPreview = "FULL_TRANSCRIPT_MARKER " + "t".repeat(2000)
        val longPrompt = "Please approve this " + "very long command ".repeat(40) + " END_MARKER"
        val notification = AlertContent.interactionNotification(
            connection,
            PendingAlert(
                session = session(preview = hugeSessionPreview),
                interaction = interaction(prompt = longPrompt),
            ),
        )
        assertFalse(notification.body.contains("FULL_TRANSCRIPT_MARKER"))
        assertFalse(notification.body.contains("END_MARKER"))
        assertTrue(notification.preview.length <= AlertContent.MAX_PREVIEW)
        assertTrue(notification.body.length < 200)
        assertFalse(notification.body.contains("\n"))
        assertEquals("Please approve this", notification.preview.take(19))
    }

    @Test
    fun finishedAndStoppedRunsGoToTheFinishedChannel() {
        val finished = AlertContent.runNotification(
            connection,
            RunEvent(
                sessionId = "s1",
                runId = "r1",
                status = "finished",
                endedAt = 5,
                session = session(title = "Deploy", preview = "Deployment finished cleanly."),
            ),
        )!!
        assertEquals(AlertChannel.FINISHED, finished.channel)
        assertEquals("Run finished", finished.eventKind)
        assertEquals("Deploy", finished.chatTitle)
        assertEquals("Deployment finished cleanly.", finished.preview)
        assertEquals("Desk DSH · Deploy", finished.title)
        assertEquals("Run finished: Deployment finished cleanly.", finished.body)
        assertEquals(ChatDeepLink("conn-1", "s1"), finished.deepLink)
        assertEquals(AlertKeys.run("conn-1", "s1", "r1", "finished"), finished.key)

        val stopped = AlertContent.runNotification(
            connection,
            RunEvent(sessionId = "s1", runId = "r2", status = "stopped", session = session(title = "Deploy", preview = "")),
        )!!
        assertEquals(AlertChannel.FINISHED, stopped.channel)
        assertEquals("Run stopped", stopped.eventKind)
        assertEquals("The run was stopped.", stopped.preview)

        val stoppedWithPreview = AlertContent.runNotification(
            connection,
            RunEvent(sessionId = "s1", runId = "r3", status = "stopped", session = session(preview = "Stopped at step 2")),
        )!!
        assertEquals("Stopped at step 2", stoppedWithPreview.preview)
        assertNull(stoppedWithPreview.deepLink!!.interactionId)
    }

    @Test
    fun runErrorsGoToTheErrorsChannelAndNonTerminalRunsNotifyNothing() {
        val failed = AlertContent.runNotification(
            connection,
            RunEvent(
                sessionId = "s1",
                runId = "r4",
                status = "error",
                error = RunError("bad-request", "Provider failed with a long stack " + "z".repeat(300)),
                session = session(title = "Fix login"),
            ),
        )!!
        assertEquals(AlertChannel.ERRORS, failed.channel)
        assertEquals("Run failed", failed.eventKind)
        assertTrue(failed.preview.startsWith("Provider failed"))
        assertTrue(failed.preview.length <= AlertContent.MAX_PREVIEW)
        assertTrue(failed.preview.endsWith("…"))

        assertNull(AlertContent.runNotification(connection, RunEvent("s1", "r5", "started")))
        assertNull(AlertContent.runNotification(connection, RunEvent("s1", "r6", "unknown")))
    }

    @Test
    fun runWithoutSessionSummaryUsesSafeFallbacks() {
        val finished = AlertContent.runNotification(connection, RunEvent("s1", "r1", "finished"))!!
        assertEquals("Untitled chat", finished.chatTitle)
        assertEquals("The run finished.", finished.preview)
        assertEquals(ChatDeepLink("conn-1", "s1"), finished.deepLink)

        val failed = AlertContent.runNotification(connection, RunEvent("s1", "r2", "error"))!!
        assertEquals("The run failed.", failed.preview)
    }

    @Test
    fun chatErrorsDeepLinkToTheChatAndHostErrorsDoNot() {
        val chatError = AlertContent.errorNotification(
            connection,
            ErrorEvent(
                code = "upload-failed",
                message = "Disk full\nwhile saving",
                scope = "alerts",
                sessionId = "s1",
                session = session(title = "Fix login"),
            ),
        )
        assertEquals(AlertChannel.ERRORS, chatError.channel)
        assertEquals("Chat error", chatError.eventKind)
        assertEquals("Fix login", chatError.chatTitle)
        assertEquals("Disk full while saving", chatError.preview)
        assertEquals(ChatDeepLink("conn-1", "s1"), chatError.deepLink)
        assertEquals("Desk DSH · Fix login", chatError.title)
        assertEquals("Chat error: Disk full while saving", chatError.body)

        val hostError = AlertContent.errorNotification(
            connection,
            ErrorEvent(code = "busy", message = "Host overloaded.", scope = "alerts"),
        )
        assertEquals("Host error", hostError.eventKind)
        assertEquals("Host alerts", hostError.chatTitle)
        assertNull(hostError.deepLink)
        assertEquals("Desk DSH · Host alerts", hostError.title)

        val blank = AlertContent.errorNotification(connection, ErrorEvent(code = "busy", message = "  "))
        assertEquals("The host reported an error.", blank.preview)
    }

    @Test
    fun keysAndNotificationIdsAreStableAndDistinct() {
        val a = AlertContent.interactionNotification(connection, PendingAlert(session(), interaction(id = "i1")))
        val aAgain = AlertContent.interactionNotification(connection, PendingAlert(session(), interaction(id = "i1")))
        val b = AlertContent.interactionNotification(connection, PendingAlert(session(), interaction(id = "i2")))
        assertEquals(a.key, aAgain.key)
        assertEquals(a.notificationId, aAgain.notificationId)
        assertNotEquals(a.notificationId, b.notificationId)

        val runA = AlertContent.runNotification(connection, RunEvent("s1", "r1", "finished", session = session()))!!
        val runB = AlertContent.runNotification(connection, RunEvent("s1", "r1", "error", session = session()))!!
        assertNotEquals(runA.key, runB.key)
        assertNotEquals(runA.notificationId, runB.notificationId)

        val errorA = AlertContent.errorNotification(connection, ErrorEvent("busy", "Host overloaded.", "alerts"))
        val errorB = AlertContent.errorNotification(connection, ErrorEvent("busy", "Disk full.", "alerts"))
        assertNotEquals(errorA.key, errorB.key)

        // Ids stay above the foreground-service id and inside a safe positive range.
        for (notification in listOf(a, b, runA, runB, errorA, errorB)) {
            assertTrue(notification.notificationId >= 2000)
            assertTrue(notification.notificationId <= 2_000_000)
        }
    }

    @Test
    fun sessionIdIsDerivedFromTheChatDeepLinkAndHostErrorsHaveNone() {
        val approval = AlertContent.interactionNotification(connection, PendingAlert(session(), interaction()))
        assertEquals("s1", approval.sessionId)
        assertTrue(approval.isInteraction)

        val finished = AlertContent.runNotification(connection, RunEvent("s1", "r1", "finished", session = session()))!!
        assertEquals("s1", finished.sessionId)
        assertFalse(finished.isInteraction)

        val chatError = AlertContent.errorNotification(
            connection,
            ErrorEvent("upload-failed", "Disk full.", "alerts", "s2", session = session("s2")),
        )
        assertEquals("s2", chatError.sessionId)
        assertFalse(chatError.isInteraction)

        val hostError = AlertContent.errorNotification(
            connection,
            ErrorEvent("busy", "Host overloaded.", "alerts"),
        )
        assertNull(hostError.sessionId)
        assertFalse(hostError.isInteraction)
    }

    @Test
    fun interactionKeyPrefixMatchesOnlyItsOwnConnectionAndNeverRunOrErrorKeys() {
        val key = AlertKeys.interaction("conn-1", "s:1", "i:1")
        assertEquals("interaction:conn-1:s:1:i:1", key)
        assertTrue(AlertKeys.isInteractionKey(key))
        assertTrue(key.startsWith(AlertKeys.interactionPrefix("conn-1")))
        assertFalse(key.startsWith(AlertKeys.interactionPrefix("conn-10")))
        assertFalse(key.startsWith(AlertKeys.interactionPrefix("conn-")))

        val runKey = AlertKeys.run("conn-1", "s1", "r1", "finished")
        assertFalse(AlertKeys.isInteractionKey(runKey))
        assertFalse(runKey.startsWith(AlertKeys.interactionPrefix("conn-1")))

        val errorKey = AlertKeys.error("conn-1", "s1", "busy", "Host overloaded.")
        assertFalse(AlertKeys.isInteractionKey(errorKey))
        assertFalse(errorKey.startsWith(AlertKeys.interactionPrefix("conn-1")))
    }

    @Test
    fun notificationTextCarriesNoSecretsOrLongTranscriptContent() {
        val pin = "123456"
        val cookie = "tok_secret_cookie_value"
        val huge = "line " + "transcript ".repeat(300) + "$cookie $pin"
        val run = AlertContent.runNotification(
            connection,
            RunEvent(sessionId = "s1", runId = "r1", status = "finished", session = session(title = "Fix login", preview = huge)),
        )!!
        assertFalse(run.title.contains(pin))
        assertFalse(run.body.contains(pin))
        assertFalse(run.body.contains(cookie))
        assertFalse(run.body.contains("transcript transcript transcript transcript transcript transcript transcript transcript transcript transcript transcript transcript"))
        assertTrue(run.preview.length <= AlertContent.MAX_PREVIEW)
        assertTrue(run.body.length < 200)

        val error = AlertContent.errorNotification(
            connection,
            ErrorEvent("upload-failed", "Could not save $pin $cookie " + "x".repeat(500), "alerts"),
        )
        assertTrue(error.preview.length <= AlertContent.MAX_PREVIEW)
        assertTrue(error.body.length < 200)
    }
}
