package tv.zumros.app.ui

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playlist.PlaylistError
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.FakeAccountService.Companion.catalogOf
import tv.zumros.app.ui.FakeAccountService.Companion.m3u

class MainViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val factory = FakePlaybackEngineFactory()
    private val settings = FakeSettingsStore()
    private var now = 1_000_000L

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        stores.close()
        runCatching { server.shutdown() }
    }

    private val stores by lazy { ViewModelStores(tempFolder.newFolder(), mainDispatcherRule.dispatcher) }

    private fun viewModel(testPlaylist: String? = FOUR_TEST_CHANNELS) = MainViewModel(
        settings = settings,
        playlists = PlaylistRepository(OkHttpClient(), tempFolder.newFolder(), mainDispatcherRule.dispatcher),
        lineups = stores.lineups,
        accounts = stores.accounts,
        engineFactory = factory,
        metrics = null,
        testPlaylist = testPlaylist?.let { text -> { text.byteInputStream() } },
        clock = { now },
        computation = mainDispatcherRule.dispatcher,
        settleDelayMs = SETTLE_MS,
        // The fake engine never reports ready, so start and stall timeouts stay off here.
        recovery = NO_WATCHDOG,
    )

    private fun TestScope.startedInTestMode(): MainViewModel {
        settings.value = Settings(testMode = true)
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    private val loadedUrls get() = factory.current.loads.map { it.url }

    @Test
    fun `cold start resumes the last channel before its playlist is downloaded`() = runTest(mainDispatcherRule.dispatcher) {
        stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
        settings.value = Settings(activeSourceId = "s1", lastChannel = LAST_CHANNEL)
        server.enqueue(MockResponse().setBody(NEWS_PLAYLIST))
        val viewModel = viewModel()

        viewModel.onStart()
        advanceUntilIdle()

        // Resumed first; the download found the same channel at the same address, so it played on.
        assertEquals(listOf(LAST_CHANNEL.streamUrl), loadedUrls)
        val state = viewModel.uiState.value
        assertEquals("News", state.tuned?.name)
        assertEquals(LAST_CHANNEL.key, state.playingKey)
        assertEquals(Overlay.NONE, state.overlay)
    }

    @Test
    fun `first run without an account opens the sign-in screen and plays nothing`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()

        assertEquals(Overlay.SIGN_IN, viewModel.uiState.value.overlay)
        assertTrue(factory.current.loads.isEmpty())
        assertFalse(viewModel.uiState.value.canGoBack)
    }

    @Test
    fun `a loaded playlist with nothing playing tunes its first channel`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()

        assertEquals(listOf("asset:///t/1.m3u8"), loadedUrls)
        assertEquals(4, viewModel.uiState.value.channels.size)
        assertEquals(Overlay.NONE, viewModel.uiState.value.overlay)
    }

    @Test
    fun `channel up updates the banner at once and loads after the settle delay`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()

        viewModel.onChannelStep(+1)
        runCurrent()

        assertEquals("Two", viewModel.uiState.value.tuned?.name)
        assertTrue(viewModel.uiState.value.showBanner)
        assertEquals(listOf("asset:///t/1.m3u8"), loadedUrls)

        advanceTimeBy(SETTLE_MS + 1)
        assertEquals(listOf("asset:///t/1.m3u8", "asset:///t/2.m3u8"), loadedUrls)
        assertEquals("id:two", viewModel.uiState.value.playingKey)
    }

    @Test
    fun `channels skipped while zapping are never loaded`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()

        repeat(3) {
            viewModel.onChannelStep(+1)
            advanceTimeBy(SETTLE_MS / 2)
        }
        advanceTimeBy(SETTLE_MS + 1)

        assertEquals(listOf("asset:///t/1.m3u8", "asset:///t/4.m3u8"), loadedUrls)
    }

    @Test
    fun `channel down from the first channel wraps to the last`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()

        viewModel.onChannelStep(-1)
        advanceTimeBy(SETTLE_MS + 1)

        assertEquals("Four", viewModel.uiState.value.tuned?.name)
        assertEquals("asset:///t/4.m3u8", loadedUrls.last())
    }

    @Test
    fun `selecting a channel in the list plays it at once and closes the list`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()
        assertEquals(Overlay.CHANNEL_LIST, viewModel.uiState.value.overlay)

        viewModel.onChannelSelected("id:three")
        runCurrent()

        assertEquals("asset:///t/3.m3u8", loadedUrls.last())
        assertEquals(Overlay.NONE, viewModel.uiState.value.overlay)
        assertEquals("id:three", viewModel.uiState.value.playingKey)
    }

    @Test
    fun `back closes the channel list`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        assertTrue(viewModel.uiState.value.canGoBack)
        viewModel.onBack()

        assertEquals(Overlay.NONE, viewModel.uiState.value.overlay)
        assertFalse(viewModel.uiState.value.canGoBack)
    }

    @Test
    fun `channel up from a failed channel plays the next one`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        // An HTTP error is retried once before the error panel shows.
        factory.events.onError(2005)
        advanceTimeBy(NO_WATCHDOG.retryDelaysMs[0] + 1)
        factory.events.onError(2005)
        runCurrent()
        assertEquals(PlaybackStatus.Failed(PlaybackError.CHANNEL_UNAVAILABLE), viewModel.uiState.value.playback.status)

        viewModel.onChannelStep(+1)
        advanceTimeBy(SETTLE_MS + 1)

        assertEquals("asset:///t/2.m3u8", loadedUrls.last())
        assertEquals(PlaybackStatus.Preparing, viewModel.uiState.value.playback.status)
    }

    @Test
    fun `a source that fails to download says why, with nothing to go back to`() = runTest(mainDispatcherRule.dispatcher) {
        stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
        server.enqueue(MockResponse().setResponseCode(404))
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(Overlay.SOURCES, state.overlay)
        assertEquals(SourceStatus.Failed(PlaylistError.Http(404)), state.sourceStatus)
        assertFalse(state.canGoBack)
        assertNull(settings.value.activeSourceId)
    }

    @Test
    fun `the account's only source opens on its own and tunes its first channel`() = runTest(mainDispatcherRule.dispatcher) {
        server.enqueue(
            MockResponse().setBody(
                "#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://live.example.com/a.m3u8\n" +
                    "#EXTINF:-1 tvg-id=\"b\",Beta\nhttps://live.example.com/b.m3u8\n",
            ),
        )
        stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(Overlay.NONE, state.overlay)
        assertNull(state.sourceStatus)
        assertEquals("s1", state.activeSourceId)
        assertEquals("s1", settings.value.activeSourceId)
        assertEquals(now, settings.value.playlistUpdatedAtMs)
        assertEquals(listOf("https://live.example.com/a.m3u8"), loadedUrls)
    }

    @Test
    fun `stop releases the player and saves the channel that played and the bandwidth estimate`() =
        runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onChannelStep(+1)
        advanceTimeBy(SETTLE_MS + 1)
        factory.firstFrame()
        factory.events.onBandwidthEstimate(9_000_000)

        viewModel.onStop()
        advanceUntilIdle()

        assertTrue(factory.current.released)
        assertEquals("id:two", settings.value.lastChannel?.key)
        assertEquals(9_000_000L, settings.value.bandwidthEstimateBps)
    }

    @Test
    fun `a channel still settling when the app stops is the one resumed, and is saved only once it plays`() =
        runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        factory.firstFrame()
        viewModel.onChannelStep(+1)

        viewModel.onStop()
        advanceUntilIdle()
        assertEquals("id:one", settings.value.lastChannel?.key)

        viewModel.onStart()
        assertEquals(2, factory.engines.size)
        assertEquals(listOf("asset:///t/2.m3u8"), loadedUrls)
        factory.firstFrame()
        runCurrent()
        assertEquals("id:two", settings.value.lastChannel?.key)
    }

    @Test
    fun `the saved bandwidth estimate seeds the player`() = runTest(mainDispatcherRule.dispatcher) {
        settings.value = Settings(testMode = true, bandwidthEstimateBps = 7_500_000)
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()

        assertEquals(listOf<Long?>(7_500_000), factory.seeds)
        assertTrue(viewModel.uiState.value.testMode)
    }

    // --- A mandatory update in front of the app ---

    @Test
    fun `a mandatory update releases the player and the channel plays again once it lets go`() =
        runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        factory.firstFrame()

        viewModel.holdPlayback(true)
        advanceUntilIdle()
        assertTrue(factory.current.released)
        assertEquals("id:one", settings.value.lastChannel?.key)

        viewModel.holdPlayback(false)
        advanceUntilIdle()
        assertEquals(2, factory.engines.size)
        assertEquals(listOf("asset:///t/1.m3u8"), loadedUrls)
    }

    @Test
    fun `a channel still settling when an update arrives is the one that plays after it`() =
        runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        factory.firstFrame()
        viewModel.onChannelStep(+1)

        viewModel.holdPlayback(true)
        advanceUntilIdle()
        assertEquals(1, factory.engines.size)

        viewModel.holdPlayback(false)
        advanceUntilIdle()
        assertEquals(listOf("asset:///t/2.m3u8"), loadedUrls)
    }

    @Test
    fun `an update found before the app restored keeps the player off until it lets go`() =
        runTest(mainDispatcherRule.dispatcher) {
        settings.value = Settings(testMode = true)
        val viewModel = viewModel()
        viewModel.holdPlayback(true)
        viewModel.onStart()
        advanceUntilIdle()
        assertTrue(factory.engines.isEmpty())

        viewModel.holdPlayback(false)
        advanceUntilIdle()
        assertEquals(1, factory.engines.size)
        assertEquals(listOf("asset:///t/1.m3u8"), loadedUrls)
    }

    @Test
    fun `returning to the app behind an update starts no player`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.holdPlayback(true)
        viewModel.onStop()
        viewModel.onStart()
        advanceUntilIdle()

        assertEquals(1, factory.engines.size)
        assertTrue(factory.current.released)
    }

    @Test
    fun `an update that lets go while the app is away starts the player only when the app returns`() =
        runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.holdPlayback(true)
        viewModel.onStop()

        viewModel.holdPlayback(false)
        advanceUntilIdle()
        assertEquals(1, factory.engines.size)

        viewModel.onStart()
        advanceUntilIdle()
        assertEquals(2, factory.engines.size)
        assertEquals(listOf("asset:///t/1.m3u8"), loadedUrls)
    }

    @Test
    fun `a new buffer profile behind an update waits for it to let go`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.holdPlayback(true)

        viewModel.onCycleBufferProfile()
        advanceUntilIdle()
        assertEquals(1, factory.engines.size)
        assertTrue(factory.current.released)
    }

    private companion object {
        val NO_WATCHDOG = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0)
        const val SETTLE_MS = 300L

        val LAST_CHANNEL = LastChannel(
            key = "id:news",
            number = 7,
            name = "News",
            group = "Info",
            streamUrl = "https://live.example.com/news.m3u8",
            userAgent = null,
            referrer = null,
            drmProtected = false,
            sourceId = "s1",
        )

        val NEWS_PLAYLIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="news" group-title="Info",News
            https://live.example.com/news.m3u8
            #EXTINF:-1 tvg-id="sport",Sport
            https://live.example.com/sport.m3u8
        """.trimIndent()

        val FOUR_TEST_CHANNELS = """
            #EXTM3U
            #EXTINF:-1 tvg-id="one" group-title="Test",One
            asset:///t/1.m3u8
            #EXTINF:-1 tvg-id="two" group-title="Test",Two
            asset:///t/2.m3u8
            #EXTINF:-1 tvg-id="three" group-title="Test",Three
            asset:///t/3.m3u8
            #EXTINF:-1 tvg-id="four" group-title="Test",Four
            asset:///t/4.m3u8
        """.trimIndent()
    }
}
