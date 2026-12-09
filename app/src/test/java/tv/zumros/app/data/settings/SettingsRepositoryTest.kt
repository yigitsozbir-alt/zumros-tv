package tv.zumros.app.data.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
    fun `a cleared last channel is gone, and the other settings stay`() = runTest(dispatcher) {
        val repository = repository()
        repository.setLastChannel(
            LastChannel("id:news", 7, "News", "Info", "https://live.example.com/news.m3u8", "TestAgent/1.0", null, false),
        )
        repository.setBandwidthEstimate(6_000_000)

        repository.clearLastChannel()

        val settings = repository.load()
        assertNull(settings.lastChannel)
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
    fun `importing a playlist url makes it the source`() = runTest(dispatcher) {
        val repository = repository()

        repository.setPlaylist("https://lists.example.com/tv.m3u", updatedAtMs = 42)

        assertEquals(SourceKind.M3U_URL, repository.load().source)
    }

    @Test
    fun `signing in to an xtream account makes it the source and leaves test mode`() = runTest(dispatcher) {
        val repository = repository()
        repository.setPlaylist("https://lists.example.com/tv.m3u", updatedAtMs = 42)
        repository.enterTestMode()

        repository.setXtreamSource(updatedAtMs = 99)

        val settings = repository.load()
        assertEquals(SourceKind.XTREAM, settings.source)
        assertFalse(settings.testMode)
        assertEquals(99L, settings.playlistUpdatedAtMs)
        // Kept so the playlist form can offer it again.
        assertEquals("https://lists.example.com/tv.m3u", settings.playlistUrl)
    }

    @Test
    fun `importing a playlist url after an xtream sign-in switches the source back`() = runTest(dispatcher) {
        val repository = repository()
        repository.setXtreamSource(updatedAtMs = 99)

        repository.setPlaylist("https://lists.example.com/tv.m3u", updatedAtMs = 100)

        assertEquals(SourceKind.M3U_URL, repository.load().source)
    }

    @Test
    fun `a playlist url saved before source kinds existed is read as a url source`() = runTest(dispatcher) {
        file = File(tempFolder.root, "settings.preferences_pb")
        val dataStore = SettingsRepository.createDataStore(storeScope) { file }
        dataStore.edit { it[stringPreferencesKey("playlist_url")] = "https://lists.example.com/tv.m3u" }

        assertEquals(SourceKind.M3U_URL, SettingsRepository(dataStore).load().source)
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
