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
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.watch.RoomChannel
import tv.zumros.app.data.settings.LastChannel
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

    /** What came before a picture: "leaving", and whether the viewer chose what is tuned. */
    private val before = mutableListOf<String>()
    private var listChanges = 0
    private var givenUp = 0
    private val holds = mutableListOf<Boolean>()

    @After
    fun tearDown() = stores.close()

    private fun TestScope.started(
        saved: LastChannel? = null,
        beforeList: (RoomPlayer) -> Unit = {},
        onList: (RoomPlayer) -> Unit = {},
    ): MainViewModel {
        settings.value = Settings(testMode = true, lastChannel = saved)
        lateinit var viewModel: MainViewModel
        viewModel = MainViewModel(
            settings = settings,
            playlists = PlaylistRepository(OkHttpClient(), tempFolder.newFolder(), mainDispatcherRule.dispatcher),
            lineups = stores.lineups,
            accounts = stores.accounts,
            engineFactory = factory,
            metrics = null,
            testPlaylist = {
                beforeList(viewModel.roomPlayer)
                PLAYLIST.byteInputStream()
            },
            clock = { 0L },
            computation = mainDispatcherRule.dispatcher,
            settleDelayMs = SETTLE_MS,
            // The fake engine never reports ready, so start and stall timeouts stay off here.
            recovery = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0),
        )
        viewModel.roomPlayer.listener = object : RoomPlayer.Listener {
            override fun onLeaving() {
                before += "leaving"
            }

            override fun onTuned(byViewer: Boolean) {
                before += "${viewModel.uiState.value.playingKey} ${if (byViewer) "chosen" else "tuned"}"
            }

            override fun onPlaying(channel: RoomChannel, byViewer: Boolean) {
                told += channel to byViewer
            }

            override fun onGaveUp() {
                givenUp++
                before += "given up"
            }

            override fun onHeld(held: Boolean) {
                holds += held
            }

            override fun onListChanged() {
                assertTrue(viewModel.roomPlayer.listed)
                listChanges++
                onList(viewModel.roomPlayer)
            }
        }
        assertFalse("nothing is known of the list yet", viewModel.roomPlayer.listed)
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    private val loadedUrls get() = factory.current.loads.map { it.url }

    private fun saved(name: String) = LastChannel(
        key = "id:gone", number = 9, name = name, group = null, streamUrl = "asset:///t/9.m3u8",
        userAgent = null, referrer = null, drmProtected = false,
    )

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
    fun `a new channel is told before its picture, and the press that leaves the old one before that`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started()
            factory.firstFrame()
            assertEquals(listOf("id:one tuned"), before)
            before.clear()
            viewModel.onChannelStep(+1)
            viewModel.onChannelStep(+1)
            assertEquals(listOf("leaving", "leaving"), before)
            advanceTimeBy(SETTLE_MS + 1)
            assertEquals("id:three chosen", before.last())
            viewModel.onChannelSelected("id:one")
            runCurrent()
            assertEquals("id:one chosen", before.last())
            viewModel.roomPlayer.tune(RoomChannel("Two", "two"))
            runCurrent()
            assertEquals("the room's channel is nobody's choice here", "id:two tuned", before.last())
            viewModel.roomPlayer.onSessionEnded()
            runCurrent()
            assertEquals(listOf("leaving", "leaving", "id:three chosen", "id:one chosen", "id:two tuned"), before)
        }

    @Test
    fun `a channel that cannot play at all is given up after it was tuned, not before`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started()
            factory.firstFrame()
            before.clear()
            viewModel.onChannelSelected("id:locked")
            runCurrent()
            assertEquals(listOf("id:locked chosen", "given up"), before)
        }

    @Test
    fun `a channel with a long name is the one playing under the part of it that a room knows`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started()
            viewModel.onChannelSelected(viewModel.uiState.value.channels.first { it.name == LONG }.key)
            runCurrent()
            factory.firstFrame()
            val (shared, byViewer) = told.last()
            assertEquals(LONG.take(80) to true, shared.name to byViewer)
            assertTrue(viewModel.roomPlayer.isPlaying(shared))
        }

    @Test
    fun `before the list has loaded, the resumed channel goes by the same part of its name`() =
        runTest(mainDispatcherRule.dispatcher) {
            var early: RoomChannel? = null
            started(saved = saved(LONG), beforeList = { early = it.playing })
            assertEquals(RoomChannel(LONG.take(80)), early)
        }

    @Test
    fun `a channel the list has lost is told to be off`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started(saved = saved("Gone"))
        assertNull(viewModel.uiState.value.playingKey)
        assertEquals(listOf("null tuned"), before)
        assertNull(viewModel.roomPlayer.playing)
    }

    @Test
    fun `a room that waited for the list has the last word on the first channel`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started(onList = { it.tune(RoomChannel("Three", "three")) })
        assertEquals("id:three", viewModel.uiState.value.playingKey)
        assertEquals("asset:///t/3.m3u8", loadedUrls.last())
    }

    @Test
    fun `a channel the player gives up on is told once`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        factory.firstFrame()
        repeat(12) {
            factory.events.onError(NOT_FOUND)
            advanceTimeBy(20_000)
        }
        assertTrue(viewModel.uiState.value.playback.status is PlaybackStatus.Failed)
        assertEquals(1, givenUp)
    }

    @Test
    fun `a mandatory update in front of the app is told once, and once when it lets go`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()
        viewModel.holdPlayback(true)
        viewModel.holdPlayback(true)
        assertEquals(listOf(true), holds)
        viewModel.holdPlayback(false)
        viewModel.holdPlayback(false)
        assertEquals(listOf(true, false), holds)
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

        /** Media3's code for a file that is not there. */
        const val NOT_FOUND = 2005

        const val LONG = "Örnek Spor 1 | Örnek Kupası Yarı Final 2. Maç: Örnek Takım - Diğer Takım | 26 Aralık 20:45"

        val PLAYLIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="one",One
            asset:///t/1.m3u8
            #EXTINF:-1 tvg-id="two",Two
            asset:///t/2.m3u8
            #EXTINF:-1 tvg-id="three",Three
            asset:///t/3.m3u8
            #EXTINF:-1,$LONG
            asset:///t/5.m3u8
            #KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha
            #EXTINF:-1 tvg-id="locked",Locked
            asset:///t/6.m3u8
            #EXTINF:-1,No Guide
            asset:///t/4.m3u8
        """.trimIndent()
    }
}
