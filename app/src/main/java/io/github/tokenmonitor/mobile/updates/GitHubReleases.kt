package io.github.tokenmonitor.mobile.updates

import io.github.tokenmonitor.mobile.BuildConfig
import io.github.tokenmonitor.mobile.network.BoundedStream
import io.github.tokenmonitor.mobile.network.Problem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.ByteString.Companion.toByteString
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

internal const val RELEASES = "https://github.com/ZC-TigerRoot/token-monitor-android/releases"
private const val MAX_APK = 100L * 1024 * 1024
private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com",
    "github-releases.githubusercontent.com")
private val stableVersion = Regex("""(?:0|[1-9]\d{0,8})(?:\.(?:0|[1-9]\d{0,8})){2}""")
private val checksum = Regex("[a-fA-F0-9]{64}")

internal fun isNewer(version: String, current: String = BuildConfig.VERSION_NAME): Boolean {
    if (!stableVersion.matches(version) || !stableVersion.matches(current)) return false
    val candidate = version.split('.').map(String::toInt)
    val installed = current.split('.').map(String::toInt)
    for (i in candidate.indices) if (candidate[i] != installed[i]) return candidate[i] > installed[i]
    return false
}

internal fun apkName(version: String, flavor: String = BuildConfig.FLAVOR): String = when (flavor) {
    "standard" -> "TokenMonitor-$version.apk"
    "xiaomi" -> "TokenMonitor-$version-xiaomi-experimental.apk"
    else -> error("Unknown build flavor")
}

internal data class Release(val version: String, val sha256: String) {
    init { require(stableVersion.matches(version) && checksum.matches(sha256)) }
    val name get() = apkName(version)
    val page get() = "$RELEASES/tag/v$version"
}

internal fun checksumFor(text: String, name: String): String {
    val entry = Regex("""([A-Fa-f0-9]{64})[ \t]+\*?${Regex.escape(name)}""")
    return text.removePrefix("\uFEFF").lineSequence().mapNotNull {
        entry.matchEntire(it.trim())?.groupValues?.get(1)
    }.singleOrNull()?.lowercase() ?: throw Problem("发布页缺少当前版本的安装包校验信息，请稍后重试")
}

/** No account headers, cookies, API tokens or user-provided endpoints. */
internal class GitHubReleases(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(2, TimeUnit.MINUTES).build()

    // Keep the response and any open file in the caller's IO scope. Cancellation also unblocks a stalled read.
    private suspend fun <T> get(url: HttpUrl, read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(Request.Builder().url(url)
            .header("User-Agent", "TokenMonitor-Android/${BuildConfig.VERSION_NAME}")
            .header("Cache-Control", "no-cache").build())
        continuation.invokeOnCancellation { call.cancel() }
        continuation.resumeWith(runCatching { call.execute().use(read) })
    }

    // The public latest link selects the stable release without using the REST API's shared IP quota.
    suspend fun latest(current: String = BuildConfig.VERSION_NAME): Release? = withContext(Dispatchers.IO) {
        val version = get("$RELEASES/latest".toHttpUrl()) { response ->
            val redirect = response.header("Location")?.let { response.request.url.resolve(it) }
            val prefix = "$RELEASES/tag/v"
            if (!response.isRedirect || redirect == null || !redirect.toString().startsWith(prefix)) {
                throw Problem("无法读取 GitHub 最新正式版，请稍后重试")
            }
            redirect.toString().removePrefix(prefix)
        }
        if (!stableVersion.matches(version)) throw Problem("GitHub 正式版标签格式不正确")
        if (!isNewer(version, current)) return@withContext null
        val sums = asset(version, "SHA256SUMS.txt") { body ->
            BoundedStream(body.byteStream(), 64L * 1024).bufferedReader().readText()
        }
        Release(version, checksumFor(sums, apkName(version)))
    }

    private suspend fun <T : Any> asset(version: String, name: String, read: (ResponseBody) -> T): T {
        var url = "$RELEASES/download/v$version/$name".toHttpUrl()
        repeat(4) {
            coroutineContext.ensureActive()
            val result = get(url) { response ->
                if (response.code == 200) return@get read(response.body ?: throw Problem("GitHub 未返回文件"))
                if (!response.isRedirect) throw Problem("GitHub 下载失败（HTTP ${response.code}），请稍后重试")
                val next = response.header("Location")?.let(url::resolve)
                if (next == null || !next.isHttps || next.port != 443 || next.host !in assetHosts ||
                    next.username.isNotEmpty() || next.password.isNotEmpty()) {
                    throw Problem("GitHub 下载地址异常，已停止更新")
                }
                url = next
                null
            }
            if (result != null) return result
        }
        throw Problem("GitHub 下载跳转次数过多")
    }

    suspend fun download(release: Release, file: File, progress: (Int?) -> Unit) = withContext(Dispatchers.IO) {
        asset(release.version, release.name) { body ->
            val size = body.contentLength()
            if (size == 0L || size > MAX_APK) throw Problem("安装包大小异常")
            val input = BoundedStream(body.byteStream(), MAX_APK)
            val buffer = ByteArray(64 * 1024)
            var received = 0L
            file.outputStream().buffered().use { out ->
                while (true) {
                    ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    received += count
                    progress(if (size > 0) (received * 100 / size).toInt() else null)
                }
            }
            if (received == 0L || size > 0 && received != size) throw Problem("安装包下载不完整，请重试")
        }
    }
}

internal fun verifyChecksum(file: File, release: Release) {
    if (!file.isFile || file.length() !in 1..MAX_APK) throw Problem("安装包已失效，请重新下载")
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    if (digest.digest().toByteString().hex() != release.sha256) throw Problem("安装包 SHA-256 校验失败，请重新下载")
}
