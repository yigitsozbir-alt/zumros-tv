package tv.zumros.app.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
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
import tv.zumros.app.core.account.SourceLocal
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.xtream.XtreamAccount
import tv.zumros.app.core.xtream.XtreamOutput
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.FakeAccountService.Companion.catalogOf
import tv.zumros.app.ui.FakeAccountService.Companion.m3u
import tv.zumros.app.ui.FakeAccountService.Companion.xtream

/**
 * Sources from the account's catalog: Xtream ones resolved with the sign-in the admin entered,
 * M3U ones by address; what changes when the admin edits them, and what never reaches storage.
 */
class MainViewModelCatalogTest {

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

    private fun account(username: String = "viewer", password: String = PASSWORD) = XtreamAccount(serverAddress, username, password)

    private val listUrl get() = server.url("/list.m3u").toString()

    /** Starts with an account whose catalog holds [sources]; the only one opens by itself. */
    private fun TestScope.started(vararg sources: tv.zumros.app.core.remote.CatalogSource): MainViewModel {
        stores.accounts.signedIn(catalogOf(*sources))
        val viewModel = viewModel()
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    /** The admin changed the catalog; the device learns it at its next sync. */
    private fun TestScope.adminChanged(viewModel: MainViewModel, vararg sources: tv.zumros.app.core.remote.CatalogSource) {
        stores.accounts.serverCatalog = catalogOf(*sources, revision = "c${now}")
        viewModel.onSyncNow()
        advanceUntilIdle()
    }

    @Test
    fun `Back from the sources opened from the settings returns to the settings`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val viewModel = started(xtream("x1", account()))
        viewModel.onOpenChannelList()
        viewModel.onOpenSettings()
        viewModel.onSettingsSection(SettingsSection.APP)

        viewModel.onOpenSources()
        advanceUntilIdle()
        assertEquals(Overlay.SOURCES, viewModel.uiState.value.overlay)
        viewModel.onBack()

        val state = viewModel.uiState.value
        assertEquals(Overlay.SETTINGS, state.overlay)
        assertEquals(SettingsSection.APP, state.settings.section)
        // Focus goes back to the row that opened the sources, not to the top of the menu.
        assertTrue(state.settings.returnedFromSources)
        viewModel.onBack()
        assertEquals(Overlay.CHANNEL_LIST, viewModel.uiState.value.overlay)
        viewModel.onOpenSettings()
        assertFalse(viewModel.uiState.value.settings.returnedFromSources)
    }

