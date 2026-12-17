package tv.zumros.app.ui

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.FakeStreamSigner
import tv.zumros.app.core.playback.MediaErrorCodes
import tv.zumros.app.core.playback.PlaybackError
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playback.SignResult
import tv.zumros.app.core.playback.SigningFailure
import tv.zumros.app.core.playback.StreamType
import tv.zumros.app.core.remote.DeviceEvent
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.FakeAccountService.Companion.catalogOf
import tv.zumros.app.ui.FakeAccountService.Companion.m3u

/**
 * A playlist entry that names its broadcaster's token service (`zumros-token-url`): the player
 * asks for a signed address as it loads, while everything the app keeps holds the entry's own.
 */
class MainViewModelSignedChannelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val factory = FakePlaybackEngineFactory()
    private val signer = FakeStreamSigner()
    private val settings = FakeSettingsStore()
    private val stores by lazy { ViewModelStores(tempFolder.newFolder(), mainDispatcherRule.dispatcher) }
    private val accounts get() = stores.accounts

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/signed.m3u" -> MockResponse().setBody(PLAYLIST)
                "/mixed.m3u" -> MockResponse().setBody(MIXED_PLAYLIST)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        stores.close()
        runCatching { server.shutdown() }
    }

    private val list get() = m3u("s1", server.url("/signed.m3u").toString(), name = "Signed")

    private fun viewModel() = MainViewModel(
        settings = settings,
        playlists = stores.playlists,
        lineups = stores.lineups,
        accounts = accounts.also { it.now = { NOW } },
        engineFactory = factory,
        metrics = null,
        testPlaylist = null,
        clock = { NOW },
        computation = mainDispatcherRule.dispatcher,
        settleDelayMs = SETTLE_MS,
        recovery = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0),
        network = FakeNetworkMonitor(),
        signer = signer,
    )

    private fun TestScope.started(): MainViewModel {
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the channel plays at the address its broadcaster signed, and is saved with its own address`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.signedIn(catalogOf(list))
            val viewModel = started()

            val asked = signer.asked.single()
            assertEquals(METADATA_A, asked.url)
            assertEquals(TOKEN_SERVICE, asked.tokenUrl)
            assertEquals(PLAYER_PAGE, asked.headers["Referer"])
            assertEquals(0, factory.current.loads.size)

            signer.answer(SignResult.Signed(SIGNED_A, fresh = true))
            runCurrent()
            val load = factory.current.loads.single()
            assertEquals(SIGNED_A, load.url)
            assertEquals(StreamType.HLS, load.type)
            assertEquals(PLAYER_PAGE, load.headers["Referer"])

            factory.firstFrame()
            runCurrent()
            val saved = settings.value.lastChannel
            assertEquals(METADATA_A, saved?.streamUrl)
            assertEquals(TOKEN_SERVICE, saved?.tokenUrl)
            assertEquals("id:a", viewModel.uiState.value.playingKey)
            assertFalse(settings.value.toString().contains(SIGNATURE))
        }

    @Test
    fun `a refreshed playlist with the same entry keeps the signed address playing`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(list))
        val viewModel = started()
        signer.answer(SignResult.Signed(SIGNED_A, fresh = true))
        runCurrent()
        factory.firstFrame()
        runCurrent()

        viewModel.onRefreshPlaylist()
        advanceUntilIdle()

        assertEquals(1, signer.asked.size)
        assertEquals(listOf(SIGNED_A), factory.current.loads.map { it.url })
    }

    @Test
    fun `the saved channel is signed again at the next start`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(list))
        settings.value = Settings(
            activeSourceId = "s1",
            playlistUpdatedAtMs = NOW,
            lastChannel = LastChannel(
                key = "id:b",
                number = 2,
                name = "Beta",
                group = null,
                streamUrl = METADATA_B,
                userAgent = null,
                referrer = PLAYER_PAGE,
                drmProtected = false,
                sourceId = "s1",
                tokenUrl = TOKEN_SERVICE,
            ),
        )

        val viewModel = viewModel()
        viewModel.onStart()
        runCurrent()

        val first = signer.asked.first()
        assertEquals(METADATA_B, first.url)
        assertEquals(TOKEN_SERVICE, first.tokenUrl)
        viewModel.onStop()
        advanceUntilIdle()
    }

    @Test
    fun `a signed entry linked as a backup is signed when recovery reaches it`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(m3u("s1", server.url("/mixed.m3u").toString(), name = "Mixed")))
        val viewModel = started()
        assertEquals(listOf(PLAIN_C), factory.current.loads.map { it.url })
        viewModel.onLinkBackup("id:c", "id:a")
        advanceUntilIdle()

        repeat(2) {
            factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
            advanceUntilIdle()
        }
        val asked = signer.asked.single()
        assertEquals(METADATA_A, asked.url)
        assertEquals(TOKEN_SERVICE, asked.tokenUrl)
        signer.answer(SignResult.Signed(SIGNED_A, fresh = true))
        runCurrent()

        assertEquals(listOf(PLAIN_C, PLAIN_C, SIGNED_A), factory.current.loads.map { it.url })
        assertEquals("id:c", viewModel.uiState.value.playingKey)
    }

    @Test
    fun `a refused signing shows its error and is reported with its stage and kind, never an address`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.signedIn(catalogOf(list))
            val viewModel = started()

            signer.answer(SignResult.Failed(SigningFailure(SigningFailure.Stage.METADATA, SigningFailure.Kind.HTTP, 404)))
            advanceUntilIdle()

            val failed = viewModel.uiState.value.playback.status as PlaybackStatus.Failed
            assertEquals(PlaybackError.CHANNEL_UNAVAILABLE, failed.error)
            assertNull(factory.engines.firstOrNull()?.loads?.firstOrNull())
            viewModel.onStop()
            advanceUntilIdle()

            val event = accounts.sentEvents.single { it.kind == DeviceEvent.Kind.PLAYBACK_ERROR }
            assertEquals("sign.metadata.http.404", event.code)
            assertFalse(accounts.sentEvents.toString().contains("example.com"))
        }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val SETTLE_MS = 300L
        const val TOKEN_SERVICE = "https://token.example.com/secure?123456"
        const val PLAYER_PAGE = "https://www.example.com/live"
        const val METADATA_A = "https://player.example.com/getvideo/a"
        const val METADATA_B = "https://player.example.com/getvideo/b"
        const val SIGNATURE = "st=c2lnbmF0dXJl"
        const val SIGNED_A = "https://cdn.example.com/live/a_1080p.m3u8?e=1800043200&$SIGNATURE&sid=session"
        const val PLAIN_C = "https://cdn.example.com/live/c.m3u8"

        val PLAYLIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="a" zumros-token-url="$TOKEN_SERVICE",Alpha
            #EXTVLCOPT:http-referrer=$PLAYER_PAGE
            $METADATA_A
            #EXTINF:-1 tvg-id="b" zumros-token-url="$TOKEN_SERVICE",Beta
            #EXTVLCOPT:http-referrer=$PLAYER_PAGE
            $METADATA_B
        """.trimIndent() + "\n"

        val MIXED_PLAYLIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="c",Gamma
            $PLAIN_C
            #EXTINF:-1 tvg-id="a" zumros-token-url="$TOKEN_SERVICE",Alpha
            #EXTVLCOPT:http-referrer=$PLAYER_PAGE
            $METADATA_A
        """.trimIndent() + "\n"
    }
}
