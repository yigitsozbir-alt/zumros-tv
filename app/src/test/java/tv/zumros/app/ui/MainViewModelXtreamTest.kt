package tv.zumros.app.ui

import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tv.zumros.app.core.channels.StreamBackup
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.MediaErrorCodes
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playlist.PlaylistError
import tv.zumros.app.core.xtream.StoredAccount
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamOutput
import tv.zumros.app.data.settings.LastChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.data.settings.SourceKind
import tv.zumros.app.testing.MainDispatcherRule

class MainViewModelXtreamTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val factory = FakePlaybackEngineFactory()
    private val settings = FakeSettingsStore()
    private val server = MockWebServer()
    private val responses = mutableMapOf<String, MockResponse>()
    private var now = 1_800_000_000_000L
    private val stores by lazy { ViewModelStores(tempFolder.newFolder(), mainDispatcherRule.dispatcher) }

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(400)
                if (url.encodedPath.endsWith(".m3u")) return responses["m3u"] ?: MockResponse().setResponseCode(404)
                val action = url.queryParameter("action") ?: "sign-in"
                return responses[action] ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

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
        clock = { now },
        computation = mainDispatcherRule.dispatcher,
        settleDelayMs = 300L,
        // The fake engine never reports ready, so start and stall timeouts stay off here.
        recovery = NO_WATCHDOG,
    )

    private val serverAddress get() = server.url("/").toString().trimEnd('/')
    private val loadedUrls get() = factory.current.loads.map { it.url }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun activeAccount(auth: Int = 1) {
        responses["sign-in"] = json(
            """{"user_info": {"username": "viewer", "auth": $auth, "status": "Active", "exp_date": null,
               "allowed_output_formats": ["m3u8", "ts"]}}""",
        )
        responses["get_live_categories"] = json("""[{"category_id": "1", "category_name": "News"}]""")
        responses["get_live_streams"] = json(
            """[{"num": 1, "name": "News One", "stream_id": 11, "category_id": "1"},
                {"num": 2, "name": "News Two", "stream_id": 12, "category_id": "1"}]""",
        )
    }

    private fun kotlinx.coroutines.test.TestScope.signIn(
        viewModel: MainViewModel,
        password: String = PASSWORD,
        username: String = "viewer",
    ) {
        viewModel.onOpenImport()
        viewModel.onSourceFormSelected(SourceForm.XTREAM)
        viewModel.onXtreamServerChanged(serverAddress)
        viewModel.onXtreamUsernameChanged(username)
        viewModel.onXtreamPasswordChanged(password)
        viewModel.onXtreamSubmit()
        advanceUntilIdle()
    }

    @Test
    fun `an xtream sign-in plays the first channel with the account's stream address`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()

        signIn(viewModel)

        val state = viewModel.uiState.value
        assertEquals(Overlay.NONE, state.overlay)
        assertEquals(ImportStatus.Idle, state.importStatus)
        assertEquals(2, state.channels.size)
        assertEquals(SourceKind.XTREAM, settings.value.source)
        assertEquals(now, settings.value.playlistUpdatedAtMs)
        assertEquals(listOf("$serverAddress/live/viewer/$PASSWORD/11.m3u8"), loadedUrls)
        assertEquals(
            StoredAccount.Available(XtreamAccount(serverAddress, "viewer", PASSWORD, XtreamOutput.HLS, XtreamOutput.TS)),
            stores.accounts.load(),
        )
    }

    @Test
    fun `a failing xtream channel falls back to the same stream in the other format, never to another channel`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = viewModel()
            viewModel.onStart()
            advanceUntilIdle()
            signIn(viewModel)
            val tuned = viewModel.uiState.value.tuned

            repeat(2) {
                factory.events.onError(MediaErrorCodes.IO_NETWORK_CONNECTION_FAILED)
                advanceUntilIdle()
            }

            assertEquals(
                listOf("11.m3u8", "11.m3u8", "11.ts").map { "$serverAddress/live/viewer/$PASSWORD/$it" },
                loadedUrls,
            )
            val state = viewModel.uiState.value
            assertEquals(tuned, state.tuned)
            assertEquals(tuned?.key, state.playingKey)
            assertEquals(tuned?.key, state.playback.request?.id)
            assertEquals(2, state.playback.address)
            // The saved channel keeps its own address; the working one is not written anywhere.
            factory.firstFrame()
            viewModel.onStop()
            advanceUntilIdle()
            assertEquals("xtream:///live/11", settings.value.lastChannel?.streamUrl)
        }

    @Test
    fun `a linked xtream entry resolves with the account, and a typed address with the sign-in is refused`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = viewModel()
            viewModel.onStart()
            advanceUntilIdle()
            signIn(viewModel)
            val playing = viewModel.uiState.value.playingKey!!
            val other = viewModel.uiState.value.channels.first { it.key != playing }.key
            viewModel.onOpenChannelList()
            viewModel.onOpenBackups(playing)

            viewModel.onLinkBackup(playing, other)
            viewModel.onStartBackupAddress(playing)
            viewModel.onBackupAddressChanged("$serverAddress/live/viewer/$PASSWORD/12.ts")
            viewModel.onBackupAddressSubmit()
            viewModel.onStop()
            advanceUntilIdle()

            assertEquals(
                listOf("11.ts", "12.m3u8").map { "$serverAddress/live/viewer/$PASSWORD/$it" },
                viewModel.uiState.value.playback.request?.alternatives?.map { it.url },
            )
            assertEquals(BackupAddressError.CONTAINS_SIGN_IN, (viewModel.uiState.value.guide.editor as ChannelEditor.BackupAddress).error)
            assertEquals(listOf(StreamBackup.Entry(other)), viewModel.uiState.value.guide.lineup!!.backupsOf(playing))
            assertFalse(stores.allFileText().contains(PASSWORD))
        }

    @Test
    fun `the password is stored only in the encrypted account file`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        signIn(viewModel)
        factory.firstFrame()
        viewModel.onOpenChannelList()
        viewModel.onToggleFavorite(viewModel.uiState.value.channels[1].key)
        viewModel.onStop()
        advanceUntilIdle()

        assertFalse(stores.allFileText().contains(PASSWORD))
        assertFalse(settings.value.toString().contains(PASSWORD))
        assertEquals("xtream:///live/11", settings.value.lastChannel?.streamUrl)
        assertFalse(viewModel.uiState.value.toString().contains(PASSWORD))
    }

    @Test
    fun `a restart resumes the last channel at once, with the saved account`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val first = viewModel()
        first.onStart()
        advanceUntilIdle()
        signIn(first)
        first.onChannelStep(+1)
        advanceUntilIdle()
        factory.firstFrame()
        first.onStop()
        advanceUntilIdle()
        val requests = server.requestCount

        val second = viewModel()
        second.onStart()
        advanceUntilIdle()

        assertEquals(listOf("$serverAddress/live/viewer/$PASSWORD/12.m3u8"), loadedUrls)
        assertEquals(2, second.uiState.value.channels.size)
        assertEquals(Overlay.NONE, second.uiState.value.overlay)
        // The cached channels are fresh: no sign-in at start.
        assertEquals(requests, server.requestCount)
    }

    @Test
    fun `a stale xtream playlist is refreshed at start`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val first = viewModel()
        first.onStart()
        advanceUntilIdle()
        signIn(first)
        first.onStop()
        advanceUntilIdle()
        val requests = server.requestCount
        now += MainViewModel.PLAYLIST_MAX_AGE_MS + 1

        val second = viewModel()
        second.onStart()
        advanceUntilIdle()

        assertEquals(requests + 3, server.requestCount)
        assertEquals(now, settings.value.playlistUpdatedAtMs)
    }

    @Test
    fun `incomplete sign-in fields are reported without contacting the server`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        viewModel.onSourceFormSelected(SourceForm.XTREAM)

        viewModel.onXtreamSubmit()
        assertEquals(ImportStatus.Failed(PlaylistError.InvalidServer), viewModel.uiState.value.importStatus)

        viewModel.onXtreamServerChanged("tv.example.com:8080")
        viewModel.onXtreamSubmit()
        assertEquals(ImportStatus.Failed(PlaylistError.MissingUsername), viewModel.uiState.value.importStatus)

        viewModel.onXtreamUsernameChanged("viewer")
        viewModel.onXtreamSubmit()
        assertEquals(ImportStatus.Failed(PlaylistError.MissingPassword), viewModel.uiState.value.importStatus)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `a refused sign-in keeps the form open and saves nothing`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount(auth = 0)
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()

        signIn(viewModel)

        val state = viewModel.uiState.value
        assertEquals(Overlay.IMPORT, state.overlay)
        assertEquals(SourceForm.XTREAM, state.sourceForm)
        assertEquals(ImportStatus.Failed(PlaylistError.InvalidCredentials), state.importStatus)
        assertNull(settings.value.source)
        assertEquals(StoredAccount.None, stores.accounts.load())
    }

    @Test
    fun `saved credentials that can't be read open the sign-in form with an explanation`() = runTest(mainDispatcherRule.dispatcher) {
        stores.accountFile.parentFile!!.mkdirs()
        stores.accountFile.writeBytes(ByteArray(64) { 7 })
        settings.value = Settings(
            source = SourceKind.XTREAM,
            playlistUpdatedAtMs = now,
            lastChannel = LastChannel("url:xtream:///live/11", 1, "News One", "News", "xtream:///live/11", null, null, false),
        )
        val viewModel = viewModel()

        viewModel.onStart()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(Overlay.IMPORT, state.overlay)
        assertEquals(SourceForm.XTREAM, state.sourceForm)
        assertEquals(ImportStatus.Failed(PlaylistError.CredentialsUnavailable), state.importStatus)
        assertTrue(factory.engines.isEmpty() || factory.current.loads.isEmpty())
    }

    @Test
    fun `the import screen offers the signed-in account for editing`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        signIn(viewModel)

        viewModel.onOpenImport()

        val state = viewModel.uiState.value
        assertEquals(SourceForm.XTREAM, state.sourceForm)
        assertEquals(XtreamFields(serverAddress, "viewer", PASSWORD), state.xtream)
    }

    @Test
    fun `importing a playlist url signs out of the xtream account`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://live.example.com/a.m3u8\n")
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        signIn(viewModel)

        viewModel.onOpenImport()
        viewModel.onSourceFormSelected(SourceForm.PLAYLIST_URL)
        viewModel.onImportUrlChanged(server.url("/list.m3u").toString())
        viewModel.onImportSubmit()
        advanceUntilIdle()

        assertEquals(SourceKind.M3U_URL, settings.value.source)
        assertEquals(StoredAccount.None, stores.accounts.load())
        assertEquals(XtreamFields(), viewModel.uiState.value.xtream)
        assertEquals("https://live.example.com/a.m3u8", loadedUrls.last())
    }

    @Test
    fun `signing in to another account replaces the playing stream, although the stream id is the same`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = viewModel()
            viewModel.onStart()
            advanceUntilIdle()
            signIn(viewModel)
            assertEquals("$serverAddress/live/viewer/$PASSWORD/11.m3u8", loadedUrls.last())
            val before = loadedUrls.size

            signIn(viewModel, password = "other-pass", username = "second")

            assertEquals("second", viewModel.uiState.value.xtream.username)
            assertEquals("$serverAddress/live/second/other-pass/11.m3u8", loadedUrls.last())
            failUntilTheErrorShows(viewModel)
            viewModel.onRetry()
            val afterSwitch = loadedUrls.drop(before)
            assertTrue(afterSwitch.isNotEmpty())
            assertTrue(afterSwitch.all { "/second/other-pass/" in it })
            assertEquals("$serverAddress/live/second/other-pass/11.m3u8", loadedUrls.last())
        }

    @Test
    fun `signing in again with a changed password plays with the new password, also on recovery and Retry`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = viewModel()
            viewModel.onStart()
            advanceUntilIdle()
            signIn(viewModel)
            val before = loadedUrls.size

            signIn(viewModel, password = "new-pass")

            failUntilTheErrorShows(viewModel)
            viewModel.onRetry()
            val afterSwitch = loadedUrls.drop(before)
            assertTrue(afterSwitch.isNotEmpty())
            assertTrue(afterSwitch.none { PASSWORD in it })
            assertEquals("$serverAddress/live/viewer/new-pass/11.m3u8", loadedUrls.last())
        }

    @Test
    fun `a refresh that changes the playing channel's address plays the new one`() = runTest(mainDispatcherRule.dispatcher) {
        responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://old.example.com/a.m3u8\n")
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        viewModel.onImportUrlChanged(server.url("/list.m3u").toString())
        viewModel.onImportSubmit()
        advanceUntilIdle()
        assertEquals(listOf("https://old.example.com/a.m3u8"), loadedUrls)

        responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://new.example.com/a.m3u8\n")
        viewModel.onRefreshPlaylist()
        advanceUntilIdle()

        assertEquals(listOf("https://old.example.com/a.m3u8", "https://new.example.com/a.m3u8"), loadedUrls)
        assertEquals("id:a", viewModel.uiState.value.playingKey)
        failUntilTheErrorShows(viewModel)
        viewModel.onRetry()
        assertEquals("https://new.example.com/a.m3u8", loadedUrls.last())
        assertEquals(1, loadedUrls.count { it == "https://old.example.com/a.m3u8" })
    }

    @Test
    fun `a refresh that changes a failed channel's address does not start it, but Retry plays the new one`() =
        runTest(mainDispatcherRule.dispatcher) {
            responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://old.example.com/a.m3u8\n")
            val viewModel = viewModel()
            viewModel.onStart()
            advanceUntilIdle()
            viewModel.onImportUrlChanged(server.url("/list.m3u").toString())
            viewModel.onImportSubmit()
            advanceUntilIdle()
            failUntilTheErrorShows(viewModel)
            val loads = loadedUrls.size

            responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://new.example.com/a.m3u8\n")
            viewModel.onRefreshPlaylist()
            advanceUntilIdle()

            assertEquals(loads, loadedUrls.size)
            assertTrue(viewModel.uiState.value.playback.status is PlaybackStatus.Failed)
            viewModel.onRetry()
            assertEquals("https://new.example.com/a.m3u8", loadedUrls.last())
        }

    private fun signInFormats(vararg formats: String) {
        responses["sign-in"] = json(
            """{"user_info": {"username": "viewer", "auth": 1, "status": "Active", "exp_date": null,
               "allowed_output_formats": [${formats.joinToString { "\"$it\"" }}]}}""",
        )
    }

    @Test
    fun `a playlist url imported while the refresh at start is finishing stays the source`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val first = viewModel()
            first.onStart()
            advanceUntilIdle()
            signIn(first)
            first.onStop()
            advanceUntilIdle()
            now += MainViewModel.PLAYLIST_MAX_AGE_MS + 1
            // The refresh finds other formats, so it would also save the account again.
            signInFormats("ts")
            responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://live.example.com/a.m3u8\n")
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            settings.sourceWriteGate = gate

            val second = viewModel()
            second.onStart()
            advanceUntilIdle()
            // The refresh at start has its channels and now waits to record them. The user imports a playlist meanwhile.
            second.onOpenImport()
            second.onSourceFormSelected(SourceForm.PLAYLIST_URL)
            second.onImportUrlChanged(server.url("/list.m3u").toString())
            second.onImportSubmit()
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(SourceKind.M3U_URL, settings.value.source)
            assertEquals(StoredAccount.None, stores.accounts.load())
            assertEquals(listOf("id:a"), second.uiState.value.channels.map { it.key })
            assertEquals("https://live.example.com/a.m3u8", loadedUrls.last())
            assertFalse(second.uiState.value.refreshing)

            // The next start keeps the playlist the user chose.
            second.onStop()
            advanceUntilIdle()
            val third = viewModel()
            third.onStart()
            advanceUntilIdle()
            assertEquals(listOf("id:a"), third.uiState.value.channels.map { it.key })
        }

    @Test
    fun `signing in to another account while a refresh is finishing keeps the new sign-in`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = viewModel()
            viewModel.onStart()
            advanceUntilIdle()
            signIn(viewModel)
            signInFormats("ts")
            val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
            settings.sourceWriteGate = gate
            viewModel.onRefreshPlaylist()
            advanceUntilIdle()

            signIn(viewModel, password = "other-pass", username = "second")
            gate.complete(Unit)
            advanceUntilIdle()

            val stored = stores.accounts.load()
            assertTrue(stored is StoredAccount.Available)
            assertEquals("second", (stored as StoredAccount.Available).account.username)
            assertEquals("other-pass", stored.account.password)
            assertEquals("second", viewModel.uiState.value.xtream.username)
            assertEquals("$serverAddress/live/second/other-pass/11.ts", loadedUrls.last())
            assertFalse(viewModel.uiState.value.refreshing)
            failUntilTheErrorShows(viewModel)
            viewModel.onRetry()
            assertTrue("/viewer/" !in loadedUrls.last())
        }

    /** Fails every load of the playing channel until recovery gives up. */
    private fun kotlinx.coroutines.test.TestScope.failUntilTheErrorShows(viewModel: MainViewModel) {
        repeat(20) {
            if (viewModel.uiState.value.playback.status is PlaybackStatus.Failed) return
            factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
            advanceUntilIdle()
        }
        assertTrue(viewModel.uiState.value.playback.status is PlaybackStatus.Failed)
    }

    @Test
    fun `each source keeps its own favorites`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://live.example.com/a.m3u8\n")
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        viewModel.onImportUrlChanged(server.url("/list.m3u").toString())
        viewModel.onImportSubmit()
        advanceUntilIdle()
        viewModel.onOpenChannelList()
        viewModel.onToggleFavorite("id:a")

        signIn(viewModel)
        assertEquals(0, viewModel.uiState.value.guide.lineup!!.categories().first { it.category == tv.zumros.app.core.channels.Category.Favorites }.count)

        viewModel.onOpenImport()
        viewModel.onSourceFormSelected(SourceForm.PLAYLIST_URL)
        viewModel.onImportUrlChanged(server.url("/list.m3u").toString())
        viewModel.onImportSubmit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.guide.lineup!!.isFavorite(0))
    }

    private companion object {
        val NO_WATCHDOG = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0)
        const val PASSWORD = "s3cret-pass"
    }
}
