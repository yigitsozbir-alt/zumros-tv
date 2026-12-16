package tv.zumros.app.core.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.zumros.app.core.update.UpdateFlow.Companion.CHECK_INTERVAL_MS
import tv.zumros.app.core.update.UpdateFlow.Companion.FIRST_CHECK_DELAY_MS
import tv.zumros.app.core.update.UpdateFlow.Companion.RETRY_INTERVAL_MS
import java.io.File

class UpdateFlowTest {

    private val base = "https://github.com/example-owner/example-app/releases/download"
    private val v2 = offer(2, "0.2.0")
    private val v3 = offer(3, "0.3.0")
    private val downloaded = File("updates/download.tmp")
    private val verified = File("updates/zumros-2.apk")

    private fun offer(code: Long, name: String) =
        UpdateOffer("v$name", code, name, "a".repeat(64), "b".repeat(64), "$base/v$name/app-release.apk")

    private class FakeDevice(var lookup: UpdateLookup = UpdateLookup.UpToDate) : UpdateDevice {
        var checks = 0
        var downloads = 0
        var downloadGate: CompletableDeferred<Unit>? = null
        var progress = listOf(DownloadProgress(0, 4_000), DownloadProgress(2_000, 4_000), DownloadProgress(4_000, 4_000))
        var downloadResult: File? = File("updates/download.tmp")
        var verifyResult: (File) -> File? = { File("updates/zumros-2.apk") }
        val verified = mutableListOf<File>()
        val cleanUps = mutableListOf<File?>()
        var installsAllowed = true

        /** Reads the flow's state at each progress report and as verification starts. */
        var observe: (() -> UpdateState)? = null
        val observed = mutableListOf<UpdateState>()

        override suspend fun check(): UpdateLookup {
            checks++
            return lookup
        }

        override suspend fun download(offer: UpdateOffer, onProgress: (DownloadProgress) -> Unit): File? {
            downloads++
            downloadGate?.await()
            progress.forEach { report ->
                onProgress(report)
                observe?.let { observed += it() }
            }
            return downloadResult
        }

        override suspend fun verify(offer: UpdateOffer, file: File): File? {
            observe?.let { observed += it() }
            verified += file
            return verifyResult(file)
        }

        override suspend fun cleanUp(keep: File?) {
            cleanUps += keep
        }

        override fun canRequestInstalls() = installsAllowed
    }

    private class Subject(val scope: TestScope, val device: FakeDevice) {
        val online = MutableStateFlow(true)
        val flow = UpdateFlow(device, scope.backgroundScope, clock = { scope.testScheduler.currentTime }, online = online)
        val commands = mutableListOf<UpdateCommand>()

        init {
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
                flow.commands.collect { commands += it }
            }
        }

        val state get() = flow.state.value

        /** The app comes on screen and the first check, which waits a moment, has run. */
        fun open() {
            flow.onVisible()
            scope.advanceTimeBy(FIRST_CHECK_DELAY_MS + 1)
            scope.runCurrent()
        }

