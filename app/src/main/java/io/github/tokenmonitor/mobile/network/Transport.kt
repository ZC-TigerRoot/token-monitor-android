package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.Service
import io.github.tokenmonitor.mobile.model.Source
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Only these fixed messages are safe to show or cache. Never surface a URL, response or raw exception. */
class Problem(val description: String, val status: Int = 0) : IOException(description)

fun Throwable.explain(): String = when (this) {
    is Problem -> description
    is SSLException -> "无法验证 HTTPS 证书，请检查证书与手机时间"
    is InterruptedIOException -> "请求超时，请稍后重试"
    is UnknownHostException -> "无法解析域名，请检查网络和地址"
    is ConnectException -> "无法连接，请检查地址、端口和网络"
    is SerializationException -> "无法解析返回数据，请核对接口地址或版本"
    is IOException -> "连接中断，请检查网络后重试"
    else -> "读取失败，请检查配置和接口格式"
}

private fun privateAddress(host: String): Boolean {
    if (host == "::1" || Regex("^f[cd][0-9a-f]{2}:").containsMatchIn(host)) return true
    val parts = host.split('.').map { part ->
        if (!part.matches(Regex("0|[1-9][0-9]{0,2}"))) return false
        part.toInt().takeIf { it < 256 } ?: return false
    }
    if (parts.size != 4) return false
    return when (parts[0]) {
        10, 127 -> true
        172 -> parts[1] in 16..31
        192 -> parts[1] == 168
        100 -> parts[1] in 64..127
        else -> false
    }
}

private fun validateEndpoint(raw: String, allowPrivateHttp: Boolean): String {
    if (raw.any { it <= ' ' || it == '\\' } || !raw.startsWith("https://", true) && !raw.startsWith("http://", true))
        throw Problem("请输入以 https:// 或 http:// 开头的完整地址")
    val parsed = raw.toHttpUrlOrNull() ?: throw Problem("服务器地址格式不正确")
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty() || parsed.query != null ||
        parsed.fragment != null || '@' in raw.substringAfter("://").substringBefore('/'))
        throw Problem("地址不可包含用户名、密码、查询参数或片段，密钥请单独填写")
    if (!parsed.isHttps) {
        if (!privateAddress(parsed.host)) throw Problem("公网和域名地址请使用 HTTPS。局域网 HTTP 请填写内网 IP")
        if (!allowPrivateHttp) throw Problem("请确认允许在可信的内网使用明文 HTTP")
    }
    return parsed.toString()
}

private fun validPath(path: String): Boolean {
    val segments = path.split('.')
    return path.length <= 160 && segments.size <= 12 && segments.all {
        it.matches(Regex("[A-Za-z0-9_-]+")) && it !in setOf("__proto__", "constructor", "prototype")
    }
}

