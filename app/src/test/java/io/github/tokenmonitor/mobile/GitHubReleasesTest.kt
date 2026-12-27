package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.network.Problem
import io.github.tokenmonitor.mobile.updates.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

internal class ReleaseFixture {
    val data = "test apk bytes".encodeUtf8()
    val hash = data.sha256().hex()
    val version = "10.3.2"
    val release = Release(version, hash)
    var latest = release.page
    var sums = "$hash  ${release.name}\r\n"
    var payload = data.toByteArray()
    var cdn = "https://release-assets.githubusercontent.com/download?signature=temporary"
    val requests = mutableListOf<Request>()
    var onRequest: (Request) -> Unit = {}
    val github = GitHubReleases(OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests += request
        onRequest(request)
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
        fun redirect(url: String) = response.code(302).header("Location", url).body("".toResponseBody())
        val asset = "$RELEASES/download/v$version"
        when (request.url.toString()) {
            "$RELEASES/latest" -> redirect(latest)
            "$asset/SHA256SUMS.txt" -> response.code(200).body(sums.toResponseBody())
            "$asset/${release.name}" -> redirect(cdn)
            cdn -> response.code(200).body(payload.toResponseBody())
            else -> response.code(404).body("Unexpected request".toResponseBody())
        }.build()
    }.build())
}

class GitHubReleasesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun numericVersionsRejectPrereleasesAndMalformedNumbers() {
        assertTrue(isNewer("2.11.0", "2.9.9"))
        assertTrue(isNewer("3.0.0", "2.10.99"))
        assertTrue(isNewer("2.0.11", "2.0.2"))
        for (version in listOf("2.0.2", "1.99.999", "2.0.1", "3", "3.1", "3.1.0-beta.1", "3.1.0+5",
            "3.01.4", "99999999999999.0.1", " 3.0.1", "../3.0.0")) {
            assertFalse(version, isNewer(version, "2.0.2"))
        }
    }

    @Test fun matchesBothPublishedNamesAndRequiresOneExactChecksum() {
        val a = apkName("2.0.0", "standard")
        val b = apkName("2.0.0", "xiaomi")
        assertEquals("TokenMonitor-2.0.0.apk", a)
        assertEquals("TokenMonitor-2.0.0-xiaomi-experimental.apk", b)
        val std = "a".repeat(64)
        val mi = "b".repeat(64)
        val sums = "\uFEFF$std  $a\r\n${mi.uppercase()} *$b\r\n"
        assertEquals(std, checksumFor(sums, a))
        assertEquals(mi, checksumFor(sums, b))
        for (bad in listOf("$std  $b", "abc  $a", "$std  $a.bak", "$std  ../$a", sums + "$mi  $a")) {
            assertThrows(Problem::class.java) { checksumFor(bad, a) }
        }
    }

    @Test fun currentOrOlderReleaseStopsAfterOneSmallAnonymousRequest() = runBlocking {
        val fixture = ReleaseFixture()
        assertNull(fixture.github.latest(fixture.version))
        assertEquals(1, fixture.requests.size)
        assertNull(fixture.github.latest("11.0.0"))
        assertEquals(2, fixture.requests.size)
    }

    @Test fun refusesUnexpectedTagRedirectsBeforeRequestingAnyFile() {
        for (url in listOf("$RELEASES/tag/v2.2.0-beta", "$RELEASES/tag/v2.2.0?url=file",
            "https://github.com/other/repo/releases/tag/v3.0.0", "http://github.com/owner/repo/releases/tag/v3.0.0")) {
            val fixture = ReleaseFixture().apply { latest = url }
            assertThrows(Problem::class.java) { runBlocking { fixture.github.latest() } }
            assertEquals(1, fixture.requests.size)
        }
    }

    @Test fun onlyFollowsGitHubAssetRedirectsOverHttps() {
        for (url in listOf("http://release-assets.githubusercontent.com/a", "https://objects.githubusercontent.com.attacker.invalid",
            "https://objects.githubusercontent.com:8443/x", "https://user@objects.githubusercontent.com/x", "https://127.0.0.1/")) {
            val fixture = ReleaseFixture().apply { cdn = url }
            assertThrows(Problem::class.java) { runBlocking { fixture.github.download(fixture.release, tmp.newFile()) {} } }
            assertEquals(1, fixture.requests.size)
        }
    }

    @Test fun downloadsOnlyMatchingApkAndChecksExactBytes() = runBlocking {
        val fixture = ReleaseFixture()
        val release = requireNotNull(fixture.github.latest("2.0.0"))
        assertEquals(fixture.release, release)
        val file = tmp.newFile()
        var percent: Int? = null
        fixture.github.download(release, file) { percent = it }
        assertEquals(100, percent)
        assertEquals(4, fixture.requests.size)
        fixture.requests.forEach { request ->
            assertTrue(request.url.isHttps)
            assertEquals("GET", request.method)
            assertNull(request.header("Authorization"))
            assertNull(request.header("Cookie"))
            assertNull(request.body)
        }
        verifyChecksum(file, release)
        file.appendText("!")
        assertThrows(Problem::class.java) { verifyChecksum(file, release) }
        Unit
    }

    @Test fun oversizedChecksumListIsRejected() {
        val fixture = ReleaseFixture().apply { sums += "X".repeat(65536) }
        assertThrows(Problem::class.java) { runBlocking { fixture.github.latest() } }
        assertEquals(2, fixture.requests.size)
    }

    @Test fun cancelClosesAStalledSocketBeforeTheReadTimeout() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val local = server.url("/latest")
            val github = GitHubReleases(OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(local).build())
            }.build())
            val checking = launch(Dispatchers.IO) { github.latest() }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            withTimeout(3000) { checking.cancelAndJoin() }
            assertTrue(checking.isCancelled)
        }
    }
}
