package tv.zumros.app.ui

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.MediaErrorCodes
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.FakeAccountService.Companion.catalogOf
import tv.zumros.app.ui.FakeAccountService.Companion.m3u

class MainViewModelBackupTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val factory = FakePlaybackEngineFactory()
    private val settings = FakeSettingsStore()
    private val server = MockWebServer()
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
        testPlaylist = null,
        clock = { 1_000_000L },
        computation = mainDispatcherRule.dispatcher,
        settleDelayMs = 300L,
        // The fake engine never reports ready, so start and stall timeouts stay off here.
        recovery = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0),
    )

    private val loadedUrls get() = factory.current.loads.map { it.url }
    private val MainViewModel.editor get() = uiState.value.guide.editor
    private val MainViewModel.lineup get() = uiState.value.guide.lineup!!
    private val MainViewModel.alternativeUrls get() = uiState.value.playback.request!!.alternatives.map { it.url }

    private fun TestScope.imported(): MainViewModel {
        server.enqueue(MockResponse().setBody(PLAYLIST))
        stores.accounts.signedIn(catalogOf(m3u("s1", server.url("/list.m3u").toString())))
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        viewModel.onOpenChannelList()
        return viewModel
    }

    @Test
    fun `entries that look like the same channel are only suggested until the user links one`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = imported()

            viewModel.onOpenBackups(NOVA1)
            advanceUntilIdle()

            assertEquals(ChannelEditor.Backups(NOVA1, suggestions = listOf(NOVA1_HD)), viewModel.editor)
            assertEquals(emptyList<StreamBackup>(), viewModel.lineup.backupsOf(NOVA1))
            assertEquals(emptyList<String>(), viewModel.alternativeUrls)
        }

    @Test
    fun `a linked entry is tried after the channel's own address fails, and the channel stays the same`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = imported()
            viewModel.onToggleFavorite(NOVA1)
            viewModel.onOpenBackups(NOVA1)
            viewModel.onLinkBackup(NOVA1, NOVA1_HD)
            advanceUntilIdle()
            // Linking changes the channel's backups, not what plays now.
            assertEquals(listOf(NOVA1_URL), loadedUrls)
            assertEquals(listOf(NOVA1_HD_URL), viewModel.alternativeUrls)
            val numbers = listOf(NOVA1, NEWS, NOVA1_HD).map(viewModel.lineup::numberOfKey)

            repeat(2) {
                factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
                advanceUntilIdle()
            }

            assertEquals(listOf(NOVA1_URL, NOVA1_URL, NOVA1_HD_URL), loadedUrls)
            val state = viewModel.uiState.value
            assertEquals(NOVA1, state.playingKey)
            assertEquals(NOVA1, state.tuned?.key)
            assertEquals(1, state.tuned?.number)
            assertEquals(NOVA1, state.playback.request?.id)
            assertEquals(2, state.playback.address)
            assertEquals(numbers, listOf(NOVA1, NEWS, NOVA1_HD).map(viewModel.lineup::numberOfKey))
            assertEquals(listOf(NOVA1), viewModel.lineup.view(Category.Favorites).let { view -> List(view.size) { view.keyAt(it) } })
        }

    @Test
    fun `a typed address is checked, then becomes the channel's next backup`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = imported()
        viewModel.onOpenBackups(NOVA1)
        viewModel.onStartBackupAddress(NOVA1)

        viewModel.onBackupAddressChanged("backup.example.com/nova1")
        viewModel.onBackupAddressSubmit()
        assertEquals(
            ChannelEditor.BackupAddress(NOVA1, "backup.example.com/nova1", BackupAddressError.INVALID),
            viewModel.editor,
        )

        viewModel.onBackupAddressChanged(TYPED_URL)
        viewModel.onBackupAddressSubmit()
        advanceUntilIdle()

        assertTrue(viewModel.editor is ChannelEditor.Backups)
        assertEquals(listOf(StreamBackup.Address(TYPED_URL)), viewModel.lineup.backupsOf(NOVA1))
        assertEquals(listOf(TYPED_URL), viewModel.alternativeUrls)
    }

    @Test
    fun `back from the address step returns to the backup list`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = imported()
        viewModel.onOpenBackups(NOVA1)
        viewModel.onStartBackupAddress(NOVA1)

        viewModel.onBack()
        advanceUntilIdle()

        assertEquals(ChannelEditor.Backups(NOVA1, suggestions = listOf(NOVA1_HD)), viewModel.editor)
    }

    @Test
    fun `a removed backup leaves recovery and is suggested again`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = imported()
        viewModel.onOpenBackups(NOVA1)
        viewModel.onLinkBackup(NOVA1, NOVA1_HD)
        advanceUntilIdle()
        assertEquals(ChannelEditor.Backups(NOVA1, suggestions = emptyList()), viewModel.editor)

        viewModel.onRemoveBackup(NOVA1, StreamBackup.Entry(NOVA1_HD))
        advanceUntilIdle()

        assertEquals(emptyList<String>(), viewModel.alternativeUrls)
        assertEquals(ChannelEditor.Backups(NOVA1, suggestions = listOf(NOVA1_HD)), viewModel.editor)
    }

    @Test
    fun `removing the backup that is playing restarts the channel on its own address`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = imported()
            viewModel.onOpenBackups(NOVA1)
            viewModel.onLinkBackup(NOVA1, NOVA1_HD)
            advanceUntilIdle()
            repeat(2) {
                factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
                advanceUntilIdle()
            }
            assertEquals(NOVA1_HD_URL, loadedUrls.last())

            viewModel.onRemoveBackup(NOVA1, StreamBackup.Entry(NOVA1_HD))
            advanceUntilIdle()

            assertEquals(listOf(NOVA1_URL, NOVA1_URL, NOVA1_HD_URL, NOVA1_URL), loadedUrls)
            assertEquals(NOVA1, viewModel.uiState.value.playingKey)
            assertEquals(emptyList<String>(), viewModel.alternativeUrls)
        }

    @Test
    fun `backups survive a restart and reach the resumed channel without reloading it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val first = imported()
            factory.firstFrame()
            first.onOpenBackups(NOVA1)
            first.onLinkBackup(NOVA1, NOVA1_HD)
            first.onStop()
            advanceUntilIdle()

            val second = viewModel()
            second.onStart()
            advanceUntilIdle()

            assertEquals(listOf(NOVA1_URL), loadedUrls)
            assertEquals(listOf(NOVA1_HD_URL), second.alternativeUrls)
            assertEquals(NOVA1, second.uiState.value.playback.request?.id)
        }

    private companion object {
        const val NOVA1_URL = "https://live.example.com/nova1.m3u8"
        const val NOVA1_HD_URL = "https://live.example.com/nova1-hd.m3u8"
        const val TYPED_URL = "https://backup.example.com/nova1.m3u8"

        // The two Nova 1 entries share a tvg-id, so each is keyed by its address.
        const val NOVA1 = "url:$NOVA1_URL"
        const val NOVA1_HD = "url:$NOVA1_HD_URL"
        const val NEWS = "id:novanews.example"

        val PLAYLIST = """
            #EXTM3U
            #EXTINF:-1 tvg-id="nova1.example" group-title="News",Nova 1
            $NOVA1_URL
            #EXTINF:-1 tvg-id="novanews.example" group-title="News",Nova News
            https://live.example.com/novanews.m3u8
            #EXTINF:-1 tvg-id="nova1.example" group-title="HD",Nova 1 HD
            $NOVA1_HD_URL
        """.trimIndent()
    }
}
