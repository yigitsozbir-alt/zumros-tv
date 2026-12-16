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
import tv.zumros.app.core.update.UpdateFlow.Companion.MIN_CHECK_GAP_MS
import tv.zumros.app.core.update.UpdateFlow.Companion.POSTPONE_MS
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
        var checkGate: CompletableDeferred<Unit>? = null
        var downloads = 0
        val downloadedOffers = mutableListOf<UpdateOffer>()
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
            checkGate?.await()
            return lookup
        }

        override suspend fun download(offer: UpdateOffer, onProgress: (DownloadProgress) -> Unit): File? {
            downloads++
            downloadedOffers += offer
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

    /** An update offered whose download failed: the screen shows TEKRAR DENE, and the next download works. */
    private fun TestScope.failedDownload(device: FakeDevice = FakeDevice(UpdateLookup.Available(v2))): Subject {
        device.downloadResult = null
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.DOWNLOAD), subject.state)
        device.downloadResult = downloaded
        return subject
    }

    /** An update offered whose package failed verification after its download. */
    private fun TestScope.failedVerification(device: FakeDevice = FakeDevice(UpdateLookup.Available(v2))): Subject {
        device.verifyResult = { null }
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.VERIFICATION), subject.state)
        return subject
    }

    /** The same update failed twice: its download, then the download TEKRAR DENE started again. */
    private fun TestScope.failedTwice(device: FakeDevice = FakeDevice(UpdateLookup.Available(v2))): Subject {
        val subject = failedDownload(device)
        device.downloadResult = null
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.DOWNLOAD, attempts = 2), subject.state)
        device.downloadResult = downloaded
        return subject
    }

    /** The network drops and comes back. */
    private fun TestScope.networkReturns(subject: Subject) {
        subject.online.value = false
        runCurrent()
        subject.online.value = true
        runCurrent()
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
        advanceTimeBy(MIN_CHECK_GAP_MS)
        networkReturns(subject)
        assertEquals(2, device.checks)
        assertEquals(UpdateState.Offered(v2), subject.state)
    }

    /** As a TV's Wi-Fi does when the app starts before it has connected. */
    @Test
    fun `the network coming back soon after a check asks once the gap has passed`() = runTest {
        val device = FakeDevice(UpdateLookup.Unreachable)
        val subject = subject(device)
        subject.open()
        device.lookup = UpdateLookup.Available(v2)
        advanceTimeBy(5_000)
        networkReturns(subject)
        assertEquals(1, device.checks)

        advanceTimeBy(MIN_CHECK_GAP_MS)
        assertEquals(2, device.checks)
        assertEquals(UpdateState.Offered(v2), subject.state)
    }

    /** No loop of requests: a connection that keeps dropping asks the release at most once per gap. */
    @Test
    fun `a network that keeps coming back asks the release at most once per gap`() = runTest {
        val device = FakeDevice(UpdateLookup.Unreachable)
        val subject = subject(device)
        subject.open()
        repeat(5) { networkReturns(subject) }
        assertEquals(1, device.checks)

        advanceTimeBy(MIN_CHECK_GAP_MS)
        assertEquals(2, device.checks)
        repeat(5) { networkReturns(subject) }
        advanceTimeBy(MIN_CHECK_GAP_MS - 10)
        assertEquals(2, device.checks)
        advanceTimeBy(20)
        assertEquals(3, device.checks)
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
        advanceTimeBy(MIN_CHECK_GAP_MS)
        networkReturns(subject)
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

        // The release's own package failed: downloading it again would fetch the same file.
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(1, device.downloads)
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

    // --- Trying again ---

    @Test
    fun `try again asks the release again before anything else`() = runTest {
        val subject = failedDownload()
        val gate = CompletableDeferred<Unit>()
        subject.device.checkGate = gate
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Checking(v2), subject.state)
        assertTrue(subject.state is UpdateState.Blocking)
        assertEquals(2, subject.device.checks)
        assertEquals(1, subject.device.downloads)

        gate.complete(Unit)
        runCurrent()
        assertEquals(2, subject.device.downloads)
        assertEquals(UpdateState.Installing(v2), subject.state)
    }

    @Test
    fun `presses while the release is asked again are ignored`() = runTest {
        val subject = failedDownload()
        subject.device.checkGate = CompletableDeferred()
        subject.flow.onUpdate()
        runCurrent()
        subject.flow.onUpdate()
        subject.flow.onContinue()
        subject.returnAfter(MIN_CHECK_GAP_MS)
        assertEquals(2, subject.device.checks)
        assertEquals(UpdateState.Checking(v2), subject.state)
    }

    @Test
    fun `try again after the release was withdrawn opens the app and removes the update's files`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.UpToDate
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(1, subject.device.downloads)
        assertEquals(listOf<File?>(null, null), subject.device.cleanUps)
    }

    @Test
    fun `try again that cannot reach the release says so, keeps the app closed and asks again at the next press`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.Unreachable
        subject.flow.onUpdate()
        runCurrent()
        // The second failure in a row: the viewer may also go on for now, as tested below.
        assertEquals(UpdateState.Failed(v2, UpdateProblem.CHECK, attempts = 2), subject.state)
        assertEquals(1, subject.device.downloads)

        subject.device.lookup = UpdateLookup.Available(v2)
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(3, subject.device.checks)
        assertEquals(2, subject.device.downloads)
        assertEquals(UpdateState.Installing(v2), subject.state)
    }

    @Test
    fun `try again with a newer release out downloads the newer one`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.Available(v3)
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(listOf(v2, v3), subject.device.downloadedOffers)
        assertEquals(UpdateState.Installing(v3), subject.state)
    }

    @Test
    fun `try again after the installer closed installs the kept package even without the release's answer`() = runTest {
        val subject = installing()
        subject.flow.onInstallerClosed()
        subject.device.lookup = UpdateLookup.Unreachable
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(1, subject.device.downloads)
        assertEquals(listOf(downloaded, verified), subject.device.verified)
        assertEquals(UpdateState.Installing(v2), subject.state)
    }

    @Test
    fun `try again after the installer closed opens the app when the release was withdrawn`() = runTest {
        val subject = installing()
        subject.flow.onInstallerClosed()
        subject.device.lookup = UpdateLookup.UpToDate
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(listOf(null, verified, null), subject.device.cleanUps)
        assertEquals(listOf<UpdateCommand>(UpdateCommand.OpenInstaller(verified)), subject.commands)
    }

    @Test
    fun `try again after a package failed verification opens the app when the release still offers that package`() = runTest {
        val subject = failedVerification()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(2, subject.device.checks)
        assertEquals(1, subject.device.downloads)
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `try again after a package failed verification opens the app even when the release cannot be reached`() = runTest {
        val subject = failedVerification()
        subject.device.lookup = UpdateLookup.Unreachable
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(1, subject.device.downloads)
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `try again after a package failed verification downloads a release that replaced the package`() = runTest {
        val subject = failedVerification()
        val fixed = v2.copy(sha256 = "c".repeat(64))
        subject.device.lookup = UpdateLookup.Available(fixed)
        subject.device.verifyResult = { verified }
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(listOf(v2, fixed), subject.device.downloadedOffers)
        assertEquals(UpdateState.Installing(fixed), subject.state)
    }

    @Test
    fun `a package that failed verification is not offered again in this session, a replaced one is`() = runTest {
        val subject = failedVerification()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)

        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(3, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)

        val fixed = v2.copy(sha256 = "c".repeat(64))
        subject.device.lookup = UpdateLookup.Available(fixed)
        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(UpdateState.Offered(fixed), subject.state)
        assertEquals(1, subject.device.downloads)
    }

    @Test
    fun `try again while a check is under way takes that check's answer`() = runTest {
        val subject = failedDownload()
        val gate = CompletableDeferred<Unit>()
        subject.device.checkGate = gate
        subject.returnAfter(MIN_CHECK_GAP_MS)
        assertEquals(2, subject.device.checks)
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Checking(v2), subject.state)

        subject.device.lookup = UpdateLookup.UpToDate
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `try again asks at once even while a check waits for the gap to pass`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.Unreachable
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.CHECK, attempts = 2), subject.state)
        // Within the gap after that check: the network's check waits for it to pass.
        networkReturns(subject)
        assertEquals(2, subject.device.checks)

        subject.device.lookup = UpdateLookup.UpToDate
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(3, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)

        advanceTimeBy(MIN_CHECK_GAP_MS * 2)
        assertEquals(3, subject.device.checks)
    }

    @Test
    fun `try again is answered even when the app leaves the screen meanwhile`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.UpToDate
        subject.flow.onUpdate()
        subject.flow.onHidden()
        runCurrent()
        assertEquals(2, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)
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
    fun `returning to the app while the update is on screen asks the release again`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        val subject = subject(device)
        subject.open()
        device.lookup = UpdateLookup.UpToDate
        subject.returnAfter(MIN_CHECK_GAP_MS - 10)
        assertEquals(1, device.checks)
        assertEquals(UpdateState.Offered(v2), subject.state)

        subject.returnAfter(20)
        assertEquals(2, device.checks)
        assertEquals(UpdateState.Clear, subject.state)
    }

    @Test
    fun `returning after a failure asks again, and a withdrawn release opens the app`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.UpToDate
        subject.returnAfter(MIN_CHECK_GAP_MS)
        assertEquals(2, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(1, subject.device.downloads)
    }

    @Test
    fun `returning after a package failed verification opens the app`() = runTest {
        val subject = failedVerification()
        subject.returnAfter(MIN_CHECK_GAP_MS)
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(1, subject.device.downloads)
    }

    @Test
    fun `checks the app makes by itself never download`() = runTest {
        val subject = failedDownload()
        subject.returnAfter(MIN_CHECK_GAP_MS)
        assertEquals(2, subject.device.checks)
        assertEquals(UpdateState.Failed(v2, UpdateProblem.DOWNLOAD), subject.state)

        subject.device.lookup = UpdateLookup.Available(v3)
        subject.returnAfter(MIN_CHECK_GAP_MS)
        assertEquals(UpdateState.Offered(v3), subject.state)
        assertEquals(1, subject.device.downloads)
    }

    @Test
    fun `a release that answers again turns a failed check back into the offer`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.Unreachable
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.CHECK, attempts = 2), subject.state)

        subject.device.lookup = UpdateLookup.Available(v2)
        advanceTimeBy(MIN_CHECK_GAP_MS)
        networkReturns(subject)
        assertEquals(3, subject.device.checks)
        assertEquals(UpdateState.Offered(v2), subject.state)
        assertEquals(1, subject.device.downloads)
    }

    @Test
    fun `a release the viewer went on past is not offered again in this session, a newer one is`() = runTest {
        val subject = installing()
        subject.flow.onInstallerUnavailable()
        subject.flow.onContinue()
        assertEquals(UpdateState.Clear, subject.state)

        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(2, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)
        // Not put off for a time like a failure: the device would only fail it again.
        subject.returnAfter(POSTPONE_MS)
        assertEquals(3, subject.device.checks)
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

    // --- Going on for now after the same failure again ---

    @Test
    fun `one failure keeps the update on screen with only the retry`() = runTest {
        val subject = failedDownload()
        val failed = subject.state as UpdateState.Failed
        assertEquals(1, failed.attempts)
        assertFalse(failed.canPostpone)
        assertFalse(failed.canContinue)
    }

    @Test
    fun `the same update failing again lets the viewer go on for now`() = runTest {
        val subject = failedTwice()
        val failed = subject.state as UpdateState.Failed
        assertTrue(failed.canPostpone)
        assertTrue(failed.canContinue)
    }

    @Test
    fun `going on for now opens the app, installs nothing and removes the update's files`() = runTest {
        val subject = failedTwice()
        val cleanUps = subject.device.cleanUps.size
        subject.flow.onContinue()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(emptyList<UpdateCommand>(), subject.commands)
        assertEquals(emptyList<File>(), subject.device.verified)
        assertEquals(listOf<File?>(null), subject.device.cleanUps.drop(cleanUps))
    }

    @Test
    fun `an update put off comes back once its time has passed, and is still verified before the installer`() = runTest {
        val subject = failedTwice()
        subject.flow.onContinue()
        runCurrent()

        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(3, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)

        subject.returnAfter(POSTPONE_MS - CHECK_INTERVAL_MS - 1)
        assertEquals(4, subject.device.checks)
        assertEquals(UpdateState.Clear, subject.state)

        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(5, subject.device.checks)
        assertEquals(UpdateState.Offered(v2), subject.state)

        subject.flow.onUpdate()
        runCurrent()
        assertEquals(listOf(downloaded), subject.device.verified)
        assertEquals(listOf<UpdateCommand>(UpdateCommand.OpenInstaller(verified)), subject.commands)
        assertEquals(UpdateState.Installing(v2), subject.state)
    }

    @Test
    fun `an update put off is offered again at once when the app opens anew`() = runTest {
        val first = failedTwice()
        first.flow.onContinue()
        runCurrent()

        val next = subject(first.device)
        next.open()
        assertEquals(UpdateState.Offered(v2), next.state)
    }

    @Test
    fun `a newer release is offered at once while an older one is put off`() = runTest {
        val subject = failedTwice()
        subject.flow.onContinue()
        runCurrent()
        subject.device.lookup = UpdateLookup.Available(v3)
        subject.returnAfter(CHECK_INTERVAL_MS)
        assertEquals(UpdateState.Offered(v3), subject.state)
    }

    @Test
    fun `a newer release has to fail twice itself before it can be put off`() = runTest {
        val subject = failedTwice()
        subject.flow.onContinue()
        runCurrent()
        subject.device.lookup = UpdateLookup.Available(v3)
        subject.device.downloadResult = null
        subject.returnAfter(CHECK_INTERVAL_MS)
        subject.flow.onUpdate()
        runCurrent()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateState.Failed(v3, UpdateProblem.DOWNLOAD), failed)
        assertFalse(failed.canContinue)
    }

    @Test
    fun `an update that comes back and fails once more can be put off again at once`() = runTest {
        val subject = failedTwice()
        subject.flow.onContinue()
        runCurrent()
        subject.device.downloadResult = null
        subject.returnAfter(POSTPONE_MS)
        assertEquals(UpdateState.Offered(v2), subject.state)

        subject.flow.onUpdate()
        runCurrent()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateState.Failed(v2, UpdateProblem.DOWNLOAD, attempts = 3), failed)
        assertTrue(failed.canContinue)
    }

    @Test
    fun `a withdrawn release starts the count again`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.UpToDate
        subject.returnAfter(MIN_CHECK_GAP_MS)
        assertEquals(UpdateState.Clear, subject.state)

        subject.device.lookup = UpdateLookup.Available(v2)
        subject.device.downloadResult = null
        subject.returnAfter(CHECK_INTERVAL_MS)
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Failed(v2, UpdateProblem.DOWNLOAD), subject.state)
    }

    @Test
    fun `Android's setting refused again lets the viewer go on, and nothing reaches the installer`() = runTest {
        val device = FakeDevice(UpdateLookup.Available(v2))
        device.installsAllowed = false
        val subject = subject(device)
        subject.open()
        subject.flow.onUpdate()
        runCurrent()
        subject.flow.onPermissionScreenClosed()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.AwaitingPermission(v2), subject.state)
        subject.flow.onPermissionScreenClosed()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateState.Failed(v2, UpdateProblem.PERMISSION, attempts = 2), failed)
        assertTrue(failed.canContinue)

        subject.flow.onContinue()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(List<UpdateCommand>(2) { UpdateCommand.OpenInstallPermission }, subject.commands)
        assertEquals(null, device.cleanUps.last())
    }

    @Test
    fun `Android's installer closing again lets the viewer go on, and the package is not handed over again`() = runTest {
        val subject = installing()
        subject.flow.onInstallerClosed()
        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Installing(v2), subject.state)
        subject.flow.onInstallerClosed()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateState.Failed(v2, UpdateProblem.NOT_INSTALLED, attempts = 2), failed)
        assertTrue(failed.canContinue)

        subject.flow.onContinue()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(List<UpdateCommand>(2) { UpdateCommand.OpenInstaller(verified) }, subject.commands)
        assertEquals(null, subject.device.cleanUps.last())
    }

    @Test
    fun `a release that cannot be asked at the retry lets the viewer go on, as the second failure`() = runTest {
        val subject = failedDownload()
        subject.device.lookup = UpdateLookup.Unreachable
        subject.flow.onUpdate()
        runCurrent()
        assertTrue((subject.state as UpdateState.Failed).canContinue)

        subject.flow.onContinue()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(emptyList<UpdateCommand>(), subject.commands)
    }

    @Test
    fun `a package that failed verification is never put off, and the retry opens the app without it`() = runTest {
        val subject = failedDownload()
        subject.device.verifyResult = { null }
        subject.flow.onUpdate()
        runCurrent()
        val failed = subject.state as UpdateState.Failed
        assertEquals(UpdateState.Failed(v2, UpdateProblem.VERIFICATION, attempts = 2), failed)
        assertFalse(failed.canPostpone)
        assertFalse(failed.canContinue)
        subject.flow.onContinue()
        assertEquals(failed, subject.state)

        subject.flow.onUpdate()
        runCurrent()
        assertEquals(UpdateState.Clear, subject.state)
        assertEquals(emptyList<UpdateCommand>(), subject.commands)
    }

    @Test
    fun `a device that cannot install lets the viewer go on from the first failure, for the session`() = runTest {
        val subject = installing()
        subject.flow.onInstallerUnavailable()
        val failed = subject.state as UpdateState.Failed
        assertEquals(1, failed.attempts)
        assertFalse(failed.canPostpone)
        assertTrue(failed.canContinue)
    }
}
