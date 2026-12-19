package dev.agentlan.mobile.net

import dev.agentlan.mobile.proto.UploadLimits
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentLanHttpTest {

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

    private fun enqueueJson(code: Int, body: String, headers: Map<String, String> = emptyMap()) {
        val response = MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "application/json; charset=utf-8")
            .setBody(body)
        headers.forEach { (key, value) -> response.addHeader(key, value) }
        server.enqueue(response)
    }

    private val infoJson = """
        {"protocol":1,"harness":"dsh","name":"Desk DSH","version":"0.1.0",
         "capabilities":{"rename":true,"pin":true,"archive":true,"deliveryTicks":false},
         "auth":{"cookie":"agentlan_session","pinLength":6},
         "endpoints":{"info":"/agentlan/v1/info","login":"/agentlan/v1/login","logout":"/agentlan/v1/logout","upload":"/agentlan/v1/upload","ws":"/agentlan/v1/ws"},
         "upload":{"maxFileBytes":26214400,"maxFiles":4}}
    """.trimIndent()

    @Test
    fun fetchesInfoWithoutAuthAndParsesIt() = runBlocking {
        enqueueJson(200, infoJson)
        val result = http.info(baseUrl())
        assertTrue(result.error, result.ok)
        val info = result.info!!
        assertEquals(1, info.protocol)
        assertEquals("dsh", info.harness)
        assertEquals("Desk DSH", info.name)
        assertTrue(info.capabilities.rename)
        assertFalse(info.capabilities.deliveryTicks)
        assertEquals(4, info.upload.maxFiles)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/agentlan/v1/info", request.path)
        assertEquals("application/json", request.getHeader("Accept"))
        assertNull("info is unauthenticated", request.getHeader("Cookie"))
    }

    @Test
    fun infoErrorsUseHostMessagesAndFriendlyFallbacks() = runBlocking {
        enqueueJson(404, """{"type":"error","code":"not-found","message":"No such host."}""")
        assertEquals("No such host.", http.info(baseUrl()).error)

        enqueueJson(403, """{"type":"error","code":"unauthorized","message":"LAN only."}""")
        assertEquals("LAN only.", http.info(baseUrl()).error)

        enqueueJson(500, "oops")
        assertTrue(http.info(baseUrl()).error!!.contains("500"))

        enqueueJson(200, "not json at all")
        assertTrue(http.info(baseUrl()).error!!.contains("not like an AgentLAN host"))
    }

    @Test
    fun publicAddressesAreRejectedBeforeAnyRequestExists() = runBlocking {
        val publicResult = http.info("http://8.8.8.8:3083")
        assertNull(publicResult.info)
        assertTrue(publicResult.error!!.contains("private LAN", ignoreCase = true))
        assertTrue(http.login("http://8.8.8.8:3083", "123456").error!!.contains("private LAN", ignoreCase = true))
        assertTrue(http.info("http://example.com:3083").error!!.contains("private LAN", ignoreCase = true))
        assertTrue(http.info("http://100.64.1.2:3083").error!!.contains("private LAN", ignoreCase = true))
        assertTrue(http.info("https://192.168.1.20:3083").error!!.contains("plain http", ignoreCase = true))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun loginSendsPinAsJsonStringAndKeepsLeadingZeros() = runBlocking {
        enqueueJson(
            200,
            """{"ok":true,"protocol":1,"harness":"dsh","name":"Desk DSH","version":"0.1.0","expiresAt":1800000000000}""",
            headers = mapOf("Set-Cookie" to "agentlan_session=tok_123; Path=/; HttpOnly; SameSite=Strict; Max-Age=2592000"),
        )
        val result = http.login(baseUrl(), "012345")
        assertTrue(result.error, result.ok)
        assertEquals("tok_123", result.cookie)
        assertEquals("agentlan_session", result.cookieName)
        assertEquals(1800000000000L, result.expiresAt)
        assertFalse(result.rejected)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/agentlan/v1/login", request.path)
        assertEquals("""{"pin":"012345"}""", request.body.readUtf8())
        assertNull("PIN must never be put in a URL", request.requestUrl?.query)
        assertNull("login sends no cookie", request.getHeader("Cookie"))
    }

    @Test
    fun loginReportsWrongPinWithRemainingAttempts() = runBlocking {
        enqueueJson(
            401,
            """{"type":"error","code":"unauthorized","message":"Wrong PIN.","data":{"remainingAttempts":3}}""",
        )
        val wrong = http.login(baseUrl(), "111111")
        assertFalse(wrong.ok)
        assertTrue(wrong.rejected)
        assertEquals(3, wrong.remainingAttempts)
        assertTrue(wrong.error!!.contains("not accepted"))
        assertTrue(wrong.error!!.contains("3 attempts left"))

        enqueueJson(
            401,
            """{"type":"error","code":"unauthorized","message":"Wrong PIN.","data":{"remainingAttempts":1}}""",
        )
        assertTrue(http.login(baseUrl(), "111111").error!!.contains("1 attempt left"))

        enqueueJson(401, """{"type":"error","code":"unauthorized","message":"Wrong PIN."}""")
        val noRemaining = http.login(baseUrl(), "111111")
        assertTrue(noRemaining.rejected)
        assertNull(noRemaining.remainingAttempts)
        assertEquals("That PIN was not accepted.", noRemaining.error)
    }

    @Test
    fun loginReportsRateLimitFromHeaderOrBody() = runBlocking {
        enqueueJson(
            429,
            """{"type":"error","code":"unauthorized","message":"Too many attempts.","data":{"remainingAttempts":0}}""",
            headers = mapOf("Retry-After" to "30"),
        )
        val locked = http.login(baseUrl(), "123456")
        assertFalse(locked.ok)
        assertEquals(30L, locked.lockedSeconds)
        assertTrue(locked.error!!.contains("30s"))

        enqueueJson(
            429,
            """{"type":"error","code":"unauthorized","message":"Too many attempts.","data":{"retryAfterMs":45000}}""",
        )
        val fromBody = http.login(baseUrl(), "123456")
        assertEquals(45L, fromBody.lockedSeconds)
        assertTrue(fromBody.error!!.contains("45s"))
    }

    @Test
    fun loginHandlesPeerGuardMissingCookieAndMalformedRequests() = runBlocking {
        enqueueJson(403, """{"type":"error","code":"unauthorized","message":"Not on the LAN."}""")
        val refused = http.login(baseUrl(), "123456")
        assertTrue(refused.rejected)
        assertTrue(refused.error!!.contains("private LAN", ignoreCase = true))

        enqueueJson(
            200,
            """{"ok":true,"protocol":1,"harness":"dsh","name":"Desk DSH","version":"0.1.0"}""",
        )
        val noCookie = http.login(baseUrl(), "123456")
        assertFalse(noCookie.ok)
        assertNull(noCookie.cookie)
        assertTrue(noCookie.error!!.contains("no session cookie"))

        enqueueJson(400, """{"type":"error","code":"bad-request","message":"Bad request body."}""")
        val bad = http.login(baseUrl(), "123456")
        assertTrue(bad.rejected)
        assertEquals("Bad request body.", bad.error)
    }

    @Test
    fun loginValidatesPinLocallyAndHonoursTheHostCookieName() = runBlocking {
        val invalid = http.login(baseUrl(), "12345")
        assertFalse(invalid.ok)
        assertTrue(invalid.rejected)
        assertEquals("The PIN is six digits.", invalid.error)
        assertEquals(0, server.requestCount)

        enqueueJson(
            200,
            """{"ok":true,"protocol":1}""",
            headers = mapOf("Set-Cookie" to "custom_session=xyz; Path=/; HttpOnly"),
        )
        val custom = http.login(baseUrl(), "123456", cookieName = "custom_session")
        assertTrue(custom.ok)
        assertEquals("xyz", custom.cookie)
        assertEquals("custom_session", custom.cookieName)
    }

    @Test
    fun uploadSendsAuthenticatedMultipartAndParsesAttachments() = runBlocking {
        enqueueJson(
            200,
            """{"attachments":[{"id":"up_1","name":"photo.jpg","mime":"image/jpeg","size":3,"kind":"image","sha256":"abc"},{"id":"up_2","name":"report.pdf","mime":"application/pdf","size":2,"kind":"file","workspacePath":".agentlan/uploads/s1/up_2-report.pdf"}]}""",
        )
        val result = http.upload(
            baseUrl = baseUrl(),
            cookie = "tok_123",
            cookieName = "agentlan_session",
            sessionId = "s1",
            files = listOf(
                AgentLanHttp.UploadFile("photo.jpg", "image/jpeg", byteArrayOf(1, 2, 3)),
                AgentLanHttp.UploadFile("report.pdf", "application/pdf", byteArrayOf(4, 5)),
            ),
        )
        assertTrue(result.error, result.ok)
        assertEquals(2, result.attachments.size)
        assertEquals("up_1", result.attachments[0].id)
        assertEquals("image", result.attachments[0].kind)
        assertEquals(".agentlan/uploads/s1/up_2-report.pdf", result.attachments[1].workspacePath)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/agentlan/v1/upload", request.path)
        assertEquals("agentlan_session=tok_123", request.getHeader("Cookie"))
        val contentType = request.getHeader("Content-Type")!!
        assertTrue(contentType.startsWith("multipart/form-data; boundary="))
        val body = request.body.readUtf8()
        assertTrue(body.contains("name=\"sessionId\""))
        assertTrue(body.contains("\r\n\r\ns1\r\n"))
        assertTrue(body.contains("name=\"file\"; filename=\"photo.jpg\""))
        assertTrue(body.contains("name=\"file\"; filename=\"report.pdf\""))
    }

    @Test
    fun uploadSanitizesFilenamesAndNeverSendsPaths() = runBlocking {
        enqueueJson(200, """{"attachments":[]}""")
        http.upload(
            baseUrl = baseUrl(),
            cookie = "tok",
            cookieName = "agentlan_session",
            sessionId = "s1",
            files = listOf(AgentLanHttp.UploadFile("../../secret/evil.txt", "text/plain", byteArrayOf(1))),
        )
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("filename=\"evil.txt\""))
        assertFalse(body.contains("secret/evil.txt"))
        assertFalse(body.contains(".."))
    }

    @Test
    fun uploadMapsUnauthorizedNotSupportedAndRateErrors() = runBlocking {
        enqueueJson(401, """{"type":"error","code":"unauthorized","message":"Missing session."}""")
        val unauthorized = http.upload(baseUrl(), "tok", "agentlan_session", "s1", listOf(file("a.txt")))
        assertTrue(unauthorized.unauthorized)
        assertFalse(unauthorized.ok)
        assertEquals("The host needs a fresh session.", unauthorized.error)

        enqueueJson(403, """{"type":"error","code":"not-supported","message":"Not supported yet: image attachments."}""")
        val unsupported = http.upload(baseUrl(), "tok", "agentlan_session", "s1", listOf(file("a.txt")))
        assertTrue(unsupported.notSupported)
        assertEquals("Not supported yet: image attachments.", unsupported.error)

        enqueueJson(413, """{"type":"error","code":"upload-failed","message":"File too large."}""")
        val tooBig = http.upload(baseUrl(), "tok", "agentlan_session", "s1", listOf(file("a.txt")))
        assertFalse(tooBig.ok)
        assertEquals("File too large.", tooBig.error)
    }

    @Test
    fun uploadEnforcesHostLimitsLocally() = runBlocking {
        val tiny = UploadLimits(maxFileBytes = 3, maxFiles = 1)
        val tooMany = http.upload(
            baseUrl(), "tok", "agentlan_session", "s1",
            listOf(file("a.txt"), file("b.txt")), limits = tiny,
        )
        assertTrue(tooMany.error!!.contains("At most 1 files"))
        val tooLarge = http.upload(
            baseUrl(), "tok", "agentlan_session", "s1",
            listOf(AgentLanHttp.UploadFile("big.txt", "text/plain", byteArrayOf(1, 2, 3, 4))), limits = tiny,
        )
        assertTrue(tooLarge.error!!.contains("larger than"))
        val empty = http.upload(
            baseUrl(), "tok", "agentlan_session", "s1",
            listOf(AgentLanHttp.UploadFile("empty.txt", "text/plain", ByteArray(0))), limits = tiny,
        )
        assertTrue(empty.error!!.contains("empty"))
        val none = http.upload(baseUrl(), "tok", "agentlan_session", "s1", emptyList(), limits = tiny)
        assertTrue(none.error!!.contains("at least one file"))
        val noSession = http.upload(baseUrl(), "tok", "agentlan_session", "   ", listOf(file("a.txt")), limits = tiny)
        assertTrue(noSession.error!!.contains("not ready"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun logoutSendsTheSessionCookie() = runBlocking {
        enqueueJson(200, """{"ok":true}""")
        assertTrue(http.logout(baseUrl(), "tok_123"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/agentlan/v1/logout", request.path)
        assertEquals("agentlan_session=tok_123", request.getHeader("Cookie"))

        enqueueJson(401, """{"type":"error","code":"unauthorized","message":"Missing."}""")
        assertFalse(http.logout(baseUrl(), "stale"))
    }

    @Test
    fun networkFailureGivesAReadableMessage() = runBlocking {
        val port = server.port
        server.shutdown()
        val result = AgentLanHttp().info("http://localhost:$port")
        assertNull(result.info)
        assertNotNull(result.error)
        assertTrue(
            result.error!!.contains("reached") || result.error!!.contains("refused"),
        )
    }

    private fun file(name: String): AgentLanHttp.UploadFile =
        AgentLanHttp.UploadFile(name, "text/plain", byteArrayOf(1, 2, 3))

    @Test
    fun uploadReportsProgressFromZeroToOneHundredPercent() = runBlocking {
        enqueueJson(200, """{"attachments":[]}""")
        val progress = mutableListOf<Float>()
        val bytes = ByteArray(20_000) { index -> (index % 251).toByte() }
        val result = http.upload(
            baseUrl = baseUrl(),
            cookie = "tok",
            cookieName = "agentlan_session",
            sessionId = "s1",
            files = listOf(AgentLanHttp.UploadFile("blob.bin", "application/octet-stream", bytes)),
            onProgress = { progress.add(it) },
        )
        assertTrue(result.error, result.ok)
        assertTrue("progress should be reported", progress.isNotEmpty())
        assertTrue(progress.all { it in 0f..1f })
        assertEquals(1f, progress.last())
        assertEquals("progress must not move backwards", progress.sorted(), progress)
    }
}
