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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.FakeAccountService.Companion.catalogOf
import tv.zumros.app.ui.FakeAccountService.Companion.m3u

/**
 * The last channel is the last one that actually played, saved when it did, and a saved
 * channel the playlist no longer has is neither kept playing nor replaced by another one.
 * The first-run case (no account opens the sign-in screen) is in [MainViewModelTest].
 */
class MainViewModelStartupTest {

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

    private fun viewModel() = MainViewModel(
        settings = settings,
        playlists = PlaylistRepository(OkHttpClient(), tempFolder.newFolder(), mainDispatcherRule.dispatcher),
        lineups = stores.lineups,
        accounts = stores.accounts,
        engineFactory = factory,
        metrics = null,
        testPlaylist = { FOUR_TEST_CHANNELS.byteInputStream() },
        clock = { now },
        computation = mainDispatcherRule.dispatcher,
        settleDelayMs = SETTLE_MS,
        recovery = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0),
    )

    private fun TestScope.started(saved: Settings = Settings(testMode = true)): MainViewModel {
        settings.value = saved
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.firstFrame() {
        factory.firstFrame()
        runCurrent()
    }

    private val loadedUrls get() = factory.current.loads.map { it.url }

    // --- When the last channel is saved ---

    @Test
    fun `a channel is saved as soon as its first frame shows, without waiting for the app to stop`() =
        runTest(mainDispatcherRule.dispatcher) {
            started()
            assertNull(settings.value.lastChannel)

            firstFrame()

            assertEquals("id:one", settings.value.lastChannel?.key)
            assertEquals("asset:///t/1.m3u8", settings.value.lastChannel?.streamUrl)
        }

    @Test
    fun `a tuned channel that never shows a frame is not saved, and the last one that did stays saved`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started()
            firstFrame()

            viewModel.onChannelStep(+1)
            advanceTimeBy(SETTLE_MS + 1)
            assertEquals("asset:///t/2.m3u8", loadedUrls.last())
            viewModel.onStop()
            advanceUntilIdle()

            assertEquals("id:one", settings.value.lastChannel?.key)
        }

    @Test
    fun `a late frame from the previous channel's load does not save the channel tuned after it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started()
            firstFrame()
            val previousLoad = factory.current.loads.last().load

            viewModel.onChannelSelected("id:three")
            runCurrent()
            factory.events.onFirstFrameRendered(previousLoad)
            runCurrent()
            assertEquals("id:one", settings.value.lastChannel?.key)

            firstFrame()
            assertEquals("id:three", settings.value.lastChannel?.key)
        }

    @Test
    fun `after a force stop the next launch resumes the last channel that played`() =
        runTest(mainDispatcherRule.dispatcher) {
            val first = started()
            first.onChannelSelected("id:two")
            runCurrent()
            firstFrame()
            // Killed: onStop never runs.

            val second = viewModel()
            second.onStart()
            runCurrent()
            assertEquals("asset:///t/2.m3u8", loadedUrls.firstOrNull())

            advanceUntilIdle()
            assertEquals(listOf("asset:///t/2.m3u8"), loadedUrls)
            assertEquals("id:two", second.uiState.value.playingKey)
            assertEquals(Overlay.NONE, second.uiState.value.overlay)
        }

    // --- Startup ---

    @Test
    fun `startup with a saved channel the playlist still has resumes it at once and keeps playing it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started(Settings(testMode = true, lastChannel = THREE))

            assertEquals(listOf("asset:///t/3.m3u8"), loadedUrls)
            val state = viewModel.uiState.value
            assertEquals("id:three", state.playingKey)
            assertEquals("Three", state.tuned?.name)
            assertEquals(Overlay.NONE, state.overlay)
            assertNull(state.notice)
        }

    @Test
    fun `startup with a playlist but no saved channel plays the first channel and saves it only once it shows`() =
        runTest(mainDispatcherRule.dispatcher) {
            started()

            assertEquals(listOf("asset:///t/1.m3u8"), loadedUrls)
            assertNull(settings.value.lastChannel)
            firstFrame()
            assertEquals("id:one", settings.value.lastChannel?.key)
        }

    @Test
    fun `a saved channel the playlist no longer has is stopped, and the channel list opens with a notice`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started(Settings(testMode = true, lastChannel = GONE))

            // Its saved stream started before the playlist was read, and nothing else played after.
            assertEquals(listOf(GONE.streamUrl), loadedUrls)
            assertEquals(1, factory.current.stops)
            val state = viewModel.uiState.value
            assertNull(state.playback.request)
            assertEquals(PlaybackStatus.Idle, state.playback.status)
            assertNull(state.playingKey)
            assertNull(state.tuned)
            assertEquals(Overlay.CHANNEL_LIST, state.overlay)
            assertEquals("News", state.notice?.missingChannel)
            assertNull(settings.value.lastChannel)
            // Back with nothing playing leaves the app.
            assertFalse(state.canGoBack)
        }

    @Test
    fun `choosing a channel after the saved one went plays it and clears the notice`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started(Settings(testMode = true, lastChannel = GONE))

            viewModel.onChannelSelected("id:two")
            runCurrent()

            assertEquals("asset:///t/2.m3u8", loadedUrls.last())
            assertNull(viewModel.uiState.value.notice?.missingChannel)
            assertEquals(Overlay.NONE, viewModel.uiState.value.overlay)
            assertEquals("id:two", viewModel.uiState.value.playingKey)
        }

    @Test
    fun `a playing channel that a refresh removes is stopped, and the channel list says why`() =
        runTest(mainDispatcherRule.dispatcher) {
            server.enqueue(MockResponse().setBody(playlist("a" to "Alpha", "b" to "Beta")))
            server.enqueue(MockResponse().setBody(playlist("b" to "Beta")))
            stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
            val viewModel = started(Settings())
            firstFrame()
            assertEquals("id:a", settings.value.lastChannel?.key)

            viewModel.onRefreshPlaylist()
            advanceUntilIdle()

            assertEquals(listOf("https://live.example.com/a.m3u8"), loadedUrls)
            assertEquals(1, factory.current.stops)
            val state = viewModel.uiState.value
            assertNull(state.playback.request)
            assertNull(state.playingKey)
            assertEquals(Overlay.CHANNEL_LIST, state.overlay)
            assertEquals("Alpha", state.notice?.missingChannel)
            assertNull(settings.value.lastChannel)
        }

    @Test
    fun `a refresh that keeps the playing channel keeps playing it without a reload`() =
        runTest(mainDispatcherRule.dispatcher) {
            server.enqueue(MockResponse().setBody(playlist("a" to "Alpha", "b" to "Beta")))
            server.enqueue(MockResponse().setBody(playlist("b" to "Beta", "a" to "Alpha (HD)")))
            stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
            val viewModel = started(Settings())
            firstFrame()

            viewModel.onRefreshPlaylist()
            advanceUntilIdle()
            viewModel.onStop()
            advanceUntilIdle()

            assertEquals(listOf("https://live.example.com/a.m3u8"), factory.engines[0].loads.map { it.url })
            assertEquals("id:a", viewModel.uiState.value.playingKey)
            assertEquals(Overlay.NONE, viewModel.uiState.value.overlay)
            // The saved channel follows the refreshed playlist.
            assertEquals("Alpha (HD)", settings.value.lastChannel?.name)
        }

    private fun playlist(vararg channels: Pair<String, String>) = buildString {
        append("#EXTM3U\n")
        channels.forEach { (id, name) -> append("#EXTINF:-1 tvg-id=\"$id\",$name\nhttps://live.example.com/$id.m3u8\n") }
    }

    private companion object {
        const val SETTLE_MS = 300L

        val THREE = LastChannel(
            key = "id:three",
            number = 3,
            name = "Three",
            group = "Test",
            streamUrl = "asset:///t/3.m3u8",
            userAgent = null,
            referrer = null,
            drmProtected = false,
        )

        val GONE = LastChannel(
            key = "id:news",
            number = 7,
            name = "News",
            group = "Info",
            streamUrl = "https://live.example.com/news.m3u8",
            userAgent = null,
            referrer = null,
            drmProtected = false,
        )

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
