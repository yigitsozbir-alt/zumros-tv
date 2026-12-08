package tv.zumros.app.data.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dispatcher = UnconfinedTestDispatcher()
    private val storeScope = CoroutineScope(dispatcher + Job())
    private lateinit var file: File

    private fun repository(): SettingsRepository {
        if (!::file.isInitialized) file = File(tempFolder.root, "settings.preferences_pb")
        return SettingsRepository(SettingsRepository.createDataStore(storeScope) { file })
    }

    @After
    fun tearDown() {
        storeScope.cancel()
    }

    @Test
    fun `empty store yields defaults`() = runTest(dispatcher) {
        val settings = repository().load()
        assertEquals(Settings(), settings)
    }

    @Test
    fun `last channel round-trips, including absent optional fields`() = runTest(dispatcher) {
        val repository = repository()
        val channel = LastChannel(
            key = "id:news",
            number = 7,
            name = "News",
            group = null,
            streamUrl = "https://live.example.com/news.m3u8",
            userAgent = "TestAgent/1.0",
            referrer = null,
            drmProtected = false,
        )

        repository.setLastChannel(channel)
        repository.setBandwidthEstimate(6_000_000)

        val settings = repository.load()
        assertEquals(channel, settings.lastChannel)
        assertEquals(6_000_000L, settings.bandwidthEstimateBps)
    }

    @Test
    fun `importing a playlist leaves test mode`() = runTest(dispatcher) {
        val repository = repository()
        repository.enterTestMode()
        assertTrue(repository.load().testMode)

        repository.setPlaylist("https://lists.example.com/tv.m3u", updatedAtMs = 42)

        val settings = repository.load()
        assertFalse(settings.testMode)
        assertEquals("https://lists.example.com/tv.m3u", settings.playlistUrl)
        assertEquals(42L, settings.playlistUpdatedAtMs)
    }

    @Test
    fun `a corrupt settings file is replaced by defaults`() = runTest(dispatcher) {
        file = File(tempFolder.root, "settings.preferences_pb")
        file.writeBytes(byteArrayOf(0x7f, 0x01, 0x02, 0x03, 0x04))

        val settings = repository().load()

        assertNull(settings.playlistUrl)
        assertNull(settings.lastChannel)
    }
}
