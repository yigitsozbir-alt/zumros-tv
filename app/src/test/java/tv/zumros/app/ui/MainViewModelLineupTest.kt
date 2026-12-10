package tv.zumros.app.ui

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.ChannelView
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.FakeAccountService.Companion.catalogOf
import tv.zumros.app.ui.FakeAccountService.Companion.m3u

class MainViewModelLineupTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val factory = FakePlaybackEngineFactory()
    private val settings = FakeSettingsStore()
    private val server = MockWebServer()
    private var now = 1_000_000L
    private val stores by lazy { ViewModelStores(tempFolder.newFolder(), mainDispatcherRule.dispatcher) }

    @After
    fun tearDown() {
        stores.close()
        runCatching { server.shutdown() }
    }

    private fun viewModel() = MainViewModel(
        settings = settings,
        playlists = stores.playlists,
        lineups = stores.lineups,
        accounts = stores.accounts,
        engineFactory = factory,
        metrics = null,
        testPlaylist = { FOUR_TEST_CHANNELS.byteInputStream() },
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

    private val MainViewModel.guide get() = uiState.value.guide
    private val MainViewModel.playingKey get() = uiState.value.playingKey

    private fun ChannelView.keys() = List(size) { keyAt(it) }
    private fun ChannelView.numbers() = List(size) { numberAt(it) }
    private fun MainViewModel.allKeys() = guide.lineup!!.view(Category.All).keys()

    @Test
    fun `the list opens on the zapping category with every visible channel in number order`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = startedInTestMode()

            viewModel.onOpenChannelList()

            val guide = viewModel.guide
            assertEquals(Category.All, guide.category)
            assertEquals(listOf("id:one", "id:two", "id:three", "id:four"), guide.rows!!.keys())
            assertEquals(listOf(1, 2, 3, 4), guide.rows!!.numbers())
            assertEquals(listOf(Category.All, Category.Favorites, Category.Group("Test")), guide.categories.map { it.category })
        }

    @Test
    fun `channel 3 moved to number 1 comes first, and channel up and down follow the new order`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = startedInTestMode()
            viewModel.onOpenChannelList()

            viewModel.onStartNumbering("id:three")
            viewModel.onNumberTextChanged("1")
            viewModel.onNumberSubmit()

            assertNull(viewModel.guide.editor)
            assertEquals(listOf("id:three", "id:one", "id:two", "id:four"), viewModel.guide.rows!!.keys())
            assertEquals(listOf(1, 2, 3, 4), viewModel.guide.rows!!.numbers())
            // The playing channel's banner follows its new number.
            assertEquals("id:one", viewModel.playingKey)
            assertEquals(2, viewModel.uiState.value.tuned?.number)

            viewModel.onBack()
            viewModel.onChannelStep(-1)
            advanceTimeBy(SETTLE_MS + 1)
            assertEquals("id:three", viewModel.playingKey)
            assertEquals(1, viewModel.uiState.value.tuned?.number)

            viewModel.onChannelStep(-1)
            advanceTimeBy(SETTLE_MS + 1)
            assertEquals("id:four", viewModel.playingKey)
        }

    @Test
    fun `numbers outside 1 to 99999 or not numbers at all are refused`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        for (text in listOf("0", "100000", "abc", "", "-3")) {
            viewModel.onStartNumbering("id:two")
            viewModel.onNumberTextChanged(text)
            viewModel.onNumberSubmit()

            assertEquals(text, ChannelEditor.Numbering("id:two", text, invalid = true), viewModel.guide.editor)
        }
        assertEquals(listOf("id:one", "id:two", "id:three", "id:four"), viewModel.allKeys())
    }

    @Test
    fun `a free number far away moves the channel there without renumbering others`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        viewModel.onStartNumbering("id:one")
        viewModel.onNumberTextChanged("100")
        viewModel.onNumberSubmit()

        assertEquals(listOf("id:two", "id:three", "id:four", "id:one"), viewModel.allKeys())
        assertEquals(listOf(2, 3, 4, 100), viewModel.guide.lineup!!.view(Category.All).numbers())
    }

    @Test
    fun `move mode swaps the channel with its neighbour and ends with OK or Back`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        viewModel.onStartMove("id:three")
        viewModel.onMoveChannel(-1)
        viewModel.onMoveChannel(-1)

        assertEquals(ChannelEditor.Moving("id:three"), viewModel.guide.editor)
        assertEquals(listOf("id:three", "id:one", "id:two", "id:four"), viewModel.guide.rows!!.keys())
        assertEquals(listOf(1, 2, 3, 4), viewModel.guide.rows!!.numbers())

        // Already first: nothing happens.
        viewModel.onMoveChannel(-1)
        assertEquals(listOf("id:three", "id:one", "id:two", "id:four"), viewModel.guide.rows!!.keys())

        viewModel.onBack()
        assertNull(viewModel.guide.editor)
        assertEquals(Overlay.CHANNEL_LIST, viewModel.uiState.value.overlay)
    }

    @Test
    fun `hidden channels leave the list and are skipped by channel up and down`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        viewModel.onToggleHidden("id:two")

        assertEquals(listOf("id:one", "id:three", "id:four"), viewModel.guide.rows!!.keys())
        assertEquals(Category.Hidden, viewModel.guide.categories.last().category)
        viewModel.onBack()

        viewModel.onChannelStep(+1)
        advanceTimeBy(SETTLE_MS + 1)
        assertEquals("id:three", viewModel.playingKey)
        // The hidden channel keeps its number.
        assertEquals(3, viewModel.uiState.value.tuned?.number)
    }

    @Test
    fun `a hidden channel can be shown again from the hidden category`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()
        viewModel.onToggleHidden("id:two")

        viewModel.onCategorySelected(Category.Hidden)
        assertEquals(listOf("id:two"), viewModel.guide.rows!!.keys())
        viewModel.onToggleHidden("id:two")

        assertEquals(listOf("id:one", "id:two", "id:three", "id:four"), viewModel.allKeys())
        // The hidden category is gone, so the list falls back to all channels.
        assertEquals(Category.All, viewModel.guide.category)
    }

    @Test
    fun `channel up and down stay in the category the channel was chosen from`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()
        viewModel.onToggleFavorite("id:two")
        viewModel.onToggleFavorite("id:four")

        viewModel.onCategorySelected(Category.Favorites)
        assertEquals(listOf("id:two", "id:four"), viewModel.guide.rows!!.keys())
        viewModel.onChannelSelected("id:two")
        advanceUntilIdle()

        viewModel.onChannelStep(+1)
        advanceTimeBy(SETTLE_MS + 1)
        assertEquals("id:four", viewModel.playingKey)
        viewModel.onChannelStep(+1)
        advanceTimeBy(SETTLE_MS + 1)
        assertEquals("id:two", viewModel.playingKey)

        viewModel.onOpenChannelList()
        assertEquals(Category.Favorites, viewModel.guide.category)
    }

    @Test
    fun `search finds channels by name or number, ignoring case and accents`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        viewModel.onOpenSearch()
        viewModel.onSearchQueryChanged("THRÉE")
        advanceUntilIdle()
        assertTrue(viewModel.guide.searching)
        assertEquals(listOf("id:three"), viewModel.guide.rows!!.keys())

        viewModel.onSearchQueryChanged("4")
        advanceUntilIdle()
        assertEquals(listOf("id:four"), viewModel.guide.rows!!.keys())

        viewModel.onBack()
        assertFalse(viewModel.guide.searching)
        assertEquals(listOf("id:one", "id:two", "id:three", "id:four"), viewModel.guide.rows!!.keys())
        assertEquals(Overlay.CHANNEL_LIST, viewModel.uiState.value.overlay)
    }

    @Test
    fun `restoring the playlist order asks first, then keeps favorites and hidden channels`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = startedInTestMode()
            viewModel.onOpenChannelList()
            viewModel.onToggleFavorite("id:four")
            viewModel.onToggleHidden("id:one")
            viewModel.onStartNumbering("id:three")
            viewModel.onNumberTextChanged("1")
            viewModel.onNumberSubmit()

            viewModel.onResetNumberingRequested("id:three")
            assertEquals(ChannelEditor.ConfirmReset("id:three"), viewModel.guide.editor)
            assertEquals(1, viewModel.guide.lineup!!.numberOfKey("id:three"))

            viewModel.onResetNumberingConfirmed()

            val lineup = viewModel.guide.lineup!!
            assertNull(viewModel.guide.editor)
            assertEquals(listOf(1, 2, 3, 4), listOf("id:one", "id:two", "id:three", "id:four").map { lineup.numberOfKey(it) })
            assertTrue(lineup.isFavorite(3))
            assertTrue(lineup.isHidden(0))
        }

    @Test
    fun `favorites, hidden channels and numbers survive a restart`() = runTest(mainDispatcherRule.dispatcher) {
        val first = startedInTestMode()
        first.onOpenChannelList()
        first.onToggleFavorite("id:three")
        first.onToggleHidden("id:four")
        first.onStartNumbering("id:two")
        first.onNumberTextChanged("1")
        first.onNumberSubmit()
        first.onStop()
        advanceUntilIdle()

        val second = viewModel()
        second.onStart()
        advanceUntilIdle()

        val lineup = second.guide.lineup!!
        assertEquals(listOf("id:two", "id:one", "id:three"), lineup.view(Category.All).keys())
        assertEquals(listOf("id:three"), lineup.view(Category.Favorites).keys())
        assertEquals(listOf("id:four"), lineup.view(Category.Hidden).keys())
    }

    @Test
    fun `refreshing the playlist keeps custom numbers, favorites and hidden channels`() = runTest(mainDispatcherRule.dispatcher) {
        server.enqueue(MockResponse().setBody(playlist("a", "b", "c")))
        server.enqueue(MockResponse().setBody(playlist("a", "b", "c", "d")))
        stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        viewModel.onOpenChannelList()
        viewModel.onStartNumbering("id:c")
        viewModel.onNumberTextChanged("1")
        viewModel.onNumberSubmit()
        viewModel.onToggleFavorite("id:b")
        viewModel.onToggleHidden("id:a")

        viewModel.onRefreshPlaylist()
        assertTrue(viewModel.uiState.value.refreshing)
        advanceUntilIdle()

        val lineup = viewModel.guide.lineup!!
        assertFalse(viewModel.uiState.value.refreshing)
        assertEquals(4, lineup.size)
        assertEquals(listOf(1, 2, 3, 4), listOf("id:c", "id:a", "id:b", "id:d").map { lineup.numberOfKey(it) })
        assertEquals(listOf("id:b"), lineup.view(Category.Favorites).keys())
        assertEquals(listOf("id:a"), lineup.view(Category.Hidden).keys())
        assertEquals(listOf("id:c", "id:b", "id:d"), viewModel.guide.rows!!.keys())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a failed refresh keeps the channels and says so`() = runTest(mainDispatcherRule.dispatcher) {
        server.enqueue(MockResponse().setBody(playlist("a", "b")))
        server.enqueue(MockResponse().setResponseCode(500))
        stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        viewModel.onOpenChannelList()
        viewModel.onToggleFavorite("id:b")

        viewModel.onRefreshPlaylist()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.notice!!.refreshFailed)
        assertFalse(state.refreshing)
        assertEquals(listOf("id:b"), state.guide.lineup!!.view(Category.Favorites).keys())
    }

    @Test
    fun `a refresh during a search never pairs the results with the new playlist's channels`() =
        runTest(mainDispatcherRule.dispatcher) {
            server.enqueue(MockResponse().setBody(playlist("a", "b", "c")))
            server.enqueue(MockResponse().setBody(playlist("x", "a")))
            stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
            val viewModel = viewModel()
            viewModel.onStart()
            advanceUntilIdle()
            viewModel.onOpenChannelList()
            viewModel.onOpenSearch()
            viewModel.onSearchQueryChanged("channel")
            advanceUntilIdle()
            assertEquals(listOf("id:a", "id:b", "id:c"), viewModel.guide.rows!!.keys())
            val states = mutableListOf<TvUiState>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.toList(states) }

            viewModel.onRefreshPlaylist()
            advanceUntilIdle()

            states.forEach { state ->
                val channels = state.guide.lineup!!.playlist.channels
                val rows = state.guide.rows ?: return@forEach
                repeat(rows.size) { position ->
                    assertEquals(rows.keyAt(position), channels.getOrNull(rows.indexAt(position))?.key)
                }
            }
            assertEquals(listOf("id:x", "id:a"), viewModel.guide.rows!!.keys())
        }

    @Test
    fun `the built-in test channels cannot be refreshed`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()

        assertFalse(viewModel.uiState.value.canRefresh)
        viewModel.onRefreshPlaylist()
        assertFalse(viewModel.uiState.value.refreshing)
    }

    private fun playlist(vararg ids: String) = buildString {
        append("#EXTM3U\n")
        ids.forEach { append("#EXTINF:-1 tvg-id=\"$it\",Channel ${it.uppercase()}\nhttps://live.example.com/$it.m3u8\n") }
    }

    // --- K10: the category panel beside the single-column sidebar ---

    @Test
    fun `the category panel opens from the list, and Back closes only the panel`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        viewModel.onOpenCategories()
        assertTrue(viewModel.guide.categoriesOpen)
        viewModel.onBack()

        assertFalse(viewModel.guide.categoriesOpen)
        assertEquals(Overlay.CHANNEL_LIST, viewModel.uiState.value.overlay)
        assertEquals(Category.All, viewModel.guide.category)
    }

    @Test
    fun `choosing a category in the panel closes it and lists that category`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()
        viewModel.onOpenCategories()

        viewModel.onCategorySelected(Category.Group("Test"))

        assertFalse(viewModel.guide.categoriesOpen)
        assertEquals(Category.Group("Test"), viewModel.guide.category)
        assertEquals(listOf("id:one", "id:two", "id:three", "id:four"), viewModel.guide.rows!!.keys())
    }

    @Test
    fun `search or the sources screen opened from the panel closes it`() = runTest(mainDispatcherRule.dispatcher) {
        stores.accounts.signedIn(catalogOf())
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()

        viewModel.onOpenCategories()
        viewModel.onOpenSearch()
        assertFalse(viewModel.guide.categoriesOpen)
        assertTrue(viewModel.guide.searching)

        viewModel.onOpenCategories()
        viewModel.onOpenSources()
        assertFalse(viewModel.guide.categoriesOpen)
        assertEquals(Overlay.SOURCES, viewModel.uiState.value.overlay)
    }

    @Test
    fun `the list always opens without the panel`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()
        viewModel.onOpenCategories()
        viewModel.onChannelSelected("id:two")

        viewModel.onOpenChannelList()

        assertFalse(viewModel.guide.categoriesOpen)
    }

    @Test
    fun `the panel does not open over a channel's editor`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = startedInTestMode()
        viewModel.onOpenChannelList()
        viewModel.onChannelOptions("id:two")

        viewModel.onOpenCategories()

        assertFalse(viewModel.guide.categoriesOpen)
    }

    @Test
    fun `with nothing playing, Back still closes the panel but not the list`() {
        val list = TvUiState(overlay = Overlay.CHANNEL_LIST, channels = emptyList(), playingKey = null)

        assertFalse(list.canGoBack)
        assertTrue(list.copy(guide = ChannelGuide(categoriesOpen = true)).canGoBack)
    }

    private companion object {
        val NO_WATCHDOG = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0)
        const val SETTLE_MS = 300L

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
