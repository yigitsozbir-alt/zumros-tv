package tv.zumros.app.data.settings

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
import tv.zumros.app.core.playback.BufferProfile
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
            sourceId = "s1",
        )

        repository.setLastChannel(channel)
        repository.setBandwidthEstimate(6_000_000)

        val settings = repository.load()
        assertEquals(channel, settings.lastChannel)
        assertEquals(6_000_000L, settings.bandwidthEstimateBps)
    }

    @Test
    fun `a signed channel keeps its token service, and the next channel without one drops it`() = runTest(dispatcher) {
        val repository = repository()
        val signed = LastChannel(
            key = "id:signed",
            number = 3,
            name = "Signed",
            group = null,
            streamUrl = "https://player.example.com/getvideo/channel",
            userAgent = null,
            referrer = "https://www.example.com/",
            drmProtected = false,
            sourceId = "s1",
            tokenUrl = "https://token.example.com/secure?123456",
        )

        repository.setLastChannel(signed)
        assertEquals(signed, repository.load().lastChannel)

        val plain = LastChannel("id:news", 7, "News", null, "https://live.example.com/news.m3u8", null, null, false, "s1")
        repository.setLastChannel(plain)
        assertEquals(plain, repository.load().lastChannel)
    }

    @Test
    fun `a cleared last channel is gone, and the other settings stay`() = runTest(dispatcher) {
        val repository = repository()
        repository.setLastChannel(
            LastChannel("id:news", 7, "News", "Info", "https://live.example.com/news.m3u8", "TestAgent/1.0", null, false, "s1"),
        )
        repository.setBandwidthEstimate(6_000_000)

        repository.clearLastChannel()

        val settings = repository.load()
        assertNull(settings.lastChannel)
        assertEquals(6_000_000L, settings.bandwidthEstimateBps)
    }

    @Test
    fun `choosing a catalog source leaves test mode`() = runTest(dispatcher) {
        val repository = repository()
        repository.enterTestMode()
        assertTrue(repository.load().testMode)

        repository.setActiveSource("s1", updatedAtMs = 42)

        val settings = repository.load()
        assertFalse(settings.testMode)
        assertEquals("s1", settings.activeSourceId)
        assertEquals(42L, settings.playlistUpdatedAtMs)
    }

    @Test
    fun `a new download of the source only moves its time`() = runTest(dispatcher) {
        val repository = repository()
        repository.setActiveSource("s1", updatedAtMs = 42)

        repository.setPlaylistUpdated(99)

        val settings = repository.load()
        assertEquals("s1", settings.activeSourceId)
        assertEquals(99L, settings.playlistUpdatedAtMs)
    }

    @Test
    fun `a playlist address an earlier version saved is dropped once a catalog source is chosen`() = runTest(dispatcher) {
        file = File(tempFolder.root, "settings.preferences_pb")
        val dataStore = SettingsRepository.createDataStore(storeScope) { file }
        dataStore.edit {
            it[stringPreferencesKey("playlist_url")] = "https://lists.example.com/tv.m3u"
            it[stringPreferencesKey("source_kind")] = "M3U_URL"
        }

        SettingsRepository(dataStore).setActiveSource("s1", updatedAtMs = 42)

        val prefs = dataStore.data.first()
        assertNull(prefs[stringPreferencesKey("playlist_url")])
        assertNull(prefs[stringPreferencesKey("source_kind")])
    }

    @Test
    fun `signing out forgets the source, its channel and test mode, and keeps the server and bandwidth`() = runTest(dispatcher) {
        val repository = repository()
        repository.setServer("https://tv.example.com")
        repository.setBandwidthEstimate(6_000_000)
        repository.setActiveSource("s1", updatedAtMs = 42)
        repository.setLastChannel(LastChannel("id:news", 7, "News", null, "https://live.example.com/news.m3u8", null, null, false, "s1"))
        repository.enterTestMode()

        repository.clearAccountData()

        assertEquals(
            Settings(server = "https://tv.example.com", bandwidthEstimateBps = 6_000_000),
            repository.load(),
        )
    }

    @Test
    fun `a session is remembered by default, and a choice not to remember outlives signing out`() = runTest(dispatcher) {
        val repository = repository()
        assertTrue(repository.load().rememberSession)

        repository.setRememberSession(false)
        repository.clearAccountData()

        assertFalse(repository.load().rememberSession)
        repository.setRememberSession(true)
        assertTrue(repository.load().rememberSession)
    }

    @Test
    fun `viewer choices round-trip and outlive signing out`() = runTest(dispatcher) {
        val repository = repository()
        assertEquals(ViewerPrefs(), repository.load().viewer)

        val chosen = ViewerPrefs(aspectMode = AspectMode.FILL, bannerSeconds = 8, bufferProfile = BufferProfile.STABLE, clockAlways = true)
        repository.setViewerPrefs(chosen)
        repository.clearAccountData()

        assertEquals(chosen, repository.load().viewer)
        // Turned off again, it is not left behind as on.
        repository.setViewerPrefs(chosen.copy(clockAlways = false))
        assertFalse(repository.load().viewer.clockAlways)
    }

    @Test
    fun `viewer values this version does not know fall back to the defaults`() = runTest(dispatcher) {
        file = File(tempFolder.root, "settings.preferences_pb")
        val store = SettingsRepository.createDataStore(storeScope) { file }
        store.edit {
            it[stringPreferencesKey("aspect_mode")] = "PANORAMA"
            it[intPreferencesKey("banner_seconds")] = 99
            it[stringPreferencesKey("buffer_profile")] = "TURBO"
        }

        assertEquals(ViewerPrefs(), SettingsRepository(store).load().viewer)
    }

    @Test
    fun `a corrupt settings file is replaced by defaults`() = runTest(dispatcher) {
        file = File(tempFolder.root, "settings.preferences_pb")
        file.writeBytes(byteArrayOf(0x7f, 0x01, 0x02, 0x03, 0x04))

        val settings = repository().load()

        assertEquals(Settings(), settings)
    }
}