    @Test
    fun `a refresh asked from the settings shows when it finished`() = runTest(mainDispatcherRule.dispatcher) {
        responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://one.example.com/a.m3u8\n")
        val viewModel = started(m3u("m1", listUrl))
        val firstLoad = now
        viewModel.onOpenSettings()
        advanceUntilIdle()
        assertEquals(firstLoad, viewModel.uiState.value.settings.playlistUpdatedAtMs)

        now += 60_000
        viewModel.onRefreshPlaylist()
        assertTrue(viewModel.uiState.value.refreshing)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.refreshing)
        assertEquals(Overlay.SETTINGS, state.overlay)
        assertEquals(firstLoad + 60_000, state.settings.playlistUpdatedAtMs)
        assertEquals("id:a", state.playingKey)
    }

    @Test
    fun `the source chosen in the sources opened from the settings returns to the picture`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val viewModel = started(xtream("x1", account()))
        viewModel.onOpenSettings()
        viewModel.onOpenSources()
        advanceUntilIdle()

        viewModel.onSourceSelected("x1")

        assertEquals(Overlay.NONE, viewModel.uiState.value.overlay)
        // The next visit to the sources, not from the settings, closes to the picture as before.
        viewModel.onOpenSources()
        advanceUntilIdle()
        viewModel.onBack()
        assertEquals(Overlay.NONE, viewModel.uiState.value.overlay)
    }

    @Test
    fun `an xtream source plays its first channel with the sign-in the admin entered`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()

        val viewModel = started(xtream("x1", account()))

        val state = viewModel.uiState.value
        assertEquals(Overlay.NONE, state.overlay)
        assertEquals(2, state.channels.size)
        assertEquals("x1", settings.value.activeSourceId)
        assertEquals(now, settings.value.playlistUpdatedAtMs)
        assertEquals(listOf("$serverAddress/live/viewer/$PASSWORD/11.m3u8"), loadedUrls)
        assertEquals(SourceLocal(1, XtreamOutput.HLS, XtreamOutput.TS), stores.accounts.account!!.local["x1"])
    }

    @Test
    fun `a failing xtream channel falls back to the same stream in the other format, never to another channel`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = started(xtream("x1", account()))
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
    fun `a linked xtream entry resolves with the sign-in, and a typed address holding the sign-in is refused`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = started(xtream("x1", account()))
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
    fun `the sign-in reaches no file, setting, synced lineup or screen state`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val viewModel = started(xtream("x1", account()))
        factory.firstFrame()
        viewModel.onOpenChannelList()
        viewModel.onToggleFavorite(viewModel.uiState.value.channels[1].key)
        viewModel.onStop()
        advanceUntilIdle()

        assertFalse(stores.allFileText().contains(PASSWORD))
        assertFalse(settings.value.toString().contains(PASSWORD))
        assertEquals("xtream:///live/11", settings.value.lastChannel?.streamUrl)
        assertFalse(viewModel.uiState.value.toString().contains(PASSWORD))
        val synced = stores.accounts.serverLineups.getValue("x1").toJson().toString()
        assertFalse(synced.contains(PASSWORD))
        assertFalse(synced.contains("live/11"))
    }

    @Test
    fun `a restart resumes the last channel at once, without asking the provider again`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val first = started(xtream("x1", account()))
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
        // The cached channels are fresh and the source unchanged: the provider is not asked.
        assertEquals(requests, server.requestCount)
    }

    @Test
    fun `a stale xtream playlist is downloaded again at start`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val first = started(xtream("x1", account()))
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
    fun `a source the admin edited is downloaded again at the next sync`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        val viewModel = started(xtream("x1", account()))
        val requests = server.requestCount

        adminChanged(viewModel, xtream("x1", account(), name = "Renamed"))
        assertEquals(requests, server.requestCount)
        assertEquals("Renamed", viewModel.uiState.value.sources.single().name)

        adminChanged(viewModel, xtream("x1", account(), name = "Renamed", version = 2))
        assertEquals(requests + 3, server.requestCount)
        assertEquals(2, stores.accounts.account!!.local["x1"]?.cachedVersion)
    }

    @Test
    fun `a source the provider refuses says why, and nothing is saved`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount(auth = 0)

        val viewModel = started(xtream("x1", account()))

        val state = viewModel.uiState.value
        assertEquals(Overlay.SOURCES, state.overlay)
        assertEquals(SourceStatus.Failed(PlaylistError.InvalidCredentials), state.sourceStatus)
        assertNull(settings.value.activeSourceId)
        assertNull(stores.accounts.account!!.local["x1"])
        assertEquals("invalid_credentials", stores.accounts.queuedEvents.single().code)
    }

    @Test
    fun `choosing an m3u source after an xtream one plays its address unchanged`() = runTest(mainDispatcherRule.dispatcher) {
        activeAccount()
        responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://live.example.com/a.m3u8\n")
        val viewModel = started(xtream("x1", account()), m3u("m1", listUrl, position = 1))
        // Two sources and none chosen yet: the user picks.
        assertEquals(Overlay.SOURCES, viewModel.uiState.value.overlay)
        assertNull(viewModel.uiState.value.sourceStatus)
        viewModel.onSourceSelected("x1")
        advanceUntilIdle()

        viewModel.onSourceSelected("m1")
        advanceUntilIdle()

        assertEquals("m1", settings.value.activeSourceId)
        assertEquals("m1", viewModel.uiState.value.activeSourceId)
        assertEquals("https://live.example.com/a.m3u8", loadedUrls.last())
        assertTrue(viewModel.uiState.value.playback.request!!.alternatives.isEmpty())
    }

    @Test
    fun `the admin changing the sign-in replaces the playing stream, although the stream id is the same`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = started(xtream("x1", account()))
            assertEquals("$serverAddress/live/viewer/$PASSWORD/11.m3u8", loadedUrls.last())
            val before = loadedUrls.size

            adminChanged(viewModel, xtream("x1", account("second", "other-pass"), version = 2))

            assertEquals("$serverAddress/live/second/other-pass/11.m3u8", loadedUrls.last())
            failUntilTheErrorShows(viewModel)
            viewModel.onRetry()
            val afterSwitch = loadedUrls.drop(before)
            assertTrue(afterSwitch.isNotEmpty())
            assertTrue(afterSwitch.all { "/second/other-pass/" in it })
            assertEquals("$serverAddress/live/second/other-pass/11.m3u8", loadedUrls.last())
        }

    @Test
    fun `a changed password plays with the new password, also on recovery and Retry`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = started(xtream("x1", account()))
            val before = loadedUrls.size

            adminChanged(viewModel, xtream("x1", account(password = "new-pass"), version = 2))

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
        val viewModel = started(m3u("m1", listUrl))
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
            val viewModel = started(m3u("m1", listUrl))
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
    fun `a source chosen while the refresh at start is finishing stays the source`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            responses["m3u"] = MockResponse().setBody("#EXTM3U\n#EXTINF:-1 tvg-id=\"a\",Alpha\nhttps://live.example.com/a.m3u8\n")
            val first = started(xtream("x1", account()), m3u("m1", listUrl, position = 1))
            first.onSourceSelected("x1")
            advanceUntilIdle()
            first.onStop()
            advanceUntilIdle()
            now += MainViewModel.PLAYLIST_MAX_AGE_MS + 1
            // The refresh finds other formats, so it would also record new notes for the source.
            signInFormats("ts")
            val gate = CompletableDeferred<Unit>()
            settings.sourceWriteGate = gate

            val second = viewModel()
            second.onStart()
            advanceUntilIdle()
            // The refresh at start has its channels and now waits to record them. The user picks the other source meanwhile.
            second.onOpenSources()
            second.onSourceSelected("m1")
            advanceUntilIdle()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals("m1", settings.value.activeSourceId)
            assertEquals(listOf("id:a"), second.uiState.value.channels.map { it.key })
            assertEquals("https://live.example.com/a.m3u8", loadedUrls.last())
            assertFalse(second.uiState.value.refreshing)

            // The next start keeps the source the user chose.
            second.onStop()
            advanceUntilIdle()
            val third = viewModel()
            third.onStart()
            advanceUntilIdle()
            assertEquals(listOf("id:a"), third.uiState.value.channels.map { it.key })
        }

    @Test
    fun `the admin changing the sign-in while a refresh is finishing keeps the new sign-in`() =
        runTest(mainDispatcherRule.dispatcher) {
            activeAccount()
            val viewModel = started(xtream("x1", account()))
            signInFormats("ts")
            val gate = CompletableDeferred<Unit>()
            settings.sourceWriteGate = gate
            viewModel.onRefreshPlaylist()
            advanceUntilIdle()

            adminChanged(viewModel, xtream("x1", account("second", "other-pass"), version = 2))
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals("$serverAddress/live/second/other-pass/11.ts", loadedUrls.last())
            assertFalse(viewModel.uiState.value.refreshing)
            failUntilTheErrorShows(viewModel)
            viewModel.onRetry()
            assertTrue("/viewer/" !in loadedUrls.last())
        }

    /** Fails every load of the playing channel until recovery gives up. */
    private fun TestScope.failUntilTheErrorShows(viewModel: MainViewModel) {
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
        val viewModel = started(m3u("m1", listUrl), xtream("x1", account(), position = 1))
        viewModel.onSourceSelected("m1")
        advanceUntilIdle()
        viewModel.onOpenChannelList()
        viewModel.onToggleFavorite("id:a")

        viewModel.onSourceSelected("x1")
        advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.guide.lineup!!.categories().first { it.category == Category.Favorites }.count)

        viewModel.onSourceSelected("m1")
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.guide.lineup!!.isFavorite(0))
    }

    private companion object {
        val NO_WATCHDOG = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0)
        const val PASSWORD = "s3cret-pass"
    }
}
