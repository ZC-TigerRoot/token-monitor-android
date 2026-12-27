package io.github.tokenmonitor.mobile

import android.content.Context
import io.github.tokenmonitor.mobile.network.Problem
import io.github.tokenmonitor.mobile.updates.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppUpdatesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val fixture = ReleaseFixture()
    private var time = 1_800_000_000_000L
    private var unmetered = true
    private var verifications = 0
    private val partial get() = File(context.cacheDir, "updates/partial.apk")
    private val directory get() = File(context.cacheDir, "updates/verified")
    private fun manager(canInstall: Boolean = true) = AppUpdates(context, fixture.github, canInstall, { unmetered },
        { _, file, release ->
            assertEquals(fixture.release, release)
            assertArrayEquals(fixture.data.toByteArray(), file.readBytes())
            verifications++
        }, { time })

    @Test fun foregroundAndWorkerShareDailyLimitAndReuseTheVerifiedDownload() = runBlocking {
        val updates = manager()
        updates.check()
        assertTrue(updates.ui.value.ready)
        assertFalse(partial.exists())
        assertEquals(1, verifications)
        assertEquals(4, fixture.requests.size)
        time += TimeUnit.HOURS.toMillis(23)
        val restarted = manager()
        restarted.check()
        assertTrue(restarted.ui.value.ready)
        assertEquals(4, fixture.requests.size)
        time += TimeUnit.HOURS.toMillis(1)
        restarted.check()
        assertEquals(6, fixture.requests.size)
        assertEquals(1, verifications)
        fixture.latest = "$RELEASES/tag/v${BuildConfig.VERSION_NAME}"
        restarted.check(manual = true)
        assertNull(restarted.ui.value.release)
        assertTrue(directory.listFiles().isNullOrEmpty())
        assertNull(manager().ui.value.release)
    }

    @Test fun meteredCheckDefersDownloadUntilUnmeteredWithoutCheckingTwice() = runBlocking {
        unmetered = false
        val updates = manager()
        updates.check()
        assertEquals(2, fixture.requests.size)
        assertFalse(updates.ui.value.ready)
        unmetered = true
        updates.check()
        assertEquals(4, fixture.requests.size)
        assertTrue(updates.ui.value.ready)
    }

    @Test fun postponingTheBannerSurvivesNavigationUntilTheNextDailyCheck() = runBlocking {
        val updates = manager()
        updates.check()
        updates.postpone()
        assertTrue(updates.ui.value.postponed)
        val restored = manager()
        assertTrue(restored.ui.value.postponed)
        time += TimeUnit.DAYS.toMillis(1)
        restored.check()
        assertFalse(restored.ui.value.postponed)
    }

    @Test fun interruptedOrMeteredTransfersLeaveNoInstallableFile() = runBlocking {
        val updates = manager()
        fixture.onRequest = { if (it.url.host == "release-assets.githubusercontent.com") unmetered = false }
        updates.check()
        assertFalse(updates.ui.value.ready)
        assertFalse(partial.exists())
        assertTrue(directory.listFiles().isNullOrEmpty())
        updates.download()
        assertTrue(updates.ui.value.ready)
    }

    @Test fun automaticSettingsPersistAndManualActionsRemainAvailable() = runBlocking {
        manager().setAutomatic(false)
        val manual = manager()
        manual.check()
        assertTrue(fixture.requests.isEmpty())
        manual.check(manual = true)
        assertEquals(2, fixture.requests.size)
        manual.setAutoDownload(false)
        manual.setAutomatic(true)
        time += TimeUnit.DAYS.toMillis(1)
        val noDownload = manager()
        noDownload.check()
        assertFalse(noDownload.ui.value.autoDownload)
        assertEquals(4, fixture.requests.size)
        noDownload.download()
        assertTrue(noDownload.ui.value.ready)
    }

    @Test fun noOfficialApkInstallOrAutoChecksFromDebugBuilds() = runBlocking {
        val debug = manager(canInstall = false)
        debug.check()
        assertTrue(fixture.requests.isEmpty())
        debug.check(manual = true)
        debug.download()
        assertNull(debug.prepareInstall(fixture.release))
        assertEquals(2, fixture.requests.size)
        assertFalse(debug.ui.value.ready)
    }

    @Test fun invalidDownloadsNeverBecomeInstallableAndCanBeRetried() = runBlocking {
        val updates = manager()
        fixture.payload = "altered".toByteArray()
        updates.check()
        assertEquals(0, verifications)
        assertFalse(updates.ui.value.ready)
        assertTrue(updates.ui.value.error.contains("SHA-256"))
        assertFalse(partial.exists())
        assertTrue(directory.listFiles().isNullOrEmpty())
        fixture.payload = fixture.data.toByteArray()
        updates.download()
        assertTrue(updates.ui.value.ready)
        assertTrue(updates.ui.value.error.isEmpty())
        assertEquals(1, verifications)
    }

    @Test fun incompatibleSignatureFailsClosedAndLeavesNoPartialApk() = runBlocking {
        val updates = AppUpdates(context, fixture.github, true, { true },
            { _, _, _ -> throw Problem("签名不一致") })
        updates.check()
        assertFalse(updates.ui.value.ready)
        assertEquals("签名不一致", updates.ui.value.error)
        assertNull(updates.prepareInstall(fixture.release))
        assertFalse(partial.exists())
        assertTrue(directory.listFiles().isNullOrEmpty())
    }

    @Test fun installerRechecksCachedBytesAfterReturningFromSettings() = runBlocking {
        val updates = manager()
        updates.check()
        val installed = directory.listFiles()!!.single()
        installed.appendText("changed")
        assertNull(updates.prepareInstall(fixture.release))
        assertTrue(updates.ui.value.error.contains("SHA-256"))
        assertFalse(installed.exists())
        assertFalse(updates.ui.value.ready)
    }

    @Test fun overlappingChecksAreCoalescedAndCancellationReleasesTheLock() = runBlocking {
        val updates = manager()
        val entered = CountDownLatch(1)
        val resume = CountDownLatch(1)
        fixture.onRequest = { entered.countDown(); resume.await(5, TimeUnit.SECONDS) }
        val task = launch(Dispatchers.Default) { updates.check() }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            updates.check(manual = true)
            assertEquals(1, fixture.requests.size)
            updates.cancel()
        } finally {
            resume.countDown()
        }
        task.join()
        assertEquals(UpdateStep.IDLE, updates.ui.value.step)
        assertFalse(updates.ui.value.ready)
        updates.check(manual = true)
        assertEquals(fixture.release, updates.ui.value.release)
    }

    @Test fun temporaryErrorsBackOffAndDoNotExposeNetworkDetailsOrLoseReadyFile() = runBlocking {
        val updates = manager()
        updates.check()
        time += TimeUnit.DAYS.toMillis(1)
        fixture.onRequest = { throw IOException("url/secret") }
        updates.check()
        assertTrue(updates.ui.value.ready)
        assertFalse(updates.ui.value.error.contains("secret"))
        updates.check()
        assertEquals(5, fixture.requests.size)
        fixture.onRequest = {}
        updates.check(manual = true)
        assertTrue(updates.ui.value.error.isEmpty())
        assertTrue(updates.ui.value.ready)
    }
}
