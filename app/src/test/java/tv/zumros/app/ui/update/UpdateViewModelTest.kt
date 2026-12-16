package tv.zumros.app.ui.update

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tv.zumros.app.core.update.DownloadProgress
import tv.zumros.app.core.update.UpdateDevice
import tv.zumros.app.core.update.UpdateFlow.Companion.FIRST_CHECK_DELAY_MS
import tv.zumros.app.core.update.UpdateLookup
import tv.zumros.app.core.update.UpdateOffer
import tv.zumros.app.core.update.UpdateProblem
import tv.zumros.app.core.update.UpdateState
import tv.zumros.app.testing.MainDispatcherRule
import java.io.File

class UpdateViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val offer = UpdateOffer(
        tag = "v0.2.0",
        versionCode = 2,
        versionName = "0.2.0",
        sha256 = "a".repeat(64),
        certificateSha256 = "b".repeat(64),
        apkUrl = "https://github.com/example-owner/example-app/releases/download/v0.2.0/app-release.apk",
    )

    private class Device(private val offer: UpdateOffer) : UpdateDevice {
        val downloadGate = CompletableDeferred<Unit>()
        var downloads = 0
        var downloadCancelled = false

        override suspend fun check() = UpdateLookup.Available(offer)

        override suspend fun download(offer: UpdateOffer, onProgress: (DownloadProgress) -> Unit): File? {
            downloads++
            try {
                downloadGate.await()
            } catch (e: CancellationException) {
                downloadCancelled = true
                throw e
            }
            return File("updates/download.tmp")
        }

        override suspend fun verify(offer: UpdateOffer, file: File) = File("updates/zumros-2.apk")

        override suspend fun cleanUp(keep: File?) = Unit

        override fun canRequestInstalls() = true
    }

    private val store = ViewModelStore()

    private fun TestScope.updates(device: Device): UpdateViewModel {
        val factory = viewModelFactory {
            initializer { UpdateViewModel(device, clock = { testScheduler.currentTime }, online = flowOf(true)) }
        }
        return ViewModelProvider.create(store, factory)[UpdateViewModel::class]
    }

    private fun TestScope.offered(device: Device): UpdateViewModel {
        val updates = updates(device)
        updates.flow.onVisible()
        advanceTimeBy(FIRST_CHECK_DELAY_MS + 1)
        assertEquals(UpdateState.Offered(offer), updates.flow.state.value)
        return updates
    }

    @Test
    fun `the screen's two actions reach the update`() = runTest(mainDispatcherRule.dispatcher) {
        val device = Device(offer)
        val updates = offered(device)

        updates.onUpdate()
        device.downloadGate.complete(Unit)
        runCurrent()
        assertEquals(UpdateState.Installing(offer), updates.flow.state.value)

        updates.flow.onInstallerUnavailable()
        assertEquals(UpdateState.Failed(offer, UpdateProblem.INSTALL_UNAVAILABLE), updates.flow.state.value)
        updates.onContinue()
        assertEquals(UpdateState.Clear, updates.flow.state.value)
    }

    @Test
    fun `a download in progress ends with the ViewModel`() = runTest(mainDispatcherRule.dispatcher) {
        val device = Device(offer)
        val updates = offered(device)
        updates.onUpdate()
        runCurrent()
        assertEquals(1, device.downloads)

        store.clear()
        runCurrent()
        assertTrue(device.downloadCancelled)
    }
}
