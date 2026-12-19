package dev.agentlan.mobile.net

import dev.agentlan.mobile.proto.ApiError
import dev.agentlan.mobile.proto.Attachment
import dev.agentlan.mobile.proto.HostInfo
import dev.agentlan.mobile.proto.Protocol
import dev.agentlan.mobile.proto.ProtocolJson
import dev.agentlan.mobile.proto.UploadLimits
import dev.agentlan.mobile.proto.UploadResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import okhttp3.ConnectionPool
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

@Serializable
internal data class LoginResponse(
    val ok: Boolean = false,
    val protocol: Int = 0,
    val harness: String = "",
    val name: String = "",
    val version: String = "",
    val expiresAt: Long? = null,
)

/**
 * The only code that performs AgentLAN HTTP requests: `GET /info`,
 * `POST /login`, `POST /logout` and authenticated multipart `POST /upload`.
 *
 * - Every method applies [LocalNetworkPolicy] before touching the network, so a
 *   public address is rejected before any request exists.
 * - The PIN is sent once in a JSON body on login and is never logged.
 * - The session cookie is returned to the caller and kept in memory only.
 * - Redirects are never followed: a host is exactly the address entered.
 */
class AgentLanHttp(
    private val client: OkHttpClient = defaultClient(),
) {
    private val uploadClient: OkHttpClient = client.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .build()

    data class InfoResult(val info: HostInfo? = null, val error: String? = null) {
        val ok: Boolean get() = info != null
    }

    data class LoginResult(
        val ok: Boolean = false,
        val cookie: String? = null,
        val cookieName: String = Protocol.COOKIE_NAME,
        val expiresAt: Long? = null,
        val rejected: Boolean = false,
        val remainingAttempts: Int? = null,
        val lockedSeconds: Long? = null,
        val error: String? = null,
    )

    data class UploadFile(val name: String, val mime: String, val bytes: ByteArray)

    data class UploadResult(
        val attachments: List<Attachment> = emptyList(),
        val unauthorized: Boolean = false,
        val notSupported: Boolean = false,
        val error: String? = null,
    ) {
        val ok: Boolean get() = error == null && !unauthorized && !notSupported
    }

    suspend fun info(baseUrl: String, path: String = Protocol.INFO_PATH): InfoResult =
        withContext(Dispatchers.IO) {
            val normalized = LocalNetworkPolicy.normalizeBaseUrl(baseUrl)
            val endpoint = normalized.endpoint
                ?: return@withContext InfoResult(error = normalized.error ?: "Use a private LAN address. Public and overlay addresses are not allowed.")
            val url = endpoint.baseUrl + LocalNetworkPolicy.normalizePath(path, Protocol.INFO_PATH)
            try {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .header("Accept", "application/json")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(request).execute().use { response ->
                    val body = readCapped(response.body, 64L * 1024)
                    if (response.code == 200) {
                        val info = runCatching {
                            ProtocolJson.decodeFromString(HostInfo.serializer(), body)
                        }.getOrNull()
                        if (info == null) {
                            InfoResult(error = "That address answered, but not like an AgentLAN host.")
                        } else {
                            InfoResult(info = info)
                        }
                    } else {
                        InfoResult(error = describeHttpFailure(response.code, parseApiError(body)))
                    }
                }
            } catch (error: IOException) {
                InfoResult(error = describeNetwork(error))
            }
        }

    suspend fun login(
        baseUrl: String,
        pin: String,
        cookieName: String = Protocol.COOKIE_NAME,
        path: String = Protocol.LOGIN_PATH,
    ): LoginResult = withContext(Dispatchers.IO) {
        val normalized = LocalNetworkPolicy.normalizeBaseUrl(baseUrl)
        val endpoint = normalized.endpoint
            ?: return@withContext LoginResult(error = normalized.error ?: "Use a private LAN address. Public and overlay addresses are not allowed.")
        val digits = PinRules.normalize(pin)
            ?: return@withContext LoginResult(rejected = true, error = "The PIN is six digits.")
        val name = if (cookieName.isValidCookieName()) cookieName else Protocol.COOKIE_NAME
        val url = endpoint.baseUrl + LocalNetworkPolicy.normalizePath(path, Protocol.LOGIN_PATH)
        try {
            // Six digits only: safe to place in a JSON string literal.
            val body = "{\"pin\":\"$digits\"}".toRequestBody(JSON_MEDIA)
            val request = Request.Builder()
                .url(url)
                .post(body)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .build()
            client.newCall(request).execute().use { response ->
                val text = readCapped(response.body, 8L * 1024)
                when (response.code) {
                    200 -> {
                        val parsed = runCatching {
                            ProtocolJson.decodeFromString(LoginResponse.serializer(), text)
                        }.getOrNull()
                        val cookie = CookieHeaders.find(response.headers.values("Set-Cookie"), name)
                        if (cookie == null) {
                            LoginResult(
                                error = "The host accepted the PIN but sent no session cookie.",
                            )
                        } else if (parsed != null && parsed.protocol != 0 && parsed.protocol != Protocol.VERSION) {
                            LoginResult(error = Protocol.protocolMismatchMessage(parsed.protocol))
                        } else {
                            LoginResult(
                                ok = true,
                                cookie = cookie,
                                cookieName = name,
                                expiresAt = parsed?.expiresAt,
                            )
                        }
                    }

                    400 -> LoginResult(
                        rejected = true,
                        error = parseApiError(text)?.message ?: "The host did not accept the login request.",
                    )

                    401 -> {
                        val api = parseApiError(text)
                        val remaining = api?.data?.get("remainingAttempts")?.let { element ->
                            runCatching {
                                (ProtocolJson.parseToJsonElement(element.toString()) as kotlinx.serialization.json.JsonPrimitive).content.toIntOrNull()
                            }.getOrNull()
                        }
                        val base = "That PIN was not accepted."
                        val suffix = when {
                            remaining == null -> ""
                            remaining <= 0 -> ""
                            remaining == 1 -> " 1 attempt left."
                            else -> " $remaining attempts left."
                        }
                        LoginResult(
                            rejected = true,
                            remainingAttempts = remaining,
                            error = base + suffix,
                        )
                    }

                    403 -> LoginResult(
                        rejected = true,
                        error = "The host refused this device. It accepts private LAN devices only.",
                    )

                    413 -> LoginResult(error = "The login request was too large.")
                    429 -> {
                        val api = parseApiError(text)
                        val header = CookieHeaders.retryAfterSeconds(response.header("Retry-After"))
                        val fromBody = api?.data?.get("retryAfterMs")?.let { element ->
                            runCatching {
                                (ProtocolJson.parseToJsonElement(element.toString()) as kotlinx.serialization.json.JsonPrimitive)
                                    .content.toLongOrNull()
                            }.getOrNull()
                        }?.let { (it + 999) / 1000 }
                        val seconds = (header ?: fromBody ?: 30L).coerceAtLeast(1L)
                        LoginResult(
                            lockedSeconds = seconds,
                            error = "Too many attempts. Try again in ${seconds}s.",
                        )
                    }

                    else -> LoginResult(error = "Unexpected response from the host (${response.code}).")
                }
            }
        } catch (error: IOException) {
            LoginResult(error = describeNetwork(error))
        }
    }

    suspend fun logout(
        baseUrl: String,
        cookie: String,
        cookieName: String = Protocol.COOKIE_NAME,
        path: String = Protocol.LOGOUT_PATH,
    ): Boolean = withContext(Dispatchers.IO) {
        val endpoint = LocalNetworkPolicy.normalizeBaseUrl(baseUrl).endpoint ?: return@withContext false
        val name = if (cookieName.isValidCookieName()) cookieName else Protocol.COOKIE_NAME
        val url = endpoint.baseUrl + LocalNetworkPolicy.normalizePath(path, Protocol.LOGOUT_PATH)
        try {
            val request = Request.Builder()
                .url(url)
                .post("{}".toRequestBody(JSON_MEDIA))
                .header("Accept", "application/json")
                .header("Cookie", "$name=$cookie")
                .build()
            client.newCall(request).execute().use { response -> response.code == 200 }
        } catch (_: IOException) {
            false
        }
    }

    /**
     * Authenticated multipart upload. The caller supplies the in-memory cookie;
     * a `401` is reported as [UploadResult.unauthorized] so the connection can
     * re-login with the sealed PIN and retry once.
     */
    suspend fun upload(
        baseUrl: String,
        cookie: String,
        cookieName: String,
        sessionId: String,
        files: List<UploadFile>,
        limits: UploadLimits = UploadLimits(),
        path: String = Protocol.UPLOAD_PATH,
        onProgress: (Float) -> Unit = {},
    ): UploadResult = withContext(Dispatchers.IO) {
        val normalized = LocalNetworkPolicy.normalizeBaseUrl(baseUrl)
        val endpoint = normalized.endpoint
            ?: return@withContext UploadResult(error = normalized.error ?: "Use a private LAN address. Public and overlay addresses are not allowed.")
        val session = sessionId.trim()
        if (session.isEmpty()) return@withContext UploadResult(error = "The chat is not ready for uploads yet.")
        if (files.isEmpty()) return@withContext UploadResult(error = "Choose at least one file.")
        if (files.size > limits.maxFiles) {
            return@withContext UploadResult(
                error = "At most ${limits.maxFiles} files can be attached at once.",
            )
        }
        for (file in files) {
            if (file.bytes.isEmpty()) {
                return@withContext UploadResult(error = "\"${displayName(file.name)}\" is empty.")
            }
            if (file.bytes.size.toLong() > limits.maxFileBytes) {
                val mb = (limits.maxFileBytes + 1024 * 1024 - 1) / (1024 * 1024)
                return@withContext UploadResult(
                    error = "\"${displayName(file.name)}\" is larger than the host's ${mb} MiB limit.",
                )
            }
        }
        val name = if (cookieName.isValidCookieName()) cookieName else Protocol.COOKIE_NAME
        val url = endpoint.baseUrl + LocalNetworkPolicy.normalizePath(path, Protocol.UPLOAD_PATH)
        val builder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("sessionId", session)
        val totalBytes = files.sumOf { it.bytes.size.toLong() }.coerceAtLeast(1L)
        var writtenBytes = 0L
        for (file in files) {
            val mediaType = runCatching { file.mime.toMediaTypeOrNull() }.getOrNull()
            val fileSize = file.bytes.size.toLong()
            val offset = writtenBytes
            val body = ProgressRequestBody(file.bytes, mediaType) { fraction ->
                val overall = ((offset + (fraction * fileSize).toLong()).toFloat() / totalBytes.toFloat())
                    .coerceIn(0f, 1f)
                runCatching { onProgress(overall) }
            }
            writtenBytes += fileSize
            builder.addFormDataPart(
                "file",
                sanitizeFilename(displayName(file.name)),
                body,
            )
        }
        try {
            val request = Request.Builder()
                .url(url)
                .post(builder.build())
                .header("Accept", "application/json")
                .header("Cookie", "$name=$cookie")
                .build()
            uploadClient.newCall(request).execute().use { response ->
                val text = readCapped(response.body, 1024L * 1024)
                when (response.code) {
                    200 -> {
                        val parsed = runCatching {
                            ProtocolJson.decodeFromString(UploadResponse.serializer(), text)
                        }.getOrNull()
                        if (parsed == null) {
                            UploadResult(error = "The host sent an unexpected upload reply.")
                        } else {
                            UploadResult(attachments = parsed.attachments)
                        }
                    }

                    401 -> UploadResult(unauthorized = true, error = "The host needs a fresh session.")
                    403 -> UploadResult(
                        notSupported = true,
                        error = parseApiError(text)?.message ?: "Not supported yet.",
                    )

                    else -> UploadResult(error = describeHttpFailure(response.code, parseApiError(text)))
                }
            }
        } catch (error: IOException) {
            UploadResult(error = describeNetwork(error))
        }
    }

    /** Wraps upload bytes so the composer can show real upload progress (0..1). */
    private class ProgressRequestBody(
        private val bytes: ByteArray,
        private val mediaType: MediaType?,
        private val onProgress: (Float) -> Unit,
    ) : RequestBody() {
        override fun contentType(): MediaType? = mediaType

        override fun contentLength(): Long = bytes.size.toLong()

        override fun writeTo(sink: BufferedSink) {
            val total = bytes.size.coerceAtLeast(1)
            var offset = 0
            val chunk = 8 * 1024
            while (offset < bytes.size) {
                val count = minOf(chunk, bytes.size - offset)
                sink.write(bytes, offset, count)
                offset += count
                onProgress(offset.toFloat() / total.toFloat())
            }
            if (bytes.isEmpty()) onProgress(1f)
        }
    }

    private fun parseApiError(body: String): ApiError? =
        runCatching { ProtocolJson.decodeFromString(ApiError.serializer(), body) }.getOrNull()

    private fun describeHttpFailure(code: Int, api: ApiError?): String {
        val fromHost = api?.message?.takeIf { it.isNotBlank() }
        return when (code) {
            401 -> fromHost ?: "The host did not accept the session. Enter the PIN again."
            403 -> fromHost ?: "The host refused this device. It accepts private LAN devices only."
            404 -> fromHost ?: "No AgentLAN host answered at that address."
            429 -> fromHost ?: "Too many requests to the host. Try again shortly."
            400 -> fromHost ?: "The host did not accept the request."
            413 -> fromHost ?: "The request is larger than the host allows."
            else -> fromHost ?: "Unexpected response from the host ($code)."
        }
    }

    private fun readCapped(body: ResponseBody?, limit: Long): String {
        if (body == null) return ""
        val source = body.source()
        val buffer = Buffer()
        while (buffer.size < limit) {
            val read = source.read(buffer, limit - buffer.size)
            if (read == -1L) break
        }
        return buffer.readUtf8()
    }

    companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .retryOnConnectionFailure(true)
            .build()

        fun describeNetwork(error: IOException): String = when (error) {
            is SocketTimeoutException -> "The host did not answer. Check the address and that both devices are on the same Wi-Fi."
            is ConnectException -> "The host refused the connection. Is the AgentLAN host running?"
            is UnknownHostException -> "The host name could not be resolved on this network."
            else -> error.message?.takeIf { it.isNotBlank() } ?: "The host could not be reached."
        }

        /** File names are display-only; hosts sanitize too, but never send paths or control characters. */
        fun sanitizeFilename(raw: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = base.filterNot { it.isISOControl() || it == '"' || it == '\r' || it == '\n' }
                .trim()
                .take(200)
            return cleaned.ifEmpty { "file" }
        }

        private fun displayName(raw: String): String {
            val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
                .filterNot { it.isISOControl() }
                .trim()
                .take(120)
            return cleaned.ifEmpty { "file" }
        }

        private fun String.isValidCookieName(): Boolean =
            isNotEmpty() && length <= 64 && all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
    }
}