fun Source.normalized(): Source {
    if (publicStats && !service.isHub) throw Problem("仅 Worker 支持公开统计")
    if (codexOAuth && service != Service.CODEX ||
        !codexOAuth && (refreshToken.isNotEmpty() || oauthUserId.isNotEmpty() || expiresAt != null || oauthAccountKey.isNotEmpty()))
        throw Problem("授权与账户类型不匹配，请重新连接")
    if (codexOAuth && (refreshToken.length > 16384 || refreshToken.any { it !in '!'..'~' }))
        throw Problem("授权无效，请重新使用 ChatGPT 登录")
    var endpoint = if (service.hasUrl) validateEndpoint(url.trim(), allowPrivateHttp) else ""
    if (service != Service.CUSTOM) endpoint = endpoint.trimEnd('/')
    if (service.isHub) {
        if (endpoint.endsWith("/api/public/stats") && !publicStats) throw Problem("此地址为公开统计，请选择 Worker 公开模式")
    }
    val credential = when {
        publicStats -> ""
        service == Service.CODINGPASS -> CodingPass.cookie(secret)
        else -> secret.trim().replace(Regex("^(?:authorization:\\s*)?bearer\\s+", RegexOption.IGNORE_CASE), "")
    }
    if (!publicStats && credential.isEmpty()) throw Problem(if (service.isHub) "请填写 Hub 共享密钥" else "请填写密钥或访问令牌")
    if (service != Service.CODINGPASS && (credential.length > 16384 || credential.any { it !in '!'..'~' }))
        throw Problem("密钥格式有误，请勿粘贴整个配置文件、空格或换行")
    val extra = when (service) {
        Service.CODEX, Service.NEW_API_ACCOUNT, Service.GLM_TEAM, Service.DEVIN -> accountId.trim()
        else -> ""
    }
    val project = if (service == Service.GLM_TEAM) projectId.trim() else ""
    val validId = Regex("[a-zA-Z0-9_.-]{1,160}")
    if (service == Service.GLM_TEAM && (!extra.matches(validId) || !project.matches(validId)))
        throw Problem("请填写有效的组织 ID 和项目 ID")
    if (service == Service.DEVIN && !extra.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,159}")))
        throw Problem("请填写 Devin 组织 ID 或短名称，无需输入网址")
    if (extra.isNotEmpty() && !extra.matches(validId)) throw Problem("账号 ID 格式不正确")
    if (service == Service.VERCEL_TOKEN_PASS && monthlyGrant !in 0.0..VercelTokenPass.MAX_USD)
        throw Problem("月度总额度请填写非负美元金额，或留空自动计算")
    if (service == Service.CUSTOM) {
        if (!validPath(mapping.remaining) || listOf(mapping.used, mapping.total).any { it.isNotBlank() && !validPath(it) })
            throw Problem("字段请使用点号分隔，例如 data.balance 或 balance_infos.0.total_balance")
        if (!mapping.currency.matches(Regex("[A-Z]{3,8}"))) throw Problem("币种请填写 3 至 8 位大写字母")
        if (mapping.divisor <= 0 || mapping.divisor > 1e15 || !mapping.divisor.isFinite()) throw Problem("换算除数必须为正数")
    }
    return copy(url = endpoint, secret = credential, accountId = extra, projectId = project, name = name.trim().take(40),
        allowPrivateHttp = endpoint.startsWith("http://") && allowPrivateHttp)
}

// The prefix itself may end in /api. Resolve a pasted endpoint once, at request time.
internal val Source.baseUrl: String
    get() = when {
        !service.isHub -> url
        url.endsWith("/api/public/stats") -> url.removeSuffix("/api/public/stats")
        url.endsWith("/api/stats") -> url.removeSuffix("/api/stats")
        else -> url.removeSuffix("/api")
    }

fun Source.sameDestination(other: Source) =
    service == other.service && baseUrl == other.baseUrl && international == other.international &&
        publicStats == other.publicStats && accountId == other.accountId && projectId == other.projectId &&
        mapping.apiKeyHeader == other.mapping.apiKeyHeader && codexOAuth == other.codexOAuth

internal interface Transport {
    fun <T : Any> events(url: String, headers: Map<String, String>, decode: (InputStream) -> T): Flow<T>

    suspend fun post(
        url: String, body: String, headers: Map<String, String> = emptyMap(),
        contentType: String = "application/json",
    ): JsonObject

    suspend fun <T> get(
        url: String,
        headers: Map<String, String>,
        maxBytes: Long = 2 * 1024 * 1024,
        read: (InputStream) -> T,
    ): T
}

internal class HttpTransport : Transport {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        // Recover a closed pooled socket for GETs only. Never follow redirects with credentials.
        .retryOnConnectionFailure(true)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .callTimeout(22, TimeUnit.SECONDS)
        .build()

