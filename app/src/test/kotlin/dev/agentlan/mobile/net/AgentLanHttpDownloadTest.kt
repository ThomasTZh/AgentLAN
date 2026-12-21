package dev.agentlan.mobile.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentLanHttpDownloadTest {

    private lateinit var server: MockWebServer
    private val http = AgentLanHttp()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun baseUrl(): String = "http://localhost:${server.port}"

    private class MemorySinkFactory(
        var failOpen: Boolean = false,
        var failWrite: Boolean = false,
        var failCommit: Boolean = false,
    ) : DownloadSinkFactory {
        val opened = mutableListOf<DownloadFileInfo>()
        val sinks = mutableListOf<MemorySink>()

        override fun open(info: DownloadFileInfo): DownloadSink {
            opened.add(info)
            if (failOpen) throw IOException("no space")
            return MemorySink(name = info.filename, failWrite = failWrite, failCommit = failCommit).also { sinks.add(it) }
        }
    }

    private class MemorySink(
        private val name: String,
        private val failWrite: Boolean,
        private val failCommit: Boolean,
    ) : DownloadSink {
        val bytes = ByteArrayOutputStream()
        var aborted = false
        var committed = false
        var firstWrite = CompletableDeferred<Unit>()

        override fun write(buffer: ByteArray, offset: Int, count: Int) {
            if (failWrite) throw IOException("disk full")
            bytes.write(buffer, offset, count)
            firstWrite.complete(Unit)
        }

        override fun commit(sizeBytes: Long): DownloadedFile {
            if (failCommit) throw IOException("commit failed")
            committed = true
            return DownloadedFile(displayName = name, sizeBytes = sizeBytes, location = "Downloads")
        }

        override fun abort() {
            aborted = true
        }
    }

    private fun enqueueDownload(
        bytes: ByteArray,
        filename: String = "résumé final.pdf",
        contentType: String = "application/octet-stream",
        contentLength: Long? = bytes.size.toLong(),
    ) {
        val response = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", contentType)
            .setHeader(
                "Content-Disposition",
                "attachment; filename=\"resume final.pdf\"; filename*=UTF-8''r%C3%A9sum%C3%A9%20final.pdf",
            )
            .setHeader("Cache-Control", "no-store")
            .setHeader("X-Content-Type-Options", "nosniff")
            .setBody(Buffer().write(bytes))
        if (contentLength != null) response.setHeader("Content-Length", contentLength.toString())
        server.enqueue(response)
        assertTrue(filename.isNotEmpty())
    }

    private fun errorResponse(code: Int, codeText: String, message: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json; charset=utf-8")
                .setBody("""{"type":"error","code":"$codeText","message":"$message"}"""),
        )
    }

    @Test
    fun streamsBytesIntoTheSinkWithCookieQueryProgressAndUnicodeFilename() = runBlocking {
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        enqueueDownload(bytes)
        val factory = MemorySinkFactory()
        val progress = mutableListOf<Pair<Long, Long?>>()

        val result = http.download(
            baseUrl = baseUrl(),
            cookie = "tok_123",
            cookieName = "agentlan_session",
            hostPath = "/home/user/My Report — final.pdf",
            suggestedName = "fallback.pdf",
            sinkFactory = factory,
            onProgress = { read, total -> progress.add(read to total) },
        )

        assertTrue(result.error, result.ok)
        assertEquals(1, factory.opened.size)
        val info = factory.opened.single()
        assertEquals("résumé final.pdf", info.filename)
        assertEquals("application/octet-stream", info.contentType)
        assertEquals(bytes.size.toLong(), info.contentLength)
        val sink = factory.sinks.single()
        assertTrue(sink.committed)
        assertFalse(sink.aborted)
        assertArrayEquals(bytes, sink.bytes.toByteArray())
        val saved = result.saved!!
        assertEquals("résumé final.pdf", saved.displayName)
        assertEquals(bytes.size.toLong(), saved.sizeBytes)
        assertEquals("Downloads", saved.location)

        // Progress starts at 0, grows in chunks, and reaches the exact total.
        assertEquals(0L, progress.first().first)
        assertEquals(bytes.size.toLong(), progress.last().first)
        assertTrue(progress.all { it.second == bytes.size.toLong() })
        assertTrue(progress.size >= 2)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("tok_123", request.getHeader("Cookie")?.substringAfter("agentlan_session="))
        assertEquals("/agentlan/v1/download", request.requestUrl?.encodedPath)
        assertEquals("/home/user/My Report — final.pdf", request.requestUrl?.queryParameter("path"))
        val encodedQuery = request.requestUrl?.encodedQuery.orEmpty()
        assertTrue("query must percent-encode the path: $encodedQuery", encodedQuery.contains("path="))
        assertFalse("credentials must never appear in the URL", encodedQuery.contains("tok_123"))
        assertNull("cookie must not be in the URL", request.requestUrl?.queryParameter("cookie"))
        assertEquals("no-store", request.getHeader("Cache-Control"))
    }

    @Test
    fun downloadErrorsMapToClearCodesAndNeverOpenTheSink() = runBlocking {
        val cases = listOf(
            Triple(401, "unauthorized", "The session expired."),
            Triple(403, "not-supported", "Downloads are disabled."),
            Triple(404, "not-found", "File not found."),
            Triple(400, "bad-request", "That path is a directory."),
            Triple(405, "bad-request", "Method not allowed."),
            Triple(429, "unauthorized", "Too many requests."),
            Triple(500, "bad-request", "Boom."),
        )
        for ((status, hostCode, message) in cases) {
            errorResponse(status, hostCode, message)
            val factory = MemorySinkFactory()
            val result = http.download(
                baseUrl = baseUrl(),
                cookie = "tok_123",
                cookieName = "agentlan_session",
                hostPath = "/home/user/report.pdf",
                suggestedName = "report.pdf",
                sinkFactory = factory,
            )
            assertFalse("HTTP $status must fail", result.ok)
            assertNull("HTTP $status must not open a sink", result.saved)
            assertEquals("HTTP $status:$hostCode", message, result.error)
            assertTrue("HTTP $status must not open a sink", factory.opened.isEmpty())
            when (status) {
                401 -> {
                    assertTrue(result.unauthorized)
                    assertEquals("unauthorized", result.errorCode)
                }
                403 -> {
                    assertTrue(result.notSupported)
                    assertEquals("not-supported", result.errorCode)
                }
                404 -> assertEquals("not-found", result.errorCode)
                400, 405 -> assertEquals("bad-request", result.errorCode)
                429 -> {
                    assertFalse(result.unauthorized)
                    assertEquals("unauthorized", result.errorCode)
                }
                500 -> assertEquals("download-failed", result.errorCode)
            }
        }
    }

    @Test
    fun sinkOpenWriteAndCommitFailuresAreLocalSaveErrorsAndAbortThePendingDestination() = runBlocking {
        enqueueDownload("some bytes".toByteArray())
        val openFailure = MemorySinkFactory(failOpen = true)
        val openResult = http.download(
            baseUrl = baseUrl(),
            cookie = "tok_123",
            cookieName = "agentlan_session",
            hostPath = "/home/user/a.txt",
            suggestedName = "a.txt",
            sinkFactory = openFailure,
        )
        assertFalse(openResult.ok)
        assertEquals("local", openResult.errorCode)
        assertEquals("The file could not be saved to Downloads.", openResult.error)
        assertTrue(openFailure.sinks.isEmpty())

        enqueueDownload("some bytes".toByteArray())
        val writeFailure = MemorySinkFactory(failWrite = true)
        val writeResult = http.download(
            baseUrl = baseUrl(),
            cookie = "tok_123",
            cookieName = "agentlan_session",
            hostPath = "/home/user/a.txt",
            suggestedName = "a.txt",
            sinkFactory = writeFailure,
        )
        assertFalse(writeResult.ok)
        assertEquals("local", writeResult.errorCode)
        assertTrue(writeFailure.sinks.single().aborted)
        assertFalse(writeFailure.sinks.single().committed)

        enqueueDownload("some bytes".toByteArray())
        val commitFailure = MemorySinkFactory(failCommit = true)
        val commitResult = http.download(
            baseUrl = baseUrl(),
            cookie = "tok_123",
            cookieName = "agentlan_session",
            hostPath = "/home/user/a.txt",
            suggestedName = "a.txt",
            sinkFactory = commitFailure,
        )
        assertFalse(commitResult.ok)
        assertEquals("local", commitResult.errorCode)
        assertTrue(commitFailure.sinks.single().aborted)
        assertFalse(commitFailure.sinks.single().committed)
    }

    @Test
    fun disruptedBodyAbortsTheOpenSinkAndReportsANetworkFailure() = runBlocking {
        val response = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/octet-stream")
            .setBody(Buffer().write(ByteArray(64 * 1024) { 3 }))
            .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        server.enqueue(response)
        val factory = MemorySinkFactory()
        val result = http.download(
            baseUrl = baseUrl(),
            cookie = "tok_123",
            cookieName = "agentlan_session",
            hostPath = "/home/user/partial.bin",
            suggestedName = "partial.bin",
            sinkFactory = factory,
        )
        assertFalse(result.ok)
        assertEquals("offline", result.errorCode)
        val sink = factory.sinks.single()
        assertTrue(sink.aborted)
        assertFalse(sink.committed)
    }

    @Test
    fun invalidPathsFailLocallyBeforeAnyRequest() = runBlocking {
        for (path in listOf("", "relative/file.txt", "file:///home/x", "/bad\u0000path")) {
            val factory = MemorySinkFactory()
            val result = http.download(
                baseUrl = baseUrl(),
                cookie = "tok_123",
                cookieName = "agentlan_session",
                hostPath = path,
                suggestedName = "file.txt",
                sinkFactory = factory,
            )
            assertFalse(result.ok)
            assertEquals("bad-request", result.errorCode)
            assertTrue(factory.opened.isEmpty())
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun cancellingADownloadAbortsTheCallAndThePendingSink() = runBlocking {
        val body = ByteArray(256 * 1024) { 7 }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setHeader("Content-Length", body.size.toString())
                .setBody(Buffer().write(body))
                .throttleBody(512, 20, TimeUnit.MILLISECONDS),
        )
        val factory = MemorySinkFactory()
        val started = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            val result = http.download(
                baseUrl = baseUrl(),
                cookie = "tok_123",
                cookieName = "agentlan_session",
                hostPath = "/home/user/slow.bin",
                suggestedName = "slow.bin",
                sinkFactory = factory,
                onProgress = { read, _ -> if (read > 0) started.complete(Unit) },
            )
            // A cancelled download must not report a saved file.
            assertFalse(result.ok)
        }
        withTimeout(8_000) { started.await() }
        job.cancelAndJoin()
        withTimeout(8_000) {
            while (factory.sinks.isEmpty() || !factory.sinks.single().aborted) {
                kotlinx.coroutines.delay(20)
            }
        }
        val sink = factory.sinks.single()
        assertTrue(sink.aborted)
        assertFalse(sink.committed)
    }
}
