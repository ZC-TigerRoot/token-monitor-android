package io.github.tokenmonitor.mobile

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.tokenmonitor.mobile.network.Problem
import io.github.tokenmonitor.mobile.updates.installerIntent
import io.github.tokenmonitor.mobile.updates.verifyPackage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UpdatePackageDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Suppress("DEPRECATION")
    @Test fun androidReadsTheVariantVersionAndCurrentApkSigners() {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archive = requireNotNull(pm.getPackageArchiveInfo(context.applicationInfo.sourceDir, flags or PackageManager.GET_META_DATA))
        fun verify(flavor: String = BuildConfig.FLAVOR, version: String = BuildConfig.VERSION_NAME) =
            verifyPackage(installed, archive, version, flavor)
        fun rejects(action: () -> Unit) {
            try { action(); fail("Expected Android package validation to fail") }
            catch (_: Problem) { /* rejected */ }
        }
        rejects { verify() }
        // Only modify the returned PackageInfo in memory. Do not replace the app under test.
        if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode-- else installed.versionCode--
        verify()
        rejects { verify(if (BuildConfig.FLAVOR == "standard") "xiaomi" else "standard") }
        rejects { verify(version = "0.0.0") }
        archive.packageName = "different.application"
        rejects { verify() }
        archive.packageName = installed.packageName
        if (Build.VERSION.SDK_INT >= 28) archive.signingInfo = null else archive.signatures = null
        rejects { verify() }
    }

    @Test fun onlyTheVerifiedDirectoryIsSharedWithTheSystemInstaller() {
        val directory = File(context.cacheDir, "updates/verified").apply { mkdirs() }
        val apk = File.createTempFile("test", ".apk", directory)
        try {
            val content = byteArrayOf(1, 2, 3)
            apk.writeBytes(content)
            val intent = installerIntent(context, apk)
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("application/vnd.android.package-archive", intent.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
            val uri = requireNotNull(intent.data)
            assertEquals("content", uri.scheme)
            assertEquals("${context.packageName}.updates", uri.authority)
            assertArrayEquals(content, context.contentResolver.openInputStream(uri)?.use { it.readBytes() })
            try {
                installerIntent(context, File(context.cacheDir, "updates/partial.apk"))
                fail("The staging area must not be shareable")
            } catch (_: IllegalArgumentException) { /* outside provider root */ }
            try {
                FileProvider.getUriForFile(context, "${context.packageName}.reports", apk)
                fail("The report provider must not expose updates")
            } catch (_: IllegalArgumentException) { /* separate provider */ }
        } finally {
            apk.delete()
        }
    }
}