    private val postClient = client.newBuilder().retryOnConnectionFailure(false).build()
    // Hub sends a heartbeat every 30 s. A half-open connection must yield to polling.
    private val streamClient = client.newBuilder().callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS).build()

    override fun <T : Any> events(url: String, headers: Map<String, String>, decode: (InputStream) -> T): Flow<T> =
        callbackFlow {
            val request = Request.Builder().url(url).get().header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache").header("Accept-Encoding", "identity")
                .apply { headers.forEach { (key, value) -> header(key, value) } }.build()
            val call = streamClient.newCall(request)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { close(e) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            if (!it.isSuccessful) throw httpError(it.code)
                            val body = it.body
                            if (body?.contentType()?.subtype != "event-stream") throw Problem("Hub 未启用实时推送")
                            readEvents(body.source()) { frame -> trySend(decode(frame)).isSuccess }
                        }
                        close()
                    } catch (e: Exception) {
                        close(e)
                    }
                }
            })
            awaitClose { call.cancel() }
        }.conflate()

    override suspend fun post(url: String, body: String, headers: Map<String, String>, contentType: String): JsonObject {
        // A code or rotating refresh token might already have been consumed even on a 503.
        val content = body.toRequestBody(contentType.toMediaType())
        val once = object : RequestBody() {
            override fun isOneShot() = true
            override fun contentType() = content.contentType()
            override fun contentLength() = content.contentLength()
            override fun writeTo(sink: BufferedSink) = content.writeTo(sink)
        }
        return execute(Request.Builder().url(url).post(once), headers, 2L * 1024 * 1024) { parse<JsonObject>(it) }
    }

    override suspend fun <T> get(
        url: String, headers: Map<String, String>, maxBytes: Long, read: (InputStream) -> T,
    ): T = execute(Request.Builder().url(url).get(), headers, maxBytes, read)

    private suspend fun <T> execute(
        builder: Request.Builder, headers: Map<String, String>, maxBytes: Long, read: (InputStream) -> T,
    ): T = suspendCancellableCoroutine { cont ->
        val request = builder
            .header("User-Agent", "TokenMonitor-Android/${io.github.tokenmonitor.mobile.BuildConfig.VERSION_NAME}")
            .header("Accept", "application/json")
            .header("Cache-Control", "no-store")
            .apply { headers.forEach { (k, v) -> header(k, v) } }
            .build()
        val call = (if (request.method == "GET") client else postClient).newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!it.isSuccessful) throw httpError(it.code)
                        val body = it.body ?: throw Problem("接口未返回数据")
                        if (body.contentLength() > maxBytes) throw Problem("响应数据过大，请减少同步内容")
                        read(BoundedStream(body.byteStream(), maxBytes))
                    }
                    cont.resume(result)
                } catch (e: Exception) {
                    cont.resumeWithException(e)
                }
            }
        })
    }

    private fun httpError(code: Int) = Problem(when (code) {
        401, 403 -> "认证失败或无权限，请检查密钥和有效期（$code）"
        404 -> "找不到接口，请检查地址和服务端设置（404）"
        429 -> "请求受限，请稍后再试（429）"
        in 300..399 -> "服务器要求跳转，请直接填写最终地址（$code）"
        in 500..599 -> "服务端暂时不可用（$code）"
        else -> "请求失败（HTTP $code）"
    }, code)
}

/** A bound per SSE message, including multi-line data. Keep large JSON off the UTF-16 heap. */
internal fun readEvents(source: BufferedSource, maxBytes: Long = 32L * 1024 * 1024,
                        emit: (InputStream) -> Boolean) {
    val data = "data:".encodeUtf8()
    val frame = Buffer()
    while (!source.exhausted()) {
        val size = source.indexOf(10, 0, maxBytes + 2)
        if (size < 0) throw Problem("推送消息过大或不完整")
        val line = Buffer()
        source.readFully(line, size)
        source.skip(1)
        if (line.size == 0L || line.size == 1L && line[0].toInt() == 13) {
            if (frame.size > 0 && !emit(frame.inputStream())) return
            frame.clear()
        } else if (line.rangeEquals(0, data)) {
            line.skip(data.size.toLong())
            if (line.size > 0 && line[0].toInt() == 32) line.skip(1)
            if (frame.size > 0) frame.writeByte(10)
            if (frame.size + line.size > maxBytes) throw Problem("推送消息过大")
            frame.writeAll(line)
        }
    }
}

// Bound the decoded body as well as Content-Length. Transparent gzip has no decoded size header.
internal class BoundedStream(stream: InputStream, private var left: Long) : FilterInputStream(stream) {
    private fun consume(count: Int) {
        left -= count
        if (left < 0) throw Problem("响应数据过大，请减少同步内容")
    }
    override fun read(): Int = super.read().also { if (it != -1) consume(1) }
    override fun read(buffer: ByteArray, off: Int, len: Int): Int =
        super.read(buffer, off, minOf(len.toLong(), left + 1).toInt()).also { if (it > 0) consume(it) }
}
