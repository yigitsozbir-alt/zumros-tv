package tv.zumros.app.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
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
import tv.zumros.app.core.account.SignInError
import tv.zumros.app.core.channels.Category
import tv.zumros.app.core.channels.LineupPrefs
import tv.zumros.app.core.playback.FakePlaybackEngineFactory
import tv.zumros.app.core.playback.MediaErrorCodes
import tv.zumros.app.core.playback.PlaybackStatus
import tv.zumros.app.core.playback.RecoveryPolicy
import tv.zumros.app.core.playlist.PlaylistRepository
import tv.zumros.app.core.remote.DeviceEvent
import tv.zumros.app.core.sync.KeyResolver
import tv.zumros.app.core.sync.LineupDoc
import tv.zumros.app.core.sync.SettingsDoc
import tv.zumros.app.core.sync.Stamp
import tv.zumros.app.core.sync.SyncKeys
import tv.zumros.app.core.sync.SyncedChannel
import tv.zumros.app.data.settings.Settings
import tv.zumros.app.testing.MainDispatcherRule
import tv.zumros.app.ui.FakeAccountService.Companion.CODE
import tv.zumros.app.ui.FakeAccountService.Companion.PASSWORD
import tv.zumros.app.ui.FakeAccountService.Companion.SERVER
import tv.zumros.app.ui.FakeAccountService.Companion.catalogOf
import tv.zumros.app.ui.FakeAccountService.Companion.m3u
import tv.zumros.app.ui.FakeAccountService.Companion.pairingCode