        /** The app leaves the screen and comes back [awayMs] later. */
        fun returnAfter(awayMs: Long) {
            flow.onHidden()
            scope.advanceTimeBy(awayMs)
            flow.onVisible()
            scope.runCurrent()
        }
    }

    private fun TestScope.subject(device: FakeDevice = FakeDevice()) = Subject(this, device)

    /** An update offered and accepted: downloaded, verified and handed to Android's installer. */
    private fun TestScope.installing(device: FakeDevice = FakeDevice(UpdateLookup.Available(v2))): Subject {
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Installing(v2), subject.state)
        return subject
    }

    // --- Checking ---

    @Test
    fun `nothing is checked before the app is on screen`() = runTest {
        val subject = subject()
        advanceTimeBy(CHECK_INTERVAL_MS)
        assertEquals(0, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `the first check waits a moment so the channel starts first`() = runTest {
        val subject = subject()
        subject.flow.onVisible()
        advanceTimeBy(FIRST_CHECK_DELAY_MS - 1)
        assertEquals(0, subject.device.checks)
        advanceTimeBy(2)
        assertEquals(1, subject.device.checks)
    }

    @Test
    fun `no newer release leaves the app open`() = runTest {
        val subject = subject(FakeDevice(UpdateLookup.UpToDate))
        subject.open()
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `a newer release closes the app behind the update`() = runTest {
        val subject = subject(FakeDevice(UpdateLookup.Available(v2)))
        subject.open()
        assertEquals(UpdateState.Offered(v2), subject.state)
        assertTrue(subject.state is UpdateState.Blocking)
        assertTrue(subject.commands.isEmpty())
    }

    @Test
    fun `a check that cannot reach the release leaves the app open`() = runTest {
        val subject = subject(FakeDevice(UpdateLookup.Unreachable))
        subject.open()
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `returning to the app checks again only once an hour has passed`() = runTest {
        val subject = subject()
        subject.open()
        subject.returnAfter(CHECK_INTERVAL_MS - FIRST_CHECK_DELAY_MS - 10)
        assertEquals(1, subject.device.checks)
        subject.returnAfter(FIRST_CHECK_DELAY_MS + 20)
        assertEquals(2, subject.device.checks)
    }

    @Test
    fun `after a check that could not reach the release, returning tries again sooner`() = runTest {
        val subject = subject(FakeDevice(UpdateLookup.Unreachable))
        subject.open()
        subject.returnAfter(RETRY_INTERVAL_MS - 10)
        assertEquals(1, subject.device.checks)
        subject.returnAfter(20)
        assertEquals(2, subject.device.checks)
    }

    @Test
    fun `the network coming back retries a check that could not reach the release`() = runTest {
        val device = FakeDevice(UpdateLookup.Unreachable)
        val subject = subject(device)
        subject.open()
        device.lookup = UpdateLookup.Available(v2)
        subject.online.value = false
        runCurrent()
        subject.online.value = true
        runCurrent()
        assertEquals(2, device.checks)
        assertEquals(UpdateState.Offered(v2), subject.state)
    }

    @Test
    fun `the network coming back does not check again after a check that got an answer`() = runTest {
        val subject = subject(FakeDevice(UpdateLookup.UpToDate))
        subject.open()
        subject.online.value = false
        runCurrent()
        subject.online.value = true
        runCurrent()
        assertEquals(1, subject.device.checks)
    }

    @Test
    fun `nothing is checked while the app is away`() = runTest {
        val device = FakeDevice(UpdateLookup.Unreachable)
        val subject = subject(device)
        subject.flow.onVisible()
        subject.flow.onHidden()
        advanceTimeBy(FIRST_CHECK_DELAY_MS + 1)
        assertEquals(0, device.checks)
        subject.open()
        assertEquals(1, device.checks)
        subject.flow.onHidden()
        subject.online.value = false
        runCurrent()
        subject.online.value = true
        runCurrent()
        assertEquals(1, device.checks)
    }

    @Test
    fun `old update files are removed once, before the first check`() = runTest {
        val subject = subject()
        subject.open()
        assertEquals(listOf<File?>(null), subject.device.cleanUps)
        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(2, subject.device.checks)
        assertEquals(listOf<File?>(null), subject.device.cleanUps)
    }

    // --- Updating ---

    @Test
    fun `update downloads with progress, verifies, cleans up and opens the installer`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        val gate = CompletableDeferred<Unit>()
        device.downloadGate = gate
        val subject = subject(device)
        subject.open()
        device.observe = { subject.state }

        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Downloading(v2, received = 0, total = null), subject.state)
        gate.complete(Unit)
        runCurrent()

        assertEquals(
            listOf(
                UpdateState.Downloading(v2, received = 0, total = 4_000),
                UpdateState.Downloading(v2, received = 2_000, total = 4_000),
                UpdateState.Downloading(v2, received = 4_000, total = 4_000),
                UpdateState.Verifying(v2),
            ),
            device.observed,
        )
        assertEquals(listOf(downloaded), device.verified)
        assertEquals(listOf(null, verified), device.cleanUps)
        assertEquals(UpdateState.Installing(v2), subject.state)
        assertEquals(listOf<UpdateCommand>(UpdateCommand.OpenInstaller(verified)), subject.commands)
    }

    /** Each new state redraws the screen; a fast download reports far more often than the percent moves. */
    @Test
    fun `progress reaches the screen once per whole percent`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.progress = listOf(
            DownloadProgress(0, 10_000),
            DownloadProgress(40, 10_000),
            DownloadProgress(99, 10_000),
            DownloadProgress(100, 10_000),
            DownloadProgress(10_000, 10_000),
        )
        val subject = subject(device)
        subject.open()
        device.observe = { subject.state }
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(
            listOf(
                UpdateState.Downloading(v2, received = 0, total = 10_000),
                UpdateState.Downloading(v2, received = 0, total = 10_000),
                UpdateState.Downloading(v2, received = 0, total = 10_000),
                UpdateState.Downloading(v2, received = 100, total = 10_000),
                UpdateState.Downloading(v2, received = 10_000, total = 10_000),
                UpdateState.Verifying(v2),
            ),
            device.observed,
        )
    }

    @Test
    fun `progress of a download of unknown size reaches the screen once per megabyte`() = runTest {
        val megabyte = 1024L * 1024
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.progress = listOf(
            DownloadProgress(0, null),
            DownloadProgress(megabyte - 1, null),
            DownloadProgress(megabyte, null),
            DownloadProgress(megabyte + 500, null),
            DownloadProgress(3 * megabyte, null),
        )
        val subject = subject(device)
        subject.open()
        device.observe = { subject.state }
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(
            listOf(
                UpdateState.Downloading(v2, received = 0, total = null),
                UpdateState.Downloading(v2, received = 0, total = null),
                UpdateState.Downloading(v2, received = megabyte, total = null),
                UpdateState.Downloading(v2, received = megabyte, total = null),
                UpdateState.Downloading(v2, received = 3 * megabyte, total = null),
                UpdateState.Verifying(v2),
            ),
            device.observed,
        )
    }

    @Test
    fun `the percent follows the download`() {
        assertEquals(50, UpdateState.Downloading(v2, received = 2_000, total = 4_000).percent)
        assertEquals(0, UpdateState.Downloading(v2, received = 0, total = 4_000).percent)
        assertEquals(100, UpdateState.Downloading(v2, received = 4_000, total = 4_000).percent)
        assertEquals(99, UpdateState.Downloading(v2, received = 3_999, total = 4_000).percent)
        assertNull(UpdateState.Downloading(v2, received = 2_000, total = null).percent)
        assertNull(UpdateState.Downloading(v2, received = 2_000, total = 0).percent)
        assertEquals(100, UpdateState.Downloading(v2, received = 5_000, total = 4_000).percent)
    }

    @Test
    fun `a failed download stays on screen with a retry that downloads again`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.downloadResult = null
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateProblem.DOWNLOAD, failed.problem)
        assertFalse(failed.canContinue)
        assertTrue(device.verified.isEmpty())
        assertTrue(subject.commands.isEmpty())

        device.downloadResult = downloaded
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(2, device.downloads)
        assertEquals(UpdateState.Installing(v2), subject.state)
    }

    @Test
    fun `a package that fails verification is never handed to the installer`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.verifyResult = { null }
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.VERIFICATION), subject.state)
        assertTrue(subject.commands.isEmpty())
        assertEquals(listOf<File?>(null, null), device.cleanUps)

        subject.flow.onUpdate()
        runCurrent()
        assertEquals(2, device.downloads)
        assertTrue(subject.commands.isEmpty())
    }

    @Test
    fun `presses while a step is running are ignored`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.downloadGate = CompletableDeferred()
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        subject.flow.onUpdate()
        subject.flow.onContinue()
        runCurrent()
        assertEquals(1, device.downloads)
        assertTrue(subject.state is UpdateState.Downloading)
    }

    // --- Android's permission and installer ---

    @Test
    fun `without the install permission, Android's setting opens first`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.installsAllowed = false
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.AwaitingPermission(v2), subject.state)
        assertEquals(listOf<UpdateCommand>(UpdateCommand.OpenInstallPermission), subject.commands)
    }

    @Test
    fun `once the permission is given the package is checked again and the installer opens`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.installsAllowed = false
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()

        device.installsAllowed = true
        subject.flow.onPermissionScreenClosed()
        runCurrent()
        assertEquals(listOf(downloaded, verified), device.verified)
        assertEquals(1, device.downloads)
        assertEquals(UpdateState.Installing(v2), subject.state)
        assertEquals(
            listOf(UpdateCommand.OpenInstallPermission, UpdateCommand.OpenInstaller(verified)),
            subject.commands,
        )
    }

    @Test
    fun `coming back without the permission says so, and the retry opens the setting again`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.installsAllowed = false
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()

        subject.flow.onPermissionScreenClosed()
        runCurrent()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateProblem.PERMISSION, failed.problem)
        assertFalse(failed.canContinue)

        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.AwaitingPermission(v2), subject.state)
        assertEquals(List<UpdateCommand>(2) { UpdateCommand.OpenInstallPermission }, subject.commands)
        assertEquals(1, device.downloads)
    }

    @Test
    fun `a device without the setting lets the viewer go on`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.installsAllowed = false
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()

        subject.flow.onPermissionScreenUnavailable()
        runCurrent()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateProblem.INSTALL_UNAVAILABLE, failed.problem)
        assertTrue(failed.canContinue)

        subject.flow.onContinue()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(null, device.cleanUps.last())
    }

    @Test
    fun `a device without an installer lets the viewer go on`() = runTest {
        val subject = installing()
        subject.flow.onInstallerUnavailable()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateProblem.INSTALL_UNAVAILABLE, failed.problem)
        assertTrue(failed.canContinue)
    }

    @Test
    fun `an installer closed without installing keeps the current app and offers the retry`() = runTest {
        val subject = installing()
        subject.flow.onInstallerClosed()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateProblem.NOT_INSTALLED, failed.problem)
        assertFalse(failed.canContinue)

        subject.flow.onUpdate()
        runCurrent()
        assertEquals(1, subject.device.downloads)
        assertEquals(listOf(downloaded, verified), subject.device.verified)
        assertEquals(UpdateState.Installing(v2), subject.state)
        assertEquals(List<UpdateCommand>(2) { UpdateCommand.OpenInstaller(verified) }, subject.commands)
    }

    @Test
    fun `a retry whose kept package no longer passes downloads it again`() = runTest {
        val subject = installing()
        subject.flow.onInstallerClosed()
        subject.device.verifyResult = { file -> if (file == verified) null else verified }
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(2, subject.device.downloads)
        assertEquals(listOf(downloaded, verified, downloaded), subject.device.verified)
        assertEquals(UpdateState.Installing(v2), subject.state)
    }

    @Test
    fun `the viewer cannot go on past an update this device can install`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.downloadResult = null
        val subject = subject(device)
        subject.open()
        subject.flow.onContinue()
        assertEquals(UpdateState.Offered(v2), subject.state)
        subject.flow.onUpdate()
        runCurrent()
        subject.flow.onContinue()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.DOWNLOAD), subject.state)
    }

    @Test
    fun `results for a step that is not running are ignored`() = runTest {
        val subject = subject(FakeDevice(UpdateLookup.Available(v2)))
        subject.open()
        subject.flow.onInstallerClosed()
        subject.flow.onInstallerUnavailable()
        subject.flow.onPermissionScreenClosed()
        subject.flow.onPermissionScreenUnavailable()
        assertEquals(UpdateState.Offered(v2), subject.state)
    }

    // --- Later checks ---

    @Test
    fun `a release the viewer went on past is not offered again in this session, a newer one is`() = runTest {
        val subject = installing()
        subject.flow.onInstallerUnavailable()
        subject.flow.onContinue()
        assertEquals(UpdateState.Clear, subject.state)

        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(2, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)

        subject.device.lookup = UpdateLookup.Available(v3)
        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(UpdateState.Offered(v3), subject.state)
    }

    @Test
    fun `a withdrawn release lifts the block at the next check`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        val subject = subject(device)
        subject.open()
        device.lookup = UpdateLookup.UpToDate
        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `a later check that cannot reach the release keeps the block`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.downloadResult = null
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        device.lookup = UpdateLookup.Unreachable
        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(2, device.checks)
        assertEquals(UpdateState.Failed(v2, UpdateProblem.DOWNLOAD), subject.state)
    }

    @Test
    fun `a newer release replaces the one on offer`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        val subject = subject(device)
        subject.open()
        device.lookup = UpdateLookup.Available(v3)
        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(UpdateState.Offered(v3), subject.state)
    }

    @Test
    fun `nothing is checked while an update is being installed`() = runTest {
        val subject = installing()
        subject.device.lookup = UpdateLookup.UpToDate
        subject.returnAfter(CHECK_INTERVAL_MS * 2)
        assertEquals(1, subject.device.checks)
        assertEquals(UpdateState.Installing(v2), subject.state)
    }
}
