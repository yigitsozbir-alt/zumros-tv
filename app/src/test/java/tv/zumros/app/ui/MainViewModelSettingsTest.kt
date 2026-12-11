package tv.zumros.app.ui

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.playback.BufferProfile
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.data.settings.AspectMode
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.data.settings.ViewerPrefs
import tv.zumros.app.testing.MainDispatcherRule

class MainViewModelSettingsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val factory = FakePlaybackEngineFactory()
    private val settings = FakeSettingsStore()
    private val appliedProfiles = mutableListOf<BufferProfile>()

    @After
    fun tearDown() {
        stores.close()
    }

    private val stores by lazy { ViewModelStores(tempFolder.newFolder(), mainDispatcherRule.dispatcher) }

    private fun viewModel() = MainViewModel(
        settings = settings,
        playlists = PlaylistRepository(OkHttpClient(), tempFolder.newFolder(), mainDispatcherRule.dispatcher),
        lineups = stores.lineups,
        accounts = stores.accounts,
        engineFactory = factory,
        metrics = null,
        testPlaylist = { TEST_CHANNELS.byteInputStream() },
        clock = { 1_000_000L },
        computation = mainDispatcherRule.dispatcher,
        settleDelayMs = SETTLE_MS,
        recovery = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0),
        onBufferProfile = { appliedProfiles += it },
        deviceFacts = { DEVICE },
    )

    private fun TestScope.started(viewer: ViewerPrefs = ViewerPrefs()): MainViewModel {
        settings.value = Settings(testMode = true, viewer = viewer)
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `settings open from the channel list and Back returns to the list`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.onOpenChannelList()

        viewModel.onOpenSettings()
        runCurrent()

        val state = viewModel.uiState.value
        assertEquals(Overlay.SETTINGS, state.overlay)
        assertEquals(SettingsSection.DISPLAY, state.settings.section)
        assertEquals(DEVICE, state.settings.device)
        assertTrue(state.canGoBack)
        // The channel keeps playing behind the settings.
        assertEquals(1, factory.engines.size)
        assertEquals(listOf("asset:///t/1.m3u8"), factory.current.loads.map { it.url })

        viewModel.onBack()

        assertEquals(Overlay.CHANNEL_LIST, viewModel.uiState.value.overlay)
    }

    @Test
    fun `the section shown follows the one chosen and is forgotten when settings close`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.onOpenSettings()

        viewModel.onSettingsSection(SettingsSection.PLAYBACK)
        assertEquals(SettingsSection.PLAYBACK, viewModel.uiState.value.settings.section)

        viewModel.onBack()
        viewModel.onOpenSettings()
        assertEquals(SettingsSection.DISPLAY, viewModel.uiState.value.settings.section)
    }

    @Test
    fun `the picture's shape cycles through fit, fill and stretch and is saved`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        assertEquals(AspectMode.FIT, viewModel.uiState.value.viewer.aspectMode)

        viewModel.onCycleAspectMode()
        runCurrent()
        assertEquals(AspectMode.FILL, viewModel.uiState.value.viewer.aspectMode)
        assertEquals(AspectMode.FILL, settings.value.viewer.aspectMode)

        viewModel.onCycleAspectMode()
        viewModel.onCycleAspectMode()
        runCurrent()
        assertEquals(AspectMode.FIT, viewModel.uiState.value.viewer.aspectMode)
        // Nothing about the picture's shape touches the stream.
        assertEquals(1, factory.engines.size)
        assertEquals(1, factory.current.loads.size)
    }

    @Test
    fun `saved viewer choices are restored at the next start`() = runTest(mainDispatcherRule.dispatcher) {
        val saved = ViewerPrefs(aspectMode = AspectMode.STRETCH, bannerSeconds = 12, bufferProfile = BufferProfile.STABLE, clockAlways = true)

        val viewModel = started(saved)

        assertEquals(saved, viewModel.uiState.value.viewer)
        // The profile reaches the player before it is first created.
        assertEquals(listOf(BufferProfile.STABLE), appliedProfiles)
        assertEquals(1, factory.engines.size)
    }

    @Test
    fun `keeping the logo and the clock on screen is a choice that is saved`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        assertFalse(viewModel.uiState.value.viewer.clockAlways)

        viewModel.onToggleClockAlways()
        runCurrent()
        assertTrue(viewModel.uiState.value.viewer.clockAlways)
        assertTrue(settings.value.viewer.clockAlways)

        viewModel.onToggleClockAlways()
        runCurrent()
        assertFalse(viewModel.uiState.value.viewer.clockAlways)
        assertFalse(settings.value.viewer.clockAlways)
        // What is drawn over the picture never touches the stream.
        assertEquals(1, factory.engines.size)
        assertEquals(1, factory.current.loads.size)
    }

    @Test
    fun `the banner stays for the time chosen`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started(ViewerPrefs(bannerSeconds = 3))
        factory.events.onReady()
        runCurrent()

        viewModel.onShowInfo()
        advanceTimeBy(2_900)
        assertTrue(viewModel.uiState.value.showBanner)
        advanceTimeBy(200)
        assertFalse(viewModel.uiState.value.showBanner)

        viewModel.onCycleBannerSeconds()
        runCurrent()
        assertEquals(5, viewModel.uiState.value.viewer.bannerSeconds)
        assertEquals(5, settings.value.viewer.bannerSeconds)
        viewModel.onShowInfo()
        advanceTimeBy(4_900)
        assertTrue(viewModel.uiState.value.showBanner)
        advanceTimeBy(200)
        assertFalse(viewModel.uiState.value.showBanner)
    }

    @Test
    fun `the banner time wraps from the longest to the shortest`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started(ViewerPrefs(bannerSeconds = ViewerPrefs.BANNER_SECONDS.last()))

        viewModel.onCycleBannerSeconds()

        assertEquals(ViewerPrefs.BANNER_SECONDS.first(), viewModel.uiState.value.viewer.bannerSeconds)
    }

    @Test
    fun `a new buffer profile is saved and the playing channel restarts with it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        assertEquals(listOf(BufferProfile.BALANCED), appliedProfiles)

        viewModel.onCycleBufferProfile()
        runCurrent()

        assertEquals(BufferProfile.STABLE, viewModel.uiState.value.viewer.bufferProfile)
        assertEquals(BufferProfile.STABLE, settings.value.viewer.bufferProfile)
        assertEquals(listOf(BufferProfile.BALANCED, BufferProfile.STABLE), appliedProfiles)
        // A new player, built with the new profile, plays the same channel: never another one.
        assertEquals(2, factory.engines.size)
        assertEquals(listOf("asset:///t/1.m3u8"), factory.current.loads.map { it.url })
        assertEquals("id:one", viewModel.uiState.value.playingKey)
    }

    @Test
    fun `a buffer profile chosen while the app is in the background waits for the next start`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.onStop()

        viewModel.onCycleBufferProfile()
        runCurrent()

        assertEquals(1, factory.engines.size)
        viewModel.onStart()
        runCurrent()
        assertEquals(2, factory.engines.size)
        assertEquals(BufferProfile.STABLE, appliedProfiles.last())
    }

    @Test
    fun `a channel's information opens from the list and Back closes it`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.onOpenChannelList()

        viewModel.onShowChannelInfo("id:two")

        assertEquals(ChannelEditor.Info("id:two"), viewModel.uiState.value.guide.editor)
        viewModel.onBack()
        assertNull(viewModel.uiState.value.guide.editor)
        assertEquals(Overlay.CHANNEL_LIST, viewModel.uiState.value.overlay)
    }

    @Test
    fun `information about a channel that is not in the list opens nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.onOpenChannelList()

        viewModel.onShowChannelInfo("id:gone")

        assertNull(viewModel.uiState.value.guide.editor)
    }

    @Test
    fun `diagnostics name the server by its host only`() = runTest(mainDispatcherRule.dispatcher) {
        settings.value = Settings(testMode = true, server = "https://tv.example.com/api?key=secret", playlistUpdatedAtMs = 42)
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()

        viewModel.onOpenSettings()
        runCurrent()

        val shown = viewModel.uiState.value.settings
        assertEquals("tv.example.com", shown.serverHost)
        assertEquals(42L, shown.playlistUpdatedAtMs)
    }

    private companion object {
        const val SETTLE_MS = 300L

        val DEVICE = DeviceFacts(
            model = "Test TV",
            android = "14",
            apiLevel = 34,
            totalRamMb = 1024,
            memoryClassMb = 192,
            lowRam = true,
            display = DisplayFact(width = 1920, height = 1080, refreshRate = 60f),
            densityDpi = 320,
            videoDecoders = listOf(DecoderFact(codec = "video/avc", name = "test.avc.decoder", maxWidth = 1920, maxHeight = 1080, hardware = true)),
            appVersion = "1.0",
        )

        val TEST_CHANNELS = """
            #EXTM3U
            #EXTINF:-1 tvg-id="one" group-title="Test",One
            asset:///t/1.m3u8
            #EXTINF:-1 tvg-id="two" group-title="Test",Two
            asset:///t/2.m3u8
        """.trimIndent()
    }
}