/** Signing in, the account's sources, sign-out and revocation, and what syncs between devices. */
class MainViewModelAccountTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val server = MockWebServer()
    private val factory = FakePlaybackEngineFactory()
    private val settings = FakeSettingsStore()
    private var now = 1_000_000L
    private val stores by lazy { ViewModelStores(tempFolder.newFolder(), mainDispatcherRule.dispatcher) }
    private val accounts get() = stores.accounts
    private val network = FakeNetworkMonitor()

    @Volatile
    private var laterReachable = false

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl?.encodedPath) {
                "/one.m3u" -> MockResponse().setBody(playlist("one", "a" to "Alpha", "b" to "Beta"))
                "/two.m3u" -> MockResponse().setBody(playlist("two", "a" to "Alpha", "b" to "Beta", "c" to "Gamma"))
                "/later.m3u" -> if (laterReachable) MockResponse().setBody(playlist("later", "a" to "Alpha")) else MockResponse().setResponseCode(404)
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

    private fun viewModel(testChannels: Boolean = false, pairing: Boolean = false) = MainViewModel(
        settings = settings,
        playlists = stores.playlists,
        lineups = stores.lineups,
        accounts = accounts.also { it.now = { now } },
        engineFactory = factory,
        metrics = null,
        testPlaylist = if (testChannels) ({ TEST_CHANNELS.byteInputStream() }) else null,
        clock = { now },
        computation = mainDispatcherRule.dispatcher,
        settleDelayMs = SETTLE_MS,
        recovery = RecoveryPolicy(stallTimeoutMs = 0, startTimeoutMs = 0),
        network = network,
        pairingOnly = pairing,
    )

    private val one get() = m3u("s1", server.url("/one.m3u").toString(), name = "One")
    private val two get() = m3u("s2", server.url("/two.m3u").toString(), name = "Two", position = 1)
    private val loadedUrls get() = factory.current.loads.map { it.url }
    private val MainViewModel.state get() = uiState.value

    private fun TestScope.started(testChannels: Boolean = false): MainViewModel {
        val viewModel = viewModel(testChannels)
        viewModel.onStart()
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.signIn(
        viewModel: MainViewModel,
        username: String = "zumra",
        password: String = PASSWORD,
        remember: Boolean = true,
    ) {
        viewModel.onSignInServerChanged(SERVER)
        viewModel.onSignInUsernameChanged(username)
        viewModel.onSignInPasswordChanged(password)
        if (viewModel.state.signIn.remember != remember) viewModel.onToggleRememberSession()
        viewModel.onSignInSubmit()
        advanceUntilIdle()
    }

    /** A pairing build on screen. Never advanced until idle: its checks repeat while a code waits. */
    private fun TestScope.pairingStarted(): MainViewModel {
        accounts.defaultServer = SERVER
        val viewModel = viewModel(pairing = true)
        viewModel.onStart()
        runCurrent()
        return viewModel
    }

    private fun TestScope.nextCheck() {
        advanceTimeBy(PAIRING_CHECK_MS + 1)
        runCurrent()
    }

    private fun TestScope.firstFrame() {
        factory.firstFrame()
        runCurrent()
    }

    // --- Pairing builds ---

    @Test
    fun `a pairing build shows a code instead of a password form, and opens the account the panel approves`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.serverCatalog = catalogOf(one)
            val viewModel = pairingStarted()

            assertTrue(viewModel.state.pairingOnly)
            assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)
            assertEquals(PairingStatus.Waiting(pairingCode(1)), viewModel.state.pairing)
            nextCheck()
            nextCheck()
            assertEquals(2, accounts.pairingChecks)
            assertNull(accounts.account)

            accounts.pairingApproved = true
            nextCheck()
            advanceUntilIdle()

            assertEquals(Overlay.NONE, viewModel.state.overlay)
            assertNull(viewModel.state.pairing)
            assertEquals("Zümra", viewModel.state.welcome)
            assertEquals(AccountInfo("Zümra", "zumra", admin = false), viewModel.state.account)
            assertTrue("a paired TV stays signed in", settings.value.rememberSession)
            assertEquals(1, accounts.pairingsStarted)
            val checks = accounts.pairingChecks
            advanceTimeBy(10 * PAIRING_CHECK_MS)
            assertEquals("nothing is asked once paired", checks, accounts.pairingChecks)

            val next = started()
            assertEquals("the next start opens the account at once", Overlay.NONE, next.state.overlay)
            assertEquals(1, accounts.pairingsStarted)
        }

    @Test
    fun `builds with the password form never pair`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.defaultServer = SERVER
        val viewModel = started()

        assertFalse(viewModel.state.pairingOnly)
        assertNull(viewModel.state.pairing)
        assertEquals(0, accounts.pairingsStarted)
    }

    @Test
    fun `a code expires after fifteen minutes or when the server drops it, and a new one is a press or a start away`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = pairingStarted()

            now += MainViewModel.PAIRING_WINDOW_MS
            nextCheck()
            assertEquals(PairingStatus.Expired, viewModel.state.pairing)
            val checks = accounts.pairingChecks
            advanceTimeBy(20 * PAIRING_CHECK_MS)
            assertEquals("an expired code is not asked about", checks, accounts.pairingChecks)

            viewModel.onNewPairingCode()
            runCurrent()
            assertEquals(PairingStatus.Waiting(pairingCode(2)), viewModel.state.pairing)

            accounts.pairingExpired = true
            nextCheck()
            assertEquals(PairingStatus.Expired, viewModel.state.pairing)

            viewModel.onStop()
            viewModel.onStart()
            runCurrent()
            assertEquals(PairingStatus.Waiting(pairingCode(3)), viewModel.state.pairing)
        }

    @Test
    fun `checks run only while the app is on screen, and resume with the same code`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = pairingStarted()
        viewModel.onStop()

        advanceTimeBy(30 * PAIRING_CHECK_MS)
        assertEquals(0, accounts.pairingChecks)

        viewModel.onStart()
        runCurrent()
        nextCheck()
        assertEquals(PairingStatus.Waiting(pairingCode(1)), viewModel.state.pairing)
        assertEquals(1, accounts.pairingsStarted)
        assertEquals(1, accounts.pairingChecks)
    }

    @Test
    fun `a lost connection is waited out, and a disabled account says so`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.online = false
        network.online.value = false
        val viewModel = pairingStarted()
        assertEquals(PairingStatus.Failed(SignInError.NETWORK), viewModel.state.pairing)
        assertTrue(viewModel.state.showConnectionProblem)

        accounts.online = true
        network.online.value = true
        runCurrent()
        assertEquals("the connection's return asks for a code", PairingStatus.Waiting(pairingCode(1)), viewModel.state.pairing)
        assertFalse(viewModel.state.showConnectionProblem)

        accounts.online = false
        nextCheck()
        nextCheck()
        assertEquals("the code is kept while the server is out of reach", PairingStatus.Waiting(pairingCode(1)), viewModel.state.pairing)

        accounts.online = true
        accounts.pairingDisabled = true
        nextCheck()
        assertEquals(PairingStatus.Failed(SignInError.ACCOUNT_DISABLED), viewModel.state.pairing)
        assertNull(accounts.account)
    }

    @Test
    fun `a TV revoked in the panel stops playing and shows a new code`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val viewModel = pairingStarted()
        accounts.pairingApproved = true
        nextCheck()
        advanceUntilIdle()
        assertEquals(Overlay.NONE, viewModel.state.overlay)

        accounts.revoked = true
        viewModel.onSyncNow()
        runCurrent()

        assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)
        assertNull(viewModel.state.account)
        assertNull(viewModel.state.playback.request)
        assertEquals(PairingStatus.Waiting(pairingCode(2)), viewModel.state.pairing)
    }

    // --- Remembering the session, showing the password, the connection ---

    @Test
    fun `a remembered session opens straight into the channels at the next start`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val first = started()
        assertTrue(first.state.signIn.remember)
        signIn(first)
        assertTrue(settings.value.rememberSession)

        val next = started()

        assertEquals(Overlay.NONE, next.state.overlay)
        assertEquals(AccountInfo("Zümra", "zumra", admin = false), next.state.account)
        assertEquals(0, accounts.remoteSignOuts)
    }

    @Test
    fun `a session not remembered lasts until the app closes, then the server forgets the device`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.serverCatalog = catalogOf(one)
            val first = started()
            signIn(first, remember = false)
            assertEquals(Overlay.NONE, first.state.overlay)
            assertFalse(settings.value.rememberSession)

            val next = started()

            assertEquals(Overlay.SIGN_IN, next.state.overlay)
            assertNull(next.state.account)
            assertNull(next.state.welcome)
            assertNull(accounts.account)
            assertEquals(1, accounts.remoteSignOuts)
            assertFalse("the choice is shown again", next.state.signIn.remember)
            assertFalse(next.state.signIn.signedOutByServer)
            assertNull(next.state.playback.request)
        }

    @Test
    fun `remember me can be changed only while not signing in`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val viewModel = started()
        viewModel.onToggleRememberSession()
        assertFalse(viewModel.state.signIn.remember)

        val gate = CompletableDeferred<Unit>().also { accounts.signInGate = it }
        viewModel.onSignInServerChanged(SERVER)
        viewModel.onSignInUsernameChanged("zumra")
        viewModel.onSignInPasswordChanged(PASSWORD)
        viewModel.onSignInSubmit()
        runCurrent()
        viewModel.onToggleRememberSession()
        assertFalse(viewModel.state.signIn.remember)
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(settings.value.rememberSession)
    }

    @Test
    fun `the password can be shown and hidden, and is hidden again once signed in`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val viewModel = started()
        assertFalse(viewModel.state.signIn.passwordVisible)

        viewModel.onTogglePasswordVisible()
        assertTrue(viewModel.state.signIn.passwordVisible)
        viewModel.onTogglePasswordVisible()
        assertFalse(viewModel.state.signIn.passwordVisible)

        viewModel.onTogglePasswordVisible()
        signIn(viewModel)
        viewModel.onSignOut()
        advanceUntilIdle()
        assertFalse(viewModel.state.signIn.passwordVisible)
    }

    @Test
    fun `the connection is followed, and its return retries a source that failed without it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val later = m3u("s1", server.url("/later.m3u").toString(), name = "Later")
            accounts.serverCatalog = catalogOf(later)
            val viewModel = started()
            network.online.value = false
            runCurrent()
            assertFalse(viewModel.state.online)

            signIn(viewModel)
            assertTrue(viewModel.state.sourceStatus is SourceStatus.Failed)
            laterReachable = true
            network.online.value = true
            advanceUntilIdle()

            assertTrue(viewModel.state.online)
            assertEquals(Overlay.NONE, viewModel.state.overlay)
            assertEquals(listOf("https://later.example.com/a.m3u8"), loadedUrls)
        }

    @Test
    fun `a stream that failed while offline is tried again on the same channel when the connection returns`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.signedIn(catalogOf(one))
            val viewModel = started()
            network.online.value = false
            repeat(20) {
                if (viewModel.state.playback.status is PlaybackStatus.Failed) return@repeat
                factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
                advanceUntilIdle()
            }
            assertTrue(viewModel.state.playback.status is PlaybackStatus.Failed)
            val before = loadedUrls.size

            network.online.value = true
            advanceUntilIdle()

            assertEquals(before + 1, loadedUrls.size)
            assertEquals("https://one.example.com/a.m3u8", loadedUrls.last())
            assertEquals("id:a", viewModel.state.playingKey)
        }

    @Test
    fun `try again asks the device to check its connection`() = runTest(mainDispatcherRule.dispatcher) {
        val viewModel = started()

        viewModel.onCheckConnection()

        assertEquals(1, network.refreshes)
    }

    // --- Signing in ---

    @Test
    fun `signing in opens the account's only source and forgets the password`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val viewModel = started()
        assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)

        signIn(viewModel)

        assertEquals(Overlay.NONE, viewModel.state.overlay)
        assertEquals(listOf("https://one.example.com/a.m3u8"), loadedUrls)
        assertEquals(AccountInfo("Zümra", "zumra", admin = false), viewModel.state.account)
        assertEquals("", viewModel.state.signIn.password)
        assertEquals(SignInStatus.Idle, viewModel.state.signIn.status)
        assertEquals(SERVER, settings.value.server)
        assertEquals("s1", settings.value.activeSourceId)
    }

    @Test
    fun `signing in welcomes the account by its display name until the welcome has been shown`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.serverCatalog = catalogOf(one)
            val viewModel = started()
            assertNull(viewModel.state.welcome)

            signIn(viewModel)
            assertEquals("Zümra", viewModel.state.welcome)

            viewModel.onWelcomeShown()
            assertNull(viewModel.state.welcome)
        }

    @Test
    fun `each start with a saved account welcomes it, and a refused sign-in welcomes nobody`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.signedIn(catalogOf(one))
            settings.value = Settings(activeSourceId = "s1")
            val viewModel = started()
            assertEquals("Zümra", viewModel.state.welcome)

            viewModel.onSignOut()
            advanceUntilIdle()
            assertNull(viewModel.state.welcome)
            signIn(viewModel, password = "wrong")
            assertNull(viewModel.state.welcome)
        }

    @Test
    fun `a refused sign-in says why and plays nothing`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val viewModel = started()

        signIn(viewModel, password = "wrong")

        assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)
        assertEquals(SignInStatus.Failed(SignInError.INVALID_CREDENTIALS), viewModel.state.signIn.status)
        assertTrue(factory.current.loads.isEmpty())
        assertNull(accounts.account)

        viewModel.onSignInPasswordChanged("wrong again")
        assertEquals(SignInStatus.Idle, viewModel.state.signIn.status)
    }

    @Test
    fun `empty fields are refused without asking the server`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.online = false
        val viewModel = started()
        viewModel.onSignInServerChanged(SERVER)
        viewModel.onSignInUsernameChanged("zumra")

        viewModel.onSignInSubmit()

        // Offline, the server would have answered NETWORK.
        assertEquals(SignInStatus.Failed(SignInError.INVALID_CREDENTIALS), viewModel.state.signIn.status)
    }

    @Test
    fun `a one-time code signs in a device that has no keyboard to type a password`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val viewModel = started()

        viewModel.onSignInModeSelected(SignInMode.CODE)
        viewModel.onSignInServerChanged(SERVER)
        viewModel.onSignInCodeChanged("7kq4-mz2p")
        viewModel.onSignInSubmit()
        advanceUntilIdle()

        assertEquals(Overlay.NONE, viewModel.state.overlay)
        assertEquals("", viewModel.state.signIn.code)
        assertEquals("https://one.example.com/a.m3u8", loadedUrls.single())
    }

    @Test
    fun `a build made for one server does not ask for it`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        accounts.defaultServer = "https://built-in.example.com"
        val viewModel = started()
        assertFalse(viewModel.state.signIn.serverEditable)
        assertEquals("https://built-in.example.com", viewModel.state.signIn.server)

        viewModel.onSignInServerChanged("https://elsewhere.example.com")
        viewModel.onSignInUsernameChanged("zumra")
        viewModel.onSignInPasswordChanged(PASSWORD)
        viewModel.onSignInSubmit()
        advanceUntilIdle()

        assertEquals("https://built-in.example.com", accounts.account?.server)
        assertNull(settings.value.server)
    }

    @Test
    fun `a new device opens the source and channel the account last watched elsewhere`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one, two)
        accounts.serverSettings = SettingsDoc(
            lastChannel = Stamp(SyncedChannel("s2", SyncKeys.hash("id:b"), "Beta", 2), at = 5),
            activeSource = Stamp("s2", at = 5),
        )
        val viewModel = started()

        signIn(viewModel)

        assertEquals("s2", viewModel.state.activeSourceId)
        assertEquals(listOf("https://two.example.com/b.m3u8"), loadedUrls)
    }

    @Test
    fun `with several sources and none watched yet, the user chooses and nothing plays meanwhile`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.serverCatalog = catalogOf(two, one)
            val viewModel = started()

            signIn(viewModel)

            assertEquals(Overlay.SOURCES, viewModel.state.overlay)
            assertNull(viewModel.state.sourceStatus)
            assertEquals(listOf("s1", "s2"), viewModel.state.sources.map { it.id })
            assertTrue(factory.current.loads.isEmpty())
            assertFalse(viewModel.state.canGoBack)

            viewModel.onSourceSelected("s2")
            advanceUntilIdle()
            assertEquals(Overlay.NONE, viewModel.state.overlay)
            assertEquals("https://two.example.com/a.m3u8", loadedUrls.single())
        }

    @Test
    fun `an account with no source yet says so, and Check again opens the one the admin shares`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.signedIn(catalogOf())
            val viewModel = started()
            assertEquals(Overlay.SOURCES, viewModel.state.overlay)
            assertEquals(SourceStatus.Empty, viewModel.state.sourceStatus)

            accounts.serverCatalog = catalogOf(one, revision = "c2")
            viewModel.onSyncNow()
            advanceUntilIdle()

            assertEquals(Overlay.NONE, viewModel.state.overlay)
            assertEquals("https://one.example.com/a.m3u8", loadedUrls.single())
            assertFalse(viewModel.state.refreshing)
        }

    // --- The session ends ---

    @Test
    fun `a revoked device stops playing, forgets the account's data and asks to sign in`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one))
        val viewModel = started()
        firstFrame()
        assertEquals("id:a", settings.value.lastChannel?.key)

        accounts.revoked = true
        viewModel.onSyncNow()
        advanceUntilIdle()

        val state = viewModel.state
        assertEquals(Overlay.SIGN_IN, state.overlay)
        assertTrue(state.signIn.signedOutByServer)
        assertNull(state.playback.request)
        assertEquals(PlaybackStatus.Idle, state.playback.status)
        assertNull(state.playingKey)
        assertTrue(state.channels.isEmpty())
        assertNull(state.account)
        assertTrue(state.sources.isEmpty())
        assertNull(settings.value.activeSourceId)
        assertNull(settings.value.lastChannel)
        assertNull(accounts.account)
        assertFalse(state.canGoBack)
    }

    @Test
    fun `revocation found by a lineup sync also signs the device out`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one))
        val viewModel = started()
        viewModel.onOpenChannelList()

        accounts.revoked = true
        viewModel.onToggleFavorite("id:b")
        advanceUntilIdle()

        assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)
        assertTrue(viewModel.state.signIn.signedOutByServer)
        assertNull(viewModel.state.playingKey)
    }

    @Test
    fun `signing out tells the server, stops playback and keeps the server address`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.serverCatalog = catalogOf(one)
        val viewModel = started()
        signIn(viewModel)

        viewModel.onSignOut()
        advanceUntilIdle()

        assertEquals(1, accounts.remoteSignOuts)
        assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)
        assertFalse(viewModel.state.signIn.signedOutByServer)
        assertEquals(SERVER, viewModel.state.signIn.server)
        assertNull(viewModel.state.playback.request)
        assertEquals(SERVER, settings.value.server)
        assertNull(settings.value.activeSourceId)
    }

    @Test
    fun `a source the admin removes stops at once, and nothing else plays in its place`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one, two))
        settings.value = Settings(activeSourceId = "s1")
        val viewModel = started()
        assertEquals("https://one.example.com/a.m3u8", loadedUrls.single())

        accounts.serverCatalog = catalogOf(two, revision = "c2")
        viewModel.onSyncNow()
        advanceUntilIdle()

        val state = viewModel.state
        assertEquals(Overlay.SOURCES, state.overlay)
        assertEquals(SourceStatus.Removed("One"), state.sourceStatus)
        assertNull(state.playback.request)
        assertTrue(state.channels.isEmpty())
        assertEquals(listOf("s2"), state.sources.map { it.id })
        assertEquals(1, loadedUrls.size)
        assertFalse(state.canGoBack)
        assertNull(settings.value.lastChannel)
    }

    @Test
    fun `a source removed while the app was closed is reported at the next start`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(two))
        settings.value = Settings(activeSourceId = "s1")

        val viewModel = started()

        assertEquals(Overlay.SOURCES, viewModel.state.overlay)
        assertEquals(SourceStatus.Removed(null), viewModel.state.sourceStatus)
        assertTrue(factory.current.loads.isEmpty())
    }

    // --- What syncs ---

    @Test
    fun `lineup edits reach the account once keys pause, and another device's edits arrive at the next sync`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.signedIn(catalogOf(one))
            val viewModel = started()
            viewModel.onOpenChannelList()

            viewModel.onToggleFavorite("id:b")
            advanceTimeBy(MainViewModel.LINEUP_SYNC_DELAY_MS - 100)
            assertNull(accounts.serverLineups["s1"]?.favorites?.get(SyncKeys.hash("id:b")))
            advanceUntilIdle()
            assertEquals(true, accounts.serverLineups.getValue("s1").favorites[SyncKeys.hash("id:b")]?.value)

            // Another device hides Alpha.
            now += 1_000
            val other = accounts.serverLineups.getValue("s1")
            accounts.serverLineups["s1"] = other.copy(hidden = other.hidden + (SyncKeys.hash("id:a") to Stamp(true, now)))
            viewModel.onSyncNow()
            advanceUntilIdle()

            val lineup = viewModel.state.guide.lineup!!
            assertEquals(listOf("id:a"), lineup.view(Category.Hidden).let { view -> List(view.size) { view.keyAt(it) } })
            assertTrue(lineup.isFavorite(1))
            // It is on disk too, so the next sync can't take it for an edit of this device.
            assertEquals(setOf("id:a"), stores.lineups.load("remote:s1").hidden)
        }

    @Test
    fun `an edit made while a sync runs is kept, and so is what the sync brought`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one))
        val viewModel = started()
        viewModel.onOpenChannelList()
        // Another device marks Alpha as a favorite.
        now += 1_000
        accounts.serverLineups["s1"] = accounts.serverLineups.getValue("s1").merge(
            LineupDoc().record(LineupPrefs(favorites = setOf("id:a")), KeyResolver(listOf("id:a", "id:b")), at = now),
        )
        val gate = CompletableDeferred<Unit>()
        accounts.lineupGate = gate

        // The sync started from the lineup as it was; it waits at the server while the user hides Beta.
        viewModel.onSyncNow()
        runCurrent()
        viewModel.onToggleHidden("id:b")
        gate.complete(Unit)
        advanceUntilIdle()

        val lineup = viewModel.state.guide.lineup!!
        assertTrue(lineup.isFavorite(0))
        assertTrue(lineup.isHidden(1))
        val synced = accounts.serverLineups.getValue("s1")
        assertEquals(true, synced.favorites[SyncKeys.hash("id:a")]?.value)
        assertEquals(true, synced.hidden[SyncKeys.hash("id:b")]?.value)
        assertEquals(LineupPrefs(favorites = setOf("id:a"), hidden = setOf("id:b")), stores.lineups.load("remote:s1").copy(numbers = emptyMap()))
    }

    @Test
    fun `the last channel is synced when the app leaves the screen, by hash, never by address`() =
        runTest(mainDispatcherRule.dispatcher) {
            accounts.signedIn(catalogOf(one))
            val viewModel = started()
            firstFrame()

            viewModel.onStop()
            advanceUntilIdle()

            val last = accounts.serverSettings.lastChannel?.value
            assertEquals(SyncedChannel("s1", SyncKeys.hash("id:a"), "Alpha", 1), last)
            assertEquals("s1", accounts.serverSettings.activeSource?.value)
            assertFalse(accounts.serverSettings.toJson().toString().contains("example.com"))
        }

    @Test
    fun `returning to the app syncs again, but not more often than the resume interval`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one))
        val viewModel = started()
        val refreshes = accounts.catalogRefreshes

        viewModel.onStop()
        viewModel.onStart()
        advanceUntilIdle()
        assertEquals(refreshes, accounts.catalogRefreshes)

        viewModel.onStop()
        now += MainViewModel.RESUME_SYNC_INTERVAL_MS + 1
        viewModel.onStart()
        advanceUntilIdle()
        assertEquals(refreshes + 1, accounts.catalogRefreshes)
    }

    @Test
    fun `a channel watched long enough is recorded in the history, a zapped one is not`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one))
        val viewModel = started()
        firstFrame()
        now += 60_000

        viewModel.onChannelStep(+1)
        advanceTimeBy(SETTLE_MS + 1)
        firstFrame()
        now += 3_000
        viewModel.onChannelStep(-1)
        advanceTimeBy(SETTLE_MS + 1)
        viewModel.onStop()
        advanceUntilIdle()

        val entry = accounts.sentHistory.single()
        assertEquals("s1", entry.sourceId)
        assertEquals(SyncKeys.hash("id:a"), entry.channelKeyHash)
        assertEquals("Alpha", entry.channelName)
        assertEquals(60, entry.watchedSeconds)
    }

    @Test
    fun `a playback failure is reported with its kind, never its address`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one))
        val viewModel = started()

        repeat(20) {
            if (viewModel.state.playback.status is PlaybackStatus.Failed) return@repeat
            factory.events.onError(MediaErrorCodes.IO_BAD_HTTP_STATUS)
            advanceUntilIdle()
        }
        viewModel.onStop()
        advanceUntilIdle()

        val event = accounts.sentEvents.single { it.kind == DeviceEvent.Kind.PLAYBACK_ERROR }
        assertEquals("s1", event.sourceId)
        assertEquals(SyncKeys.hash("id:a"), event.channelKeyHash)
        assertEquals("channel_unavailable", event.code)
        val loaded = accounts.sentEvents.single { it.kind == DeviceEvent.Kind.PLAYLIST_LOADED }
        assertEquals(DeviceEvent.PlaylistStats(channels = 2, categories = 0, skipped = 0, truncated = false), loaded.stats)
        assertFalse(accounts.sentEvents.toString().contains("example.com"))
    }

    @Test
    fun `a code to sign in another device is shown on request`() = runTest(mainDispatcherRule.dispatcher) {
        accounts.signedIn(catalogOf(one))
        val viewModel = started()
        viewModel.onOpenSources()

        viewModel.onCreateDeviceCode()
        advanceUntilIdle()

        assertEquals(DeviceCode.Shown(CODE, now + 600_000), viewModel.state.deviceCode)
        viewModel.onBack()
        assertNull(viewModel.state.deviceCode)
        assertEquals(Overlay.NONE, viewModel.state.overlay)
    }

    @Test
    fun `a lineup kept on this device before accounts carries over to the same playlist`() = runTest(mainDispatcherRule.dispatcher) {
        stores.legacyLineups.save(PlaylistRepository.sourceIdOf(one.let { (it.config as tv.zumros.app.core.remote.CatalogSource.Config.M3u).url }), LineupPrefs(favorites = setOf("id:b")))
        accounts.signedIn(catalogOf(one))

        val viewModel = started()

        assertTrue(viewModel.state.guide.lineup!!.isFavorite(1))
        assertEquals(true, accounts.serverLineups.getValue("s1").favorites[SyncKeys.hash("id:b")]?.value)
    }

    @Test
    fun `the debug test channels play without an account, and Back from sign-in returns to them`() =
        runTest(mainDispatcherRule.dispatcher) {
            val viewModel = started(testChannels = true)
            assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)

            viewModel.onUseTestChannels()
            advanceUntilIdle()
            assertEquals(Overlay.NONE, viewModel.state.overlay)
            assertEquals("asset:///t/1.m3u8", loadedUrls.single())

            viewModel.onOpenSources()
            assertEquals(Overlay.SIGN_IN, viewModel.state.overlay)
            assertTrue(viewModel.state.canGoBack)
            viewModel.onBack()
            assertEquals(Overlay.NONE, viewModel.state.overlay)
            assertTrue(accounts.sentEvents.isEmpty() && accounts.queuedEvents.isEmpty())
        }

    private fun playlist(host: String, vararg channels: Pair<String, String>) = buildString {
        append("#EXTM3U\n")
        channels.forEach { (id, name) -> append("#EXTINF:-1 tvg-id=\"$id\",$name\nhttps://$host.example.com/$id.m3u8\n") }
    }

    private companion object {
        const val SETTLE_MS = 300L
        const val PAIRING_CHECK_MS = 5_000L

        val TEST_CHANNELS = """
            #EXTM3U
            #EXTINF:-1 tvg-id="one" group-title="Test",One
            asset:///t/1.m3u8
            #EXTINF:-1 tvg-id="two" group-title="Test",Two
            asset:///t/2.m3u8
        """.trimIndent()
    }
}
