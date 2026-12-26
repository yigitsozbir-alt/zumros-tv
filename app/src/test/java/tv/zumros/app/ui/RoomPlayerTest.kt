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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.watch.RoomPlayer

/** What Watch Party sees of the player and may do with it, through [MainViewModel.roomPlayer]. */
class RoomPlayerTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val settings = FakeSettingsStore()
    private val factory = FakePlaybackEngineFactory()
    private val stores by lazy { ViewModelStores(tempFolder.newFolder(), mainDispatcherRule.dispatcher) }
    private val told = mutableListOf<Pair<RoomChannel, Boolean>>()
    private var listChanges = 0

    @After
    fun tearDown() = stores.close()

    private fun TestScope.started(): MainViewModel {
        settings.value = Settings(testMode = true)
        val viewModel = MainViewModel(
            settings = settings,
            playlists = PlaylistRepository(OkHttpClient(), tempFolder.newFolder(), mainDispatcherRule.dispatcher),
            lineups = stores.lineups,
            accounts = stores.accounts,
            engineFactory = factory,
            metrics = null,
            testPlaylist = { PLAYLIST.byteInputStream() },
            clock = { 0L },
            computation = mainDispatcherRule.dispatcher,
            settleDelayMs = SETTLE_MS,
            // The fake engine never reports ready, so start and stall timeouts stay off here.
            recovery = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0),
        )
        viewModel.roomPlayer.listener = object : RoomPlayer.Listener {
            override fun onPlaying(channel: RoomChannel, byViewer: Boolean) {
                told += channel to byViewer
            }

            override fun onListChanged() {
                listChanges++
            }
        }
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    private val loadedUrls get() = factory.current.loads.map { it.url }

    @Test
    fun `only a channel the viewer chose is told as theirs, and once`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        assertEquals(1, listChanges)
        factory.firstFrame()
        assertEquals("the app's own first channel", listOf(RoomChannel("One", "one") to false), told)

        viewModel.onChannelStep(+1)
        assertEquals("not before its picture", 1, told.size)
        advanceTimeBy(SETTLE_MS + 1)
        factory.firstFrame()
        assertEquals(RoomChannel("Two", "two") to true, told.last())

        viewModel.onChannelSelected("id:three")
        runCurrent()
        factory.firstFrame()
        assertEquals(RoomChannel("Three", "three") to true, told.last())

        // The same channel's picture again, after the app was away, is nobody's new choice.
        viewModel.onStop()
        viewModel.onStart()
        advanceUntilIdle()
        factory.firstFrame()
        assertEquals(RoomChannel("Three", "three") to false, told.last())
    }

    @Test
    fun `the room's channel is tuned from this device's own list and is not the viewer's choice`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started()
            factory.firstFrame()
            val player = viewModel.roomPlayer
            assertTrue(player.isPlaying(RoomChannel("Bir", "one")))
            assertTrue("by its guide id, whatever it is called elsewhere", player.tune(RoomChannel("Üç HD", "three")))
            runCurrent()
            assertEquals("asset:///t/3.m3u8", loadedUrls.last())
            assertEquals("id:three", viewModel.uiState.value.playingKey)
            factory.firstFrame()
            assertEquals(RoomChannel("Three", "three") to false, told.last())

            val loads = loadedUrls.size
            assertFalse(player.has(RoomChannel("Elsewhere")))
            assertFalse(player.tune(RoomChannel("Elsewhere")))
            runCurrent()
            assertEquals("nothing else plays instead", loads, loadedUrls.size)
        }

    @Test
    fun `a channel without a guide id is known by its name alone, never by its address`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.onChannelStep(-1)
        advanceTimeBy(SETTLE_MS + 1)
        factory.firstFrame()
        assertEquals(RoomChannel("No Guide", null) to true, told.last())
        assertFalse(viewModel.roomPlayer.playing.toString().contains("asset"))
    }

    private companion object {
        const val SETTLE_MS = 300L

        val PLAYLIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="one",One
            asset:///t/1.m3u8
            #EXTINF:-1 tvg-id="two",Two
            asset:///t/2.m3u8
            #EXTINF:-1 tvg-id="three",Three
            asset:///t/3.m3u8
            #EXTINF:-1,No Guide
            asset:///t/4.m3u8
        """.trimIndent()
    }
}
